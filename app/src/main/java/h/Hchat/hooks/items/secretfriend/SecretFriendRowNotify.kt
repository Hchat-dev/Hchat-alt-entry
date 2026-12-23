package h.Hchat.hooks.items.secretfriend

import h.Hchat.hooks.items.secretfriend.SecretFriendHostNames
import h.Hchat.hooks.items.secretfriend.SecretFriendState
import de.robv.android.xposed.XC_MethodHook
import java.util.concurrent.atomic.AtomicInteger

/**
 * 密友的 L1.5：**会话列表逐行更新事件**的抑制（「来消息会弹回来」的根因）。
 *
 * 为什么 SQL 改写挡不住：
 *  微信首页会话列表是 MVVM 活列表。新消息到达时，`ConversationStorage`（8.0.79 = `storage.l4`）
 *  会**同步**回调它基类 `og5.a1#b(int eventType, og5.a1 storage, Object talker)`，直接把这一行
 *  插进/更新到适配器里 —— 整个链路根本不查库，所以查询期注入的 `username NOT IN (...)` 完全没机会生效，
 *  SQL 过滤掉的人会以「来消息 → 顶到第一条」的方式重新出现。
 *
 * 做法（照 WCX 的结论，锚点按 8.0.79 重新验证）：
 *  只拦 `eventType == 3`（单行更新：新消息/置顶/未读变化），并且 `talker` 在名单里才 cancel。
 *  `eventType == 5` 是「整体重载」，必须放行——`notifyHome`/重进首页走的是这条路，
 *  放行后微信会重新查库，SQL 那个通道就能把人滤掉。
 *
 * 锚点（静态核过 classes11.dex）：
 *  - `com.tencent.mm.storage.l4` = `ConversationStorage`（含 "PRAGMA table_info( rconversation)"），
 *    其父类 `og5.a1` 有 `void b(int, og5.a1, Object)` —— 就是本 hook 的目标；
 *  - 用「运行时反射父类 + 参数形状」定位，不写混淆方法名，也不依赖 DexKit。
 *
 * 只 main 进程装（会话列表在主进程）。
 */
object SecretFriendRowNotify {

    private const val TAG = "sf-row"

    /** ConversationStorage 的运行时类，用来确认 args[1] 是「会话存储」而不是别的 storage（父类被多种存储共用） */
    @Volatile
    private var convClass: Class<*>? = null

    private val cancelled = AtomicInteger(0)

    fun install(cl: ClassLoader): String {
        val conv = SecretFriendHooks.loadClass(cl, *SecretFriendHostNames.CONV_STORAGE)
            ?: throw IllegalStateException("ConversationStorage(${SecretFriendHostNames.CONV_STORAGE.joinToString()}) 未找到")
        convClass = conv
        val base = conv.superclass ?: throw IllegalStateException("ConversationStorage 没有父类")
        val m = base.declaredMethods.firstOrNull {
            it.parameterCount == 3 &&
                it.returnType == Void.TYPE &&
                it.parameterTypes[0] == Int::class.javaPrimitiveType &&
                it.parameterTypes[1] == base &&
                it.parameterTypes[2] == Any::class.java
        } ?: throw IllegalStateException("${base.name} 没有 (int, storage, Object) 通知方法")
        if (!SecretFriendHooks.hook(m, hook)) throw IllegalStateException("hook ${base.name}#${m.name} 失败")
        SecretFriendLog.i("$TAG: 逐行通知钩子已挂 ${base.name}#${m.name}(int,..,Object)")
        return "会话逐行通知 ${base.simpleName}#${m.name}"
    }

    private val hook = object : XC_MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            try {
                if (!SecretFriendState.masterOn()) return
                if (SecretFriendState.isTemporarilyShown()) return
                if (!SecretFriendState.surfaceOn(SecretFriendState.Surface.CONVERSATIONS)) return
                // 只在「会话存储」的通知上动手：父类是所有 storage 共用的
                val cc = convClass ?: return
                if (!cc.isInstance(param.args.getOrNull(1))) return
                val eventType = param.args[0] as? Int ?: return
                if (eventType != 3) return   // 5 = 整体重载，必须放行，让 SQL 过滤生效
                val talker = param.args[2] as? String ?: return
                if (talker.isEmpty()) return
                if (!SecretFriendState.isHiddenNow(talker)) return
                param.result = null
                if (cancelled.incrementAndGet() <= 20) {
                    SecretFriendLog.i("$TAG: 已拦会话逐行更新 talker=${talker.take(24)}")
                }
            } catch (t: Throwable) {
                SecretFriendLog.e("$TAG: 逐行通知抑制异常（已忽略）", t)
            }
        }
    }
}
