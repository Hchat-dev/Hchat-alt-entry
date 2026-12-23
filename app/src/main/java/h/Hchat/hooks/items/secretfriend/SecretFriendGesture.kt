package h.Hchat.hooks.items.secretfriend

import android.app.Activity
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import android.widget.Toast
import h.Hchat.hooks.items.secretfriend.SecretFriendState
import de.robv.android.xposed.XC_MethodHook

/**
 * 密友：三击主页顶部标题栏 → 临时显示 / 恢复隐藏联系人。
 *
 * 对标 WCX 的 `hide_triple_click_title`（参考实现挂 `MainTabUI#doOnCreate`，
 * 再 `decorView.findViewById(android.R.id.text1)`），但按本项目的约束和 8.0.79 的实测重写：
 *
 *  1. **不挂 Activity 基类**（§5.3 约束 8）：生命周期钩子只挂 `LauncherUI` **本类声明**的
 *     `onCreate/onResume`，回调里再核一次类名。
 *  2. **不靠 `LauncherUI#onResume`**：8.0.79 上它从会话页返回时并不可靠（§4.6 已验证）。
 *     真正的「首页列表就绪」信号是 `ListView#setAdapter`（`ChatGroups` 也用它），
 *     再加 `MainUI#onResume`（返回首页时微信自己会调，灰块修复就靠它）兜第二次。
 *  3. **不猜 `android.R.id.text1`**：8.0.79 首页标题栏是自绘 ActionBar，按已知的两个容器 id
 *     （`0x7f0a65a1` / `0x7f0a00d3`，见 `ChatGroups` 的标签栏定位）遍历整棵 decor，
 *     只取「标题文案是页签名」的那一条，避免把会话页/视频号页的标题栏当成首页标题栏。
 *  4. **只在首页计数**：微信 8.x 的会话页不是独立 Activity，标题栏和首页共用同一条，
 *     所以每次按下都先看标题文案是不是「微信/通讯录/发现/我」，不是就清零——
 *     在聊天页连击标题不会误触发。
 *  5. **不改微信的点击语义**：只 `setOnTouchListener` 且恒返回 `false`，微信自己的点击照旧；
 *     标题栏容器和标题 TextView 各挂一个，同一事件按 `eventTime` 去重，不会三击变两击。
 *  6. **不新增状态**：手势只是 [SecretFriendState.showFor] / [hideNow] 的另一个入口，
 *     显隐判断仍只走 `SecretFriendState`；临时显示复用「临时全部显示 N 分钟」的时长
 *     （[SecretFriendKeys.SF_SHOW_MINUTES]，默认 10 分钟），到点自动恢复，避免「三击后忘了恢复 → 一直可见」。
 *
 * ⚠️ 三击判定挂在 **ACTION_DOWN** 上，不是 ACTION_UP：实测微信首页标题栏的外层会 intercept
 * MOVE/UP（下拉小程序面板的手势），监听器只能收到 DOWN，用 UP 计数永远等不到第三次。
 * 三次 DOWN 落在 [TAP_WINDOW_MS] 内即视为三连击；多指按下不计。
 */
object SecretFriendGesture {

    private const val TAG = "sf-gesture"

    /** 三次按下的间距上限；WCX 取 500ms，微信自己的双击判定是 300ms */
    private const val TAP_WINDOW_MS = 500L

    /** 首页 ActionBar 容器：0x7f0a65a1 为主，0x7f0a00d3（资源名 ei）为兜底 */
    private val ACTION_BAR_IDS = intArrayOf(0x7f0a65a1, 0x7f0a00d3)

    private const val LAUNCHER = "com.tencent.mm.ui.LauncherUI"

    /** 首页四个页签的标题；标题栏文案不在这个集合里就说明不在首页 */
    private val MAIN_TITLES = setOf("微信", "通讯录", "发现", "我", "WeChat", "Contacts", "Discover", "Me")

    private val main = Handler(Looper.getMainLooper())

    @Volatile
    private var classLoader: ClassLoader? = null

