package h.Hchat.hooks.items.secretfriend

import h.Hchat.hooks.items.secretfriend.SecretFriendHostNames
import h.Hchat.hooks.items.secretfriend.SecretFriendState
import de.robv.android.xposed.XC_MethodHook
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.Collections
import java.util.IdentityHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * 密友的 L1.7：**朋友圈信息流（MVVM 版）** 的内存层过滤。
 *
 * 为什么 SQL 改写不够：
 *  8.0.79 的「improve」时间线（`com.tencent.mm.plugin.sns.ui.improve.ImproveSnsTimelineUI`）
 *  渲染的是 `MvvmList` 里的内存快照，SQL 那条 `SnsInfo … NOT IN (…)` 改写只影响「回表」，
 *  时间线页面仍会把人已经加载进内存的动态画出来（真机实测：SQL 改写日志命中，UI 上人还在）。
 *
 * 8.0.79 的实际数据链（静态 + 运行时探针核实）：
 *  - 时间线 adapter = `com.tencent.mm.plugin.sns.ui.improve.component.h2`；
 *  - 数据在父类 `vt3.y1.I: com.tencent.mm.plugin.mvvmlist.MvvmList`（运行时就是基类本身）；
 *  - `MvvmList#g(List)`（handleSnapshotList）把快照映射成条目列表，条目是 `fl4.b`；
 *  - `fl4.b.d: dl4.p`，而 `dl4.p` 的父类 `im.t6` 有 `getUserName()` → 作者 wxid。
 *
 * 所以在这里 hook `MvvmList#g` 的 after，把作者在名单里的条目剔掉。
 * 只处理 `dl4.p` 条目（时间线专属），不会影响会话/通讯录等其它 MvvmList 使用者。
 */
object SecretFriendMoments {

    private const val TAG = "sf-moments"

    private val filtered = AtomicInteger(0)

    @Volatile
    private var snsModelClass: Class<*>? = null

    @Volatile
    private var getUserNameMethod: Method? = null

    private val probeSeen = Collections.synchronizedSet(
        Collections.newSetFromMap(IdentityHashMap<Class<*>, Boolean>()),
    )

    fun install(cl: ClassLoader): String {
        val mvvmList = SecretFriendHooks.loadClass(cl, "com.tencent.mm.plugin.mvvmlist.MvvmList")
            ?: throw IllegalStateException("MvvmList 未找到")
        val snsModel = SecretFriendHooks.loadClass(cl, *SecretFriendHostNames.SNS_MODEL)
            ?: throw IllegalStateException("朋友圈条目模型 dl4.p 未找到")
        val itemCls = SecretFriendHooks.loadClass(cl, *SecretFriendHostNames.SNS_ITEM)
            ?: throw IllegalStateException("朋友圈条目 fl4.b 未找到")

        snsModelClass = snsModel
        getUserNameMethod = snsModel.methods.firstOrNull {
            it.name == "getUserName" && it.parameterCount == 0 &&
                it.returnType == String::class.java
        } ?: throw IllegalStateException("dl4.p#getUserName 未找到")

        // projection: `(List) -> List`（81 `h` / 79 `g`；方法名每版都变，只认签名）
        val g = mvvmList.declaredMethods.firstOrNull {
            it.parameterCount == 1 &&
                List::class.java.isAssignableFrom(it.parameterTypes[0]) &&
                List::class.java.isAssignableFrom(it.returnType)
        } ?: throw IllegalStateException("MvvmList#(List)List 未找到")
        if (!SecretFriendHooks.hook(g, filterHook)) throw IllegalStateException("hook MvvmList#${g.name} 失败")

        installAdapterProbe(cl)
        SecretFriendLog.i("$TAG: 时间线内存过滤已挂 MvvmList#${g.name}（条目 ${itemCls.simpleName} → ${snsModel.simpleName}）")
        return "时间线 MvvmList 过滤"
    }

    private val filterHook = object : XC_MethodHook() {
        override fun afterHookedMethod(param: MethodHookParam) {
            try {
                if (!SecretFriendState.active()) return
                if (!SecretFriendState.surfaceOn(SecretFriendState.Surface.MOMENTS)) return
                @Suppress("UNCHECKED_CAST")
                val list = param.result as? List<Any?> ?: return
                if (list.isEmpty()) return
                val hidden = SecretFriendState.hidden()
                if (hidden.isEmpty()) return
                val kept = ArrayList<Any?>(list.size)
                var removed = 0
                for (it in list) {
                    val author = authorOf(it)
                    if (author != null && author in hidden) {
                        removed++
                        continue
                    }
                    kept += it
                }
                if (removed == 0) return
                param.result = kept
                if (filtered.addAndGet(removed) <= 20) {
                    SecretFriendLog.i("$TAG: 时间线已过滤 $removed 条（${list.size} → ${kept.size}）")
                }
            } catch (t: Throwable) {
                SecretFriendLog.e("$TAG: 时间线过滤异常（已忽略）", t)
            }
        }
    }

    private fun authorOf(item: Any?): String? {
        if (item == null) return null
        val modelCls = snsModelClass ?: return null
        var model: Any? = null
        if (modelCls.isInstance(item)) {
            model = item
        } else {
            var c: Class<*>? = item.javaClass
            while (c != null && c != Any::class.java && model == null) {
                val mf = c.declaredFields.firstOrNull { it.type == modelCls }
                if (mf != null) {
                    mf.isAccessible = true
                    model = runCatching { mf.get(item) }.getOrNull()
                }
                c = c.superclass
            }
        }
        if (model == null) return null
        val m = getUserNameMethod ?: return null
        return runCatching { m.invoke(model) as? String }.getOrNull()
    }

    /** 调试：adapter 类/字段快照（仅在「调试：打印 SQL 形状」打开时打，用来核对锚点有没有漂） */
    private fun installAdapterProbe(cl: ClassLoader) {
        runCatching {
            val rv = SecretFriendHooks.loadClass(cl, "androidx.recyclerview.widget.RecyclerView") ?: return
            val setAdapter = rv.declaredMethods.firstOrNull { it.name == "setAdapter" && it.parameterCount == 1 } ?: return
            SecretFriendHooks.hook(setAdapter, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    runCatching {
                        if (!SecretFriendPrefs.getBool(SecretFriendKeys.SF_DEBUG_SQL, false)) return
                        val adapter = param.args.getOrNull(0) ?: return
                        val cls = adapter.javaClass
                        if (!probeSeen.add(cls)) return
                        SecretFriendLog.i("$TAG: adapter=${cls.name}")
                    }.onFailure { SecretFriendLog.w("$TAG: adapter 探针异常 ${it.message}") }
                }
            })
        }.onFailure { SecretFriendLog.w("$TAG: adapter 探针挂载失败 ${it.message}") }
    }
}
