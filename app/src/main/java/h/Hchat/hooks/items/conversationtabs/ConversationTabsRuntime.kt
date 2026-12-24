package h.Hchat.hooks.items.conversationtabs

import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.LruCache
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.HeaderViewListAdapter
import android.widget.ListView
import android.widget.TextView
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import de.robv.android.xposed.XC_MethodHook
import h.Hchat.hooks.api.conversation.WeChatConversationChangeApi
import h.Hchat.hooks.api.core.WeChatApis
import h.Hchat.hooks.core.DexInstallScheduler
import h.Hchat.hooks.core.FeatureContext
import h.Hchat.hooks.core.HookRegistry
import h.Hchat.hooks.items.conversationgroup.ConversationGroupHomeProjection
import h.Hchat.hooks.items.custombottombar.performBottomBarHaptic
import h.Hchat.preferences.HchatStorage
import h.Hchat.ui.miuix.FloatingBottomBar
import h.Hchat.ui.miuix.FloatingBottomBarItem
import h.Hchat.ui.miuix.liquid.ChatEmbeddedComposeOwner
import h.Hchat.ui.miuix.rememberViewBackdrop
import h.Hchat.utils.HLog
import h.Hchat.utils.KavaReflector
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.WeakHashMap
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

/**
 * Floating Liquid Glass conversation tabs bar below WeChat's home title bar,
 * matched 1:1 to [FloatingBottomBar] (liquid glass backdrop blur, elastic draggable
 * pill indicator, optional unread badges and haptic feedback).
 */
internal object ConversationTabsRuntime {
    private const val TAG = "[Hchat:ConversationTabs]"
    private const val ROOT_TAG = "Hchat_ConversationTabsRoot"
    private const val HOST_TAG_ID = 0x48435401
    private const val MAIN_VIEW_CLASS = "com.tencent.mm.ui.conversation.MainUIView"
    private const val CONTENT_ID_NAME = "jlt"
    private const val ACTION_BAR_ID_NAME = "ei"
    private val WECHAT_TITLE_REGEX = Regex("^(微信|WeChat)(\\s*\\(\\d+\\+?\\))?$")
    private val main = Handler(Looper.getMainLooper())
    private val worker = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(1),
        { task -> Thread(task, "Hchat-ConversationTabs").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardOldestPolicy()
    )
    private val badgeWorker = ThreadPoolExecutor(
        1,
        1,
        0L,
        TimeUnit.MILLISECONDS,
        ArrayBlockingQueue(1),
        { task -> Thread(task, "Hchat-ConversationTabsBadges").apply { isDaemon = true } },
        ThreadPoolExecutor.DiscardOldestPolicy()
    )
    private val reloadLock = Any()
    private val revision = AtomicLong()
    private val lifecycle = AtomicLong()
    private var pendingDelivery: Runnable? = null
    // Host 由标签栏自身持有；全局索引不能经 View/Activity 反向保活 MainUI。
    private val hosts = WeakHashMap<Any, WeakReference<Host>>()
    private val bitmaps = object : LruCache<String, Bitmap>(2 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    @Volatile private var context: FeatureContext? = null
    private var hookedMainUi: Class<*>? = null
    private val hookedListGuardClasses = HashSet<Class<*>>()
    private val listGuardHooks = ArrayList<XC_MethodHook.Unhook>()
    @Volatile private var globalTabSwitchGuardUntilMs: Long = 0L
    private val rvGetLayoutManagerCache = WeakHashMap<Class<*>, Method>()
    private val rvFindFirstVisibleCache = WeakHashMap<Class<*>, Method>()
    private val rvScrollWithOffsetCache = WeakHashMap<Class<*>, Method>()
    private val rvStopScrollCache = WeakHashMap<Class<*>, Method>()
    private var listener: SharedPreferences.OnSharedPreferenceChangeListener? = null
    private var badgeSubscription: WeChatConversationChangeApi.Subscription? = null
    private var account = ""
    private var selectedId = "all"
    private var config = ConversationTabsConfig()
    private var loadedIcons: Map<String, Bitmap> = emptyMap()
    private var loadedBadges: Map<String, Int> = emptyMap()
    private var compiledFilters: Map<String, ConversationTabFilter> = emptyMap()
    @Volatile private var filter: ConversationTabFilter? = null
    @Volatile private var ready = false
    private val refresh = Runnable { ConversationGroupHomeProjection.refresh() }
    private val badgeRefreshRunnable = Runnable { queryBadgesAsync() }

    @Stable
    private class TabsUiState(
        initialConfig: ConversationTabsConfig,
        initialSelectedIndex: Int,
        initialIcons: Map<String, Bitmap>,
        initialBadges: Map<String, Int>,
        initialDark: Boolean
    ) {
        var config by mutableStateOf(initialConfig)
        var selectedIndex by mutableIntStateOf(initialSelectedIndex)
        var icons by mutableStateOf(initialIcons)
        var badges by mutableStateOf(initialBadges)
        var isDark by mutableStateOf(initialDark)
    }

    private data class Host(
        val root: ViewGroup,
        val fixedParent: FrameLayout,
        val strip: FrameLayout,
        val composeView: ComposeView,
        val composeOwner: ChatEmbeddedComposeOwner,
        val uiState: TabsUiState,
        var composeBound: Boolean = false,
        var list: View? = null,
        var baseTopMargin: Int? = null,
        var appliedTopMargin: Int? = null,
        var origFixedParentClipChildren: Boolean? = null,
        val actionBarId: Int,
        var actionBar: View? = null,
        val titleLocation: IntArray = IntArray(2),
        val parentLocation: IntArray = IntArray(2),
        val tmpLocation: IntArray = IntArray(2),
        val hiddenDuplicateBars: WeakHashMap<View, Pair<Int, Float>> = WeakHashMap(),
        var lastDupBarScanMs: Long = 0L,
        var safeTopPosition: Int = -1,
        var safeTopOffset: Int = 0,
        var cachedSafePos: Int = -1,
        var cachedSafePosHeaderCount: Int = -1,
        var normalActionBarTop: Int = Int.MIN_VALUE,
        var tabSwitchGuardUntilMs: Long = 0L,
        var guardPreDrawRejectCount: Int = 0,
        var enabled: Boolean = false,
        var dirty: Boolean = true,
        var observer: ViewTreeObserver? = null,
        var layoutListener: ViewTreeObserver.OnGlobalLayoutListener? = null,
        var drawListener: ViewTreeObserver.OnPreDrawListener? = null,
        var attachListener: View.OnAttachStateChangeListener? = null
    )

    fun initialize(featureContext: FeatureContext) {
        if (context != null) return
        if (!installUiHooks(featureContext.hostClassLoader())) return
        synchronized(reloadLock) {
            lifecycle.incrementAndGet()
            context = featureContext
        }
        ConversationGroupHomeProjection.setTabFilter { filter }
        listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> reload() }.also {
            HchatStorage.preferences(featureContext.hostContext(), ConversationTabsStore.PREFS_NAME)
                .registerOnSharedPreferenceChangeListener(it)
        }
        // Hosts created before the DexKit-backed feature initialization are rendered here too.
        reload()
    }

