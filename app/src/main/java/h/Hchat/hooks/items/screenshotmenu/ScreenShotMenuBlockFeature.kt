package h.Hchat.hooks.items.screenshotmenu

import android.app.Activity
import de.robv.android.xposed.XC_MethodHook
import h.Hchat.hooks.core.BaseFeature
import h.Hchat.hooks.core.FeatureContext
import h.Hchat.hooks.core.HookRegistry
import h.Hchat.utils.KavaReflector
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 屏蔽截图悬浮菜单（微信 8.0.81）。
 * 只拦截 ScreenShotActionOverlay.c(Activity)，不触碰截图保存、通知和相册链路。
 */
class ScreenShotMenuBlockFeature : BaseFeature() {
    override fun featureId(): String = ID

    override fun name(): String = "屏蔽截图悬浮菜单"

    override fun onFeatureInit(context: FeatureContext) {
        registerSettingsProvider(ScreenShotMenuBlockSettingsProvider())
    }

    override fun onFeatureInstall(context: FeatureContext) {
        val packageName = context.loadPackageParam().packageName ?: return
        if (!packageName.startsWith("com.tencent.mm")) return
        val processName = context.loadPackageParam().processName
        if (processName != null && processName != packageName) return

        val prefs = ScreenShotMenuBlockSettings.preferences(context.hostContext())
        val overlay = KavaReflector.loadClass(OVERLAY_CLASS, context.hostClassLoader())
        if (overlay == null) {
            logError("未找到 $OVERLAY_CLASS", null)
            return
        }
        val method = runCatching {
            overlay.declaredMethods.firstOrNull {
                it.name == "c" && it.parameterTypes.size == 1 &&
                    it.parameterTypes[0] == Activity::class.java
            } ?: overlay.methods.firstOrNull {
                it.name == "c" && it.parameterTypes.size == 1 &&
                    it.parameterTypes[0] == Activity::class.java
            }
        }.getOrNull()
        if (method == null) {
            logError("$OVERLAY_CLASS#c(Activity) 未命中", null)
            return
        }
        val logged = AtomicBoolean(false)
        runCatching {
            HookRegistry.get().hook(method, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!prefs.getBoolean(
                            ScreenShotMenuBlockSettings.KEY_ENABLE,
                            ScreenShotMenuBlockSettings.DEFAULT_ENABLE
                        )
                    ) return
                    param.result = null
                    if (logged.compareAndSet(false, true)) {
                        android.util.Log.i(
                            "Hchat:ScreenShotMenuBlock",
                            "blocked overlay ${method.declaringClass.name}#${method.name}"
                        )
                    }
                }
            })
        }.onFailure { logError("$OVERLAY_CLASS#${method.name} 挂钩失败", it) }
    }

    companion object {
        const val ID = "screenshot_menu_block"
        private const val OVERLAY_CLASS =
            "com.tencent.mm.ui.screenshot.action.ScreenShotActionOverlay"
    }
}
