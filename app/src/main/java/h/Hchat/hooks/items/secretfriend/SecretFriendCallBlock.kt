package h.Hchat.hooks.items.secretfriend

import android.content.Context
import de.robv.android.xposed.XC_MethodHook
import h.Hchat.hooks.core.FeatureContext
import h.Hchat.utils.KavaReflector
import org.luckypray.dexkit.query.FindClass
import org.luckypray.dexkit.query.FindMethod
import org.luckypray.dexkit.query.matchers.ClassMatcher
import org.luckypray.dexkit.query.matchers.MethodMatcher
import java.lang.reflect.Method

/**
 * 密友语音/视频通话请求拦截。
 *
 * 8.0.7x 正常通话走 VoIPMP / ILink native 栈，旧的 VoipServiceEx / h2 路径并不触发；
 * 这里按 WeKit `HideContactsVoip.kt` 的顺序：
 *   1. `m26.m3.R6(...)` 拦截 VoIPMP launcher 的横幅/通知/铃声分发；
 *   2. `v36.e.a(username, ...)` 拦截 VoIPMP 来电铃声；
 *   3. `f36.b.d(username, ...)` 阻止 VoIPMP 前台服务；
 *   4. `ZIDL_FBV(...)` after 仍让 native 状态写完，再调用 launcher 的 `Ib()`（rejectByShortCut）拒接；
 *   5. 额外拦掉来电悬浮卡、拒接后的“已拒绝”横幅与通话记录。
 * 最后保留旧 h2 路径作为降级兜底。
 */
object SecretFriendCallBlock {
    private const val TAG = "sf-call"
    private const val VOIP_SERVICE_CLASS = "com.tencent.mm.plugin.voip.model.h2"

    @Volatile
    private var voipMpLauncher: Any? = null

    @Volatile
    private var voipMpRejectMethod: Method? = null

    fun install(context: FeatureContext): String {
        val cl = context.hostClassLoader()
        var n = installLegacy(cl)
        n += installVoipMp(context, cl)
        n += installLegacyVoipFallback(context)
        if (n > 0) SecretFriendLog.i("$TAG: 通话拦截已挂 $n 个入口")
        return if (n == 0) "通话入口 0（VoIPMP/旧 Voip 均未命中）" else "通话入口 $n"
    }

    // ─────────────────────── VoIPMP / ILink（8.0.7x 实际路径） ───────────────────────