    /** Register before LauncherUI is created; this path does not need DexKit or account state. */
    @Synchronized
    fun installUiHooks(classLoader: ClassLoader): Boolean {
        val clazz = KavaReflector.loadClass("com.tencent.mm.ui.conversation.MainUI", classLoader)
            ?: run {
                HLog.e("$TAG 未找到 com.tencent.mm.ui.conversation.MainUI，标签分组未安装")
                return false
            }
        if (hookedMainUi == clazz) return true
        val layout = KavaReflector.findMethodRecursive(clazz, "getLayoutView") ?: run {
            HLog.e("$TAG 未找到 MainUI.getLayoutView，标签分组未安装")
            return false
        }
        val resume = KavaReflector.findMethodRecursive(clazz, "onResume") ?: return false
        val destroy = KavaReflector.findMethodRecursive(clazz, "onDestroy") ?: return false
        val rootField = KavaReflector.declaredFields(clazz).singleOrNull {
            !KavaReflector.isStatic(it) && it.type.name == MAIN_VIEW_CLASS
        } ?: run {
            HLog.e("$TAG 未找到 MainUI 的唯一 MainUIView 字段，标签分组未安装")
            return false
        }
        val hooks = arrayListOf<XC_MethodHook.Unhook>()
        return runCatching {
            hooks += HookRegistry.get().hook(layout, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (param.hasThrowable() || !clazz.isInstance(param.thisObject)) return
                    val original = param.result as? View ?: return
                    clearChangedAccount()
                    ensureHost(param.thisObject, original)
                    reload()
                }
            })
            hooks += HookRegistry.get().hook(resume, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (param.hasThrowable() || !clazz.isInstance(param.thisObject)) return
                    clearChangedAccount()
                    // getLayoutView inflates a NEW root. Read the existing native root instead.
                    val root = KavaReflector.readField(rootField, param.thisObject) as? View
                    if (root != null) ensureHost(param.thisObject, root)
                    reload()
                }
            })
            hooks += HookRegistry.get().hook(destroy, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (!clazz.isInstance(param.thisObject)) return
                    hosts.remove(param.thisObject)?.get()?.let { removeHost(it) }
                    if (liveHosts().isEmpty()) synchronized(reloadLock) {
                        invalidateLoads()
                        stopBadgeSubscription()
                        filter = null
                        loadedIcons = emptyMap()
                        loadedBadges = emptyMap()
                        compiledFilters = emptyMap()
                        bitmaps.evictAll()
                    }
                }
            })
            hookedMainUi = clazz
            true
        }.getOrElse {
            hooks.forEach { hook -> HookRegistry.get().unhook(hook) }
            HLog.e("$TAG 安装 MainUI 生命周期失败", it)
            false
        }
    }

    private fun ensureHost(owner: Any, root: View) {
        runCatching {
            val previous = hosts[owner]?.get()
            if (previous != null && previous.root === root &&
                previous.strip.parent === previous.fixedParent &&
                findFixedParent(root) === previous.fixedParent
            ) {
                previous.dirty = true
                return
            }
            if (previous != null) {
                hosts.remove(owner)
                removeHost(previous)
            }
            val host = attach(root) ?: return
            hosts[owner] = WeakReference(host)
            render(host)
        }.onFailure { HLog.e("$TAG 挂载顶栏失败", it) }
    }

    private fun attach(original: View): Host? {
        val root = original as? ViewGroup ?: run {
            HLog.e("$TAG MainUI.getLayoutView 返回的不是 ViewGroup: ${original.javaClass.name}")
            return null
        }
        val fixedParent = findFixedParent(root) ?: return null
        val actionBarId = root.resources.getIdentifier(ACTION_BAR_ID_NAME, "id", "com.tencent.mm")
        if (actionBarId == 0 || fixedParent.findViewWithTag<View>(ROOT_TAG) != null) return null

        val ctx = original.context
        val composeOwner = ChatEmbeddedComposeOwner()
        val composeView = ComposeView(ctx).apply {
            composeOwner.install(this)
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
        }
        val strip = object : FrameLayout(ctx) {
            init {
                tag = ROOT_TAG
                id = View.generateViewId()
                visibility = View.GONE
                clipChildren = false
                clipToPadding = false
                composeOwner.install(this)
                addView(
                    composeView,
                    LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT, Gravity.TOP)
                )
            }

            override fun onAttachedToWindow() {
                super.onAttachedToWindow()
                composeOwner.install(this)
                composeOwner.install(composeView)
                composeOwner.installComposition(composeView)
            }
        }

        val stripParams = FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
        val origClip = fixedParent.clipChildren
        if (fixedParent.clipChildren) fixedParent.clipChildren = false
        fixedParent.addView(strip, stripParams)
        strip.bringToFront()

        val uiState = TabsUiState(
            initialConfig = config,
            initialSelectedIndex = resolveSelectedIndex(config, selectedId),
            initialIcons = loadedIcons,
            initialBadges = loadedBadges,
            initialDark = isDarkMode(ctx)
        )
        val host = Host(
            root = root,
            fixedParent = fixedParent,
            strip = strip,
            composeView = composeView,
            composeOwner = composeOwner,
            uiState = uiState,
            origFixedParentClipChildren = origClip,
            actionBarId = actionBarId
        )
        strip.setTag(HOST_TAG_ID, host)
        host.attachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                observeGeometry(host)
            }

            override fun onViewDetachedFromWindow(view: View) {
                stopObservingGeometry(host)
                if (host.enabled) host.strip.visibility = View.INVISIBLE
            }
        }.also(root::addOnAttachStateChangeListener)
        return host
    }

    private fun liveHosts(): List<Host> {
        val current = arrayListOf<Host>()
        val entries = hosts.entries.iterator()
        while (entries.hasNext()) {
            val host = entries.next().value.get()
            if (host == null) entries.remove() else current.add(host)
        }
        return current
    }

    private fun removeHost(host: Host) {
        host.strip.setTag(HOST_TAG_ID, null)
        setHostEnabled(host, false)
        host.attachListener?.let(host.root::removeOnAttachStateChangeListener)
        host.origFixedParentClipChildren?.let { host.fixedParent.clipChildren = it }
        (host.strip.parent as? ViewGroup)?.removeView(host.strip)
        runCatching { host.composeOwner.clear(host.composeView) }
        runCatching { host.composeOwner.clear(host.strip) }
        runCatching { host.composeOwner.destroy() }
    }

    /** The controller's page-local content frame, outside any optional bounce wrapper. */
    private fun findFixedParent(root: View): FrameLayout? {
        val id = root.resources.getIdentifier(CONTENT_ID_NAME, "id", "com.tencent.mm")
        if (id == 0) return null
        var parent = root.parent
        while (parent is ViewGroup) {
            if (parent.id == id) return parent as? FrameLayout
            parent = parent.parent
        }
        return null
    }

    private fun findConversationList(root: ViewGroup): View? {
        for (index in 0 until root.childCount) {
            val child = root.getChildAt(index)
            val name = child.javaClass.name
            if (name == "com.tencent.mm.ui.conversation.ConversationListView" ||
                name == "com.tencent.mm.ui.conversation.recycler.ConversationRecyclerView"
            ) {
                if (child.visibility != View.GONE) return child
            }
        }
        return null
    }

    private fun setHostEnabled(host: Host, enabled: Boolean) {
        val changed = host.enabled != enabled
        host.enabled = enabled
        host.dirty = true
        if (enabled) {
            if (changed || host.strip.visibility == View.GONE) {
                // INVISIBLE participates in measurement but cannot flash over the status bar.
                host.strip.visibility = View.INVISIBLE
            }
            observeGeometry(host)
        } else {
            stopObservingGeometry(host)
            restoreListGeometry(host)
            host.strip.visibility = View.GONE
        }
    }

    private fun observeGeometry(host: Host) {
        if (!host.enabled || !host.root.isAttachedToWindow) return
        val observer = host.root.viewTreeObserver
        if (host.observer === observer) return
        stopObservingGeometry(host)
        host.dirty = true
        host.observer = observer
        host.layoutListener = ViewTreeObserver.OnGlobalLayoutListener { host.dirty = true }
            .also(observer::addOnGlobalLayoutListener)
        host.drawListener = ViewTreeObserver.OnPreDrawListener {
            runCatching { updateGeometry(host) }.getOrElse {
                setHostEnabled(host, false)
                HLog.e("$TAG 更新标签栏坐标失败", it)
                true
            }
        }.also(observer::addOnPreDrawListener)
    }

    private fun stopObservingGeometry(host: Host) {
        host.observer?.takeIf { it.isAlive }?.let { observer ->
            host.layoutListener?.let(observer::removeOnGlobalLayoutListener)
            host.drawListener?.let(observer::removeOnPreDrawListener)
        }
        host.observer = null
        host.layoutListener = null
        host.drawListener = null
    }

    private fun updateGeometry(host: Host): Boolean {
        if (!host.enabled || host.strip.parent !== host.fixedParent) return true
        val darkNow = isDarkMode(host.root.context)
        if (host.uiState.isDark != darkNow) {
            host.uiState.isDark = darkNow
        }
        val wasDirty = host.dirty
        if (host.dirty) {
            host.dirty = false
            val list = findConversationList(host.root)
            if (host.list !== list) {
                restoreListGeometry(host)
                host.list = list
                host.cachedSafePos = -1
                host.cachedSafePosHeaderCount = -1
                if (list != null) {
                    ensureListPositionZeroGuardHooks(list)
                }
            }
            if (host.actionBar?.isAttachedToWindow != true ||
                host.actionBar?.rootView !== host.root.rootView
            ) {
                host.actionBar = host.root.rootView.findViewById(host.actionBarId)
                host.normalActionBarTop = Int.MIN_VALUE
            }
        }
        val actionBar = host.actionBar
        val list = host.list
        val stripHeight = host.strip.measuredHeight
        if (!host.root.isShown || actionBar == null || !actionBar.isShown ||
            actionBar.height <= 0 || host.fixedParent.height <= 0 ||
            list?.parent !== host.root || stripHeight <= 0
        ) {
            host.strip.visibility = View.INVISIBLE
            return true
        }

        // Shift the conversation list via topMargin so native headers (e.g. "已登录Windows电脑"
        // and pull-down mini-program header) always sit cleanly below the floating tabs strip.
        val listParams = list.layoutParams as? ViewGroup.MarginLayoutParams ?: run {
            host.strip.visibility = View.INVISIBLE
            return true
        }
        val current = listParams.topMargin
        if (host.appliedTopMargin != current) host.baseTopMargin = current
        val base = host.baseTopMargin ?: current
        val desired = base + stripHeight
        if (desired != current) {
            listParams.topMargin = desired
            host.appliedTopMargin = desired
            list.layoutParams = listParams
            host.strip.visibility = View.INVISIBLE
            // Let the native list lay out its header before displaying the added strip.
            return false
        }
        host.appliedTopMargin = current

        actionBar.getLocationInWindow(host.titleLocation)
        host.fixedParent.getLocationInWindow(host.parentLocation)
        val visibleTop = host.titleLocation[1] + actionBar.height - host.parentLocation[1]
        val top = visibleTop + host.fixedParent.scrollY
        // Property translation follows the native pull-down without requesting another layout.
        if (host.strip.y != top.toFloat()) host.strip.y = top.toFloat()
        val showStrip = visibleTop >= 0 && visibleTop + stripHeight <= host.fixedParent.height
        host.strip.visibility = if (showStrip) View.VISIBLE else View.INVISIBLE
        if (showStrip) {
            val now = SystemClock.uptimeMillis()
            val inGuard = now <= host.tabSwitchGuardUntilMs
            if (!inGuard) {
                if (host.normalActionBarTop == Int.MIN_VALUE || host.titleLocation[1] < host.normalActionBarTop) {
                    host.normalActionBarTop = host.titleLocation[1]
                }
            }
            // Fast O(1) maintenance of already-hidden duplicate bar; only run full tree scan when dirty or throttled.
            maintainHiddenDuplicateBars(host)
            if (wasDirty || (host.hiddenDuplicateBars.isEmpty() && (now - host.lastDupBarScanMs) >= 600L)) {
                host.lastDupBarScanMs = now
                val stripWindowTop = host.parentLocation[1] + visibleTop
                val stripWindowBottom = stripWindowTop + stripHeight
                hideDuplicateActionBarBehindStrip(host, actionBar, stripWindowTop, stripWindowBottom)
            }
            if (inGuard && guardMiniProgramHeaderDuringTabSwitch(host, list)) {
                return false
            }
            if (wasDirty && !inGuard) {
                observeNormalSafeTopPosition(host, list)
            }
        }
        return true
    }

    private fun maintainHiddenDuplicateBars(host: Host) {
        if (host.hiddenDuplicateBars.isEmpty()) return
        val iter = host.hiddenDuplicateBars.entries.iterator()
        while (iter.hasNext()) {
            val v = iter.next().key
            if (!v.isAttachedToWindow) {
                iter.remove()
                continue
            }
            if (v.alpha != 0f) v.alpha = 0f
            if (v.visibility != View.INVISIBLE) v.visibility = View.INVISIBLE
        }
    }

    @Synchronized
    private fun ensureListPositionZeroGuardHooks(list: View) {
        val cls = list.javaClass
        if (!hookedListGuardClasses.add(cls)) return
        val intType = Integer.TYPE
        val targets = listOfNotNull(
            KavaReflector.findMethodRecursive(cls, "setSelection", intType),
            KavaReflector.findMethodRecursive(cls, "setSelectionFromTop", intType, intType),
            KavaReflector.findMethodRecursive(cls, "smoothScrollToPosition", intType),
            KavaReflector.findMethodRecursive(cls, "smoothScrollToPositionFromTop", intType, intType),
            KavaReflector.findMethodRecursive(cls, "smoothScrollToPositionFromTop", intType, intType, intType)
        ).distinct()
        targets.forEach { method ->
            runCatching {
                listGuardHooks += HookRegistry.get().hook(method, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        if (SystemClock.uptimeMillis() > globalTabSwitchGuardUntilMs) return
                        val targetList = param.thisObject as? View ?: return
                        val pos = param.args?.getOrNull(0) as? Int ?: return
                        val matchingHost = liveHosts().firstOrNull { it.list === targetList } ?: return
                        val safePos = resolveSafeTopPosition(matchingHost, targetList)
                        if (safePos > 0 && pos < safePos) {
                            param.args[0] = safePos
                            if (param.args.size >= 2 && param.args[1] is Int) {
                                param.args[1] = matchingHost.safeTopOffset
                            }
                        }
                    }
                })
            }
        }
        // Also guard RecyclerView's LinearLayoutManager.scrollToPosition / scrollToPositionWithOffset during tab switch.
        if (list !is ListView) {
            val lm = getRecyclerLayoutManager(list)
            if (lm != null && hookedListGuardClasses.add(lm.javaClass)) {
                val lmTargets = listOfNotNull(
                    KavaReflector.findMethodRecursive(lm.javaClass, "scrollToPosition", intType),
                    KavaReflector.findMethodRecursive(lm.javaClass, "scrollToPositionWithOffset", intType, intType)
                ).distinct()
                lmTargets.forEach { method ->
                    runCatching {
                        listGuardHooks += HookRegistry.get().hook(method, object : XC_MethodHook() {
                            override fun beforeHookedMethod(param: MethodHookParam) {
                                if (SystemClock.uptimeMillis() > globalTabSwitchGuardUntilMs) return
                                val pos = param.args?.getOrNull(0) as? Int ?: return
                                if (pos > 0) return
                                val matchingHost = liveHosts().firstOrNull {
                                    it.list != null && getRecyclerLayoutManager(it.list!!) === param.thisObject
                                } ?: return
                                val safePos = resolveSafeTopPosition(matchingHost, matchingHost.list!!)
                                if (safePos > 0) {
                                    param.args[0] = safePos
                                }
                            }
                        })
                    }
                }
            }
        }
    }

    private fun getRecyclerLayoutManager(list: View): Any? {
        val m = rvGetLayoutManagerCache.getOrPut(list.javaClass) {
            KavaReflector.findMethodRecursive(list.javaClass, "getLayoutManager")
                ?: return null
        }
        return runCatching { m.invoke(list) }.getOrNull()
    }

    private fun getRecyclerFirstVisiblePosition(list: View): Int {
        val lm = getRecyclerLayoutManager(list) ?: return -1
        val m = rvFindFirstVisibleCache.getOrPut(lm.javaClass) {
            KavaReflector.findMethodRecursive(lm.javaClass, "findFirstVisibleItemPosition")
                ?: return -1
        }
        return runCatching { (m.invoke(lm) as? Int) ?: -1 }.getOrDefault(-1)
    }

    private fun scrollRecyclerToPositionWithOffset(list: View, pos: Int, offset: Int) {
        val lm = getRecyclerLayoutManager(list)
        if (lm != null) {
            val m = rvScrollWithOffsetCache.getOrPut(lm.javaClass) {
                KavaReflector.findMethodRecursive(
                    lm.javaClass,
                    "scrollToPositionWithOffset",
                    Integer.TYPE,
                    Integer.TYPE
                ) ?: return
            }
            runCatching { m.invoke(lm, pos, offset) }
            return
        }
        runCatching {
            KavaReflector.findMethodRecursive(list.javaClass, "scrollToPosition", Integer.TYPE)
                ?.invoke(list, pos)
        }
    }

    private fun stopRecyclerScroll(list: View) {
        val m = rvStopScrollCache.getOrPut(list.javaClass) {
            KavaReflector.findMethodRecursive(list.javaClass, "stopScroll") ?: return
        }
        runCatching { m.invoke(list) }
    }

    private fun isMiniProgramHeaderView(view: View, screenHeight: Int): Boolean {
        val name = view.javaClass.name
        if (name.contains("TaskBar", ignoreCase = true) ||
            name.contains("AppBrand", ignoreCase = true) ||
            name.contains("DynamicBg", ignoreCase = true) ||
            name.contains("Desktop", ignoreCase = true) ||
            name.contains("TwoLevel", ignoreCase = true) ||
            name.contains("PullDown", ignoreCase = true) ||
            name.contains("HeaderContainer", ignoreCase = true)
        ) {
            return true
        }
        val h = maxOf(view.height, view.measuredHeight)
        return h >= (screenHeight * 0.28f).toInt().coerceAtLeast(1)
    }

    private fun resolveSafeTopPosition(host: Host, list: View): Int {
        val screenHeight = list.resources.displayMetrics.heightPixels
        if (list is ListView) {
            val headerCount = list.headerViewsCount
            if (headerCount <= 0) return 0
            if (host.cachedSafePos >= 1 && host.cachedSafePosHeaderCount == headerCount) {
                return host.cachedSafePos
            }
            // In WeChat ConversationListView, header 0 is always the pull-down TaskBar / mini-program container.
            // Never return position 0 when headerViewsCount >= 1.
            var resolved = -1
            if (host.safeTopPosition in 1..headerCount) {
                resolved = host.safeTopPosition
            }
            if (resolved < 1) {
                val adapter = list.adapter
                val headerInfos = if (adapter is HeaderViewListAdapter) {
                    runCatching {
                        val field = KavaReflector.findFieldRecursive(adapter.javaClass, "mHeaderViewInfos")
                        field?.let { KavaReflector.readField(it, adapter) as? List<*> }
                    }.getOrNull()
                } else {
                    null
                }
                if (headerInfos != null && headerInfos.size > 1) {
                    for (pos in 1 until headerInfos.size) {
                        val info = headerInfos[pos] ?: continue
                        val headerView = runCatching {
                            val vf = KavaReflector.findFieldRecursive(info.javaClass, "view")
                            vf?.let { KavaReflector.readField(it, info) as? View }
                        }.getOrNull() ?: continue
                        if (headerView.visibility == View.GONE) continue
                        if (isMiniProgramHeaderView(headerView, screenHeight)) continue
                        val h = maxOf(headerView.height, headerView.measuredHeight)
                        if (h > 0) {
                            resolved = pos
                            break
                        }
                    }
                }
            }
            if (resolved < 1) {
                val firstVis = list.firstVisiblePosition
                for (pos in 1 until headerCount) {
                    val idx = pos - firstVis
                    if (idx in 0 until list.childCount) {
                        val child = list.getChildAt(idx)
                        if (child.visibility != View.GONE && child.height > 0 &&
                            !isMiniProgramHeaderView(child, screenHeight)
                        ) {
                            resolved = pos
                            break
                        }
                    }
                }
            }
            val finalPos = if (resolved >= 1) resolved else headerCount.coerceAtLeast(1)
            host.cachedSafePos = finalPos
            host.cachedSafePosHeaderCount = headerCount
            return finalPos
        }
        return if (host.safeTopPosition >= 1) host.safeTopPosition else 1
    }

    private fun observeNormalSafeTopPosition(host: Host, list: View) {
        if (SystemClock.uptimeMillis() <= host.tabSwitchGuardUntilMs) return
        val screenHeight = list.resources.displayMetrics.heightPixels
        if (list is ListView) {
            val headerCount = list.headerViewsCount
            if (headerCount <= 0 || list.childCount == 0) return
            val firstVis = list.firstVisiblePosition
            if (firstVis in 1..headerCount) {
                val child0 = list.getChildAt(0)
                if (child0 != null && child0.top in -8..8 && !isMiniProgramHeaderView(child0, screenHeight)) {
                    if (host.safeTopPosition < 1 || firstVis < host.safeTopPosition) {
                        host.safeTopPosition = firstVis
                        host.safeTopOffset = child0.top.coerceAtLeast(0)
                        host.cachedSafePos = firstVis
                        host.cachedSafePosHeaderCount = headerCount
                    }
                }
            }
            return
        }
        val firstVis = getRecyclerFirstVisiblePosition(list)
        if (firstVis in 1..3 && list is ViewGroup && list.childCount > 0) {
            val child0 = list.getChildAt(0)
            if (child0 != null && child0.top in -8..8 && !isMiniProgramHeaderView(child0, screenHeight)) {
                if (host.safeTopPosition < 1 || firstVis < host.safeTopPosition) {
                    host.safeTopPosition = firstVis
                    host.safeTopOffset = child0.top.coerceAtLeast(0)
                }
            }
        }
    }

    private fun isMiniProgramHeaderExposed(host: Host, list: View, safePos: Int): Boolean {
        val density = list.resources.displayMetrics.density
        if (host.normalActionBarTop != Int.MIN_VALUE &&
            host.titleLocation[1] > host.normalActionBarTop + (12f * density).toInt()
        ) {
            return true
        }
        val screenHeight = list.resources.displayMetrics.heightPixels
        if (list is ListView) {
            if (list.childCount == 0) return false
            val firstVis = list.firstVisiblePosition
            if (safePos > 0 && firstVis < safePos) return true
            val child0 = list.getChildAt(0) ?: return false
            return isMiniProgramHeaderView(child0, screenHeight) && child0.bottom > 4
        }
        val rvFirst = getRecyclerFirstVisiblePosition(list)
        if (safePos > 0 && rvFirst in 0 until safePos) return true
        if (list is ViewGroup && list.childCount > 0) {
            val child0 = list.getChildAt(0)
            if (child0 != null && isMiniProgramHeaderView(child0, screenHeight) && child0.bottom > 4) {
                return true
            }
        }
        return false
    }

    private fun guardMiniProgramHeaderDuringTabSwitch(host: Host, list: View): Boolean {
        val safePos = resolveSafeTopPosition(host, list)
        if (!isMiniProgramHeaderExposed(host, list, safePos)) return false
        snapListToSafeTop(host, list, force = true)
        host.guardPreDrawRejectCount++
        return host.guardPreDrawRejectCount <= 6
    }

    private fun snapListToSafeTop(host: Host, list: View, force: Boolean) {
        val safePos = resolveSafeTopPosition(host, list)
        val safeOffset = host.safeTopOffset
        if (list is ListView) {
            runCatching { list.smoothScrollBy(0, 0) }
            val count = list.adapter?.count ?: 0
            if (count <= 0) return
            val targetPos = safePos.coerceIn(0, count - 1)
            val needSnap = force || list.firstVisiblePosition != targetPos ||
                (list.childCount > 0 && list.getChildAt(0).top < 0)
            if (needSnap) {
                if (isMiniProgramHeaderExposed(host, list, targetPos)) {
                    runCatching {
                        KavaReflector.findMethodRecursive(list.javaClass, "closeHeader")
                            ?.takeIf { it.parameterTypes.isEmpty() }
                            ?.invoke(list)
                    }
                }
                runCatching { list.setSelectionFromTop(targetPos, safeOffset) }
            }
            return
        }
        // ConversationRecyclerView path.
        stopRecyclerScroll(list)
        if (force) {
            if (isMiniProgramHeaderExposed(host, list, safePos)) {
                runCatching {
                    KavaReflector.findMethodRecursive(list.javaClass, "closeHeader")
                        ?.takeIf { it.parameterTypes.isEmpty() }
                        ?.invoke(list)
                }
            }
            scrollRecyclerToPositionWithOffset(list, safePos, safeOffset)
        }
    }

    private fun scheduleTabSwitchTopGuards() {
        val check = Runnable {
            val now = SystemClock.uptimeMillis()
            liveHosts().forEach { h ->
                if (!h.enabled || now > h.tabSwitchGuardUntilMs) return@forEach
                val list = h.list ?: return@forEach
                val safePos = resolveSafeTopPosition(h, list)
                if (isMiniProgramHeaderExposed(h, list, safePos)) {
                    snapListToSafeTop(h, list, force = true)
                }
            }
        }
        main.postDelayed(check, 60L)
        main.postDelayed(check, 160L)
        main.postDelayed(check, 320L)
        main.postDelayed(check, 550L)
        main.postDelayed(check, 800L)
    }

    /**
     * When the conversation list is shifted down by [stripHeight], WeChat's native mirror/placeholder
     * title bar ("微信(N)" + search + "+") that normally sits hidden behind the real ActionBar gets
     * exposed right behind the floating tabs strip. Hide only those overlapping duplicate bar views
     * (never touching the real top ActionBar above the strip) while preserving their layout slot.
     */
    private fun hideDuplicateActionBarBehindStrip(
        host: Host,
        realActionBar: View,
        stripWindowTop: Int,
        stripWindowBottom: Int
    ) {
        val density = host.root.resources.displayMetrics.density
        val minBarWidth = (host.root.width * 0.55f).toInt().coerceAtLeast(1)
        val maxBarHeight = (120f * density).toInt()
        val minBarHeight = (24f * density).toInt()
        val topTol = (24f * density).toInt()
        val bottomTol = (18f * density).toInt()
        val loc = host.tmpLocation

        fun isSelfOrDescendantOfRealActionBar(v: View): Boolean {
            var cur: Any? = v
            while (cur is View) {
                if (cur === realActionBar) return true
                cur = cur.parent
            }
            return false
        }

        fun isAncestorOfRealActionBar(v: View): Boolean {
            var cur: Any? = realActionBar.parent
            while (cur is View) {
                if (cur === v) return true
                cur = cur.parent
            }
            return false
        }

        fun looksLikeDuplicateTitleBar(v: View): Boolean {
            var hasWeChatTitle = false
            var hasSearchOrPlus = false
            var hasLoginBanner = false
            var textCount = 0
            fun inspect(node: View, depth: Int) {
                if (depth > 6 || node.visibility == View.GONE || hasLoginBanner) return
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                if (desc.isNotEmpty() && (desc.contains("搜索") || desc.contains("更多") || desc.contains("Search") || desc.contains("More"))) {
                    hasSearchOrPlus = true
                }
                if (node is TextView) {
                    val t = node.text?.toString()?.trim().orEmpty()
                    if (t.isNotEmpty()) {
                        textCount++
                        if (t.contains("已登录") || t.contains("手机通知")) {
                            hasLoginBanner = true
                            return
                        }
                        if (WECHAT_TITLE_REGEX.matches(t)) {
                            hasWeChatTitle = true
                        }
                    }
                    return
                }
                if (node is ViewGroup) {
                    for (i in 0 until node.childCount) {
                        inspect(node.getChildAt(i), depth + 1)
                        if (hasLoginBanner) return
                    }
                }
            }
            inspect(v, 0)
            if (hasLoginBanner || textCount > 6) return false
            return hasWeChatTitle || hasSearchOrPlus
        }

        fun hideView(v: View) {
            if (!host.hiddenDuplicateBars.containsKey(v)) {
                host.hiddenDuplicateBars[v] = v.visibility to v.alpha
            }
            if (v.alpha != 0f) v.alpha = 0f
            if (v.visibility != View.INVISIBLE) v.visibility = View.INVISIBLE
        }

        fun scan(v: View, depth: Int) {
            if (depth > 8 || v.visibility == View.GONE) return
            if (v === host.strip || isSelfOrDescendantOfRealActionBar(v)) return
            val tag = v.tag as? String
            if (tag != null && tag.startsWith("Hchat_")) return
            if (v.width <= 0 || v.height <= 0) return

            v.getLocationInWindow(loc)
            val vTop = loc[1]
            val vBottom = vTop + v.height
            // Skip views completely above the strip or well below the strip.
            if (vBottom <= stripWindowTop - topTol || vTop >= stripWindowBottom + bottomTol) return

            // Candidate duplicate bar row: wide, action-bar-like height, overlapping strip vertical zone.
            val overlapsStrip = vBottom > stripWindowTop + (4f * density).toInt() &&
                vTop < stripWindowBottom + (8f * density).toInt()
            if (overlapsStrip &&
                !isAncestorOfRealActionBar(v) &&
                v.width >= minBarWidth &&
                v.height in minBarHeight..maxBarHeight &&
                looksLikeDuplicateTitleBar(v)
            ) {
                // Only hide once we've unwrapped tall containers that also wrap the login banner or list.
                if (v is ViewGroup && v.childCount > 1) {
                    var childMatched = false
                    for (i in 0 until v.childCount) {
                        val c = v.getChildAt(i)
                        if (c.visibility != View.GONE && c.width >= minBarWidth &&
                            c.height in minBarHeight..maxBarHeight && looksLikeDuplicateTitleBar(c)
                        ) {
                            childMatched = true
                            break
                        }
                    }
                    if (!childMatched) {
                        hideView(v)
                        return
                    }
                } else {
                    hideView(v)
                    return
                }
            }

            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    scan(v.getChildAt(i), depth + 1)
                }
            }
        }

        // Scan list/root headers, fixedParent siblings, and realActionBar siblings.
        scan(host.root, 0)
        for (i in 0 until host.fixedParent.childCount) {
            val child = host.fixedParent.getChildAt(i)
            if (child !== host.root && child !== host.strip) {
                scan(child, 0)
            }
        }
        val actionBarParent = realActionBar.parent as? ViewGroup
        if (actionBarParent != null && actionBarParent !== host.root && actionBarParent !== host.fixedParent) {
            for (i in 0 until actionBarParent.childCount) {
                val sibling = actionBarParent.getChildAt(i)
                if (sibling !== realActionBar && sibling !== host.root && sibling !== host.fixedParent) {
                    scan(sibling, 0)
                }
            }
        }
    }

    private fun restoreDuplicateActionBars(host: Host) {
        host.hiddenDuplicateBars.forEach { (view, saved) ->
            val (origVis, origAlpha) = saved
            if (view.alpha != origAlpha) view.alpha = origAlpha
            if (view.visibility != origVis) view.visibility = origVis
        }
        host.hiddenDuplicateBars.clear()
    }

    private fun restoreListGeometry(host: Host) {
        restoreDuplicateActionBars(host)
        val list = host.list ?: return
        val params = list.layoutParams as? ViewGroup.MarginLayoutParams
        val base = host.baseTopMargin
        if (params != null && base != null &&
            params.topMargin == host.appliedTopMargin && params.topMargin != base
        ) {
            params.topMargin = base
            list.layoutParams = params
        }
        host.baseTopMargin = null
        host.appliedTopMargin = null
    }

    // 调用方持有 reloadLock；后台队列和主线程待交付结果都只保留最新一份。
    private fun invalidateLoads() {
        revision.incrementAndGet()
        worker.queue.clear()
        pendingDelivery?.let(main::removeCallbacks)
        pendingDelivery = null
    }

    private fun reload() = synchronized(reloadLock) {
        val owner = context ?: return@synchronized
        invalidateLoads()
        val ticket = revision.get()
        val generation = lifecycle.get()
        worker.execute {
            if (ticket != revision.get()) return@execute
            runCatching {
                val nextAccount = ConversationTabsStore.accountKey()
                val next = ConversationTabsStore.load(owner.hostContext())
                if (ticket != revision.get()) return@runCatching
                val filters = if (next.enabled) next.tabs.associate { it.id to ConversationTabFilter(it) } else emptyMap()
                val images = if (!next.enabled) emptyMap() else buildMap {
                    for (tab in next.tabs) {
                        if (ticket != revision.get()) return@runCatching
                        if (tab.iconPath.isBlank()) continue
                        val bitmap = bitmaps.get(tab.iconPath) ?: ConversationTabsIconStore.loadBitmap(tab.iconPath)
                        if (bitmap != null) {
                            synchronized(reloadLock) {
                                if (ticket != revision.get()) return@runCatching
                                bitmaps.put(tab.iconPath, bitmap)
                            }
                            put(tab.iconPath, bitmap)
                        }
                    }
                }
                synchronized(reloadLock) {
                    if (ticket != revision.get() || context !== owner) return@synchronized
                    val delivery = Runnable {
                        synchronized(reloadLock) {
                            if (ticket != revision.get() || context !== owner) return@synchronized
                            pendingDelivery = null
                            if (account != nextAccount) {
                                selectedId = "all"
                                account = nextAccount
                            }
                            val filterRelevantChanged = config.enabled != next.enabled || config.tabs != next.tabs
                            config = next
                            loadedIcons = images
                            compiledFilters = filters
                            if (config.tabs.none { it.id == selectedId }) {
                                selectedId = config.tabs.first { it.kind == ConversationTabKind.ALL }.id
                            }
                            if (config.enabled && !ready) {
                                DexInstallScheduler.schedule(
                                    ConversationTabsFeature.ID,
                                    "标签分组",
                                    DexInstallScheduler.Stage.BRIDGE
                                ) {
                                    if (context !== owner || lifecycle.get() != generation) return@schedule false
                                    val success = ConversationGroupHomeProjection.installTabs(owner)
                                    if (success) main.post {
                                        synchronized(reloadLock) {
                                            if (context === owner && lifecycle.get() == generation) {
                                                ready = true
                                                publish()
                                                liveHosts().forEach(::render)
                                                requestRefresh()
                                            }
                                        }
                                    }
                                    success
                                }
                            }
                            publish()
                            syncBadgeTracking()
                            liveHosts().forEach(::render)
                            if (filterRelevantChanged) requestRefresh()
                            if (!config.enabled) bitmaps.evictAll()
                        }
                    }
                    pendingDelivery?.let(main::removeCallbacks)
                    pendingDelivery = delivery
                    main.post(delivery)
                }
            }.onFailure { HLog.e("$TAG 读取标签配置失败", it) }
        }
    }

    private fun syncBadgeTracking() {
        val shouldTrack = config.enabled && config.showBadges && account.isNotBlank() && liveHosts().isNotEmpty()
        if (!shouldTrack) {
            stopBadgeSubscription()
            if (loadedBadges.isNotEmpty()) {
                loadedBadges = emptyMap()
                liveHosts().forEach { it.uiState.badges = emptyMap() }
            }
            return
        }
        if (badgeSubscription?.isActive != true) {
            val api = WeChatApis.conversationChanges()
            if (api != null) {
                badgeSubscription = api.subscribe { scheduleBadgeRefresh() }
            }
        }
        scheduleBadgeRefresh(immediate = true)
    }

    private fun stopBadgeSubscription() {
        main.removeCallbacks(badgeRefreshRunnable)
        badgeWorker.queue.clear()
        badgeSubscription?.unsubscribe()
        badgeSubscription = null
    }

    private fun scheduleBadgeRefresh(immediate: Boolean = false) {
        main.removeCallbacks(badgeRefreshRunnable)
        main.postDelayed(badgeRefreshRunnable, if (immediate) 40L else 250L)
    }

    private fun queryBadgesAsync() {
        val snapshotConfig = config
        val snapshotFilters = compiledFilters
        if (!snapshotConfig.enabled || !snapshotConfig.showBadges) return
        val db = WeChatApis.database() ?: return
        badgeWorker.execute {
            val counts = runCatching {
                buildMap<String, Int> {
                    for (tab in snapshotConfig.tabs) {
                        val sql = if (tab.kind == ConversationTabKind.ALL) {
                            "SELECT IFNULL(SUM(unReadCount),0) AS total FROM rconversation " +
                                "WHERE unReadCount>0 AND username NOT GLOB 'wxid_hchat_group_*'"
                        } else {
                            val tabFilter = snapshotFilters[tab.id] ?: ConversationTabFilter(tab)
                            "SELECT IFNULL(SUM(unReadCount),0) AS total FROM rconversation " +
                                "WHERE unReadCount>0 AND (${tabFilter.predicate})"
                        }
                        val total = db.queryFirstString(sql, null, "total")?.trim()?.toIntOrNull() ?: 0
                        if (total > 0) put(tab.id, total)
                    }
                }
            }.getOrElse { emptyMap() }
            main.post {
                if (!config.enabled || !config.showBadges) return@post
                if (loadedBadges != counts) {
                    loadedBadges = counts
                    liveHosts().forEach { it.uiState.badges = counts }
                }
            }
        }
    }

    private fun publish() {
        filter = if (!ready || !config.enabled || account.isBlank() || liveHosts().isEmpty()) {
            null
        } else {
            compiledFilters[selectedId]
        }
    }

    private fun clearChangedAccount() {
        if (account == ConversationTabsStore.accountKey()) return
        stopBadgeSubscription()
        filter = null
        selectedId = "all"
        config = ConversationTabsConfig()
        compiledFilters = emptyMap()
        loadedIcons = emptyMap()
        loadedBadges = emptyMap()
        liveHosts().forEach { host ->
            setHostEnabled(host, false)
            host.uiState.config = config
            host.uiState.selectedIndex = 0
            host.uiState.icons = emptyMap()
            host.uiState.badges = emptyMap()
        }
    }

    private fun selectIndex(host: Host, index: Int) {
        val tabs = config.tabs
        val target = tabs.getOrNull(index) ?: return
        performBottomBarHaptic(host.strip, config.vibrationEnabled, config.vibrationStrength)
        if (target.id == selectedId) return
        val guardUntil = SystemClock.uptimeMillis() + 900L
        globalTabSwitchGuardUntilMs = guardUntil
        liveHosts().forEach { h ->
            h.tabSwitchGuardUntilMs = guardUntil
            h.guardPreDrawRejectCount = 0
            h.list?.let { list ->
                ensureListPositionZeroGuardHooks(list)
                val safePos = resolveSafeTopPosition(h, list)
                val scrolledDown = if (list is ListView) {
                    list.firstVisiblePosition != safePos ||
                        (list.childCount > 0 && list.getChildAt(0).top < 0) ||
                        isMiniProgramHeaderExposed(h, list, safePos)
                } else {
                    val rvFirst = getRecyclerFirstVisiblePosition(list)
                    rvFirst != safePos || isMiniProgramHeaderExposed(h, list, safePos)
                }
                if (scrolledDown) {
                    snapListToSafeTop(h, list, force = true)
                }
            }
        }
        selectedId = target.id
        publish()
        val resolvedIdx = resolveSelectedIndex(config, selectedId)
        liveHosts().forEach { h ->
            h.uiState.selectedIndex = resolvedIdx
        }
        requestRefresh(immediate = true)
        scheduleTabSwitchTopGuards()
    }

    private fun requestRefresh(immediate: Boolean = false) {
        main.removeCallbacks(refresh)
        if (immediate) {
            ConversationGroupHomeProjection.refresh()
        } else {
            main.postDelayed(refresh, 40L)
        }
    }

    private fun render(host: Host) {
        val active = config.enabled && account.isNotBlank() && config.tabs.isNotEmpty()
        setHostEnabled(host, active)
        if (!active) return
        host.uiState.config = config
        host.uiState.selectedIndex = resolveSelectedIndex(config, selectedId)
        host.uiState.icons = loadedIcons
        host.uiState.badges = loadedBadges
        host.uiState.isDark = isDarkMode(host.root.context)
        bindComposeIfNeeded(host)
        host.dirty = true
    }

    private fun bindComposeIfNeeded(host: Host) {
        if (host.composeBound) return
        host.composeBound = true
        host.composeOwner.attach()
        host.composeView.setContent {
            CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides host.composeOwner) {
                val state = host.uiState
                MiuixTheme(
                    colors = if (state.isDark) darkColorScheme() else lightColorScheme()
                ) {
                    FloatingConversationTabsBar(
                        sourceView = host.root,
                        state = state,
                        onSelectIndex = { idx -> selectIndex(host, idx) }
                    )
                }
            }
        }
    }

    @Composable
    private fun FloatingConversationTabsBar(
        sourceView: View,
        state: TabsUiState,
        onSelectIndex: (Int) -> Unit
    ) {
        val cfg = state.config
        val tabs = cfg.tabs
        if (tabs.isEmpty()) return
        val backdrop = rememberViewBackdrop(sourceView)
        val contentColor = if (state.isDark) Color(0xFFE8E8E8) else Color(0xFF202020)
        val selectedColor = MiuixTheme.colorScheme.primary
        val showAnyLabel = !cfg.hideLabels && tabs.any { it.display != ConversationTabDisplay.ICON }
        val baseSlotHeightDp = if (showAnyLabel) 46 else 36
        val barHeight = (baseSlotHeightDp + cfg.verticalPadding * 2).dp
        val verticalPad = cfg.verticalPadding.dp
        val scrollable = tabs.size > 5

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .padding(
                    start = cfg.sideMargin.dp,
                    end = cfg.sideMargin.dp,
                    top = 4.dp,
                    bottom = cfg.bottomSpacing.dp
                ),
            contentAlignment = Alignment.Center
        ) {
            val barContent: @Composable (Modifier) -> Unit = { barModifier ->
                FloatingBottomBar(
                    modifier = barModifier,
                    selectedIndex = state.selectedIndex.coerceIn(0, tabs.lastIndex),
                    onSelected = onSelectIndex,
                    backdrop = backdrop,
                    tabsCount = tabs.size,
                    isBlurEnabled = cfg.glassEnabled,
                    blurRadius = cfg.blurRadius.dp,
                    floating = false,
                    barHeight = barHeight,
                    verticalPadding = verticalPad,
                    cornerRadius = cfg.cornerRadius.dp,
                    overlayContent = if (cfg.showBadges) {
                        {
                            tabs.forEach { tab ->
                                val count = state.badges[tab.id] ?: 0
                                ConversationTabBadgeOverlay(
                                    count = count,
                                    showLabelSlot = showAnyLabel
                                )
                            }
                        }
                    } else {
                        null
                    }
                ) { selectTab ->
                    tabs.forEachIndexed { index, tab ->
                        val selected = state.selectedIndex == index
                        val showLabel = !cfg.hideLabels && tab.display != ConversationTabDisplay.ICON
                        val showIcon = cfg.hideLabels || tab.display != ConversationTabDisplay.NAME
                        FloatingBottomBarItem(
                            onClick = { selectTab(index) },
                            modifier = Modifier.defaultMinSize(minWidth = 56.dp)
                        ) {
                            if (showIcon) {
                                val bmp = state.icons[tab.iconPath]
                                Box(
                                    modifier = Modifier.size(width = 36.dp, height = 24.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    if (bmp != null) {
                                        val imageBitmap = remember(bmp) { bmp.asImageBitmap() }
                                        Image(
                                            bitmap = imageBitmap,
                                            contentDescription = tab.name,
                                            contentScale = ContentScale.Fit,
                                            modifier = Modifier.size(20.dp)
                                        )
                                    } else {
                                        BasicText(
                                            text = tab.icon,
                                            style = TextStyle(
                                                color = if (selected) selectedColor else contentColor,
                                                fontSize = 17.sp,
                                                lineHeight = 20.sp,
                                                textAlign = TextAlign.Center
                                            ),
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                            if (showLabel) {
                                BasicText(
                                    text = tab.name,
                                    style = TextStyle(
                                        color = if (selected) selectedColor else contentColor,
                                        fontSize = if (showIcon) 11.sp else 13.sp,
                                        lineHeight = if (showIcon) 14.sp else 16.sp,
                                        fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
                                        textAlign = TextAlign.Center
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }

            if (scrollable) {
                Box(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    barContent(Modifier.width((tabs.size * 76).dp))
                }
            } else {
                barContent(Modifier.fillMaxWidth())
            }
        }
    }

    @Composable
    private fun RowScope.ConversationTabBadgeOverlay(
        count: Int,
        showLabelSlot: Boolean
    ) {
        Column(
            modifier = Modifier
                .defaultMinSize(minWidth = 56.dp)
                .fillMaxHeight()
                .weight(1f),
            verticalArrangement = Arrangement.spacedBy(1.dp, Alignment.CenterVertically),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(modifier = Modifier.size(width = 40.dp, height = 24.dp)) {
                if (count > 0) {
                    val text = if (count > 99) "99+" else count.toString()
                    Box(
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .defaultMinSize(minWidth = 16.dp, minHeight = 16.dp)
                            .background(Color(0xFFFF3B30), CircleShape)
                            .padding(horizontal = 4.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        BasicText(
                            text = text,
                            style = TextStyle(
                                color = Color.White,
                                fontSize = 9.sp,
                                lineHeight = 11.sp,
                                fontWeight = FontWeight.Medium,
                                textAlign = TextAlign.Center
                            ),
                            maxLines = 1
                        )
                    }
                }
            }
            if (showLabelSlot) Spacer(Modifier.height(14.dp))
        }
    }

    private fun resolveSelectedIndex(cfg: ConversationTabsConfig, currentId: String): Int {
        val idx = cfg.tabs.indexOfFirst { it.id == currentId }
        return if (idx >= 0) idx else 0
    }

    private fun isDarkMode(ctx: android.content.Context): Boolean =
        (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    fun destroy(owner: FeatureContext) {
        val generation = synchronized(reloadLock) {
            if (context !== owner) return
            ConversationTabsIconPicker.cancelAll()
            invalidateLoads()
            stopBadgeSubscription()
            listener?.let {
                HchatStorage.preferences(owner.hostContext(), ConversationTabsStore.PREFS_NAME)
                    .unregisterOnSharedPreferenceChangeListener(it)
            }
            listener = null
            context = null
            filter = null
            ready = false
            account = ""
            loadedIcons = emptyMap()
            loadedBadges = emptyMap()
            compiledFilters = emptyMap()
            bitmaps.evictAll()
            hookedMainUi = null
            globalTabSwitchGuardUntilMs = 0L
            synchronized(this) {
                listGuardHooks.forEach { HookRegistry.get().unhook(it) }
                listGuardHooks.clear()
                hookedListGuardClasses.clear()
            }
            lifecycle.incrementAndGet()
        }
        main.post {
            synchronized(reloadLock) {
                if (lifecycle.get() != generation || context != null) return@synchronized
                main.removeCallbacks(refresh)
                liveHosts().forEach(::removeHost)
                hosts.clear()
                ConversationGroupHomeProjection.refresh()
            }
        }
    }
}