    private var barRef: java.lang.ref.WeakReference<View>? = null
    private var titleRef: java.lang.ref.WeakReference<TextView>? = null
    private var restoreTask: Runnable? = null
    private var attachWarned = false

    private var tapCount = 0
    private var lastTapAt = 0L

    /** 同一 MotionEvent 会先到子 View 再到父容器，用它去重，避免一次按下被计两次 */
    private var lastEventTime = -1L

    private val touchListener = View.OnTouchListener { v, ev ->
        runCatching { (v.context as? Activity)?.let { handleTouch(ev, it) } }
        // 恒返回 false：只观察，不吃微信自己的触摸
        false
    }

    // ───────────────────── 安装 ─────────────────────

    fun install(cl: ClassLoader): String {
        classLoader = cl
        var n = 0

        // 1) 首页列表就绪：ListView#setAdapter（全 app 都会走，回调里按类名+Activity 过滤）
        runCatching {
            val setAdapter = android.widget.ListView::class.java
                .getDeclaredMethod("setAdapter", android.widget.ListAdapter::class.java)
            if (SecretFriendHooks.hook(setAdapter, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        runCatching {
                            val lv = param.thisObject as? android.widget.ListView ?: return
                            if (!lv.javaClass.name.contains("PullDownListView")) return
                            val act = lv.context as? Activity ?: return
                            if (act.javaClass.name != LAUNCHER) return
                            scheduleAttach(act)
                        }
                    }
                })
            ) n++
        }.onFailure { SecretFriendLog.w("$TAG: ListView#setAdapter 挂载失败 ${it.message}") }

        // 2) 返回首页：MainUI#onResume（微信自己会调，灰块修复已验证）
        runCatching {
            val mainUi = SecretFriendHooks.loadClass(cl, "com.tencent.mm.ui.conversation.MainUI")
                ?: throw IllegalStateException("MainUI 未找到")
            for (m in mainUi.declaredMethods) {
                if (m.name != "onResume" || m.parameterCount != 0) continue
                if (!SecretFriendHooks.hook(m, object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            runCatching {
                                val act = activityOf(param.thisObject) ?: return
                                if (act.javaClass.name != LAUNCHER) return
                                scheduleAttach(act)
                            }
                        }
                    })
                ) continue
                n++
            }
        }.onFailure { SecretFriendLog.w("$TAG: MainUI#onResume 挂载失败 ${it.message}") }

        // 3) 兜底：LauncherUI 本类声明的生命周期（8.0.79 不总触发，挂上无害）
        runCatching {
            val launcher = SecretFriendHooks.loadClass(cl, LAUNCHER) ?: throw IllegalStateException("LauncherUI 未找到")
            val hook = object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val act = param.thisObject as? Activity ?: return
                    if (act.javaClass.name != LAUNCHER) return
                    scheduleAttach(act)
                }
            }
            for (name in arrayOf("onCreate", "onResume")) {
                val m = launcher.declaredMethods.firstOrNull { it.name == name } ?: continue
                if (SecretFriendHooks.hook(m, hook)) n++
            }
        }.onFailure { SecretFriendLog.w("$TAG: LauncherUI 生命周期挂载失败 ${it.message}") }

        if (n == 0) throw IllegalStateException("setAdapter / MainUI / LauncherUI 一个都没挂上")
        SecretFriendLog.i("$TAG: 挂载完成 $n 个入口（三击标题临时显隐）")
        return "首页信号 ×$n"
    }

    /** 从 MainUI 这种控制器里把宿主 Activity 反射出来（构造时持有 context/activity 字段） */
    private fun activityOf(owner: Any?): Activity? {
        if (owner == null) return null
        if (owner is Activity) return owner
        var c: Class<*>? = owner.javaClass
        while (c != null && c != Any::class.java) {
            for (f in c.declaredFields) {
                if (Activity::class.java.isAssignableFrom(f.type)) {
                    runCatching {
                        f.isAccessible = true
                        return f.get(owner) as? Activity
                    }
                }
            }
            c = c.superclass
        }
        return null
    }

    /** 视图可能还没挂好：0 / 300 / 1500ms 各试一次；每个首页信号都会再来一遍（幂等） */
    private fun scheduleAttach(act: Activity) {
        val decor = act.window?.decorView ?: return
        for (delay in longArrayOf(0L, 300L, 1500L)) {
            decor.postDelayed({
                runCatching { attach(decor) }
                    .onFailure { SecretFriendLog.w("$TAG: 挂标题栏失败 ${it.javaClass.simpleName}: ${it.message}") }
            }, delay)
        }
    }

    private fun attach(decor: View) {
        val bar = findHomeActionBar(decor) ?: run {
            if (!attachWarned) {
                attachWarned = true
                logCandidates(decor)
            }
            return
        }
        val title = pickTitleText(bar)
        val changed = barRef?.get() !== bar
        barRef = java.lang.ref.WeakReference(bar)
        titleRef = if (title != null) java.lang.ref.WeakReference(title) else null
        if (changed) {
            SecretFriendLog.i(
                "$TAG: 三击监听已挂 ${bar.javaClass.simpleName}#${Integer.toHexString(bar.id)}" +
                    " 尺寸=${bar.width}x${bar.height} 标题=\"${title?.text ?: ""}\"",
            )
        }
        // 每次信号都重设：微信若在别处重设了 OnTouchListener，这里能拿回来（同一个 listener，幂等）
        bar.setOnTouchListener(touchListener)
        // 标题 TextView 可能自己吃掉事件（clickable），两边都挂；handleTouch 里按 eventTime 去重
        if (title != null && title !== bar) title.setOnTouchListener(touchListener)
    }

    /** 遍历整棵 decor，找出「标题文案是页签名」的那条 ActionBar（会话页共用同一条标题栏，靠文案区分） */
    private fun findHomeActionBar(decor: View): View? {
        val maxBarHeight = if (decor.height > 0) decor.height / 4 else Int.MAX_VALUE
        val idSet = ACTION_BAR_IDS.toHashSet()
        var found: View? = null

        fun walk(v: View) {
            if (found != null) return
            if (v.id in idSet && v.width > 0 && v.height > 0 && v.height <= maxBarHeight &&
                v.visibility == View.VISIBLE
            ) {
                val t = pickTitleText(v)?.text?.toString()?.trim()
                if (t != null && t in MAIN_TITLES) {
                    found = v
                    return
                }
            }
            if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
        }
        walk(decor)
        return found
    }

    /** 标题栏里字号最大的 TextView 就是页面标题（其余是未读红点之类的文字） */
    private fun pickTitleText(root: View): TextView? {
        var best: TextView? = null
        var bestSize = -1f
        fun walk(v: View) {
            if (v is TextView) {
                val t = v.text?.toString()?.trim().orEmpty()
                if (t.isNotEmpty() && v.visibility == View.VISIBLE && v.width > 0 && v.textSize > bestSize) {
                    best = v
                    bestSize = v.textSize
                }
            } else if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        walk(root)
        return best
    }

    /** 只在第一次找不到时打一遍：把 ActionBar 候选和它的子 View 全列出来，方便对着日志改 id */
    private fun logCandidates(decor: View) {
        val sb = StringBuilder()
        for (id in ACTION_BAR_IDS) {
            val bar = runCatching { decor.findViewById<View>(id) }.getOrNull() ?: continue
            sb.append(" id=0x").append(Integer.toHexString(id)).append(':')
                .append(bar.javaClass.simpleName)
                .append('(').append(bar.width).append('x').append(bar.height)
                .append(",vis=").append(bar.visibility).append(",ch=")
                .append(if (bar is ViewGroup) bar.childCount else 0)
            if (bar is ViewGroup) {
                for (i in 0 until minOf(bar.childCount, 8)) {
                    val c = bar.getChildAt(i)
                    sb.append(" [").append(c.javaClass.simpleName)
                        .append('#').append(Integer.toHexString(c.id))
                        .append(" \"").append((c as? TextView)?.text ?: "")
                        .append("\" ").append(c.width).append('x').append(c.height).append(']')
                }
            }
            sb.append(';')
        }
        SecretFriendLog.w("$TAG: 没找到首页标题栏，候选：$sb（decor=${decor.width}x${decor.height}）")
    }

    // ───────────────────── 三击判定 ─────────────────────

    private fun handleTouch(ev: MotionEvent, act: Activity) {
        // 只认 DOWN：微信首页标题栏外层会 intercept MOVE/UP，UP 永远收不到
        if (ev.actionMasked != MotionEvent.ACTION_DOWN) return
        // 子 View 与父容器各收到一次同一个事件，只处理第一次
        if (ev.eventTime == lastEventTime) return
        lastEventTime = ev.eventTime

        if (!SecretFriendState.masterOn()) return
        if (!SecretFriendPrefs.getBool(SecretFriendKeys.SF_TRIPLE_TAP, false)) return
        if (ev.pointerCount > 1) {
            tapCount = 0
            return
        }
        // 只在首页标题栏计数：会话页复用同一条标题栏，标题文案是会话名
        if (!isHomeTitle()) {
            tapCount = 0
            return
        }
        val now = SystemClock.elapsedRealtime()
        if (now - lastTapAt > TAP_WINDOW_MS) tapCount = 0
        lastTapAt = now
        tapCount++
        SecretFriendLog.v("$TAG: 三击计数 $tapCount/3")
        if (tapCount >= 3) {
            tapCount = 0
            toggle(act)
        }
    }

    /** 标题栏当前文案是不是首页页签名；取不到标题时退回「不拦」（少见，自绘标题） */
    private fun isHomeTitle(): Boolean {
        val t = titleRef?.get() ?: return true
        val text = t.text?.toString()?.trim() ?: return true
        if (text.isEmpty()) return true
        return text in MAIN_TITLES
    }

    // ───────────────────── 切换临时显隐 ─────────────────────

    private fun toggle(act: Activity) {
        val ids = SecretFriendState.hidden()
        if (ids.isEmpty()) {
            toast(act, "密友名单为空，先在设置里加人")
            SecretFriendLog.i("$TAG: 三击命中，但名单是空的")
            return
        }
        if (SecretFriendState.isTemporarilyShown()) {
            SecretFriendState.hideNow()
            cancelRestoreRefresh()
            toast(act, "已恢复隐藏联系人")
            SecretFriendLog.i("$TAG: 三击 → 恢复隐藏（名单 ${ids.size} 人）")
        } else {
            val minutes = SecretFriendPrefs.getInt(SecretFriendKeys.SF_SHOW_MINUTES, 10).coerceIn(1, 24 * 60)
            SecretFriendState.showFor(minutes)
            scheduleRestoreRefresh(minutes)
            toast(act, "已临时显示隐藏联系人 ${minutes} 分钟，再连击三次可恢复")
            SecretFriendLog.i("$TAG: 三击 → 临时显示 $minutes 分钟（名单 ${ids.size} 人）")
        }
        SecretFriendRuntime.refreshHome(classLoader)
    }

    /**
     * 临时显示到期后刷新一次首页：`isHiddenNow` 是查询期判断，不刷新的话列表会停在
     * 「临时显示」时的结果，直到下一次全量查库。手动恢复时取消。
     */
    private fun scheduleRestoreRefresh(minutes: Int) {
        cancelRestoreRefresh()
        val task = Runnable {
            restoreTask = null
            runCatching {
                if (!SecretFriendState.isTemporarilyShown()) {
                    SecretFriendLog.i("$TAG: 临时显示到期，刷新首页恢复隐身")
                    SecretFriendRuntime.refreshHome(classLoader)
                }
            }.onFailure { SecretFriendLog.w("$TAG: 到期刷新失败 ${it.message}") }
        }
        restoreTask = task
        main.postDelayed(task, minutes * 60_000L + 1_000L)
    }

    private fun cancelRestoreRefresh() {
        restoreTask?.let { main.removeCallbacks(it) }
        restoreTask = null
    }

    private fun toast(act: Activity, text: String) {
        runCatching { Toast.makeText(act, text, Toast.LENGTH_SHORT).show() }
    }
}
