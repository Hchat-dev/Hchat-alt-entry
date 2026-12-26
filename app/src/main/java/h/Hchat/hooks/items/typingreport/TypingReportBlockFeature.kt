package h.Hchat.hooks.items.typingreport

import android.content.Context
import h.Hchat.dexkit.DexMethodCache
import h.Hchat.event.Events
import h.Hchat.hooks.core.DexInstallScheduler
import h.Hchat.hooks.core.FeatureContext
import h.Hchat.hooks.core.HookRegistry
import h.Hchat.hooks.core.LiveHookFeature
import h.Hchat.preferences.HchatStorage
import h.Hchat.utils.HLog
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.FindMethod
import org.luckypray.dexkit.query.matchers.MethodMatcher
import java.lang.reflect.Method
import java.lang.reflect.Modifier

class TypingReportBlockFeature : LiveHookFeature(
    TypingReportBlockSettings.PREFS_NAME,
    TypingReportBlockSettings.KEY_ENABLE
) {
    private var hooker: TypingReportBlockHooker? = null

    override fun featureId(): String = ID

    override fun name(): String = "拦截正在输入上报"

    override fun onFeatureInit(context: FeatureContext) {
        registerSettingsProvider(TypingReportBlockSettingsProvider())
        subscribe(Events.DexReady::class.java) {
            if (isEnabled(context.hostContext())) scheduleInstall(context)
        }
    }

    override fun enabled(context: FeatureContext): Boolean = isEnabled(context.hostContext())

    override fun installHooks(context: FeatureContext): Boolean {
        val current = TypingReportBlockHooker(context.hostContext(), context.hostClassLoader(), ::logFeatureError)
        hooker = current
        if (!current.install()) {
            scheduleInstall(context)
        }
        return true
    }

    override fun onHooksDisabled(context: FeatureContext) {
        DexInstallScheduler.cancel(ID)
        hooker = null
    }

    private fun scheduleInstall(context: FeatureContext) {
        DexInstallScheduler.schedule(ID, name()) {
            if (!isEnabled(context.hostContext())) return@schedule true
            hooker?.install(context.dexKitBridge()) == true
        }
    }

    private fun logFeatureError(message: String, throwable: Throwable?) {
        logError(message, throwable)
    }

    companion object {
        const val ID = "block_typing_report"

        fun isEnabled(context: Context): Boolean = HchatStorage.preferences(context, TypingReportBlockSettings.PREFS_NAME)
            .getBoolean(TypingReportBlockSettings.KEY_ENABLE, TypingReportBlockSettings.DEFAULT_ENABLE)

        fun installCached(context: Context, loader: ClassLoader): Boolean =
            TypingReportBlockHooker(context, loader) { message, error -> HLog.e("[Hchat:$ID] $message", error) }.install()
    }
}

private class TypingReportBlockHooker(
    private val context: Context,
    private val loader: ClassLoader,
    private val logger: (String, Throwable?) -> Unit
) {
    private val methodPrefs = DexMethodCache.prefs(
        context,
        "Hchat_block_typing_report_method_cache"
    )

    @Volatile
    private var installed = false

    @Synchronized
    fun install(bridge: DexKitBridge? = null): Boolean {
        if (installed) return true
        val method = locateSendTypingMethod(bridge) ?: return false
        return runCatching {
            HookRegistry.get().intercept(method, TypingReportBlockFeature.ID) { chain ->
                if (TypingReportBlockFeature.isEnabled(context)) null else chain.proceed()
            }
            installed = true
            true
        }.getOrElse {
            logger("正在输入上报 Hook 安装失败: ${method.toGenericString()}", it)
            false
        }
    }

    private fun locateSendTypingMethod(bridge: DexKitBridge?): Method? {
        val cacheKey = methodCacheKey()
        val cached = DexMethodCache.loadCrossProcess(methodPrefs, cacheKey, loader, CACHE_SEND_TYPING_METHOD)
        if (cached != null && isSendTypingMethod(cached)) return cached
        if (bridge == null) return null

        val candidates = runCatching {
            bridge.findMethod(
                FindMethod().apply {
                    matcher(
                        MethodMatcher().apply {
                            usingEqStrings(SIGNALLING_TAG, DIRECT_SEND_NULL_CONTEXT_LOG)
                        }
                    )
                }
            ).mapNotNull { data ->
                runCatching { data.getMethodInstance(loader) }.getOrNull()
            }.filter(::isSendTypingMethod)
                .distinctBy { it.toGenericString() }
        }.getOrElse {
            logger("定位正在输入上报方法失败", it)
            emptyList()
        }

        val method = candidates.singleOrNull()
        if (method != null) {
            DexMethodCache.save(methodPrefs, cacheKey, CACHE_SEND_TYPING_METHOD, method)
        } else {
            DexMethodCache.clear(methodPrefs, cacheKey, CACHE_SEND_TYPING_METHOD)
            if (candidates.size > 1) {
                logger("正在输入上报方法定位结果不唯一: ${candidates.joinToString { it.toGenericString() }}", null)
            }
        }
        return method
    }

    private fun isSendTypingMethod(method: Method): Boolean {
        val parameterTypes = method.parameterTypes
        return method.declaringClass.name.startsWith(CHATTING_COMPONENT_PREFIX) &&
            method.returnType == Void.TYPE &&
            parameterTypes.size == 1 &&
            parameterTypes[0] == Integer.TYPE &&
            !Modifier.isStatic(method.modifiers) &&
            !Modifier.isAbstract(method.modifiers)
    }

    private fun methodCacheKey(): String {
        return DexMethodCache.runtimeKey(context, loader)
            .takeIf { it.isNotBlank() }
            ?.let { "$it|$CACHE_SCHEMA" }
            .orEmpty()
    }

    private companion object {
        const val CACHE_SCHEMA = "block_typing_report_v1_direct_send"
        const val CACHE_SEND_TYPING_METHOD = "send_typing_method"
        const val CHATTING_COMPONENT_PREFIX = "com.tencent.mm.ui.chatting.component."
        const val SIGNALLING_TAG = "MicroMsg.SignallingComponent"
        const val DIRECT_SEND_NULL_CONTEXT_LOG = "[doDirectSend] mChattingContext is null!"
    }
}
