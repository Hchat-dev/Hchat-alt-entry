package h.Hchat.hooks.items.fakevoiceduration

import android.content.Context
import h.Hchat.dexkit.DexMethodCache
import h.Hchat.event.Events
import h.Hchat.hooks.core.DexInstallScheduler
import h.Hchat.hooks.core.FeatureContext
import h.Hchat.hooks.core.HookRegistry
import h.Hchat.hooks.core.LiveHookFeature
import h.Hchat.preferences.HchatStorage
import h.Hchat.utils.HLog
import h.Hchat.utils.KavaReflector
import org.luckypray.dexkit.DexKitBridge
import org.luckypray.dexkit.query.FindMethod
import org.luckypray.dexkit.query.matchers.MethodMatcher
import java.lang.reflect.Method

class FakeVoiceDurationFeature : LiveHookFeature(
    FakeVoiceDurationSettings.PREFS_NAME,
    FakeVoiceDurationSettings.KEY_ENABLE
) {
    private var runtime: FakeVoiceDurationRuntime? = null

    override fun featureId(): String = ID

    override fun name(): String = "伪造语音时长"

    override fun onFeatureInit(context: FeatureContext) {
        registerSettingsProvider(FakeVoiceDurationSettingsProvider())
        subscribe(Events.DexReady::class.java) {
            if (isEnabled(context.hostContext())) scheduleInstall(context)
        }
    }

    override fun enabled(context: FeatureContext): Boolean = isEnabled(context.hostContext())

    override fun installHooks(context: FeatureContext): Boolean {
        val current = FakeVoiceDurationRuntime(context.hostContext(), context.hostClassLoader(), ::logFeatureError)
        runtime = current
        if (!current.install()) {
            scheduleInstall(context)
        }
        return true
    }

    override fun onHooksDisabled(context: FeatureContext) {
        DexInstallScheduler.cancel(ID)
        runtime = null
    }

    private fun scheduleInstall(context: FeatureContext) {
        DexInstallScheduler.schedule(ID, name(), stage = DexInstallScheduler.Stage.BRIDGE) {
            if (!isEnabled(context.hostContext())) return@schedule true
            runtime?.install(context.dexKitBridge()) == true
        }
    }

    private fun logFeatureError(message: String, throwable: Throwable?) {
        logError(message, throwable)
    }

    companion object {
        const val ID = "fake_voice_duration"

        @JvmStatic
        fun isEnabled(context: Context?): Boolean {
            if (context == null) return false
            val sp = HchatStorage.preferences(context, FakeVoiceDurationSettings.PREFS_NAME)
            return sp.getBoolean(
                FakeVoiceDurationSettings.KEY_ENABLE,
                FakeVoiceDurationSettings.DEFAULT_ENABLE
            )
        }

        @JvmStatic
        fun installCached(context: Context, loader: ClassLoader): Boolean =
            FakeVoiceDurationRuntime(context, loader) { msg, err -> HLog.e("[Hchat:$ID] $msg", err) }.install()

        @JvmStatic
        fun durationMillis(context: Context?): Int {
            if (context == null) return FakeVoiceDurationSettings.DEFAULT_DURATION_SECONDS * 1000
            val sp = HchatStorage.preferences(context, FakeVoiceDurationSettings.PREFS_NAME)
            val seconds = sp.getInt(
                FakeVoiceDurationSettings.KEY_DURATION_SECONDS,
                FakeVoiceDurationSettings.DEFAULT_DURATION_SECONDS
            ).coerceIn(
                FakeVoiceDurationSettings.MIN_DURATION_SECONDS,
                FakeVoiceDurationSettings.MAX_DURATION_SECONDS
            )
            return seconds * 1000
        }
    }
}

private class FakeVoiceDurationRuntime(
    private val hostContext: Context,
    private val hostClassLoader: ClassLoader,
    private val logger: (String, Throwable?) -> Unit
) {
    private val methodPrefs = DexMethodCache.prefs(
        hostContext,
        "Hchat_fake_voice_duration_recorder_method_cache"
    )
    @Volatile private var installed = false

    @Synchronized
    fun install(bridge: DexKitBridge? = null): Boolean {
        if (installed) return true
        return runCatching {
            val method = locateRecorderDurationMethod(bridge) ?: return false
            HookRegistry.get().intercept(method, "fake_voice_duration.recorder_duration") { chain ->
                val replacement = runCatching {
                    if (FakeVoiceDurationFeature.isEnabled(hostContext)) {
                        FakeVoiceDurationFeature.durationMillis(hostContext).toLong()
                    } else null
                }.onFailure { HLog.e("伪造语音时长前置回调失败", it) }.getOrNull()
                replacement ?: chain.proceed()
            }
            installed = true
            true
        }.getOrElse {
            logger("伪造语音时长录音长度Hook失败", it)
            false
        }
    }

    private fun locateRecorderDurationMethod(bridge: DexKitBridge?): Method? {
        val runtimeKey = methodCacheKey()
        DexMethodCache.load(
            methodPrefs,
            runtimeKey,
            hostClassLoader,
            CACHE_RECORDER_DURATION
        )?.takeIf { isRecorderDurationMethod(it) }?.let { return it }
        if (bridge == null) return null

        val candidates = runCatching {
            bridge.findMethod(
                FindMethod().apply {
                    matcher(
                        MethodMatcher().apply {
                            usingEqStrings(RECORDER_LOG_TAG, STOP_SUCCESS_LOG)
                        }
                    )
                }
            ).mapNotNull { data ->
                runCatching { data.getMethodInstance(hostClassLoader).declaringClass }.getOrNull()
            }.distinctBy { it.name }
                .flatMap { KavaReflector.declaredMethods(it) }
                .filter { isRecorderDurationMethod(it) }
                .distinctBy { it.toGenericString() }
        }.getOrElse {
            logger("伪造语音时长定位录音器失败", it)
            emptyList()
        }

        val method = candidates.singleOrNull()
        if (method != null) {
            DexMethodCache.save(methodPrefs, runtimeKey, CACHE_RECORDER_DURATION, method)
        } else {
            DexMethodCache.clear(methodPrefs, runtimeKey, CACHE_RECORDER_DURATION)
            if (candidates.size > 1) {
                logger("伪造语音时长录音长度方法候选不唯一: ${candidates.joinToString { it.toGenericString() }}", null)
            }
        }
        return method
    }

    private fun isRecorderDurationMethod(method: Method): Boolean {
        return !KavaReflector.isStatic(method) &&
            method.parameterCount == 0 &&
            method.returnType == java.lang.Long.TYPE
    }

    private fun methodCacheKey(): String {
        return DexMethodCache.runtimeKey(hostContext, hostClassLoader)
    }

    companion object {
        private const val CACHE_RECORDER_DURATION = "recorder_duration"
        private const val RECORDER_LOG_TAG = "MicroMsg.SceneVoice.Recorder"
        private const val STOP_SUCCESS_LOG = "Stop file success: "
    }
}
