package h.Hchat.hooks.items.secretfriend

import h.Hchat.hooks.items.secretfriend.SecretFriendState
import de.robv.android.xposed.XC_MethodHook
import java.util.concurrent.atomic.AtomicInteger

/**
 * 密友的 L4：`:push` 进程里的通知抑制。
 *
 * 微信的新消息通知由 `CoreService` 在 `:push` 进程发，所以这一段必须装在那个进程里
 * （主进程也装一份：8.0.79 实测主进程也会调 `dealNotify`，两边都拦才不会漏）。
 *
 * 8.0.79 的两个固定锚点（classes11.dex 静态核过签名）：
 *  - `com.tencent.mm.booter.notification.x#d(x, String talker, String content, int msgType,
 *    int tipsFlag, boolean isRevoke)` → **static void**，是「是否弹通知」的入口；
 *    参数 [1] 是 talker；
 *  - `com.tencent.mm.booter.notification.e0#f(long msgId, String userName, String nickName,
 *    String content, String avatar, Map source, k4 cmd)` → **instance void**，LightPush 通道，
 *    参数 [1] 是 userName。
 *
 * 之前的实现是「6/7 参与、void、第 2 个参数是 String」的模糊匹配，会把同类里别的重载也挂上，
 * 结果 cancel 了无关方法、真正的通知路径继续走。这里改成按参数类型精确匹配。
 *
 * 两个已知取舍（写进设置页说明）：
 *  - `:push` 进程读不到主进程的「临时显示」内存态 → 临时显示期间通知仍会被吞；
 *  - 判断只读持久化配置（名单文件 + Prefs），不碰任何 UI 状态。
 */
object SecretFriendNotify {

    private const val TAG = "sf-notify"

    private const val CLASS_DEAL = "com.tencent.mm.booter.notification.x"
    private const val CLASS_LIGHT = "com.tencent.mm.booter.notification.e0"

    private const val ANCHOR_NORMAL =
        "jacks dealNotify, talker:%s, msgtype:%d, tipsFlag:%d, isRevokeMesasge:%B content:%s"
    private const val ANCHOR_LIGHT =
        "notifyForLightPush push:isShake: %B, isSound: %B ctrlFlag:%s"

    /** 调试用：每个进程最多打前几次调用，确认锚点是不是真有流量、走的哪条 */
    private val calls = AtomicInteger(0)

    fun install(cl: ClassLoader): String {
        var n = 0
        n += hookDealNotify(cl)
        n += hookLightPush(cl)
        if (n > 0) return "通知入口 $n 个（固定锚点）"
        return "固定锚点未命中（8.0.81 通知入口类/签名可能变化）"
    }

    /** `x#d(x, String talker, String content, int msgType, int tipsFlag, boolean revoke)` static void */
    private fun hookDealNotify(cl: ClassLoader): Int {
        val cls = SecretFriendHooks.loadClass(cl, CLASS_DEAL) ?: return 0
        val m = cls.declaredMethods.firstOrNull {
            it.parameterCount == 6 &&
                it.returnType == Void.TYPE &&
                it.parameterTypes[0] == cls &&
                it.parameterTypes[1] == String::class.java &&
                it.parameterTypes[2] == String::class.java &&
                it.parameterTypes[3] == Int::class.javaPrimitiveType &&
                it.parameterTypes[4] == Int::class.javaPrimitiveType &&
                it.parameterTypes[5] == Boolean::class.javaPrimitiveType
        } ?: return 0
        if (!SecretFriendHooks.hook(m, hook)) return 0
        SecretFriendLog.i("$TAG: 固定锚点 $CLASS_DEAL#${m.name} 已挂（dealNotify）")
        return 1
    }

    /** `e0#f(long, String userName, String nickName, String content, String avatar, Map, k4)` instance void */
    private fun hookLightPush(cl: ClassLoader): Int {
        val cls = SecretFriendHooks.loadClass(cl, CLASS_LIGHT) ?: return 0
        val m = cls.declaredMethods.firstOrNull {
            it.parameterCount == 7 &&
                it.returnType == Void.TYPE &&
                it.parameterTypes[0] == Long::class.javaPrimitiveType &&
                it.parameterTypes[1] == String::class.java &&
                it.parameterTypes[2] == String::class.java &&
                it.parameterTypes[3] == String::class.java &&
                it.parameterTypes[4] == String::class.java &&
                Map::class.java.isAssignableFrom(it.parameterTypes[5])
        } ?: return 0
        if (!SecretFriendHooks.hook(m, hook)) return 0
        SecretFriendLog.i("$TAG: 固定锚点 $CLASS_LIGHT#${m.name} 已挂（LightPush）")
        return 1
    }

    private val hook = object : XC_MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            try {
                val debug = SecretFriendPrefs.getBool(SecretFriendKeys.SF_DEBUG_SQL, false)
                if (debug && calls.incrementAndGet() <= 40) {
                    val m = param.method
                    SecretFriendLog.i(
                        "$TAG: call ${m.declaringClass.simpleName}#${m.name} " +
                            "args=${param.args.joinToString(",") { (it as? String ?: it?.javaClass?.simpleName ?: "null").toString().take(28) }}",
                    )
                }
                if (!SecretFriendState.surfaceOn(SecretFriendState.Surface.NOTIFY)) return
                if (SecretFriendState.isTemporarilyShown()) return
                val hidden = SecretFriendState.hidden()
                if (hidden.isEmpty()) return
                // 参数里任何一个 String 命中名单就吞掉这条通知：
                // 普通通知 args[1] 是 talker，LightPush args[1] 是 userName，但签名逐版本会挪位置，
                // 扫全部 String 反而更稳（误判概率极低：要正好等于某个 wxid）。
                for (a in param.args) {
                    val s = a as? String ?: continue
                    if (s in hidden) {
                        param.result = null
                        SecretFriendLog.i("$TAG: 已抑制通知 ${param.method.name} talker=${s.take(24)}")
                        return
                    }
                }
            } catch (t: Throwable) {
                SecretFriendLog.e("$TAG: 通知抑制异常（已忽略）", t)
            }
        }
    }
}
