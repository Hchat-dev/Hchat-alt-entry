package h.Hchat.hooks.items.secretfriend

import android.content.Context
import de.robv.android.xposed.XC_MethodHook
import h.Hchat.utils.KavaReflector
import java.lang.reflect.Method

/**
 * 密友语音/视频通话请求拦截。
 *
 * 8.0.81 的 VoipService 实现类 `com.tencent.mm.plugin.voip.model.h2`：
 *  - `h(ci5.mf7)`：收到来电邀请，doTaskCallin；mf7.i 是来电 wxid；
 *  - `L(Context,String)` / `N(Context,String)`：发起视频/语音通话，第二参是目标 wxid。
 * 在主进程拦截这些入口，避免来电弹窗/外呼进入通话流程。
 */
object SecretFriendCallBlock {
    private const val TAG = "sf-call"
    private const val VOIP_SERVICE_CLASS = "com.tencent.mm.plugin.voip.model.h2"

    fun install(cl: ClassLoader): String {
        val voip = SecretFriendHooks.loadClass(cl, VOIP_SERVICE_CLASS)
            ?: return "VoIP 服务类未找到（当前微信版本可能已变化）"
        var n = 0
        for (method in voip.declaredMethods) {
            if (method.parameterCount == 1 && method.name == "h" &&
                !method.parameterTypes[0].isPrimitive
            ) {
                if (SecretFriendHooks.hook(method, incomingHook)) n++
            }
        }
        for (method in voip.declaredMethods) {
            if (!isOutgoingCallMethod(method)) continue
            if (SecretFriendHooks.hook(method, outgoingHook)) n++
        }
        if (n > 0) SecretFriendLog.i("$TAG: 通话拦截已挂 $n 个入口")
        return if (n == 0) "通话入口 0（Voip 方法签名未命中）" else "通话入口 $n"
    }

    private fun isOutgoingCallMethod(method: Method): Boolean {
        val types = method.parameterTypes
        if (types.size < 2) return false
        if (!Context::class.java.isAssignableFrom(types[0])) return false
        if (types[1] != String::class.java) return false
        return method.name == "L" || method.name == "N" || method.name == "M"
    }

    private val incomingHook = object : XC_MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            runCatching {
                val arg = param.args?.getOrNull(0) ?: return
                val field = KavaReflector.findFieldRecursive(arg.javaClass, "i") ?: return
                val talker = KavaReflector.readField(field, arg) as? String ?: return
                if (!shouldBlock(talker)) return
                param.result = null
                SecretFriendLog.i("$TAG: 已拦截来电请求 talker=${talker.take(24)}")
            }.onFailure { SecretFriendLog.w("$TAG: 来电拦截异常 ${it.message}") }
        }
    }

    private val outgoingHook = object : XC_MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            runCatching {
                val talker = param.args?.getOrNull(1) as? String ?: return
                if (!shouldBlock(talker)) return
                param.result = null
                SecretFriendLog.i("$TAG: 已拦截外呼请求 talker=${talker.take(24)}")
            }.onFailure { SecretFriendLog.w("$TAG: 外呼拦截异常 ${it.message}") }
        }
    }

    private fun shouldBlock(talker: String): Boolean {
        if (talker.isBlank()) return false
        if (!SecretFriendState.surfaceOn(SecretFriendState.Surface.CALL)) return false
        return SecretFriendState.isHiddenNow(talker)
    }
}
