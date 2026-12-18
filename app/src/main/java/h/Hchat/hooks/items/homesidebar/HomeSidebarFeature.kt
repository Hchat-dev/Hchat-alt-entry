package h.Hchat.hooks.items.homesidebar

import android.app.Activity
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import de.robv.android.xposed.XC_MethodHook
import h.Hchat.hooks.core.BaseFeature
import h.Hchat.hooks.core.FeatureContext
import h.Hchat.hooks.core.HookRegistry
import h.Hchat.utils.KavaReflector
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import kotlin.math.abs

/**
 * 主页侧滑栏：在 LauncherUI 的 decorView 上挂一层 84% 宽的抽屉面板。
 *
 * 只 Hook 生命周期和触摸事件，不消费微信主页原有点击手势；面板随 LauncherUI 暂停收起。
 */
class HomeSidebarFeature : BaseFeature() {
    override fun featureId(): String = ID

    override fun name(): String = "主页侧滑栏"

    override fun onFeatureInit(context: FeatureContext) {
        registerSettingsProvider(HomeSidebarSettingsProvider())
    }

    override fun onFeatureInstall(context: FeatureContext) {
        val loadPackageParam = context.loadPackageParam()
        val packageName = loadPackageParam.packageName ?: return
        if (!packageName.startsWith(WECHAT_PACKAGE_PREFIX)) return
        if (loadPackageParam.processName != null && loadPackageParam.processName != packageName) return

        SidebarPrefs.init(context.hostContext())
        val hooks = Runtime.install(
            launcherClassName = LAUNCHER,
            classLoader = context.hostClassLoader()
        )
        if (hooks == 0) {
            logError("主页侧滑栏 Hook 一个都没有安装", null)
        }
    }

    companion object {
        const val ID = "home_sidebar"
        const val LAUNCHER = "com.tencent.mm.ui.LauncherUI"
        private const val WECHAT_PACKAGE_PREFIX = "com.tencent.mm"

        @JvmStatic
        fun previewFrom(activity: Activity) {
            Runtime.previewFrom(activity)
        }
    }

    private object Runtime {
        private const val TAG = "home-sidebar"
        private const val TAG_VIEW = "hchat_home_sidebar"
        private const val MIN_DX_EDGE_DP = 34f
        private const val TRIGGER_X_DP = 80f
        private const val EDGE_EXCLUSION_DP = 24f

        @Volatile
        private var panel: WeakReference<HomeSidebarPanel>? = null

        @Volatile
        private var launcherRef: WeakReference<Activity>? = null

        private var downX = 0f
        private var downY = 0f
        private var tracking = false
        private var fired = false

