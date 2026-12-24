package h.Hchat.hooks.items.hometopmenu

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.PopupWindow
import android.widget.TextView
import de.robv.android.xposed.XC_MethodHook
import h.Hchat.hooks.api.core.WeChatApis
import h.Hchat.hooks.core.BaseFeature
import h.Hchat.hooks.core.FeatureContext
import h.Hchat.hooks.core.HookRegistry
import h.Hchat.hooks.items.floatingchatfooter.PopupGlassStyle
import h.Hchat.hooks.items.floatingchatfooter.PopupMenuGlassSession
import h.Hchat.utils.KavaReflector
import java.util.Collections
import java.util.WeakHashMap

class HomeTopMenuFeature : BaseFeature() {
    private var runtime: HomeTopMenuRuntime? = null

    override fun featureId(): String = ID

    override fun name(): String = "主界面右上角菜单"

    override fun onFeatureInit(context: FeatureContext) {
        registerSettingsProvider(HomeTopMenuSettingsProvider())
    }

    override fun onFeatureInstall(context: FeatureContext) {
        val current = HomeTopMenuRuntime(context, ::logError)
        runtime = current
        current.install()
    }

    override fun onFeatureDestroy(context: FeatureContext) {
        runtime?.destroy()
        runtime = null
    }

    companion object {
        const val ID = HomeTopMenuSettings.FEATURE_ID
    }
}

