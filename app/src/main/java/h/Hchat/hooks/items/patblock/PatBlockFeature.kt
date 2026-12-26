package h.Hchat.hooks.items.patblock

import android.content.Context
import android.view.View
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

class PatBlockFeature : LiveHookFeature(PatBlockSettings.PREFS_NAME, PatBlockSettings.KEY_ENABLE) {
    private var hooker: PatBlockHooker? = null

    override fun featureId(): String = ID

    override fun name(): String = "禁止拍一拍"

    override fun onFeatureInit(context: FeatureContext) {
        registerSettingsProvider(PatBlockSettingsProvider())
        subscribe(Events.DexReady::class.java) {
            if (isEnabled(context.hostContext())) scheduleInstall(context)
        }
    }

    override fun enabled(context: FeatureContext): Boolean = isEnabled(context.hostContext())

    override fun installHooks(context: FeatureContext): Boolean {
        val current = PatBlockHooker(context.hostContext(), context.hostClassLoader(), ::logFeatureError)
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
        const val ID = "disable_pat"

        fun isEnabled(context: Context): Boolean = HchatStorage.preferences(context, PatBlockSettings.PREFS_NAME)
            .getBoolean(PatBlockSettings.KEY_ENABLE, PatBlockSettings.DEFAULT_ENABLE)

        fun installCached(context: Context, loader: ClassLoader): Boolean =
            PatBlockHooker(context, loader) { message, error -> HLog.e("[Hchat:$ID] $message", error) }.install()
    }
}

private class PatBlockHooker(
    private val context: Context,
    private val loader: ClassLoader,
    private val logger: (String, Throwable?) -> Unit
) {
    private val methodPrefs = DexMethodCache.prefs(
        context,
        "Hchat_disable_pat_method_cache"
    )

    @Volatile
    private var installed = false

    @Synchronized
    fun install(bridge: DexKitBridge? = null): Boolean {
        if (installed) return true
        val method = locateAvatarDoubleClickMethod(bridge) ?: return false
        return runCatching {
            HookRegistry.get().intercept(method, PatBlockFeature.ID) { chain ->
                if (PatBlockFeature.isEnabled(context)) true else chain.proceed()
            }
            installed = true
            true
        }.getOrElse {
            logger("禁止拍一拍 Hook 安装失败: ${method.toGenericString()}", it)
            false
        }
    }

    private fun locateAvatarDoubleClickMethod(bridge: DexKitBridge?): Method? {
        val cacheKey = methodCacheKey()
        val cached = DexMethodCache.loadCrossProcess(methodPrefs, cacheKey, loader, CACHE_AVATAR_DOUBLE_CLICK)
        if (cached != null && isAvatarDoubleClickMethod(cached)) return cached
        if (bridge == null) return null

        val candidates = runCatching {
            bridge.findMethod(
                FindMethod().apply {
                    matcher(
                        MethodMatcher().apply {
                            usingEqStrings(
                                DOUBLE_CLICK_LOG_TAG,
                                DOUBLE_CLICK_NULL_TAG_LOG,
                                DOUBLE_CLICK_USER_LOG
                            )
                        }
                    )
                }
            ).mapNotNull { data ->
                runCatching { data.getMethodInstance(loader) }.getOrNull()
            }.filter(::isAvatarDoubleClickMethod)
                .distinctBy { it.toGenericString() }
        }.getOrElse {
            logger("定位聊天头像双击入口失败", it)
            emptyList()
        }

        val method = candidates.singleOrNull()
        if (method != null) {
            DexMethodCache.save(methodPrefs, cacheKey, CACHE_AVATAR_DOUBLE_CLICK, method)
        } else {
            DexMethodCache.clear(methodPrefs, cacheKey, CACHE_AVATAR_DOUBLE_CLICK)
            if (candidates.size > 1) {
                logger("聊天头像双击入口定位结果不唯一: ${candidates.joinToString { it.toGenericString() }}", null)
            }
        }
        return method
    }

    private fun isAvatarDoubleClickMethod(method: Method): Boolean {
        val parameterTypes = method.parameterTypes
        return method.declaringClass.name.startsWith(CHATTING_CLASS_PREFIX) &&
            method.returnType == java.lang.Boolean.TYPE &&
            parameterTypes.size == 1 &&
            parameterTypes[0] == View::class.java &&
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
        const val CACHE_SCHEMA = "disable_pat_v1_avatar_double_click"
        const val CACHE_AVATAR_DOUBLE_CLICK = "avatar_double_click_method"
        const val CHATTING_CLASS_PREFIX = "com.tencent.mm.ui.chatting."
        const val DOUBLE_CLICK_LOG_TAG = "MicroMsg.AvatarDoubleClickListener"
        const val DOUBLE_CLICK_NULL_TAG_LOG = "onDoubleClick tag null"
        const val DOUBLE_CLICK_USER_LOG = "onDoubleClick: %s"
    }
}
