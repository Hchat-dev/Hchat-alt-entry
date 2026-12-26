package h.Hchat.hooks.items.fakescancamera

import android.app.Activity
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

class FakeScanCameraFeature : LiveHookFeature(
    FakeScanCameraSettings.PREFS_NAME,
    FakeScanCameraSettings.KEY_ENABLE
) {
    private var hooker: FakeScanCameraHooker? = null

    override fun featureId(): String = ID

    override fun name(): String = "模拟相机扫码"

    override fun onFeatureInit(context: FeatureContext) {
        registerSettingsProvider(FakeScanCameraSettingsProvider())
        subscribe(Events.DexReady::class.java) {
            if (isEnabled(context.hostContext())) scheduleInstall(context)
        }
    }

    override fun enabled(context: FeatureContext): Boolean = isEnabled(context.hostContext())

    override fun installHooks(context: FeatureContext): Boolean {
        val current = FakeScanCameraHooker(context.hostContext(), context.hostClassLoader())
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
        DexInstallScheduler.schedule(ID, name(), priority = -100) {
            if (!isEnabled(context.hostContext())) return@schedule true
            hooker?.install(context.dexKitBridge()) == true
        }
    }

    companion object {
        const val ID = "fake_scan_camera"

        fun isEnabled(context: Context): Boolean = HchatStorage.preferences(context, FakeScanCameraSettings.PREFS_NAME)
            .getBoolean(FakeScanCameraSettings.KEY_ENABLE, FakeScanCameraSettings.DEFAULT_ENABLE)

        fun installCached(context: Context, loader: ClassLoader): Boolean = FakeScanCameraHooker(context, loader).install()
    }
}

private class FakeScanCameraHooker(
    private val context: Context,
    private val loader: ClassLoader
) {
    private val methodPrefs = DexMethodCache.prefs(context, "Hchat_fake_scan_camera_method_cache")

    @Volatile
    private var qbarStringHandlerInstalled = false

    @Synchronized
    fun install(bridge: DexKitBridge? = null): Boolean {
        if (qbarStringHandlerInstalled) return true
        var installedAny = false
        locateQBarStringHandlerMethods(bridge).forEach { method ->
            try {
                val index = if (method.parameterCount == 16) 3 else 2
                HookRegistry.get().intercept(method, FakeScanCameraFeature.ID) { chain ->
                    if (!FakeScanCameraFeature.isEnabled(context)) return@intercept chain.proceed()
                    val source = chain.getArg(index) as? Number ?: return@intercept chain.proceed()
                    val scene = chain.getArg(index + 1) as? Number ?: return@intercept chain.proceed()
                    if (!isAlbumOrLongPressScene(source.toInt(), scene.toInt())) return@intercept chain.proceed()
                    val changed = chain.args.toTypedArray()
                    changed[index] = 0
                    changed[index + 1] = 4
                    chain.proceed(changed)
                }
                qbarStringHandlerInstalled = true
                installedAny = true
            } catch (e: Throwable) {
                HLog.e("$TAG 安装 QBarStringHandler Hook 失败: ${e.message}", e)
            }
        }
        return installedAny || qbarStringHandlerInstalled
    }

    private fun isAlbumOrLongPressScene(source: Int, scene: Int): Boolean {
        return when {
            source == 1 && scene == 34 -> true
            source == 4 && scene == 37 -> true
            else -> false
        }
    }

    private fun locateQBarStringHandlerMethods(bridge: DexKitBridge?): List<Method> {
        val methodCacheKey = methodCacheKey()
        DexMethodCache.loadListCrossProcess(methodPrefs, methodCacheKey, loader, CACHE_QBAR_STRING_HANDLER_METHODS)
            .filter { isQBarStringHandlerMethod(it) }
            .takeIf { it.isNotEmpty() }
            ?.let { return it }
        if (bridge == null) return emptyList()
        val methods = findMethodsByExactStrings(bridge, "MicroMsg.QBarStringHandler", "key_offline_scan_show_tips")
            .filter { isQBarStringHandlerMethod(it) }
            .distinctBy { it.toGenericString() }
        if (methods.isNotEmpty()) {
            DexMethodCache.saveList(methodPrefs, methodCacheKey, CACHE_QBAR_STRING_HANDLER_METHODS, methods)
        } else {
            DexMethodCache.clear(methodPrefs, methodCacheKey, CACHE_QBAR_STRING_HANDLER_METHODS)
        }
        return methods
    }

    private fun methodCacheKey(): String {
        return DexMethodCache.runtimeKey(context, loader)
            .takeIf { it.isNotBlank() }
            ?.let { "$it|$CACHE_SCHEMA" }
            .orEmpty()
    }

    private fun findMethodsByExactStrings(bridge: DexKitBridge, vararg strings: String): List<Method> {
        return runCatching {
            bridge.findMethod(
                FindMethod().apply {
                    matcher(
                        MethodMatcher().apply {
                            usingEqStrings(*strings)
                        }
                    )
                }
            ).mapNotNull { it.getMethodInstance(loader) }
        }.getOrElse {
            HLog.e("$TAG 精确定位 QBarStringHandler 失败(${strings.joinToString()}): ${it.message}", it)
            emptyList()
        }
    }

    private fun isQBarStringHandlerMethod(method: Method): Boolean {
        val types = method.parameterTypes
        return method.returnType == java.lang.Void.TYPE &&
            (types.size == 15 || types.size == 16) &&
            Activity::class.java.isAssignableFrom(types[0]) &&
            types[1] == String::class.java
    }

    companion object {
        private const val TAG = "[Hchat:FakeScanCamera]"
        private const val CACHE_SCHEMA = "fake_scan_camera_v5_eq_qbar_only"
        private const val CACHE_QBAR_STRING_HANDLER_METHODS = "qbar_string_handler_methods"
    }
}