private class HomeTopMenuRuntime(
    private val context: FeatureContext,
    private val logger: (String, Throwable?) -> Unit
) {
    private val appContext = context.hostContext().applicationContext ?: context.hostContext()
    private val prefs = HomeTopMenuSettings.preferences(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val hooks = ArrayList<XC_MethodHook.Unhook>()
    private val activeSessions = Collections.synchronizedMap(WeakHashMap<View, PopupMenuGlassSession>())

    @Volatile
    private var active = true

    @Volatile
    private var installed = false

    @Volatile
    private var currentConfig = HomeTopMenuSettings.read(prefs)

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (!active || !HomeTopMenuSettings.isPreferenceKey(key)) return@OnSharedPreferenceChangeListener
        val next = HomeTopMenuSettings.read(prefs)
        currentConfig = next
        val style = buildPopupStyle(next)
        mainHandler.post {
            val sessions = synchronized(activeSessions) { activeSessions.values.toList() }
            if (!next.enabled) {
                sessions.forEach(PopupMenuGlassSession::destroy)
                synchronized(activeSessions) { activeSessions.clear() }
            } else {
                sessions.forEach { it.updateStyle(style) }
            }
        }
    }

    init {
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
    }

    @Synchronized
    fun install() {
        if (!active || installed) return
        currentConfig = HomeTopMenuSettings.read(prefs)
        val showAtLocation = KavaReflector.findMethod(
            PopupWindow::class.java,
            "showAtLocation",
            View::class.java,
            Integer.TYPE,
            Integer.TYPE,
            Integer.TYPE
        )
        val showAsDropDown = KavaReflector.findMethod(
            PopupWindow::class.java,
            "showAsDropDown",
            View::class.java,
            Integer.TYPE,
            Integer.TYPE,
            Integer.TYPE
        )
        val callback = object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                if (!active || !currentConfig.enabled) return
                val popup = param.thisObject as? PopupWindow ?: return
                val anchor = param.args?.getOrNull(0) as? View
                scheduleInspect(popup, anchor)
            }
        }
        var ok = false
        if (showAtLocation != null) {
            runCatching {
                hooks.add(HookRegistry.get().hook(showAtLocation, callback))
                ok = true
            }.onFailure { logger("安装主界面菜单 showAtLocation Hook 失败", it) }
        }
        if (showAsDropDown != null) {
            runCatching {
                hooks.add(HookRegistry.get().hook(showAsDropDown, callback))
                ok = true
            }.onFailure { logger("安装主界面菜单 showAsDropDown Hook 失败", it) }
        }
        installed = ok
    }

    fun destroy() {
        active = false
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        synchronized(this) {
            hooks.forEach { HookRegistry.get().unhook(it) }
            hooks.clear()
            installed = false
        }
        mainHandler.post {
            val sessions = synchronized(activeSessions) {
                activeSessions.values.toList().also { activeSessions.clear() }
            }
            sessions.forEach(PopupMenuGlassSession::destroy)
        }
    }

    private fun scheduleInspect(popup: PopupWindow, anchor: View?) {
        val contentView = popup.contentView ?: return
        val runInspect = {
            if (active && currentConfig.enabled && popup.isShowing) {
                inspectAndStyle(popup, contentView, anchor, currentConfig)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runInspect()
            contentView.post(runInspect)
        } else {
            mainHandler.post(runInspect)
        }
    }

    private fun inspectAndStyle(
        popup: PopupWindow,
        contentView: View,
        anchor: View?,
        config: HomeTopMenuConfig
    ) {
        if (!contentView.isAttachedToWindow) return
        val style = buildPopupStyle(config)
        val existing = synchronized(activeSessions) { activeSessions[contentView] }
        if (existing != null && !existing.isDestroyed) {
            existing.updateStyle(style)
            return
        }

        val activity = anchor?.let { findActivity(it.context) }
            ?: findActivity(contentView.context)
            ?: WeChatApis.currentActivity()?.currentActivity()
            ?: return

        if (!isHomeTopRightMenuPopup(contentView, activity)) return

        val decorView = activity.window?.decorView ?: return
        val session = PopupMenuGlassSession(
            popup = popup,
            contentView = contentView,
            sourceDecorView = decorView,
            initialStyle = style,
            onDetached = {
                synchronized(activeSessions) { activeSessions.remove(contentView) }
            }
        )
        synchronized(activeSessions) { activeSessions[contentView] = session }
        session.attach()
    }

    private fun isHomeTopRightMenuPopup(contentView: View, activity: Activity): Boolean {
        val actName = activity.javaClass.name
        if (actName != "com.tencent.mm.ui.LauncherUI" && actName != "com.tencent.mm.ui.HomeUI") {
            return false
        }
        if (hasHchatTag(contentView)) return false
        val labels = ArrayList<String>(12)
        collectVisibleTextLabels(contentView, labels, limit = 20)
        if (labels.size < 2) return false
        val matched = labels.count { label ->
            val trimmed = label.trim()
            HOME_MENU_KEYWORDS.any { kw -> trimmed == kw || trimmed.startsWith(kw) }
        }
        return matched >= 2
    }

    private fun buildPopupStyle(config: HomeTopMenuConfig): PopupGlassStyle {
        return PopupGlassStyle(
            glassEnabled = config.glassEnabled,
            cornerRadiusDp = config.cornerRadius,
            blurRadiusDp = config.blurRadius,
            bgAlpha = config.bgAlpha,
            refractionDp = config.refraction,
            dispersion = config.dispersion,
            textColorSpec = config.textColor
        )
    }

    private fun hasHchatTag(view: View): Boolean {
        val tag = view.tag as? String
        if (tag != null && tag.startsWith("Hchat_")) return true
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                if (hasHchatTag(view.getChildAt(i))) return true
            }
        }
        return false
    }

    private fun collectVisibleTextLabels(view: View, out: MutableList<String>, limit: Int) {
        if (out.size >= limit) return
        if (view.visibility != View.VISIBLE) return
        if (view is TextView) {
            val text = view.text?.toString()?.trim().orEmpty()
            if (text.isNotEmpty() && text.length <= 16) {
                out.add(text)
            }
            return
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                collectVisibleTextLabels(view.getChildAt(i), out, limit)
                if (out.size >= limit) return
            }
        }
    }

    private fun findActivity(ctx: Context): Activity? {
        var current: Context? = ctx
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
    }

    companion object {
        private val HOME_MENU_KEYWORDS = setOf(
            "发起群聊",
            "添加朋友",
            "扫一扫",
            "收付款",
            "帮助与反馈",
            "Hchat"
        )
    }
}