    private fun installVoipMp(context: FeatureContext, cl: ClassLoader): Int {
        var n = 0
        val bannerClass = findClassByStrings(
            context,
            listOf("MicroMsg.VoIPMP.Launcher", "closeReceiverBanner")
        )
        val bannerMethod = bannerClass?.declaredMethods?.firstOrNull {
            it.parameterCount == 8 && it.returnType == Void.TYPE &&
                it.parameterTypes.getOrNull(5) == String::class.java
        } ?: findMethod(
            context,
            listOf("MicroMsg.VoIPMP.Launcher", "closeReceiverBanner"),
            paramCount = 8,
            returnVoid = true
        ) { it.parameterTypes.getOrNull(5) == String::class.java }
            ?: classMethod(bannerClass, "R6")

        if (bannerMethod != null) {
            if (SecretFriendHooks.hook(bannerMethod, object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        runCatching {
                            voipMpLauncher = param.thisObject
                            val talker = param.args?.getOrNull(5) as? String ?: return
                            if (!shouldBlock(talker)) return
                            param.result = null
                            SecretFriendLog.i("$TAG: 拦截 VoIPMP 来电横幅/通知 talker=${talker.take(24)}")
                        }.onFailure { SecretFriendLog.w("$TAG: VoIPMP banner hook 异常 ${it.message}") }
                    }
                })
            ) {
                n++
                SecretFriendLog.i("$TAG: VoIPMP launcher banner=${bannerMethod.declaringClass.name}#${bannerMethod.name} 已挂")
            }
        } else {
            SecretFriendLog.w("$TAG: VoIPMP banner 方法未定位")
        }

        val rejectMethod = findMethod(
            context,
            listOf("MicroMsg.VoIPMP.CoreV2", "rejectByShortCut"),
            paramCount = 0,
            returnVoid = true
        ) ?: classMethod(bannerClass, "Ib")
        if (rejectMethod != null) {
            voipMpRejectMethod = rejectMethod
            SecretFriendLog.i("$TAG: VoIPMP reject=${rejectMethod.declaringClass.name}#${rejectMethod.name}")
        } else {
            SecretFriendLog.w("$TAG: VoIPMP rejectByShortCut 方法未定位")
        }

        // 必须 after：先让 ZIDL_FBV 写完 native 状态并回 ack，再走微信自己的快捷拒接。
        val incomingCardMethod = findMethod(
            context,
            listOf("MicroMsg.VoIPMP.CoreV2", "launchInComingCardAsync: "),
            paramCount = null,
            returnVoid = true
        ) { m ->
            m.parameterCount >= 7 &&
                m.parameterTypes.getOrNull(5) == ByteArray::class.java
        } ?: findByClassAndShape(
            context,
            "com.tencent.mm.plugin.voipmp.platform.ZIDL_ibmKH7hbMB",
            "ZIDL_FBV"
        )
        if (incomingCardMethod != null) {
            if (SecretFriendHooks.hook(incomingCardMethod, object : XC_MethodHook() {
                    override fun afterHookedMethod(param: MethodHookParam) {
                        runCatching {
                            val bytes = param.args?.getOrNull(5) as? ByteArray ?: return
                            val talker = String(bytes, Charsets.UTF_8).trim()
                            if (!shouldBlock(talker)) return
                            val launcher = voipMpLauncher
                            val reject = voipMpRejectMethod
                            if (launcher == null || reject == null) {
                                SecretFriendLog.w("$TAG: 缺少 launcher/reject，无法拒接 ${talker.take(24)}")
                                return
                            }
                            reject.isAccessible = true
                            reject.invoke(launcher)
                            SecretFriendLog.i("$TAG: 已自动拒接 VoIPMP 来电 talker=${talker.take(24)}")
                        }.onFailure { SecretFriendLog.w("$TAG: VoIPMP 自动拒接异常 ${it.message}") }
                    }
                })
            ) {
                n++
                SecretFriendLog.i("$TAG: VoIPMP incomingCard=${incomingCardMethod.declaringClass.name}#${incomingCardMethod.name} 已挂")
            }
        } else {
            SecretFriendLog.w("$TAG: VoIPMP incomingCard 方法未定位")
        }

        val ringMethod = findMethod(
            context,
            listOf("MicroMsg.VoIPMPRingtoneController", "startRing() called with: username = "),
            paramCount = null,
            returnVoid = true
        ) { it.parameterCount >= 4 && it.parameterTypes.getOrNull(0) == String::class.java }
        if (ringMethod != null && SecretFriendHooks.hook(ringMethod, suppressStringArgHook(0, "铃声"))) {
            n++
            SecretFriendLog.i("$TAG: VoIPMP ring=${ringMethod.declaringClass.name}#${ringMethod.name} 已挂")
        } else {
            SecretFriendLog.w("$TAG: VoIPMP 来电铃声方法未定位")
        }

        val fgsMethod = findMethod(
            context,
            listOf("MicroMsg.VoIPMPVoIPNotificationHelper", "startFGS isBindVoIPForegroundService "),
            paramCount = null,
            returnVoid = true
        ) { it.parameterCount >= 4 && it.parameterTypes.getOrNull(0) == String::class.java }
        if (fgsMethod != null && SecretFriendHooks.hook(fgsMethod, suppressStringArgHook(0, "前台服务"))) {
            n++
            SecretFriendLog.i("$TAG: VoIPMP FGS=${fgsMethod.declaringClass.name}#${fgsMethod.name} 已挂")
        } else {
            SecretFriendLog.w("$TAG: VoIPMP 前台服务方法未定位")
        }

        // 8.0.7x 本地通话记录插入：String toUser, boolean, int, long, long, long, int。
        val insertMsg = findMethod(
            context,
            listOf("MicroMsg.VoIPMP.Launcher", "insertMsg() called with: toUser = "),
            paramCount = 7,
            returnVoid = true
        ) { it.parameterTypes.getOrNull(0) == String::class.java }
            ?: classMethodByTypes(
                bannerClass,
                arrayOf(
                    String::class.java, Boolean::class.javaPrimitiveType!!,
                    Integer::class.javaPrimitiveType!!, Long::class.javaPrimitiveType!!,
                    Long::class.javaPrimitiveType!!, Long::class.javaPrimitiveType!!,
                    Integer::class.javaPrimitiveType!!
                )
            )
        if (insertMsg != null && SecretFriendHooks.hook(insertMsg, suppressStringArgHook(0, "通话记录"))) {
            n++
            SecretFriendLog.i("$TAG: VoIPMP insertMsg=${insertMsg.declaringClass.name}#${insertMsg.name} 已挂")
        }
        return n
    }

    // ─────────────────────── 旧版 VoipService / h2 降级兜底 ───────────────────────

    private fun installLegacy(cl: ClassLoader): Int {
        val voip = SecretFriendHooks.loadClass(cl, VOIP_SERVICE_CLASS) ?: return 0
        var n = 0
        for (method in voip.declaredMethods) {
            if (method.parameterCount == 1 && method.name == "h" &&
                !method.parameterTypes[0].isPrimitive
            ) {
                if (SecretFriendHooks.hook(method, legacyIncomingHook)) n++
            }
        }
        for (method in voip.declaredMethods) {
            if (!isOutgoingCallMethod(method)) continue
            if (SecretFriendHooks.hook(method, legacyOutgoingHook)) n++
        }
        return n
    }

    private fun isOutgoingCallMethod(method: Method): Boolean {
        val types = method.parameterTypes
        if (types.size < 2) return false
        if (!Context::class.java.isAssignableFrom(types[0])) return false
        if (types[1] != String::class.java) return false
        return method.name == "L" || method.name == "N" || method.name == "M"
    }

    private val legacyIncomingHook = object : XC_MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            runCatching {
                val arg = param.args?.getOrNull(0) ?: return
                val field = KavaReflector.findFieldRecursive(arg.javaClass, "i") ?: return
                val talker = KavaReflector.readField(field, arg) as? String ?: return
                if (!shouldBlock(talker)) return
                param.result = null
                SecretFriendLog.i("$TAG: 已拦截旧 Voip 来电 talker=${talker.take(24)}")
            }.onFailure { SecretFriendLog.w("$TAG: 旧 Voip 来电拦截异常 ${it.message}") }
        }
    }

    private val legacyOutgoingHook = object : XC_MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            runCatching {
                val talker = param.args?.getOrNull(1) as? String ?: return
                if (!shouldBlock(talker)) return
                param.result = null
                SecretFriendLog.i("$TAG: 已拦截旧 Voip 外呼 talker=${talker.take(24)}")
            }.onFailure { SecretFriendLog.w("$TAG: 旧 Voip 外呼拦截异常 ${it.message}") }
        }
    }

    // ─────────────────────── 旧栈悬浮卡 / 拒接后提示 ───────────────────────

    private fun installLegacyVoipFallback(context: FeatureContext): Int {
        var n = 0
        val floating = findMethod(
            context,
            listOf(".ui.voip.VoipFloatView"),
            paramCount = 8,
            returnVoid = true
        ) { it.parameterTypes.getOrNull(5) == String::class.java }
        if (floating != null && SecretFriendHooks.hook(floating, suppressStringArgHook(5, "悬浮卡"))) {
            n++
            SecretFriendLog.i("$TAG: Voip 悬浮卡=${floating.declaringClass.name}#${floating.name} 已挂")
        }
        val finishCard = findMethod(
            context,
            listOf("showFinishCard", "(Landroid/content/Context;Ljava/lang/String;)V"),
            paramCount = 2,
            returnVoid = true
        ) { it.parameterTypes.getOrNull(1) == String::class.java }
        if (finishCard != null && SecretFriendHooks.hook(finishCard, suppressStringArgHook(1, "拒接提示"))) {
            n++
            SecretFriendLog.i("$TAG: Voip 拒接提示=${finishCard.declaringClass.name}#${finishCard.name} 已挂")
        }
        return n
    }

    private fun suppressStringArgHook(index: Int, label: String) = object : XC_MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            runCatching {
                val talker = param.args?.getOrNull(index) as? String ?: return
                if (!shouldBlock(talker)) return
                param.result = null
                SecretFriendLog.i("$TAG: 已拦截密友${label}显示 talker=${talker.take(24)}")
            }.onFailure { SecretFriendLog.w("$TAG: ${label}拦截异常 ${it.message}") }
        }
    }

    private fun shouldBlock(talker: String): Boolean {
        if (talker.isBlank()) return false
        if (!SecretFriendState.surfaceOn(SecretFriendState.Surface.CALL)) return false
        return SecretFriendState.isHiddenNow(talker)
    }

    // ─────────────────────── DexKit 定位 ───────────────────────

    private fun findClassByStrings(context: FeatureContext, strings: List<String>): Class<*>? {
        return runCatching {
            val classes = context.dexKitBridge().findClass(
                FindClass().apply {
                    matcher(ClassMatcher().apply { usingStrings(strings) })
                }
            )
            classes.firstNotNullOfOrNull { data ->
                runCatching {
                    KavaReflector.loadClass(data.name, context.hostClassLoader())
                }.getOrNull()
            }
        }.getOrNull()
    }

    private fun findMethod(
        context: FeatureContext,
        anchors: List<String>,
        paramCount: Int?,
        returnVoid: Boolean,
        predicate: (Method) -> Boolean = { true }
    ): Method? {
        return runCatching {
            val matcher = MethodMatcher().apply {
                usingEqStrings(*anchors.toTypedArray())
                if (paramCount != null) paramCount(paramCount)
                if (returnVoid) returnType("void")
            }
            context.dexKitBridge().findMethod(FindMethod().apply { matcher(matcher) })
                .mapNotNull { data ->
                    runCatching { data.getMethodInstance(context.hostClassLoader()) }.getOrNull()
                }
                .firstOrNull { (paramCount == null || it.parameterCount == paramCount) && predicate(it) }
        }.getOrNull()
    }

    private fun findByClassAndShape(context: FeatureContext, className: String, methodName: String): Method? {
        return runCatching {
            val cl = KavaReflector.loadClass(className, context.hostClassLoader()) ?: return null
            cl.declaredMethods.firstOrNull { it.name == methodName && it.parameterCount >= 7 }
        }.getOrNull()
    }

    private fun classMethod(cl: Class<*>?, name: String): Method? {
        return cl?.declaredMethods?.firstOrNull { it.name == name }
    }

    private fun classMethodByTypes(cl: Class<*>?, types: Array<Class<*>>): Method? {
        return cl?.declaredMethods?.firstOrNull {
            it.parameterTypes.contentEquals(types)
        }
    }
}