        fun install(launcherClassName: String, classLoader: ClassLoader?): Int {
            val launcher = KavaReflector.loadClass(launcherClassName, classLoader) ?: return 0
            var hooks = 0

            hooks += hook(launcher, "onCreate", listOf(Bundle::class.java), object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val act = param.thisObject as? Activity ?: return
                    for (delay in longArrayOf(200L, 700L)) {
                        act.window?.decorView?.postDelayed({
                            runCatching { attach(act, launcherClassName) }
                                .onFailure { SidebarLog.w("$TAG: attach 失败 ${it.javaClass.simpleName}: ${it.message}") }
                        }, delay)
                    }
                }
            })
            hooks += hook(launcher, "onResume", emptyList(), object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    val act = param.thisObject as? Activity ?: return
                    act.window?.decorView?.post {
                        runCatching { attach(act, launcherClassName) }
                            .onFailure { SidebarLog.w("$TAG: attach 失败 ${it.javaClass.simpleName}: ${it.message}") }
                    }
                }
            })
            hooks += hook(launcher, "onPause", emptyList(), object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (SidebarImageStore.isPending) return
                    panel?.get()?.takeIf { it.isOpen }?.hide()
                }
            })

            hooks += hook(
                Activity::class.java,
                "onActivityResult",
                listOf(Integer.TYPE, Integer.TYPE, Intent::class.java),
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val act = param.thisObject as? Activity ?: return
                        if (act.javaClass.name != launcherClassName) return
                        val requestCode = param.args?.getOrNull(0) as? Int ?: return
                        if (requestCode != SidebarImageStore.REQ_PICK) return
                        val cardId = SidebarImageStore.consumePending() ?: return
                        val data = param.args.getOrNull(2) as? Intent
                        val path = SidebarImageStore.handleResult(act, data)
                        if (path == null) {
                            SidebarLog.i("$TAG: 图片未导入（用户取消或读取失败）")
                            return
                        }
                        val current = panel?.get() ?: return
                        act.runOnUiThread { current.onImagePicked(cardId, path) }
                        SidebarLog.i("$TAG: 图片卡已更新 $cardId")
                    }
                }
            )

            hooks += hook(
                Activity::class.java,
                "dispatchTouchEvent",
                listOf(MotionEvent::class.java),
                object : XC_MethodHook() {
                    override fun beforeHookedMethod(param: MethodHookParam) {
                        val act = param.thisObject as? Activity ?: return
                        if (act.javaClass.name != launcherClassName) return
                        val event = param.args?.getOrNull(0) as? MotionEvent ?: return
                        runCatching { onTouch(act, event, launcherClassName) }
                    }
                }
            )

            val keyHook = object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val event = param.args?.getOrNull(0) as? KeyEvent ?: return
                    val current = panel?.get() ?: return
                    if (current.isOpen && (
                            event.keyCode == KeyEvent.KEYCODE_BACK ||
                                event.keyCode == KeyEvent.KEYCODE_ESCAPE
                            )
                    ) {
                        if (event.action == KeyEvent.ACTION_UP) current.hide()
                        param.result = true
                    }
                }
            }
            hooks += hookDispatchKeyEvent(launcher, keyHook)

            hooks += hook(launcher, "onBackPressed", emptyList(), object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val current = panel?.get() ?: return
                    if (current.isOpen) {
                        current.hide()
                        param.result = null
                    }
                }
            })

            if (hooks > 0) SidebarLog.i("$TAG: 就位（$hooks 个锚点）")
            return hooks
        }

        private fun hook(
            target: Class<*>,
            methodName: String,
            parameterTypes: List<Class<*>>,
            callback: XC_MethodHook
        ): Int {
            val method = findMethod(target, methodName, *parameterTypes.toTypedArray()) ?: return 0
            return runCatching {
                HookRegistry.get().hook(method, callback)
                1
            }.getOrDefault(0)
        }

        private fun findMethod(
            target: Class<*>,
            methodName: String,
            vararg parameterTypes: Class<*>
        ): Method? {
            return KavaReflector.findMethod(target, methodName, *parameterTypes)
                ?: runCatching { target.getDeclaredMethod(methodName, *parameterTypes) }.getOrNull()
                ?: runCatching { target.getMethod(methodName, *parameterTypes) }.getOrNull()
        }

        private fun hookDispatchKeyEvent(launcher: Class<*>, hook: XC_MethodHook): Int {
            var current: Class<*>? = launcher
            var guard = 0
            while (current != null && guard++ < 5) {
                val method = runCatching {
                    current.declaredMethods.firstOrNull { it.name == "dispatchKeyEvent" }
                }.getOrNull()
                if (method != null) {
                    return runCatching {
                        HookRegistry.get().hook(method, hook)
                        1
                    }.getOrDefault(0)
                }
                current = current.superclass
            }
            return 0
        }

        private fun attach(act: Activity, launcherClassName: String) {
            if (!isEnabled()) {
                panel?.get()?.let { if (it.isOpen) it.hide() }
                return
            }
            if (act.javaClass.name != launcherClassName) return
            launcherRef = WeakReference(act)
            keepEdgeForSwipe(act)
            val decor = act.window?.decorView as? ViewGroup ?: return
            val existing = decor.findViewWithTag<HomeSidebarPanel>(TAG_VIEW)
            if (existing != null) {
                panel = WeakReference(existing)
                return
            }
            val view = HomeSidebarPanel(act).apply { tag = TAG_VIEW }
            decor.addView(view)
            panel = WeakReference(view)
        }

        private fun keepEdgeForSwipe(act: Activity) {
            if (Build.VERSION.SDK_INT < 29) return
            runCatching {
                val decor = act.window?.decorView ?: return
                val dm = act.resources.displayMetrics
                val width = (EDGE_EXCLUSION_DP * dm.density).toInt().coerceAtLeast(1)
                val height = if (decor.height > 0) decor.height else dm.heightPixels
                decor.systemGestureExclusionRects = listOf(android.graphics.Rect(0, 0, width, height))
            }.onFailure {
                SidebarLog.w("$TAG: 设置手势排除区失败 ${it.javaClass.simpleName}")
            }
        }

        fun previewFrom(act: Activity) {
            val launcher = launcherRef?.get()
            if (launcher != null && !launcher.isFinishing) {
                runCatching { act.finish() }
                launcher.window?.decorView?.postDelayed({
                    runCatching {
                        attach(launcher, launcher.javaClass.name)
                        panel?.get()?.show()
                    }
                }, 500L)
                return
            }
            attach(act, act.javaClass.name)
            panel?.get()?.show()
        }

        private fun onTouch(act: Activity, event: MotionEvent, launcherClassName: String) {
            val open = panel?.get()?.isOpen == true
            val density = act.resources.displayMetrics.density
            val edgePx = TRIGGER_X_DP * density
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = event.rawX
                    downY = event.rawY
                    fired = false
                    tracking = !open && downX <= edgePx
                }
                MotionEvent.ACTION_MOVE -> {
                    if (!tracking || fired) return
                    val dx = event.rawX - downX
                    val dy = event.rawY - downY
                    val slop = MIN_DX_EDGE_DP * density
                    if (dx > slop && dx > abs(dy) * 1.8f) {
                        fired = true
                        tracking = false
                        SidebarLog.i("$TAG: 横滑命中，打开面板")
                        runCatching {
                            attach(act, launcherClassName)
                            panel?.get()?.show()
                        }.onFailure {
                            SidebarLog.w("$TAG: 打开面板异常 ${it.javaClass.simpleName}: ${it.message}")
                        }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    tracking = false
                    fired = false
                }
            }
        }

        private fun isEnabled(): Boolean =
            SidebarPrefs.getBool(SidebarPrefs.KEY_ENABLE, SidebarPrefs.DEFAULT_ENABLE)
    }
}
