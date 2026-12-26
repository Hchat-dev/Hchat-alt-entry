package h.Hchat.hooks.items.homelistcard

import android.app.Activity
import android.app.Application
import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.AbsListView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.TextView
import de.robv.android.xposed.XC_MethodHook
import h.Hchat.hooks.api.core.WeChatApis
import h.Hchat.hooks.core.BaseFeature
import h.Hchat.hooks.core.FeatureContext
import h.Hchat.hooks.core.HookRegistry
import h.Hchat.hooks.items.floatingchatfooter.PopupGlassStyle
import h.Hchat.hooks.items.floatingchatfooter.PopupMenuGlassSession
import h.Hchat.ui.miuix.liquid.LiquidGlassCardDrawable
import h.Hchat.ui.miuix.liquid.LiquidGlassCardStyle
import h.Hchat.utils.KavaReflector
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.hypot
import kotlin.math.roundToInt

class HomeListCardFeature : BaseFeature() {
    private var runtime: HomeListCardRuntime? = null

    override fun featureId(): String = ID

    override fun name(): String = "主界面列表栏"

    override fun onFeatureInit(context: FeatureContext) {
        registerSettingsProvider(HomeListCardSettingsProvider())
    }

    override fun onFeatureInstall(context: FeatureContext) {
        val current = HomeListCardRuntime(context)
        runtime = current
        current.install()
    }

    override fun onFeatureDestroy(context: FeatureContext) {
        runtime?.destroy()
        runtime = null
    }

    companion object {
        const val ID = HomeListCardSettings.FEATURE_ID
    }
}

private class HomeListCardRuntime(
    private val context: FeatureContext
) {
    private val appContext = context.hostContext().applicationContext ?: context.hostContext()
    private val application = appContext as? Application
    private val prefs = HomeListCardSettings.preferences(appContext)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val controllers = WeakHashMap<Activity, LauncherListCardController>()
    private val contactControllers = WeakHashMap<Activity, ContactProfileCardController>()
    private val popupHooks = ArrayList<XC_MethodHook.Unhook>()
    private val activeMenuSessions = Collections.synchronizedMap(WeakHashMap<View, PopupMenuGlassSession>())

    @Volatile
    private var active = true

    @Volatile
    private var popupHooksInstalled = false

    @Volatile
    private var config = HomeListCardSettings.read(prefs)

    private val activityCallbacks = object : Application.ActivityLifecycleCallbacks {
        override fun onActivityResumed(activity: Activity) {
            if (!active) return
            val isLauncher = isLauncherActivity(activity)
            val isContact = !isLauncher && isContactProfileActivity(activity)
            if (!isLauncher && !isContact) return
            if (isContact && !activity.isFinishing && !activity.isDestroyed) {
                // Attach ContactProfileCardController synchronously on resume so its PreDraw hook
                // intercepts the very first layout frame before any native/clipped frame draws.
                syncContactProfileActivity(activity, config)
            }
            mainHandler.post {
                if (!active || activity.isFinishing || activity.isDestroyed) return@post
                if (isLauncher) {
                    syncActivity(activity, config)
                } else {
                    syncContactProfileActivity(activity, config)
                }
            }
        }

        override fun onActivityDestroyed(activity: Activity) {
            val isLauncher = isLauncherActivity(activity)
            val isContact = !isLauncher && isContactProfileActivity(activity)
            if (!isLauncher && !isContact) return
            mainHandler.post {
                if (isLauncher) {
                    controllers.remove(activity)?.destroy()
                } else {
                    contactControllers.remove(activity)?.destroy()
                }
            }
        }

        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    }

    private val prefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (!active) return@OnSharedPreferenceChangeListener
        val listChanged = HomeListCardSettings.isListPreferenceKey(key)
        val menuChanged = HomeListCardSettings.isMenuPreferenceKey(key)
        val contactChanged = HomeListCardSettings.isContactProfilePreferenceKey(key)
        if (!listChanged && !menuChanged && !contactChanged) return@OnSharedPreferenceChangeListener
        mainHandler.post {
            if (!active) return@post
            val next = HomeListCardSettings.read(prefs)
            config = next
            if (menuChanged) {
                val sessions = synchronized(activeMenuSessions) { activeMenuSessions.values.toList() }
                if (!next.menuEnabled) {
                    sessions.forEach(PopupMenuGlassSession::destroy)
                    synchronized(activeMenuSessions) { activeMenuSessions.clear() }
                } else {
                    val style = next.toMenuPopupStyle()
                    sessions.forEach { it.updateStyle(style) }
                }
            }
            if (listChanged) {
                val cur = WeChatApis.currentActivity()?.currentActivity()
                if (cur != null && isLauncherActivity(cur)) {
                    syncActivity(cur, next)
                }
                controllers.values.toList().forEach { it.updateConfig(next) }
                if (!next.enabled && !next.profileEnabled) {
                    controllers.values.toList().forEach(LauncherListCardController::destroy)
                    controllers.clear()
                }
            }
            if (contactChanged) {
                val cur = WeChatApis.currentActivity()?.currentActivity()
                if (cur != null && isContactProfileActivity(cur)) {
                    syncContactProfileActivity(cur, next)
                }
                contactControllers.values.toList().forEach { it.updateConfig(next) }
                if (!next.contactProfileEnabled) {
                    contactControllers.values.toList().forEach(ContactProfileCardController::destroy)
                    contactControllers.clear()
                }
            }
        }
    }

    fun install() {
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        application?.registerActivityLifecycleCallbacks(activityCallbacks)
        installListMenuPopupHooks()
        installMeProfileTouchHook()
        mainHandler.post {
            if (!active) return@post
            val cur = WeChatApis.currentActivity()?.currentActivity() ?: return@post
            if (isLauncherActivity(cur)) {
                syncActivity(cur, config)
            } else if (isContactProfileActivity(cur)) {
                syncContactProfileActivity(cur, config)
            }
        }
    }

    @Synchronized
    private fun installMeProfileTouchHook() {
        if (!active) return
        val dispatchMethod = KavaReflector.findMethod(
            Activity::class.java,
            "dispatchTouchEvent",
            MotionEvent::class.java
        ) ?: return
        runCatching {
            val unhook = HookRegistry.get().hook(dispatchMethod, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!active) return
                    val act = param.thisObject as? Activity ?: return
                    val ev = param.args?.getOrNull(0) as? MotionEvent ?: return
                    if (config.profileEnabled && isLauncherActivity(act)) {
                        controllers[act]?.onBeforeDispatchTouch(ev)
                    } else if (config.contactProfileEnabled && isContactProfileActivity(act)) {
                        contactControllers[act]?.onDispatchTouch(ev)
                    }
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    if (!active || !config.profileEnabled) return
                    val act = param.thisObject as? Activity ?: return
                    if (!isLauncherActivity(act)) return
                    val ev = param.args?.getOrNull(0) as? MotionEvent ?: return
                    controllers[act]?.onAfterDispatchTouch(ev)
                }
            })
            popupHooks.add(unhook)
        }
    }

    fun destroy() {
        active = false
        application?.unregisterActivityLifecycleCallbacks(activityCallbacks)
        prefs.unregisterOnSharedPreferenceChangeListener(prefListener)
        synchronized(this) {
            popupHooks.forEach { HookRegistry.get().unhook(it) }
            popupHooks.clear()
            popupHooksInstalled = false
        }
        mainHandler.post {
            controllers.values.toList().forEach(LauncherListCardController::destroy)
            controllers.clear()
            contactControllers.values.toList().forEach(ContactProfileCardController::destroy)
            contactControllers.clear()
            val sessions = synchronized(activeMenuSessions) {
                activeMenuSessions.values.toList().also { activeMenuSessions.clear() }
            }
            sessions.forEach(PopupMenuGlassSession::destroy)
        }
    }

    @Synchronized
    private fun installListMenuPopupHooks() {
        if (!active || popupHooksInstalled) return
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
                if (!active || !config.menuEnabled) return
                val popup = param.thisObject as? PopupWindow ?: return
                val anchor = param.args?.getOrNull(0) as? View
                scheduleInspectMenuPopup(popup, anchor)
            }
        }
        var ok = false
        if (showAtLocation != null) {
            runCatching {
                popupHooks.add(HookRegistry.get().hook(showAtLocation, callback))
                ok = true
            }
        }
        if (showAsDropDown != null) {
            runCatching {
                popupHooks.add(HookRegistry.get().hook(showAsDropDown, callback))
                ok = true
            }
        }
        popupHooksInstalled = ok
    }

    private fun scheduleInspectMenuPopup(popup: PopupWindow, anchor: View?) {
        val contentView = popup.contentView ?: return
        val runInspect = {
            if (active && config.menuEnabled && popup.isShowing) {
                inspectAndStyleListMenuPopup(popup, contentView, anchor, config)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runInspect()
            contentView.post(runInspect)
        } else {
            mainHandler.post(runInspect)
        }
    }

    private fun inspectAndStyleListMenuPopup(
        popup: PopupWindow,
        contentView: View,
        anchor: View?,
        cfg: HomeListCardConfig
    ) {
        if (!contentView.isAttachedToWindow) return
        val style = cfg.toMenuPopupStyle()
        val existing = synchronized(activeMenuSessions) { activeMenuSessions[contentView] }
        if (existing != null && !existing.isDestroyed) {
            existing.updateStyle(style)
            return
        }
        val activity = anchor?.let { findActivity(it.context) }
            ?: findActivity(contentView.context)
            ?: WeChatApis.currentActivity()?.currentActivity()
            ?: return
        if (!isLauncherActivity(activity)) return
        if (!isHomeListLongPressMenuPopup(contentView)) return

        val decorView = activity.window?.decorView ?: return
        val session = PopupMenuGlassSession(
            popup = popup,
            contentView = contentView,
            sourceDecorView = decorView,
            initialStyle = style,
            onDetached = {
                synchronized(activeMenuSessions) { activeMenuSessions.remove(contentView) }
            }
        )
        synchronized(activeMenuSessions) { activeMenuSessions[contentView] = session }
        session.attach()
    }

    private fun isHomeListLongPressMenuPopup(contentView: View): Boolean {
        if (hasHchatTag(contentView)) return false
        val labels = ArrayList<String>(12)
        collectPopupLabels(contentView, labels, limit = 20)
        if (labels.isEmpty()) return false
        val hasUnique = labels.any { label ->
            val trimmed = label.trim()
            HOME_LIST_MENU_UNIQUE_KEYWORDS.any { kw -> trimmed == kw || trimmed.startsWith(kw) }
        }
        if (hasUnique) return true
        val matched = labels.count { label ->
            val trimmed = label.trim()
            HOME_LIST_MENU_KEYWORDS.any { kw -> trimmed == kw || trimmed.startsWith(kw) }
        }
        return matched >= 2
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

    private fun collectPopupLabels(view: View, out: MutableList<String>, limit: Int) {
        if (out.size >= limit) return
        if (view.visibility != View.VISIBLE) return
        if (view is TextView) {
            val text = view.text?.toString()?.trim().orEmpty()
            if (text.isNotEmpty() && text.length <= 18) {
                out.add(text)
            }
            return
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                collectPopupLabels(view.getChildAt(i), out, limit)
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

    private fun HomeListCardConfig.toMenuPopupStyle(): PopupGlassStyle =
        PopupGlassStyle(
            glassEnabled = menuGlassEnabled,
            cornerRadiusDp = menuCornerRadius,
            blurRadiusDp = menuBlurRadius,
            bgAlpha = menuBgAlpha,
            refractionDp = menuRefraction,
            dispersion = menuDispersion,
            textColorSpec = menuTextColor
        )

    companion object {
        private val HOME_LIST_MENU_UNIQUE_KEYWORDS = setOf(
            "标为未读",
            "标为已读",
            "置顶该聊天",
            "取消置顶",
            "不显示该聊天",
            "删除该聊天",
            "不再关注",
            "置顶聊天",
            "设置备注和标签",
            "移出分组"
        )
        private val HOME_LIST_MENU_KEYWORDS = setOf(
            "标为未读",
            "标为已读",
            "置顶该聊天",
            "取消置顶",
            "不显示该聊天",
            "删除该聊天",
            "置顶",
            "星标",
            "设为星标",
            "取消星标",
            "删除",
            "免打扰",
            "开启消息免打扰",
            "关闭消息免打扰",
            "分组"
        )
    }

    private fun syncActivity(activity: Activity, cfg: HomeListCardConfig) {
        if (!cfg.enabled && !cfg.profileEnabled) {
            controllers.remove(activity)?.destroy()
            return
        }
        val controller = controllers.getOrPut(activity) {
            LauncherListCardController(activity, cfg).also { it.attach() }
        }
        controller.updateConfig(cfg)
    }

    private fun syncContactProfileActivity(activity: Activity, cfg: HomeListCardConfig) {
        if (!cfg.contactProfileEnabled) {
            contactControllers.remove(activity)?.destroy()
            return
        }
        val controller = contactControllers.getOrPut(activity) {
            ContactProfileCardController(activity, cfg).also { it.attach() }
        }
        controller.updateConfig(cfg)
    }

    private fun isLauncherActivity(activity: Activity): Boolean {
        val name = activity.javaClass.name
        return name == "com.tencent.mm.ui.LauncherUI" || name == "com.tencent.mm.ui.HomeUI"
    }

    private fun isContactProfileActivity(activity: Activity): Boolean {
        val name = activity.javaClass.name
        return name == "com.tencent.mm.plugin.profile.ui.ContactInfoUI"
    }
}

private class LauncherListCardController(
    private val activity: Activity,
    initialConfig: HomeListCardConfig
) {
    private var config: HomeListCardConfig = initialConfig
    private var styleSignature: Int = computeSignature(initialConfig, isNightMode(activity))
    private var cachedCustomTextColor: Int? = HomeListCardSettings.parseColorOrNull(initialConfig.textColor)
    private var attached = false
    private var destroyed = false
    private var lastFullScanMs = 0L
    private var lastMeChromeAuditMs = 0L
    private var lastMeProfileCleanMs = 0L
    private var cachedChattingOverlayRef = WeakReference<View>(null)
    private var lastChatOverlayScanMs = 0L
    private var wasCoveredByChatting = false

    private val styledRows = WeakHashMap<View, RowSavedState>()
    private val styledBanners = WeakHashMap<View, RowSavedState>()
    private val styledProfiles = WeakHashMap<View, RowSavedState>()
    private val savedProfileInnerPaddings = WeakHashMap<View, SavedPadding>()
    private val savedCompactMetrics = WeakHashMap<View, SavedCompactMetrics>()
    private val styledListViews = WeakHashMap<ListView, SavedListDivider>()
    private val hiddenDividers = WeakHashMap<View, Int>()
    private val clearedInnerBgs = WeakHashMap<View, Drawable?>()
    private val clearedInnerFgs = WeakHashMap<View, Drawable?>()
    private val clearedProfileImageDrawables = WeakHashMap<ImageView, Drawable?>()
    private val savedTextColors = WeakHashMap<TextView, ColorStateList>()
    private val savedCustomTextColors = WeakHashMap<View, Int>()
    private val trackedLists = ArrayList<WeakReference<ViewGroup>>(6)
    private val tmpLoc = IntArray(2)
    private var savedMeStatusBar: SavedStatusBarState? = null
    private val savedMeStatusBarLayouts = WeakHashMap<ViewGroup, Int>()
    private val savedStatusBarFields = WeakHashMap<ViewGroup, MutableList<SavedStatusBarField>>()
    private val clearedMeTopBgs = WeakHashMap<View, Drawable?>()
    private val hiddenMeWhiteOverlays = WeakHashMap<View, Int>()
    private val hiddenMeActionBars = WeakHashMap<View, Int>()
    private val savedProfileTouchDelegates = WeakHashMap<View, android.view.TouchDelegate?>()
    private val savedMeListOverscroll = WeakHashMap<ListView, Drawable?>()
    private val solidWhiteDrawableCache = WeakHashMap<Drawable, Boolean>()
    private var activeMeProfileRef = WeakReference<View>(null)
    private var pendingQrTapActive = false
    private var pendingQrDownX = 0f
    private var pendingQrDownY = 0f
    private var pendingQrDownMs = 0L
    private var pendingQrNativePressed = false
    private val pendingQrHitRect = Rect()
    private var pendingQrIconRef = WeakReference<View>(null)
    private var pendingQrClickableRef = WeakReference<View>(null)
    private var needCancelPreDrawFrame = false
    private var consecutiveCancelledFrames = 0
    private var wasOnMeTab = false

    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        needCancelPreDrawFrame = false
        if (!destroyed && (config.enabled || config.profileEnabled)) {
            onPreDrawTick()
        }
        if (needCancelPreDrawFrame && consecutiveCancelledFrames < 2) {
            consecutiveCancelledFrames++
            false
        } else {
            consecutiveCancelledFrames = 0
            true
        }
    }

    fun attach() {
        if (destroyed || attached) return
        val decor = activity.window?.decorView ?: return
        val vto = decor.viewTreeObserver
        if (vto.isAlive) {
            vto.addOnPreDrawListener(preDrawListener)
            attached = true
        }
        decor.post { if (!destroyed) scanAndApply(forceRefresh = true) }
    }

    fun updateConfig(next: HomeListCardConfig) {
        if (destroyed) return
        val prev = config
        config = next
        if (!next.enabled && !next.profileEnabled) {
            restoreAll()
            return
        }
        if (prev.enabled && !next.enabled) {
            restoreListRowsOnly()
        }
        if (prev.profileEnabled && !next.profileEnabled) {
            restoreProfileCardsAndStatusBar()
        }
        val nextSig = computeSignature(next, isNightMode(activity))
        val changed = nextSig != styleSignature
        styleSignature = nextSig
        cachedCustomTextColor = HomeListCardSettings.parseColorOrNull(next.textColor)
        cachedChattingOverlayRef = WeakReference(null)
        lastChatOverlayScanMs = 0L
        lastFullScanMs = 0L
        lastMeChromeAuditMs = 0L
        lastMeProfileCleanMs = 0L
        scanAndApply(forceRefresh = changed)
        activity.window?.decorView?.postDelayed({
            if (!destroyed && (config.enabled || config.profileEnabled)) {
                scanAndApply(forceRefresh = false)
            }
        }, 120L)
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        val decor = activity.window?.decorView
        if (decor != null && attached) {
            val vto = decor.viewTreeObserver
            if (vto.isAlive) vto.removeOnPreDrawListener(preDrawListener)
        }
        attached = false
        restoreAll()
        trackedLists.clear()
    }

    private fun onPreDrawTick() {
        val decor = activity.window?.decorView ?: return
        if (!decor.isAttachedToWindow || decor.windowVisibility != View.VISIBLE) return
        val now = SystemClock.uptimeMillis()
        val screenW = activity.resources.displayMetrics.widthPixels

        // Fast O(1) exit ONLY when WeChat's ChattingContent is actually covering the full screen.
        // WeChat keeps ChattingScrollLayout VISIBLE at x=0 and translates/scrolls ChattingContent
        // off-screen when returning to LauncherUI, so checking visibility alone permanently stalled
        // home list styling after entering & exiting any chat.
        val cachedChat = cachedChattingOverlayRef.get()
        var coveredByChat = false
        if (cachedChat != null) {
            if (isChattingContentCoveringScreen(cachedChat, screenW)) {
                coveredByChat = true
            } else if (!cachedChat.isAttachedToWindow) {
                cachedChattingOverlayRef = WeakReference(null)
            }
        }
        if (!coveredByChat && (now - lastChatOverlayScanMs) >= CHAT_OVERLAY_CHECK_INTERVAL_MS) {
            lastChatOverlayScanMs = now
            coveredByChat = hasVisibleChattingOverlay(decor)
        }
        if (coveredByChat) {
            wasCoveredByChatting = true
            wasOnMeTab = false
            if (savedMeStatusBar != null) restoreMeTabStatusBar()
            return
        }
        val justExitedChat = wasCoveredByChatting
        if (justExitedChat) {
            wasCoveredByChatting = false
            lastFullScanMs = 0L
            decor.post {
                if (!destroyed && (config.enabled || config.profileEnabled)) {
                    scanAndApply(forceRefresh = false)
                }
            }
        }

        val isDark = isNightMode(activity)
        val nextSig = computeSignature(config, isDark)
        val force = nextSig != styleSignature
        if (force) {
            styleSignature = nextSig
            cachedCustomTextColor = HomeListCardSettings.parseColorOrNull(config.textColor)
            lastMeChromeAuditMs = 0L
            lastMeProfileCleanMs = 0L
        }
        if (force || trackedLists.isEmpty() || justExitedChat) {
            scanAndApply(forceRefresh = force)
            return
        }
        // Fast path: only inspect lists that are actually visible inside the current viewport.
        // Off-screen ViewPager tabs stay VISIBLE in Android, so checking horizontal overlap avoids
        // wasting work on hidden tabs AND ensures newly inflated tabs trigger discovery promptly.
        var hasAlive = false
        var hasPrimaryOnScreenList = false
        var activeMeList: ViewGroup? = null
        val primaryMinWidthPx = (screenW * 0.55f).roundToInt()
        for (i in trackedLists.indices) {
            val list = trackedLists[i].get() ?: continue
            if (!list.isAttachedToWindow) continue
            hasAlive = true
            val visibleOverlapW = computeListOnScreenOverlapWidth(list, screenW)
            if (visibleOverlapW > 0 && !isInsideChatting(list)) {
                if (visibleOverlapW >= primaryMinWidthPx) {
                    hasPrimaryOnScreenList = true
                }
                if (applyToListContainer(list, isDark, forceRefresh = false)) {
                    activeMeList = list
                }
            }
        }
        // Discover newly inflated tab lists immediately when switching to an untracked tab,
        // or at a relaxed interval while fewer than 4 home tabs have been discovered.
        val needDiscovery = !hasAlive ||
            (!hasPrimaryOnScreenList && (now - lastFullScanMs) >= TAB_RESCAN_INTERVAL_MS) ||
            (trackedLists.size < 4 && (now - lastFullScanMs) >= DISCOVERY_RESCAN_INTERVAL_MS)
        if (needDiscovery) {
            scanAndApply(forceRefresh = false)
            return
        }
        val meList = activeMeList
        if (config.profileEnabled && meList != null) {
            val enteredMeTab = !wasOnMeTab
            wasOnMeTab = true
            if (enteredMeTab || savedMeStatusBar == null || (now - lastMeChromeAuditMs) >= ME_CHROME_AUDIT_INTERVAL_MS) {
                lastMeChromeAuditMs = now
                applyMeTabStatusBar(meList, isDark)
            }
        } else {
            wasOnMeTab = false
            if (savedMeStatusBar != null) {
                restoreMeTabStatusBar()
            }
        }
    }

    private fun scanAndApply(forceRefresh: Boolean) {
        val decor = activity.window?.decorView ?: return
        if (!decor.isAttachedToWindow) return
        lastFullScanMs = SystemClock.uptimeMillis()
        val isDark = isNightMode(activity)
        val screenW = activity.resources.displayMetrics.widthPixels
        val found = ArrayList<ViewGroup>(6)
        discoverHomeListContainers(decor, found)
        trackedLists.clear()
        var activeMeList: ViewGroup? = null
        found.forEach { list ->
            trackedLists.add(WeakReference(list))
            if (computeListOnScreenOverlapWidth(list, screenW) > 0 && !isInsideChatting(list)) {
                if (applyToListContainer(list, isDark, forceRefresh)) {
                    activeMeList = list
                }
            }
        }
        val meList = activeMeList
        if (config.profileEnabled && meList != null && !hasVisibleChattingOverlay(decor)) {
            wasOnMeTab = true
            lastMeChromeAuditMs = SystemClock.uptimeMillis()
            applyMeTabStatusBar(meList, isDark)
        } else {
            wasOnMeTab = false
            restoreMeTabStatusBar()
        }
    }

    private fun computeListOnScreenOverlapWidth(list: ViewGroup, screenW: Int): Int {
        if (!list.isAttachedToWindow || !list.isShown || list.visibility != View.VISIBLE) return 0
        if (list.width <= 0 || list.height <= 0 || list.alpha <= 0.01f) return 0
        list.getLocationInWindow(tmpLoc)
        val left = tmpLoc[0]
        val right = left + list.width
        val overlap = right.coerceAtMost(screenW) - left.coerceAtLeast(0)
        return overlap.coerceAtLeast(0)
    }

    private fun isChattingContentCoveringScreen(view: View, screenW: Int): Boolean {
        if (!view.isAttachedToWindow || view.windowVisibility != View.VISIBLE ||
            view.visibility != View.VISIBLE || !view.isShown
        ) {
            return false
        }
        if (view.width <= 0 || view.height <= 0 || view.alpha <= 0.01f) return false
        view.getLocationInWindow(tmpLoc)
        val left = tmpLoc[0]
        val right = left + view.width
        return left <= 2 && right >= screenW - 2
    }

    private fun discoverHomeListContainers(view: View, out: MutableList<ViewGroup>) {
        if (view.visibility != View.VISIBLE) return
        val tag = view.tag as? String
        if (tag != null && tag.startsWith("Hchat_")) return
        val clsName = view.javaClass.name
        if (clsName.endsWith("ChattingContent") ||
            clsName.endsWith("ChattingScrollLayout") ||
            clsName.endsWith("ChatFooter") ||
            clsName.contains("ComposeView")
        ) {
            return
        }
        if ((view is AbsListView || isRecyclerView(view)) && view is ViewGroup) {
            val screenW = activity.resources.displayMetrics.widthPixels
            if (view.width >= (screenW * 0.7f).roundToInt() && view.height >= (screenW * 0.3f).roundToInt()) {
                out.add(view)
                return
            }
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                discoverHomeListContainers(view.getChildAt(i), out)
            }
        }
    }

    private fun applyToListContainer(list: ViewGroup, isDark: Boolean, forceRefresh: Boolean): Boolean {
        val density = activity.resources.displayMetrics.density
        if (config.enabled) {
            if (list is ListView) {
                if (!styledListViews.containsKey(list)) {
                    styledListViews[list] = SavedListDivider(list.divider, list.dividerHeight)
                }
                val curDiv = list.divider
                if (curDiv !is ColorDrawable || curDiv.color != AndroidColor.TRANSPARENT || list.dividerHeight != 0) {
                    list.divider = ColorDrawable(AndroidColor.TRANSPARENT)
                    list.dividerHeight = 0
                }
            }
            list.clipToPadding = false
        }
        val backdropSource = resolveBackdropSource(list)

        var sawMeProfile = false
        val headerCount = if (list is ListView) list.headerViewsCount else 0
        val isConversationList = list.javaClass.name.contains("Conversation")
        val customColor = cachedCustomTextColor
        for (i in 0 until list.childCount) {
            val child = list.getChildAt(i)
            if (child.visibility != View.VISIBLE || child.height <= 0 || child.width <= 0) continue

            // Fast cache hit for already-styled rows/banners/profiles while still guarding against
            // WeChat ListView re-binding resetting row padding or painting a solid white inner bg.
            if (!forceRefresh) {
                val existingRow = styledRows[child]
                if (existingRow != null && existingRow.signature == styleSignature &&
                    child.background is LiquidGlassCardDrawable
                ) {
                    if (child.elevation != 0f) child.elevation = 0f
                    if (existingRow.desiredPaddingSet &&
                        (child.paddingLeft != existingRow.desiredPaddingLeft ||
                            child.paddingTop != existingRow.desiredPaddingTop ||
                            child.paddingRight != existingRow.desiredPaddingRight ||
                            child.paddingBottom != existingRow.desiredPaddingBottom)
                    ) {
                        child.setPadding(
                            existingRow.desiredPaddingLeft,
                            existingRow.desiredPaddingTop,
                            existingRow.desiredPaddingRight,
                            existingRow.desiredPaddingBottom
                        )
                    }
                    ensureRowInnerCleanFast(child, density)
                    if (customColor != null) applyRowTextColor(child, customColor)
                    continue
                }
                val existingBanner = styledBanners[child]
                if (existingBanner != null && existingBanner.signature == styleSignature &&
                    child.background is LiquidGlassCardDrawable
                ) {
                    if (customColor != null) applyRowTextColor(child, customColor)
                    continue
                }
                val existingProfile = styledProfiles[child]
                if (existingProfile != null && child.background is LiquidGlassCardDrawable) {
                    sawMeProfile = true
                    if (config.profileEnabled) {
                        styleMeProfileHeader(child, list, backdropSource, isDark, density, forceRefresh = false)
                    }
                    continue
                }
            }

            val hDp = child.height / density
            if (!isConversationList && isMeProfileHeader(child, hDp)) {
                sawMeProfile = true
                if (config.profileEnabled) {
                    styleMeProfileHeader(child, list, backdropSource, isDark, density, forceRefresh)
                }
                continue
            }
            if (!config.enabled) continue
            val isHeaderChild = if (list is ListView && headerCount > 0) {
                val pos = runCatching { list.getPositionForView(child) }.getOrDefault(-1)
                pos in 0 until headerCount
            } else {
                false
            }
            val mayContainBanner = isHeaderChild || i <= 3
            if (mayContainBanner &&
                !looksLikeConversationRow(child, density) &&
                tryStyleDeviceStatusBanners(child, list.width, backdropSource, isDark, density, forceRefresh)
            ) {
                continue
            }
            processPotentialRow(child, backdropSource, isDark, density, forceRefresh, depth = 0)
        }
        // On Me tab with profile liquid enabled, strip solid white backgrounds from any blank
        // header/spacer rows (e.g. top status spacer or divider gaps around the profile card).
        if (sawMeProfile && config.profileEnabled) {
            for (i in 0 until list.childCount) {
                val child = list.getChildAt(i)
                if (child.visibility != View.VISIBLE || child.height <= 0 || child.width <= 0) continue
                val hDp = child.height / density
                if (isMeProfileHeader(child, hDp)) continue
                if (!hasAnyText(child) && !hasRowVisualContent(child)) {
                    clearMeBlankRowBackgrounds(child, isDark, depth = 0)
                }
            }
        }
        // Fallback: if WeChat hosts the multi-device login banner as a sibling above the list.
        if (config.enabled) {
            val parentGroup = list.parent as? ViewGroup
            if (parentGroup != null) {
                for (i in 0 until parentGroup.childCount) {
                    val sibling = parentGroup.getChildAt(i)
                    if (sibling === list || sibling.visibility != View.VISIBLE ||
                        sibling.height <= 0 || sibling.width < list.width * 0.72f
                    ) {
                        continue
                    }
                    val tag = sibling.tag as? String
                    if (tag != null && tag.startsWith("Hchat_")) continue
                    val hDp = sibling.height / density
                    if (hDp in 24f..220f && subtreeContainsDeviceStatusKeyword(sibling)) {
                        tryStyleDeviceStatusBanners(sibling, list.width, backdropSource, isDark, density, forceRefresh)
                    }
                }
            }
        }
        return sawMeProfile
    }

    /**
     * Unwraps WeChat's header container to locate multi-device login / status banners
     * (e.g. "已登录Windows电脑，手机通知已关闭"), strips native rectangular backgrounds/hairlines,
     * compacts their vertical height, and applies the same Liquid Glass rounded card as home list rows.
     */
    private fun tryStyleDeviceStatusBanners(
        root: View,
        listWidth: Int,
        backdropSource: View?,
        isDark: Boolean,
        density: Float,
        forceRefresh: Boolean
    ): Boolean {
        if (!subtreeContainsDeviceStatusKeyword(root)) return false
        val minBannerWidth = (listWidth * 0.68f).roundToInt()
        val matched = ArrayList<View>(2)
        val pureWrappers = ArrayList<View>(4)
        val outerContainers = ArrayList<View>(4)
        collectDeviceBannerRows(
            view = root,
            minWidth = minBannerWidth,
            density = density,
            depth = 0,
            outRows = matched,
            outPureWrappers = pureWrappers,
            outOuterContainers = outerContainers
        )
        if (matched.isEmpty()) return false

        outerContainers.forEach { container ->
            clearInnerSolidBackground(container)
        }
        pureWrappers.forEach { wrapper ->
            clearInnerSolidBackground(wrapper)
            compactBannerWrapper(wrapper, density)
        }
        matched.forEach { bannerRow ->
            styleCompactBannerRow(bannerRow, backdropSource, isDark, density, forceRefresh)
        }
        return true
    }

    private fun collectDeviceBannerRows(
        view: View,
        minWidth: Int,
        density: Float,
        depth: Int,
        outRows: MutableList<View>,
        outPureWrappers: MutableList<View>,
        outOuterContainers: MutableList<View>
    ) {
        if (view.visibility != View.VISIBLE || view.width < minWidth || view.height <= 0) return
        if (!subtreeContainsDeviceStatusKeyword(view)) return
        val hDp = view.height / density

        if (view is ViewGroup && depth < 7) {
            val matchingChildren = ArrayList<View>(view.childCount)
            var otherVisibleContentCount = 0
            for (i in 0 until view.childCount) {
                val c = view.getChildAt(i)
                if (c.visibility != View.VISIBLE || c.height <= 0 || c.width <= 0) continue
                val chDp = c.height / density
                if (chDp <= 3f) continue // hairline divider
                if (c.width >= minWidth && subtreeContainsDeviceStatusKeyword(c)) {
                    matchingChildren.add(c)
                } else {
                    otherVisibleContentCount++
                }
            }
            if (matchingChildren.isNotEmpty()) {
                // Keep descending if:
                // 1) Pure single-child wrapper (no other visible siblings), OR
                // 2) Tall composite header container (e.g. pull-down / duplicate bar + banner), OR
                // 3) The matching child itself is still a wide ViewGroup banner row.
                val singlePureWrapper = matchingChildren.size == 1 && otherVisibleContentCount == 0
                val childIsWideBannerGroup = matchingChildren.any {
                    it is ViewGroup && it.width >= minWidth && (it.height / density) in 24f..110f
                }
                val shouldDescend = singlePureWrapper || hDp > 80f || childIsWideBannerGroup
                if (shouldDescend) {
                    if (singlePureWrapper) {
                        outPureWrappers.add(view)
                    } else {
                        outOuterContainers.add(view)
                    }
                    matchingChildren.forEach { child ->
                        collectDeviceBannerRows(
                            child,
                            minWidth,
                            density,
                            depth + 1,
                            outRows,
                            outPureWrappers,
                            outOuterContainers
                        )
                    }
                    return
                }
            }
        }

        if (hDp in 24f..110f && isSingleBannerRow(view, density)) {
            outRows.add(view)
        }
    }

    private fun compactBannerWrapper(wrapper: View, density: Float) {
        val saved = savedCompactMetrics.getOrPut(wrapper) { captureCompactMetrics(wrapper) }
        val maxContentPx = ((COMPACT_BANNER_CONTENT_DP + config.verticalGap) * density).roundToInt()
        if (wrapper.minimumHeight > 0) wrapper.minimumHeight = 0
        if (wrapper.paddingTop != 0 || wrapper.paddingBottom != 0) {
            wrapper.setPadding(wrapper.paddingLeft, 0, wrapper.paddingRight, 0)
        }
        val lp = wrapper.layoutParams
        if (lp != null && lp.height > maxContentPx) {
            lp.height = ViewGroup.LayoutParams.WRAP_CONTENT
            wrapper.layoutParams = lp
        }
        // Hide hairline divider views sitting directly inside header wrappers.
        if (wrapper is ViewGroup) {
            val maxDividerPx = (2.5f * density).roundToInt().coerceAtLeast(2)
            for (i in 0 until wrapper.childCount) {
                val c = wrapper.getChildAt(i)
                if (c.visibility == View.VISIBLE && c !is ViewGroup && c !is TextView &&
                    c.height in 1..maxDividerPx && c.width >= wrapper.width * 0.4f
                ) {
                    if (!hiddenDividers.containsKey(c)) hiddenDividers[c] = c.visibility
                    c.visibility = View.GONE
                }
            }
        }
        // Keep reference to saved to avoid unused-variable warnings.
        if (saved.minHeight < 0) return
    }

    private fun styleCompactBannerRow(
        row: View,
        backdropSource: View?,
        isDark: Boolean,
        density: Float,
        forceRefresh: Boolean
    ) {
        val existing = styledBanners[row]
        val hasOurDrawable = row.background is LiquidGlassCardDrawable
        if (existing != null && existing.signature == styleSignature && hasOurDrawable && !forceRefresh) {
            val customColor = HomeListCardSettings.parseColorOrNull(config.textColor)
            if (customColor != null) {
                applyRowTextColor(row, customColor)
            }
            return
        }

        val saved = existing ?: RowSavedState(
            background = row.background,
            paddingLeft = row.paddingLeft,
            paddingTop = row.paddingTop,
            paddingRight = row.paddingRight,
            paddingBottom = row.paddingBottom,
            originalElevation = row.elevation,
            signature = 0
        ).also { styledBanners[row] = it }

        savedCompactMetrics.getOrPut(row) { captureCompactMetrics(row) }

        val halfGapDp = (config.verticalGap / 2f).roundToInt()
        val insetTopDp = halfGapDp
        val insetBottomDp = config.verticalGap - halfGapDp
        val style = LiquidGlassCardStyle(
            glassEnabled = config.glassEnabled,
            cornerRadiusDp = config.cornerRadius,
            blurRadiusDp = config.blurRadius,
            bgAlpha = config.bgAlpha,
            refractionDp = config.refraction,
            dispersion = config.dispersion,
            isDark = isDark,
            insetLeftDp = config.sideMargin,
            insetTopDp = insetTopDp,
            insetRightDp = config.sideMargin,
            insetBottomDp = insetBottomDp
        )
        if (row.elevation != 0f) row.elevation = 0f
        row.background = LiquidGlassCardDrawable(
            hostViewRef = WeakReference(row),
            initialBackdropSourceRef = backdropSource?.let(::WeakReference),
            initialStyle = style,
            density = density
        )

        val sidePx = (config.sideMargin * density).roundToInt()
        val topPx = (insetTopDp * density).roundToInt()
        val bottomPx = (insetBottomDp * density).roundToInt()
        val innerPadVPx = (COMPACT_BANNER_INNER_PAD_V_DP * density).roundToInt()
        val desiredL = saved.paddingLeft + sidePx
        val desiredR = saved.paddingRight + sidePx
        val desiredT = topPx + innerPadVPx
        val desiredB = bottomPx + innerPadVPx
        if (row.paddingLeft != desiredL || row.paddingTop != desiredT ||
            row.paddingRight != desiredR || row.paddingBottom != desiredB
        ) {
            row.setPadding(desiredL, desiredT, desiredR, desiredB)
        }

        val targetTotalHeightPx = ((COMPACT_BANNER_CONTENT_DP + config.verticalGap) * density).roundToInt()
        if (row.minimumHeight != 0) row.minimumHeight = 0
        val rowLp = row.layoutParams
        if (rowLp != null && rowLp.height != targetTotalHeightPx) {
            rowLp.height = targetTotalHeightPx
            row.layoutParams = rowLp
        }
        if (row is LinearLayout && row.orientation == LinearLayout.HORIZONTAL) {
            row.gravity = Gravity.CENTER_VERTICAL
        }

        cleanAndCompactBannerDescendants(row, density)

        val customColor = HomeListCardSettings.parseColorOrNull(config.textColor)
        if (customColor != null) {
            applyRowTextColor(row, customColor)
        }
        saved.signature = styleSignature
    }

    private fun cleanAndCompactBannerDescendants(row: View, density: Float) {
        if (row !is ViewGroup) return
        val maxDividerPx = (2.5f * density).roundToInt().coerceAtLeast(2)
        val maxInnerHeightPx = (COMPACT_BANNER_CONTENT_DP * density).roundToInt()

        fun walk(v: View) {
            if (v.visibility != View.VISIBLE) return
            // Hide 1~2dp horizontal hairline dividers (including ImageView hairlines).
            if (v !is ViewGroup && v !is TextView) {
                val isLine = v.height in 1..maxDividerPx && v.width > row.width * 0.35f
                if (isLine) {
                    if (!hiddenDividers.containsKey(v)) hiddenDividers[v] = v.visibility
                    v.visibility = View.GONE
                    return
                }
            }
            if (v is ViewGroup) {
                clearInnerSolidBackground(v)
                savedCompactMetrics.getOrPut(v) { captureCompactMetrics(v) }
                if (v.minimumHeight != 0) v.minimumHeight = 0
                if (v.paddingTop > 0 || v.paddingBottom > 0) {
                    v.setPadding(v.paddingLeft, 0, v.paddingRight, 0)
                }
                val lp = v.layoutParams
                if (lp != null && lp.height > maxInnerHeightPx) {
                    lp.height = ViewGroup.LayoutParams.MATCH_PARENT
                    v.layoutParams = lp
                }
                if (v is LinearLayout && v.orientation == LinearLayout.HORIZONTAL) {
                    v.gravity = Gravity.CENTER_VERTICAL
                }
                for (i in 0 until v.childCount) {
                    walk(v.getChildAt(i))
                }
            } else if (v is TextView) {
                if (v.background != null && v.width > row.width * 0.3f) {
                    clearInnerSolidBackground(v)
                }
                if (v.paddingTop > (2f * density).roundToInt() || v.paddingBottom > (2f * density).roundToInt()) {
                    savedCompactMetrics.getOrPut(v) { captureCompactMetrics(v) }
                    v.setPadding(v.paddingLeft, 0, v.paddingRight, 0)
                }
            }
        }

        for (i in 0 until row.childCount) {
            walk(row.getChildAt(i))
        }
    }

    private fun captureCompactMetrics(view: View): SavedCompactMetrics =
        SavedCompactMetrics(
            layoutHeight = view.layoutParams?.height ?: ViewGroup.LayoutParams.WRAP_CONTENT,
            minHeight = view.minimumHeight,
            paddingLeft = view.paddingLeft,
            paddingTop = view.paddingTop,
            paddingRight = view.paddingRight,
            paddingBottom = view.paddingBottom
        )

    private fun extractBannerText(view: View): String? {
        if (view is TextView) {
            return view.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        }
        val n = view.javaClass.name
        if (n.contains("NoMeasuredTextView") || n.contains("NeatTextView")) {
            val getter = customTextGetterCache.getOrPut(view.javaClass) {
                KavaReflector.findMethodRecursive(view.javaClass, "getText")
                    ?: KavaReflector.findMethodRecursive(view.javaClass, "getCharSequence")
                    ?: NO_METHOD_SENTINEL
            }
            if (getter !== NO_METHOD_SENTINEL) {
                return runCatching { getter.invoke(view)?.toString()?.trim() }
                    .getOrNull()
                    ?.takeIf { it.isNotEmpty() }
            }
        }
        return null
    }

    private fun subtreeContainsDeviceStatusKeyword(view: View): Boolean {
        if (view.visibility != View.VISIBLE) return false
        val text = extractBannerText(view)
        if (text != null) {
            return DEVICE_STATUS_BANNER_KEYWORDS.any { text.contains(it, ignoreCase = true) }
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                if (subtreeContainsDeviceStatusKeyword(view.getChildAt(i))) return true
            }
        }
        return false
    }

    private fun isSingleBannerRow(view: View, density: Float): Boolean {
        if (looksLikeConversationRow(view, density)) return false
        var matched = false
        var textNodes = 0
        fun walk(v: View) {
            if (v.visibility != View.VISIBLE) return
            val text = extractBannerText(v)
            if (text != null) {
                textNodes++
                if (textNodes > 4) return
                if (DEVICE_STATUS_BANNER_KEYWORDS.any { text.contains(it, ignoreCase = true) }) {
                    matched = true
                }
                return
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    walk(v.getChildAt(i))
                    if (textNodes > 4) return
                }
            }
        }
        walk(view)
        return matched && textNodes in 1..4
    }

    private fun looksLikeConversationRow(view: View, density: Float): Boolean {
        val avatarMinPx = (40f * density).roundToInt()
        val avatarMaxPx = (64f * density).roundToInt()
        var hasAvatar = false
        var hasCustomText = false
        fun walk(v: View) {
            if (hasAvatar && hasCustomText) return
            if (v.visibility != View.VISIBLE) return
            if (v is ImageView && v.width in avatarMinPx..avatarMaxPx && v.height in avatarMinPx..avatarMaxPx) {
                hasAvatar = true
            }
            val n = v.javaClass.name
            if (n.contains("NoMeasuredTextView") || n.contains("NeatTextView")) {
                hasCustomText = true
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        walk(view)
        return hasAvatar || hasCustomText
    }

    private fun processPotentialRow(
        view: View,
        backdropSource: View?,
        isDark: Boolean,
        density: Float,
        forceRefresh: Boolean,
        depth: Int
    ) {
        val hDp = view.height / density
        val wDp = view.width / density
        if (wDp < 180f) return

        // Skip Me-tab profile header ("微信号" / QR code) and empty grey spacers.
        if (isMeProfileHeader(view, hDp)) return

        // Contacts fixed entries header ("新的朋友", "标签与朋友权限", "群聊"...) is often a tall vertical LinearLayout
        // containing multiple standard rows as direct children. Unpack one or two levels.
        if (depth < 2 && hDp > 128f && view is ViewGroup && view.childCount >= 2) {
            val subRows = ArrayList<View>(view.childCount)
            for (i in 0 until view.childCount) {
                val c = view.getChildAt(i)
                val chDp = c.height / density
                if (c.visibility == View.VISIBLE && chDp in 38f..115f && c.width >= view.width * 0.8f) {
                    subRows.add(c)
                }
            }
            if (subRows.size >= 2) {
                clearInnerSolidBackground(view)
                subRows.forEach { sub ->
                    processPotentialRow(sub, backdropSource, isDark, density, forceRefresh, depth + 1)
                }
                return
            }
        }

        // Skip thin spacers, letter section headers ("A", "B", "C") without icon/avatar, or full-screen banners.
        if (hDp < 38f || hDp > 125f) {
            if (hDp in 1f..22f && !hasAnyText(view)) {
                clearInnerSolidBackground(view)
            }
            return
        }
        if (!hasRowVisualContent(view)) return

        styleSingleRow(view, backdropSource, isDark, density, forceRefresh)
    }

    private fun styleSingleRow(
        row: View,
        backdropSource: View?,
        isDark: Boolean,
        density: Float,
        forceRefresh: Boolean
    ) {
        val existing = styledRows[row]
        val hasOurDrawable = row.background is LiquidGlassCardDrawable
        if (existing != null && existing.signature == styleSignature && hasOurDrawable && !forceRefresh) {
            // Still ensure recycled child text color stays applied if configured.
            val customColor = HomeListCardSettings.parseColorOrNull(config.textColor)
            if (customColor != null) {
                applyRowTextColor(row, customColor)
            }
            return
        }

        val saved = existing ?: RowSavedState(
            background = row.background,
            paddingLeft = row.paddingLeft,
            paddingTop = row.paddingTop,
            paddingRight = row.paddingRight,
            paddingBottom = row.paddingBottom,
            originalElevation = row.elevation,
            signature = 0
        ).also { styledRows[row] = it }

        val halfGapDp = (config.verticalGap / 2f).roundToInt()
        val insetTopDp = halfGapDp
        val insetBottomDp = config.verticalGap - halfGapDp
        val style = LiquidGlassCardStyle(
            glassEnabled = config.glassEnabled,
            cornerRadiusDp = config.cornerRadius,
            blurRadiusDp = config.blurRadius,
            bgAlpha = config.bgAlpha,
            refractionDp = config.refraction,
            dispersion = config.dispersion,
            isDark = isDark,
            insetLeftDp = config.sideMargin,
            insetTopDp = insetTopDp,
            insetRightDp = config.sideMargin,
            insetBottomDp = insetBottomDp
        )
        if (row.elevation != 0f) row.elevation = 0f
        val reusedCard = saved.cardDrawable
        val cardDrawable = if (reusedCard != null) {
            reusedCard.updateStyle(style)
            reusedCard
        } else {
            LiquidGlassCardDrawable(
                hostViewRef = WeakReference(row),
                initialBackdropSourceRef = backdropSource?.let(::WeakReference),
                initialStyle = style,
                density = density
            ).also { saved.cardDrawable = it }
        }
        if (row.background !== cardDrawable) {
            row.background = cardDrawable
        }

        val sidePx = (config.sideMargin * density).roundToInt()
        val topPx = (halfGapDp * density).roundToInt()
        val bottomPx = ((config.verticalGap - halfGapDp) * density).roundToInt()
        val desiredL = saved.paddingLeft + sidePx
        val desiredT = saved.paddingTop + topPx
        val desiredR = saved.paddingRight + sidePx
        val desiredB = saved.paddingBottom + bottomPx
        saved.desiredPaddingLeft = desiredL
        saved.desiredPaddingTop = desiredT
        saved.desiredPaddingRight = desiredR
        saved.desiredPaddingBottom = desiredB
        saved.desiredPaddingSet = true
        if (row.paddingLeft != desiredL || row.paddingTop != desiredT ||
            row.paddingRight != desiredR || row.paddingBottom != desiredB
        ) {
            row.setPadding(desiredL, desiredT, desiredR, desiredB)
        }

        // Clear nested solid white/dark row container backgrounds & hide 1~2dp bottom hairline dividers.
        cleanRowDescendants(row, density)

        // Apply custom text color if configured.
        val customColor = cachedCustomTextColor
        if (customColor != null) {
            applyRowTextColor(row, customColor)
        }
        saved.signature = styleSignature
    }

    /**
     * Lightweight O(children) check on cache-hit rows: catches WeChat getView() re-binding that
     * re-applies a solid white/pinned background on an inner wide container or re-shows a hairline
     * divider while leaving our outer LiquidGlassCardDrawable intact.
     */
    private fun ensureRowInnerCleanFast(row: View, density: Float) {
        if (row !is ViewGroup) return
        val rowW = row.width
        if (rowW <= 0) return
        val minWideW = (rowW * 0.65f).roundToInt()
        val minLineW = (rowW * 0.4f).roundToInt()
        val maxDividerPx = (2.5f * density).roundToInt().coerceAtLeast(2)

        fun scanLevel(group: ViewGroup, depth: Int) {
            for (i in 0 until group.childCount) {
                val c = group.getChildAt(i)
                if (c.visibility != View.VISIBLE) continue
                if (c is ViewGroup) {
                    if (c.width >= minWideW && c.background != null) {
                        clearInnerSolidBackground(c)
                    }
                    if (depth < 2) {
                        scanLevel(c, depth + 1)
                    }
                } else if (c !is TextView && c !is ImageView) {
                    if (c.height in 1..maxDividerPx && c.width > minLineW) {
                        if (!hiddenDividers.containsKey(c)) hiddenDividers[c] = c.visibility
                        c.visibility = View.INVISIBLE
                    }
                }
            }
        }
        scanLevel(row, 0)
    }

    private fun cleanRowDescendants(row: View, density: Float) {
        if (row !is ViewGroup) return
        val maxDividerPx = (2.5f * density).roundToInt().coerceAtLeast(2)

        fun walk(v: View) {
            if (v.visibility != View.VISIBLE) return
            if (v !is ViewGroup && v !is TextView && v !is ImageView) {
                val isLine = v.height in 1..maxDividerPx && v.width > row.width * 0.4f
                if (isLine) {
                    if (!hiddenDividers.containsKey(v)) hiddenDividers[v] = v.visibility
                    v.visibility = View.INVISIBLE
                    return
                }
            }
            if (v is ViewGroup && v.width >= row.width * 0.65f) {
                clearInnerSolidBackground(v)
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    walk(v.getChildAt(i))
                }
            }
        }

        for (i in 0 until row.childCount) {
            walk(row.getChildAt(i))
        }
    }

    private fun clearInnerSolidBackground(view: View) {
        val bg = view.background ?: return
        if (bg is LiquidGlassCardDrawable) return
        if (bg is ColorDrawable && bg.color == AndroidColor.TRANSPARENT) return
        if (!clearedInnerBgs.containsKey(view)) {
            clearedInnerBgs[view] = bg
        }
        val pl = view.paddingLeft
        val pt = view.paddingTop
        val pr = view.paddingRight
        val pb = view.paddingBottom
        view.background = null
        view.setPadding(pl, pt, pr, pb)
    }

    private fun applyRowTextColor(view: View, color: Int) {
        if (view.visibility != View.VISIBLE) return
        if (view is TextView) {
            // Preserve unread red badge counters.
            val bg = view.background
            if (bg != null && view.width > 0 && view.width <= view.height * 2 &&
                view.text?.toString()?.all { it.isDigit() || it == '+' } == true
            ) {
                return
            }
            if (!savedTextColors.containsKey(view)) {
                savedTextColors[view] = view.textColors
            }
            if (view.currentTextColor != color) {
                view.setTextColor(color)
            }
            return
        }
        // Support WeChat's NoMeasuredTextView / NeatTextView used in Conversation & Contacts lists.
        val clsName = view.javaClass.name
        if (clsName.contains("NoMeasuredTextView") || clsName.contains("NeatTextView")) {
            applyCustomTextViewColor(view, color)
            return
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                applyRowTextColor(view.getChildAt(i), color)
            }
        }
    }

    private fun applyCustomTextViewColor(view: View, color: Int) {
        val cls = view.javaClass
        val setter = customTextColorSetterCache.getOrPut(cls) {
            KavaReflector.findMethodRecursive(cls, "setTextColor", Integer.TYPE)
                ?: NO_METHOD_SENTINEL
        }
        if (setter === NO_METHOD_SENTINEL) return
        if (!savedCustomTextColors.containsKey(view)) {
            val orig = runCatching {
                (KavaReflector.invokeMethod(view, "getCurrentTextColor") as? Int)
                    ?: (KavaReflector.invokeMethod(view, "getTextColor") as? Int)
            }.getOrNull()
            if (orig != null) savedCustomTextColors[view] = orig
        }
        runCatching { setter.invoke(view, color) }
    }

    private fun styleMeProfileHeader(
        profile: View,
        list: ViewGroup,
        backdropSource: View?,
        isDark: Boolean,
        density: Float,
        forceRefresh: Boolean
    ) {
        val statusBarH = resolveStatusBarHeightPx()
        // Measure the stationary list container top (never the scrolling row's top) so scrolling never distorts the card.
        list.getLocationInWindow(tmpLoc)
        val listTopInWindow = tmpLoc[1]
        val topGapPx = (6f * density).roundToInt()
        val bottomGapPx = (6f * density).roundToInt()
        val desiredCardTopLocalPx = if (listTopInWindow < statusBarH + topGapPx) {
            (statusBarH + topGapPx - listTopInWindow).coerceAtLeast(topGapPx)
        } else {
            topGapPx
        }
        val insetTopDp = (desiredCardTopLocalPx / density).roundToInt().coerceAtLeast(4)
        val insetBottomDp = (bottomGapPx / density).roundToInt().coerceAtLeast(4)

        val existing = styledProfiles[profile]
        val hasOurDrawable = profile.background is LiquidGlassCardDrawable
        val profileSig = styleSignature * 31 + insetTopDp
        val enteringMeTab = !wasOnMeTab || activeMeProfileRef.get() !== profile
        activeMeProfileRef = WeakReference(profile)
        val sidePx = (config.profileSideMargin * density).roundToInt()
        val innerPadVPx = (config.profileVerticalPadding * density).roundToInt()
        if (existing != null && existing.signature == profileSig && hasOurDrawable && !forceRefresh) {
            val desiredL = existing.paddingLeft + sidePx
            val desiredR = existing.paddingRight + sidePx
            val desiredT = desiredCardTopLocalPx + innerPadVPx
            val desiredB = bottomGapPx + innerPadVPx
            if (profile.paddingLeft != desiredL || profile.paddingTop != desiredT ||
                profile.paddingRight != desiredR || profile.paddingBottom != desiredB
            ) {
                profile.setPadding(desiredL, desiredT, desiredR, desiredB)
                needCancelPreDrawFrame = true
            }
            // Enforce inner top/bottom padding synchronously on every frame (O(few containers)) so
            // WeChat's MoreTabUI.onTabResume() re-setting ~70dp status-bar paddingTop never paints
            // an oversized card that later snaps/shrinks back after a throttle window.
            if (enforceProfileInnerPaddingFast(profile, density)) {
                needCancelPreDrawFrame = true
            }
            val now = SystemClock.uptimeMillis()
            if (enteringMeTab || (now - lastMeProfileCleanMs) >= ME_PROFILE_CLEAN_INTERVAL_MS) {
                lastMeProfileCleanMs = now
                if (cleanProfileDescendants(profile, isDark, density)) {
                    needCancelPreDrawFrame = true
                }
            }
            return
        }

        val saved = existing ?: RowSavedState(
            background = profile.background,
            paddingLeft = profile.paddingLeft,
            paddingTop = profile.paddingTop,
            paddingRight = profile.paddingRight,
            paddingBottom = profile.paddingBottom,
            originalElevation = profile.elevation,
            signature = 0
        ).also { styledProfiles[profile] = it }

        val style = LiquidGlassCardStyle(
            glassEnabled = config.profileGlassEnabled,
            cornerRadiusDp = config.profileCornerRadius,
            blurRadiusDp = config.profileBlurRadius,
            bgAlpha = config.profileBgAlpha,
            refractionDp = 0,
            dispersion = false,
            isDark = isDark,
            insetLeftDp = config.profileSideMargin,
            insetTopDp = insetTopDp,
            insetRightDp = config.profileSideMargin,
            insetBottomDp = insetBottomDp
        )
        if (profile.elevation != 0f) profile.elevation = 0f
        val reusedCard = saved.cardDrawable
        val cardDrawable = if (reusedCard != null) {
            reusedCard.updateStyle(style)
            reusedCard
        } else {
            LiquidGlassCardDrawable(
                hostViewRef = WeakReference(profile),
                initialBackdropSourceRef = backdropSource?.let(::WeakReference),
                initialStyle = style,
                density = density
            ).also { saved.cardDrawable = it }
        }
        if (profile.background !== cardDrawable) {
            profile.background = cardDrawable
        }

        val desiredL = saved.paddingLeft + sidePx
        val desiredR = saved.paddingRight + sidePx
        val desiredT = desiredCardTopLocalPx + innerPadVPx
        val desiredB = bottomGapPx + innerPadVPx
        if (profile.paddingLeft != desiredL || profile.paddingTop != desiredT ||
            profile.paddingRight != desiredR || profile.paddingBottom != desiredB
        ) {
            profile.setPadding(desiredL, desiredT, desiredR, desiredB)
            needCancelPreDrawFrame = true
        }

        // Clear stale TouchDelegate on profile & top wrappers whose bounds shifted after padding change,
        // so the top-right QR code icon receives clicks directly.
        if (profile.touchDelegate != null) {
            if (!savedProfileTouchDelegates.containsKey(profile)) {
                savedProfileTouchDelegates[profile] = profile.touchDelegate
            }
            profile.touchDelegate = null
        }

        lastMeProfileCleanMs = SystemClock.uptimeMillis()
        if (cleanProfileDescendants(profile, isDark, density)) {
            needCancelPreDrawFrame = true
        }
        saved.signature = profileSig
    }

    /**
     * Zero-allocation per-frame check on Me profile card's depth 1~2 wide containers to strip any
     * excess native status-bar paddingTop/paddingBottom immediately before Android draws the frame.
     */
    private fun enforceProfileInnerPaddingFast(profile: View, density: Float): Boolean {
        if (profile !is ViewGroup) return false
        val profileW = profile.width
        val excessTopPadPx = (24f * density).roundToInt()
        val excessBottomPadPx = (16f * density).roundToInt()
        var mutated = false

        fun walk(v: View, depth: Int) {
            if (depth > 2 || v.visibility != View.VISIBLE || v !is ViewGroup) return
            val isWideContainer = profileW <= 0 ||
                v.width == 0 ||
                v.width >= profileW * 0.45f ||
                v.layoutParams?.width == ViewGroup.LayoutParams.MATCH_PARENT
            if (isWideContainer && (v.paddingTop > excessTopPadPx || v.paddingBottom > excessBottomPadPx)) {
                val savedPad = savedProfileInnerPaddings.getOrPut(v) {
                    SavedPadding(v.paddingLeft, v.paddingTop, v.paddingRight, v.paddingBottom)
                }
                val nextTop = if (v.paddingTop > excessTopPadPx || savedPad.top > excessTopPadPx) 0 else v.paddingTop
                val nextBottom = if (v.paddingBottom > excessBottomPadPx || savedPad.bottom > excessBottomPadPx) 0 else v.paddingBottom
                if (v.paddingTop != nextTop || v.paddingBottom != nextBottom) {
                    v.setPadding(v.paddingLeft, nextTop, v.paddingRight, nextBottom)
                    mutated = true
                }
            }
            if (depth < 2) {
                for (i in 0 until v.childCount) {
                    walk(v.getChildAt(i), depth + 1)
                }
            }
        }

        for (i in 0 until profile.childCount) {
            walk(profile.getChildAt(i), 1)
        }
        return mutated
    }

    /**
     * Strips wide white container backgrounds, foreground overlays, pure-white backdrop ImageViews,
     * and hairline dividers inside the Me profile card while preserving the avatar, small icons,
     * and small rounded pill buttons ("+ 状态", "等N个朋友").
     */
    private fun cleanProfileDescendants(profile: View, isDark: Boolean, density: Float): Boolean {
        if (profile !is ViewGroup) return false
        val profileW = profile.width
        val maxDividerPx = (2.5f * density).roundToInt().coerceAtLeast(2)
        val excessTopPadPx = (24f * density).roundToInt()
        val excessBottomPadPx = (16f * density).roundToInt()
        var paddingMutated = false

        fun clearViewForeground(v: View) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val fg = v.foreground ?: return
                if (!clearedInnerFgs.containsKey(v)) {
                    clearedInnerFgs[v] = fg
                }
                v.foreground = null
            }
        }

        fun walk(v: View, depth: Int) {
            if (v.visibility != View.VISIBLE) return
            if (isMeProfilePillView(v, profileW, density)) return

            if (v !is ViewGroup && v !is TextView && v !is ImageView) {
                val isLine = v.height in 1..maxDividerPx && (profileW <= 0 || v.width > profileW * 0.4f)
                if (isLine) {
                    if (!hiddenDividers.containsKey(v)) hiddenDividers[v] = v.visibility
                    v.visibility = View.INVISIBLE
                    return
                }
                val isWideBackdropView = profileW <= 0 ||
                    v.width == 0 ||
                    v.width >= profileW * 0.45f ||
                    v.layoutParams?.width == ViewGroup.LayoutParams.MATCH_PARENT
                if (isWideBackdropView) {
                    clearInnerSolidBackground(v)
                    clearViewForeground(v)
                }
                return
            }

            if (v is ImageView) {
                val isWideBackdropImage = profileW > 0 &&
                    v.width >= profileW * 0.60f &&
                    v.height >= (45f * density).roundToInt()
                if (isWideBackdropImage) {
                    clearInnerSolidBackground(v)
                    clearViewForeground(v)
                    val d = v.drawable
                    if (d != null && isSolidWhiteOrLightCardDrawable(d, isDark)) {
                        if (!clearedProfileImageDrawables.containsKey(v)) {
                            clearedProfileImageDrawables[v] = d
                        }
                        v.setImageDrawable(null)
                    }
                }
                return
            }

            if (v is TextView) {
                if (profileW > 0 && v.width >= profileW * 0.55f && v.background != null) {
                    clearInnerSolidBackground(v)
                }
                return
            }

            if (v is ViewGroup) {
                val isWideContainer = profileW <= 0 ||
                    v.width == 0 ||
                    v.width >= profileW * 0.45f ||
                    v.layoutParams?.width == ViewGroup.LayoutParams.MATCH_PARENT
                if (isWideContainer) {
                    clearInnerSolidBackground(v)
                    clearViewForeground(v)
                    if (depth <= 2 && (v.paddingTop > excessTopPadPx || v.paddingBottom > excessBottomPadPx)) {
                        val savedPad = savedProfileInnerPaddings.getOrPut(v) {
                            SavedPadding(v.paddingLeft, v.paddingTop, v.paddingRight, v.paddingBottom)
                        }
                        val nextTop = if (v.paddingTop > excessTopPadPx || savedPad.top > excessTopPadPx) 0 else savedPad.top
                        val nextBottom = if (v.paddingBottom > excessBottomPadPx || savedPad.bottom > excessBottomPadPx) 0 else savedPad.bottom
                        if (v.paddingTop != nextTop || v.paddingBottom != nextBottom) {
                            v.setPadding(savedPad.left, nextTop, savedPad.right, nextBottom)
                            paddingMutated = true
                        }
                    }
                }
                for (i in 0 until v.childCount) {
                    walk(v.getChildAt(i), depth + 1)
                }
            }
        }

        for (i in 0 until profile.childCount) {
            walk(profile.getChildAt(i), 1)
        }
        return paddingMutated
    }

    private fun isMeProfilePillView(view: View, profileWidth: Int, density: Float): Boolean {
        if (profileWidth <= 0) return false
        val maxPillH = (46f * density).roundToInt()
        if (view.height <= 0 || view.height > maxPillH) return false
        if (view.width <= 0 || view.width >= profileWidth * 0.62f) return false
        return containsPillText(view)
    }

    private fun containsPillText(view: View): Boolean {
        if (view is TextView) {
            val t = view.text?.toString().orEmpty()
            if (t.contains("状态") || t.contains("个朋友") || t.contains("位朋友")) return true
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                if (containsPillText(view.getChildAt(i))) return true
            }
        }
        return false
    }

    private fun clearMeBlankRowBackgrounds(view: View, isDark: Boolean, depth: Int) {
        if (depth > 4 || view.visibility != View.VISIBLE) return
        val bg = view.background
        if (bg != null && bg !is LiquidGlassCardDrawable && isSolidWhiteOrLightCardDrawable(bg, isDark)) {
            clearInnerSolidBackground(view)
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                clearMeBlankRowBackgrounds(view.getChildAt(i), isDark, depth + 1)
            }
        }
    }

    @Suppress("DEPRECATION")
    private fun applyMeTabStatusBar(meList: ViewGroup, isDark: Boolean) {
        val window = activity.window ?: return
        val density = activity.resources.displayMetrics.density
        val hasWallpaper = hasNonColorBackgroundAncestor(meList, isDark)
        val targetColor = if (hasWallpaper) {
            AndroidColor.TRANSPARENT
        } else {
            resolveMePageBackgroundColor(meList, isDark)
        }

        if (savedMeStatusBar == null) {
            val attrs = window.attributes
            val lightStatusAppearance = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching {
                    window.insetsController?.systemBarsAppearance?.and(
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    )
                }.getOrNull()
            } else {
                null
            }
            savedMeStatusBar = SavedStatusBarState(
                statusBarColor = window.statusBarColor,
                contrastEnforced = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    window.isStatusBarContrastEnforced
                } else {
                    null
                },
                hadDrawsSystemBarBackgrounds =
                    (attrs.flags and WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS) != 0,
                hadTranslucentStatus =
                    (attrs.flags and WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS) != 0,
                originalSystemUiVisibility = window.decorView.systemUiVisibility,
                originalLightStatusAppearance = lightStatusAppearance
            )
        }

        if ((window.attributes.flags and WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS) != 0) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS)
        }
        if ((window.attributes.flags and WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS) == 0) {
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        }
        if (window.statusBarColor != targetColor) {
            window.statusBarColor = targetColor
        }
        val statusBgView = window.decorView.findViewById<View>(android.R.id.statusBarBackground)
        if (statusBgView != null) {
            val curBg = (statusBgView.background as? ColorDrawable)?.color
            if (curBg != targetColor) {
                statusBgView.setBackgroundColor(targetColor)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && window.isStatusBarContrastEnforced) {
            window.isStatusBarContrastEnforced = false
        }

        val lightIcons = !isDark
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                window.insetsController?.setSystemBarsAppearance(
                    if (lightIcons) WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS else 0,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                )
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val decor = window.decorView
            val curFlags = decor.systemUiVisibility
            val nextFlags = if (lightIcons) {
                curFlags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            } else {
                curFlags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
            }
            if (nextFlags != curFlags) {
                decor.systemUiVisibility = nextFlags
            }
        }

        // Sync Me list's own white or transparent background so the window's white background
        // never bleeds behind the rounded profile card or status bar.
        if (!hasWallpaper && meList.background == null) {
            if (!clearedMeTopBgs.containsKey(meList)) {
                clearedMeTopBgs[meList] = null
            }
            val pl = meList.paddingLeft
            val pt = meList.paddingTop
            val pr = meList.paddingRight
            val pb = meList.paddingBottom
            meList.background = ColorDrawable(targetColor)
            meList.setPadding(pl, pt, pr, pb)
        } else {
            syncWhiteBgToTarget(meList, targetColor, isDark)
        }
        if (meList is ListView) {
            val osHeader = runCatching { meList.overscrollHeader }.getOrNull()
            if (osHeader != null && isSolidWhiteOrLightCardDrawable(osHeader, isDark)) {
                if (!savedMeListOverscroll.containsKey(meList)) {
                    savedMeListOverscroll[meList] = osHeader
                }
                meList.overscrollHeader = ColorDrawable(targetColor)
            }
        }

        // Clear or sync WeChat's DrawStatusBarFrameLayout, underlying MoreTabUI white cover/backdrop
        // containers behind PullDownListView, and top white spacer siblings.
        val statusBarH = resolveStatusBarHeightPx()
        val maxOverlayTopY = statusBarH + (140f * density).roundToInt()
        var prevChild: View = meList
        var cur: View? = meList.parent as? View
        var depth = 0
        var passedTabBoundary = false
        while (cur is ViewGroup && depth < 8) {
            val clsName = cur.javaClass.name
            if (clsName.contains("StatusBar", ignoreCase = true)) {
                syncDrawStatusBarLayout(cur, targetColor, isDark)
            }
            if (!passedTabBoundary && isGlobalLauncherContainer(cur)) {
                passedTabBoundary = true
            }
            if (!passedTabBoundary) {
                syncWhiteBgToTarget(cur, targetColor, isDark)
                val prevIndex = cur.indexOfChild(prevChild)
                for (i in 0 until cur.childCount) {
                    val sib = cur.getChildAt(i)
                    if (sib === prevChild || sib === meList || sib.visibility != View.VISIBLE || sib.height <= 0) {
                        continue
                    }
                    val tag = sib.tag as? String
                    if (tag != null && tag.startsWith("Hchat_")) continue
                    if (sib.width < meList.width * 0.70f) continue
                    if (containsExcludedGlobalWidget(sib)) continue
                    sib.getLocationInWindow(tmpLoc)
                    if (tmpLoc[1] <= maxOverlayTopY) {
                        val isAboveList = prevIndex >= 0 && i > prevIndex
                        if (isAboveList && !hasEffectiveVisibleContent(sib, density)) {
                            if (!hiddenMeActionBars.containsKey(sib)) {
                                hiddenMeActionBars[sib] = sib.visibility
                            }
                            sib.visibility = View.GONE
                            continue
                        }
                        val sibTargetColor = if (isAboveList && sib.height > statusBarH + (4f * density).roundToInt()) {
                            AndroidColor.TRANSPARENT
                        } else {
                            targetColor
                        }
                        cleanMeTopOverlaySubtree(sib, meList.width, sibTargetColor, isDark, depth = 0)
                    }
                }
            }
            prevChild = cur
            cur = cur.parent as? View
            depth++
        }

        // Suppress invisible/transparent ActionBarContainer / Toolbar overlays sitting above the Me tab
        // so the top-right QR code button in the shifted profile card is never intercepted.
        suppressInvisibleTopActionBarsOnMeTab(window.decorView, meList, statusBarH, density)
    }

    private fun suppressInvisibleTopActionBarsOnMeTab(
        decor: View,
        meList: ViewGroup,
        statusBarH: Int,
        density: Float
    ) {
        val screenW = activity.resources.displayMetrics.widthPixels
        val minW = (screenW * 0.65f).roundToInt()
        val maxTopY = statusBarH + (24f * density).roundToInt()
        val minH = (20f * density).roundToInt()
        val maxH = statusBarH + (112f * density).roundToInt()
        val profile = activeMeProfileRef.get()
        val profileRightTopY = if (profile != null && profile.isAttachedToWindow && profile.height > 0) {
            profile.getLocationInWindow(tmpLoc)
            tmpLoc[1] + (profile.height * 0.6f).roundToInt()
        } else {
            statusBarH + (96f * density).roundToInt()
        }

        fun walk(v: View, depth: Int) {
            if (depth > 8 || v === meList || v.visibility != View.VISIBLE) return
            val tag = v.tag as? String
            if (tag != null && tag.startsWith("Hchat_")) return
            val clsName = v.javaClass.name
            if (clsName.endsWith("LauncherUIBottomTabView") || clsName.contains("ComposeView")) return

            val isActionBarLike = clsName.contains("ActionBar", ignoreCase = true) ||
                clsName.contains("Toolbar", ignoreCase = true)
            if (!isAncestorOf(v, meList) && !isAncestorOf(meList, v)) {
                if (isActionBarLike && v.width >= minW && v.height in minH..maxH) {
                    v.getLocationInWindow(tmpLoc)
                    if (tmpLoc[1] <= maxTopY && !hasAnyVisibleNonBlankText(v)) {
                        if (!hiddenMeActionBars.containsKey(v)) {
                            hiddenMeActionBars[v] = v.visibility
                        }
                        v.visibility = View.GONE
                        return
                    }
                } else if (v.width >= (screenW * 0.15f).roundToInt() && v.height in minH..maxH &&
                    isDrawnAboveTarget(v, meList)
                ) {
                    v.getLocationInWindow(tmpLoc)
                    val topY = tmpLoc[1]
                    val bottomY = topY + v.height
                    if (topY <= maxTopY && bottomY >= statusBarH + (12f * density).roundToInt() &&
                        topY < profileRightTopY && !hasEffectiveVisibleContent(v, density)
                    ) {
                        if (!hiddenMeActionBars.containsKey(v)) {
                            hiddenMeActionBars[v] = v.visibility
                        }
                        v.visibility = View.GONE
                        return
                    }
                }
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    walk(v.getChildAt(i), depth + 1)
                }
            }
        }
        walk(decor, 0)
    }

    private fun isDrawnAboveTarget(candidate: View, target: View): Boolean {
        val targetAncestors = HashSet<View>(16)
        var cur: Any? = target
        while (cur is View) {
            targetAncestors.add(cur)
            cur = cur.parent
        }
        var childOnCandBranch: View = candidate
        var parent: Any? = candidate.parent
        while (parent is ViewGroup) {
            if (targetAncestors.contains(parent)) {
                var targetChild: View = target
                var tp: Any? = target.parent
                while (tp is View && tp !== parent) {
                    targetChild = tp
                    tp = tp.parent
                }
                val candIdx = parent.indexOfChild(childOnCandBranch)
                val targetIdx = parent.indexOfChild(targetChild)
                return candIdx > targetIdx || childOnCandBranch.z > targetChild.z
            }
            childOnCandBranch = parent
            parent = parent.parent
        }
        return false
    }

    private fun hasAnyVisibleNonBlankText(view: View): Boolean {
        if (view.visibility != View.VISIBLE || view.alpha <= 0.05f) return false
        if (view is TextView && !view.text.isNullOrBlank() && view.width > 0 && view.height > 0) {
            return true
        }
        val n = view.javaClass.name
        if ((n.contains("NoMeasuredTextView") || n.contains("NeatTextView")) &&
            view.width > 0 && view.height > 0
        ) {
            return true
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                if (hasAnyVisibleNonBlankText(view.getChildAt(i))) return true
            }
        }
        return false
    }

    fun onBeforeDispatchTouch(ev: MotionEvent) {
        if (destroyed || !config.profileEnabled) {
            pendingQrTapActive = false
            return
        }
        val action = ev.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            pendingQrTapActive = false
            pendingQrNativePressed = false
            pendingQrIconRef = WeakReference(null)
            pendingQrClickableRef = WeakReference(null)

            val profile = activeMeProfileRef.get() ?: return
            if (!profile.isAttachedToWindow || !profile.isShown || profile.width <= 0 || profile.height <= 0) return
            val decor = activity.window?.decorView ?: return
            if (hasVisibleChattingOverlay(decor)) return

            val density = activity.resources.displayMetrics.density
            val qrInfo = findMeProfileQrTarget(profile, density) ?: return
            val rawX = ev.rawX.roundToInt()
            val rawY = ev.rawY.roundToInt()
            if (!qrInfo.hitRect.contains(rawX, rawY)) return

            pendingQrTapActive = true
            pendingQrDownX = ev.rawX
            pendingQrDownY = ev.rawY
            pendingQrDownMs = SystemClock.uptimeMillis()
            pendingQrHitRect.set(qrInfo.hitRect)
            pendingQrIconRef = WeakReference(qrInfo.iconView)
            pendingQrClickableRef = WeakReference(qrInfo.clickableTarget)
        } else if (action == MotionEvent.ACTION_MOVE && pendingQrTapActive) {
            val slop = ViewConfiguration.get(activity).scaledTouchSlop.toFloat()
            if (hypot((ev.rawX - pendingQrDownX).toDouble(), (ev.rawY - pendingQrDownY).toDouble()) > slop) {
                pendingQrTapActive = false
            }
        } else if (action == MotionEvent.ACTION_CANCEL) {
            pendingQrTapActive = false
        }
    }

    fun onAfterDispatchTouch(ev: MotionEvent) {
        if (!pendingQrTapActive) return
        val action = ev.actionMasked
        if (action == MotionEvent.ACTION_DOWN) {
            // Record whether WeChat's native touch dispatch actually reached & pressed the QR button.
            if (isQrTargetPressed()) {
                pendingQrNativePressed = true
            }
            return
        }
        if (action != MotionEvent.ACTION_UP) return

        val elapsed = SystemClock.uptimeMillis() - pendingQrDownMs
        val slop = ViewConfiguration.get(activity).scaledTouchSlop.toFloat()
        val moved = hypot((ev.rawX - pendingQrDownX).toDouble(), (ev.rawY - pendingQrDownY).toDouble())
        val inRect = pendingQrHitRect.contains(ev.rawX.roundToInt(), ev.rawY.roundToInt())
        val nativeHandled = pendingQrNativePressed
        val clickable = pendingQrClickableRef.get()
        pendingQrTapActive = false
        pendingQrIconRef = WeakReference(null)
        pendingQrClickableRef = WeakReference(null)

        if (nativeHandled || !inRect || moved > slop || elapsed > 480L) return

        // Wait 90ms to confirm WeChat did not already navigate away (e.g. fast tap <100ms inside
        // ListView where isPressed is delayed by tapTimeout), preventing any double-launch while
        // guaranteeing the QR code page always opens when touches are swallowed.
        val decor = activity.window?.decorView ?: return
        decor.postDelayed({
            if (destroyed || !config.profileEnabled) return@postDelayed
            if (!isLauncherStillInForeground()) return@postDelayed
            val invoked = if (clickable != null && clickable.isAttachedToWindow && clickable.isShown) {
                runCatching { clickable.performClick() }.getOrDefault(false)
            } else {
                false
            }
            if (!invoked) {
                launchSelfQrCodeActivity()
            } else {
                decor.postDelayed({
                    if (!destroyed && config.profileEnabled && isLauncherStillInForeground()) {
                        launchSelfQrCodeActivity()
                    }
                }, 110L)
            }
        }, 90L)
    }

    private fun isLauncherStillInForeground(): Boolean {
        if (activity.isFinishing || activity.isDestroyed) return false
        val cur = WeChatApis.currentActivity()?.currentActivity()
        if (cur != null && cur !== activity) return false
        val decor = activity.window?.decorView ?: return false
        if (!decor.isAttachedToWindow || !activity.hasWindowFocus()) return false
        if (hasVisibleChattingOverlay(decor)) return false
        val profile = activeMeProfileRef.get() ?: return false
        return profile.isAttachedToWindow && profile.isShown
    }

    private fun isQrTargetPressed(): Boolean {
        val profile = activeMeProfileRef.get()
        var cur: View? = pendingQrClickableRef.get() ?: pendingQrIconRef.get()
        var hops = 0
        while (cur != null && cur !== profile && hops < 4) {
            if (cur.isPressed) return true
            if (profile != null && cur.width >= profile.width * 0.55f) break
            cur = cur.parent as? View
            hops++
        }
        return false
    }

    private fun launchSelfQrCodeActivity() {
        runCatching {
            val intent = Intent().apply {
                component = ComponentName(
                    activity.packageName,
                    "com.tencent.mm.plugin.setting.ui.setting.SelfQRCodeUI"
                )
            }
            activity.startActivity(intent)
        }
    }

    private data class MeQrTargetInfo(
        val iconView: View,
        val clickableTarget: View?,
        val hitRect: Rect
    )

    private fun findMeProfileQrTarget(profile: View, density: Float): MeQrTargetInfo? {
        profile.getLocationInWindow(tmpLoc)
        val pLeft = tmpLoc[0]
        val pTop = tmpLoc[1]
        val pRight = pLeft + profile.width
        val pBottom = pTop + profile.height
        val minRightX = pLeft + (profile.width * 0.68f).roundToInt()
        val maxQrCenterY = pTop + (profile.height * 0.65f).roundToInt()
        val minIconPx = (10f * density).roundToInt()
        val maxIconPx = (48f * density).roundToInt()
        val loc = IntArray(2)
        val rightIcons = ArrayList<Pair<View, Rect>>(4)

        fun walk(v: View) {
            if (v.visibility != View.VISIBLE || v.alpha <= 0.05f || v.width <= 0 || v.height <= 0) return
            if (v is ImageView && v.drawable != null &&
                v.width in minIconPx..maxIconPx && v.height in minIconPx..maxIconPx
            ) {
                v.getLocationInWindow(loc)
                val cx = loc[0] + v.width / 2
                val cy = loc[1] + v.height / 2
                if (cx >= minRightX && cy in pTop..maxQrCenterY) {
                    rightIcons.add(v to Rect(loc[0], loc[1], loc[0] + v.width, loc[1] + v.height))
                }
                return
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        walk(profile)
        if (rightIcons.isEmpty()) return null

        // The QR code icon is the top-most icon on the right side (above the ">" chevron).
        rightIcons.sortBy { it.second.centerY() }
        val (qrIcon, iconRect) = rightIcons[0]
        val padPx = (14f * density).roundToInt()
        var maxHitBottom = (iconRect.bottom + padPx).coerceAtMost(pBottom)
        if (rightIcons.size >= 2) {
            val secondRect = rightIcons[1].second
            if (secondRect.centerY() > iconRect.centerY() + (8f * density).roundToInt()) {
                val midY = (iconRect.bottom + secondRect.top) / 2
                maxHitBottom = maxHitBottom.coerceAtMost(midY.coerceAtLeast(iconRect.bottom))
            }
        }
        val hitRect = Rect(
            (iconRect.left - padPx).coerceAtLeast(pLeft),
            (iconRect.top - padPx).coerceAtLeast(0),
            (iconRect.right + padPx).coerceAtMost(pRight),
            maxHitBottom
        )

        // Find the narrowest clickable view wrapping the QR icon (never the full-width profile row).
        var clickable: View? = null
        var cur: View? = qrIcon
        var hops = 0
        while (cur != null && cur !== profile && hops < 4) {
            if (cur.width < profile.width * 0.42f && cur.height < profile.height * 0.55f &&
                cur.hasOnClickListeners()
            ) {
                clickable = cur
                break
            }
            cur = cur.parent as? View
            hops++
        }
        return MeQrTargetInfo(qrIcon, clickable, hitRect)
    }

    private fun isAncestorOf(candidate: View, target: View): Boolean {
        var cur: Any? = target
        var hops = 0
        while (cur is View && hops < 24) {
            if (cur === candidate) return true
            cur = cur.parent
            hops++
        }
        return false
    }

    private fun hasEffectiveVisibleContent(view: View, density: Float): Boolean {
        if (view.visibility != View.VISIBLE || view.alpha <= 0.05f) return false
        val minIconPx = (12f * density).roundToInt()
        val maxIconPx = (64f * density).roundToInt()
        fun walk(v: View): Boolean {
            if (v.visibility != View.VISIBLE || v.alpha <= 0.05f) return false
            if (v is TextView && !v.text.isNullOrBlank() && v.width > 0 && v.height > 0) {
                return true
            }
            val n = v.javaClass.name
            if ((n.contains("NoMeasuredTextView") || n.contains("NeatTextView")) &&
                v.width > 0 && v.height > 0
            ) {
                return true
            }
            if (v is ImageView && v.drawable != null &&
                v.width in minIconPx..maxIconPx && v.height in minIconPx..maxIconPx
            ) {
                return true
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    if (walk(v.getChildAt(i))) return true
                }
            }
            return false
        }
        return walk(view)
    }

    private fun isGlobalLauncherContainer(group: ViewGroup): Boolean {
        val name = group.javaClass.name
        if (group.id == android.R.id.content || name.contains("ViewPager")) return true
        for (i in 0 until group.childCount) {
            val childName = group.getChildAt(i).javaClass.name
            if (childName.endsWith("LauncherUIBottomTabView") || childName.contains("ViewPager")) {
                return true
            }
        }
        return false
    }

    private fun containsExcludedGlobalWidget(view: View): Boolean {
        val name = view.javaClass.name
        if (view is AbsListView || isRecyclerView(view) ||
            name.endsWith("LauncherUIBottomTabView") ||
            name.endsWith("ChattingContent") ||
            name.endsWith("ChattingScrollLayout") ||
            name.contains("ComposeView")
        ) {
            return true
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                if (containsExcludedGlobalWidget(view.getChildAt(i))) return true
            }
        }
        return false
    }

    private fun cleanMeTopOverlaySubtree(
        view: View,
        listWidth: Int,
        targetColor: Int,
        isDark: Boolean,
        depth: Int
    ) {
        if (depth > 4 || view.visibility != View.VISIBLE || view.height <= 0) return
        val tag = view.tag as? String
        if (tag != null && tag.startsWith("Hchat_")) return
        if (view.width > 0 && view.width < listWidth * 0.65f) return

        // Avoid stripping interactive text action bars/headers unless it is an empty background/story layer.
        val hasText = hasAnyText(view)
        if (!hasText) {
            syncWhiteBgToTarget(view, targetColor, isDark)
            if (view is ImageView) {
                val d = view.drawable
                if (d != null && isSolidWhiteOrLightCardDrawable(d, isDark)) {
                    if (!hiddenMeWhiteOverlays.containsKey(view)) {
                        hiddenMeWhiteOverlays[view] = view.visibility
                    }
                    view.visibility = View.INVISIBLE
                    return
                }
            }
        } else {
            // Even if a top container holds helper text/controls, clear its pure-white solid backdrop.
            syncWhiteBgToTarget(view, targetColor, isDark)
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                cleanMeTopOverlaySubtree(view.getChildAt(i), listWidth, targetColor, isDark, depth + 1)
            }
        }
    }

    private fun syncWhiteBgToTarget(view: View, targetColor: Int, isDark: Boolean) {
        val bg = view.background ?: return
        if (bg is LiquidGlassCardDrawable) return
        if (bg is ColorDrawable && bg.color == targetColor) return
        if (!isSolidWhiteOrLightCardDrawable(bg, isDark)) return
        if (!clearedMeTopBgs.containsKey(view)) {
            clearedMeTopBgs[view] = bg
        }
        val pl = view.paddingLeft
        val pt = view.paddingTop
        val pr = view.paddingRight
        val pb = view.paddingBottom
        view.background = ColorDrawable(targetColor)
        view.setPadding(pl, pt, pr, pb)
    }

    private fun isSolidWhiteOrLightCardDrawable(drawable: Drawable, isDark: Boolean): Boolean {
        if (drawable is ColorDrawable) {
            val c = drawable.color
            val a = AndroidColor.alpha(c)
            if (a < 220) return false
            val r = AndroidColor.red(c)
            val g = AndroidColor.green(c)
            val b = AndroidColor.blue(c)
            return if (!isDark) {
                r >= 242 && g >= 242 && b >= 242
            } else {
                // Dark mode Me-tab top white/elevated surface (#191919 ~ #2C2C2C) differs from #111111.
                r in 22..48 && g in 22..48 && b in 22..48
            }
        }
        solidWhiteDrawableCache[drawable]?.let { return it }
        val result = runCatching {
            // Sample a tiny 4x4 render of the Drawable to distinguish solid white surfaces
            // (StateListDrawable / GradientDrawable / LayerDrawable / solid white BitmapDrawable)
            // from real photos or wallpapers.
            val bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(bmp)
                val origBounds = drawable.copyBounds()
                drawable.setBounds(0, 0, 4, 4)
                drawable.draw(canvas)
                drawable.bounds = origBounds
                var solidMatches = 0
                val total = 16
                for (y in 0 until 4) {
                    for (x in 0 until 4) {
                        val px = bmp.getPixel(x, y)
                        val a = AndroidColor.alpha(px)
                        val r = AndroidColor.red(px)
                        val g = AndroidColor.green(px)
                        val b = AndroidColor.blue(px)
                        val matched = if (!isDark) {
                            a >= 220 && r >= 242 && g >= 242 && b >= 242
                        } else {
                            a >= 220 && r in 22..48 && g in 22..48 && b in 22..48
                        }
                        if (matched) solidMatches++
                    }
                }
                solidMatches >= total - 2
            } finally {
                bmp.recycle()
            }
        }.getOrDefault(false)
        solidWhiteDrawableCache[drawable] = result
        return result
    }

    @Suppress("DEPRECATION")
    private fun restoreMeTabStatusBar() {
        activeMeProfileRef = WeakReference(null)
        pendingQrTapActive = false
        savedMeStatusBarLayouts.forEach { (layout, origColor) ->
            invokeStatusBarLayoutColor(layout, origColor)
            layout.invalidate()
        }
        savedMeStatusBarLayouts.clear()

        savedStatusBarFields.forEach { (layout, fields) ->
            fields.forEach { savedField ->
                runCatching {
                    val f = savedField.field
                    if (savedField.paintRef != null) {
                        savedField.paintRef.color = savedField.originalColor
                    } else {
                        f.setInt(layout, savedField.originalColor)
                    }
                }
            }
            layout.invalidate()
        }
        savedStatusBarFields.clear()

        clearedMeTopBgs.forEach { (v, origBg) ->
            val pl = v.paddingLeft
            val pt = v.paddingTop
            val pr = v.paddingRight
            val pb = v.paddingBottom
            v.background = origBg
            v.setPadding(pl, pt, pr, pb)
        }
        clearedMeTopBgs.clear()

        hiddenMeWhiteOverlays.forEach { (v, vis) ->
            v.visibility = vis
        }
        hiddenMeWhiteOverlays.clear()

        hiddenMeActionBars.forEach { (v, vis) ->
            v.visibility = vis
        }
        hiddenMeActionBars.clear()

        savedMeListOverscroll.forEach { (lv, origHeader) ->
            runCatching { lv.overscrollHeader = origHeader }
        }
        savedMeListOverscroll.clear()

        val saved = savedMeStatusBar ?: return
        savedMeStatusBar = null
        val window = activity.window ?: return
        runCatching {
            window.statusBarColor = saved.statusBarColor
            val statusBgView = window.decorView.findViewById<View>(android.R.id.statusBarBackground)
            statusBgView?.setBackgroundColor(saved.statusBarColor)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && saved.contrastEnforced != null) {
                window.isStatusBarContrastEnforced = saved.contrastEnforced
            }
            if (!saved.hadDrawsSystemBarBackgrounds) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            }
            if (saved.hadTranslucentStatus) {
                window.addFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS)
            }
            // Always restore status bar icon contrast matching current day/night mode so leaving the
            // Me tab (e.g. entering chat UI) never overwrites dark icons with white when WeChat's
            // legacy systemUiVisibility originally left insetsController.systemBarsAppearance at 0.
            val wantDarkIcons = !isNightMode(activity)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.insetsController?.setSystemBarsAppearance(
                    if (wantDarkIcons) WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS else 0,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                )
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val decor = window.decorView
                val mask = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                val nextFlags = if (wantDarkIcons) {
                    decor.systemUiVisibility or mask
                } else {
                    decor.systemUiVisibility and mask.inv()
                }
                if (decor.systemUiVisibility != nextFlags) {
                    decor.systemUiVisibility = nextFlags
                }
            }
        }
    }

    private fun syncDrawStatusBarLayout(layout: ViewGroup, targetColor: Int, isDark: Boolean) {
        if (!savedMeStatusBarLayouts.containsKey(layout)) {
            val restoreColor = if (isDark) AndroidColor.rgb(0x19, 0x19, 0x19) else AndroidColor.WHITE
            savedMeStatusBarLayouts[layout] = restoreColor
        }
        val methodHandled = invokeStatusBarLayoutColor(layout, targetColor)
        var fieldMutated = false
        // Also inspect Paint / int status-bar color fields inside DrawStatusBarFrameLayout so
        // obfuscated WeChat versions still update the drawn top status-bar rectangle cleanly.
        val savedList = savedStatusBarFields.getOrPut(layout) { ArrayList() }
        var cls: Class<*>? = layout.javaClass
        var hops = 0
        while (cls != null && cls != ViewGroup::class.java && cls != View::class.java && hops < 4) {
            val fields = runCatching { cls.declaredFields }.getOrNull() ?: break
            for (f in fields) {
                if (java.lang.reflect.Modifier.isStatic(f.modifiers)) continue
                val type = f.type
                if (type == Paint::class.java) {
                    runCatching {
                        f.isAccessible = true
                        val p = f.get(layout) as? Paint ?: return@runCatching
                        val c = p.color
                        if (c != targetColor && isStatusBarColorCandidate(c, isDark)) {
                            if (savedList.none { it.paintRef === p }) {
                                savedList.add(SavedStatusBarField(f, p, c))
                            }
                            p.color = targetColor
                            fieldMutated = true
                        }
                    }
                } else if (type == Integer.TYPE) {
                    runCatching {
                        f.isAccessible = true
                        val c = f.getInt(layout)
                        if (c != targetColor && isStatusBarColorCandidate(c, isDark)) {
                            if (savedList.none { it.field == f && it.paintRef == null }) {
                                savedList.add(SavedStatusBarField(f, null, c))
                            }
                            f.setInt(layout, targetColor)
                            fieldMutated = true
                        }
                    }
                }
            }
            cls = cls.superclass
            hops++
        }
        if (methodHandled || fieldMutated) {
            layout.invalidate()
        }
    }

    private fun isStatusBarColorCandidate(color: Int, isDark: Boolean): Boolean {
        val a = AndroidColor.alpha(color)
        if (a < 230) return false
        val r = AndroidColor.red(color)
        val g = AndroidColor.green(color)
        val b = AndroidColor.blue(color)
        return if (!isDark) {
            r >= 242 && g >= 242 && b >= 242
        } else {
            r in 20..48 && g in 20..48 && b in 20..48
        }
    }

    private fun invokeStatusBarLayoutColor(layout: ViewGroup, color: Int): Boolean {
        val m = KavaReflector.findMethodRecursive(layout.javaClass, "setStatusBarColor", Integer.TYPE)
            ?: KavaReflector.findMethodRecursive(
                layout.javaClass,
                "setStatusBarColor",
                Integer.TYPE,
                Boolean::class.javaPrimitiveType!!
            )
            ?: KavaReflector.findMethodRecursive(layout.javaClass, "K", Integer.TYPE, Boolean::class.javaPrimitiveType!!)
            ?: KavaReflector.findMethodRecursive(layout.javaClass, "L", Integer.TYPE, Boolean::class.javaPrimitiveType!!)
        if (m != null) {
            return runCatching {
                if (m.parameterTypes.size == 1) {
                    m.invoke(layout, color)
                } else {
                    m.invoke(layout, color, !isNightMode(activity))
                }
                true
            }.getOrDefault(false)
        }
        return false
    }

    private fun hasNonColorBackgroundAncestor(start: View, isDark: Boolean): Boolean {
        var cur: View? = start
        var depth = 0
        while (cur != null && depth < 6) {
            val bg = cur.background
            if (bg is BitmapDrawable && !isSolidWhiteOrLightCardDrawable(bg, isDark)) {
                return true
            }
            cur = cur.parent as? View
            depth++
        }
        return false
    }

    private fun resolveMePageBackgroundColor(meList: ViewGroup, isDark: Boolean): Int {
        var cur: View? = meList
        var depth = 0
        while (cur != null && depth < 5) {
            val bg = cur.background
            if (bg is ColorDrawable && AndroidColor.alpha(bg.color) >= 240) {
                if (!isDark && bg.color != AndroidColor.WHITE) return bg.color
                if (isDark && bg.color != AndroidColor.TRANSPARENT) return bg.color
            }
            cur = cur.parent as? View
            depth++
        }
        return if (isDark) AndroidColor.rgb(0x11, 0x11, 0x11) else AndroidColor.rgb(0xED, 0xED, 0xED)
    }

    private fun resolveStatusBarHeightPx(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val top = activity.window?.decorView?.rootWindowInsets
                ?.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())?.top ?: 0
            if (top > 0) return top
        }
        val res = activity.resources
        val id = res.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) res.getDimensionPixelSize(id) else (28f * res.displayMetrics.density).roundToInt()
    }

    private fun hasVisibleChattingOverlay(root: View): Boolean {
        val screenW = activity.resources.displayMetrics.widthPixels
        fun walk(v: View): Boolean {
            if (v.visibility != View.VISIBLE) return false
            val name = v.javaClass.name
            if (name.endsWith("ChattingContent")) {
                val covering = isChattingContentCoveringScreen(v, screenW)
                if (covering) {
                    cachedChattingOverlayRef = WeakReference(v)
                }
                return covering
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    if (walk(v.getChildAt(i))) return true
                }
            }
            return false
        }
        return walk(root)
    }

    private fun restoreListRowsOnly() {
        styledRows.forEach { (row, saved) ->
            row.elevation = saved.originalElevation
            row.background = saved.background
            row.setPadding(saved.paddingLeft, saved.paddingTop, saved.paddingRight, saved.paddingBottom)
        }
        styledRows.clear()

        styledBanners.forEach { (row, saved) ->
            row.elevation = saved.originalElevation
            row.background = saved.background
            row.setPadding(saved.paddingLeft, saved.paddingTop, saved.paddingRight, saved.paddingBottom)
        }
        styledBanners.clear()

        savedCompactMetrics.forEach { (v, saved) ->
            v.minimumHeight = saved.minHeight
            val lp = v.layoutParams
            if (lp != null && lp.height != saved.layoutHeight) {
                lp.height = saved.layoutHeight
                v.layoutParams = lp
            }
            v.setPadding(saved.paddingLeft, saved.paddingTop, saved.paddingRight, saved.paddingBottom)
        }
        savedCompactMetrics.clear()

        styledListViews.forEach { (lv, saved) ->
            lv.divider = saved.divider
            lv.dividerHeight = saved.height
        }
        styledListViews.clear()

        savedTextColors.forEach { (tv, colors) -> tv.setTextColor(colors) }
        savedTextColors.clear()

        savedCustomTextColors.forEach { (v, origColor) ->
            val setter = customTextColorSetterCache[v.javaClass]
            if (setter != null && setter !== NO_METHOD_SENTINEL) {
                runCatching { setter.invoke(v, origColor) }
            }
        }
        savedCustomTextColors.clear()
    }

    private fun restoreProfileCardsAndStatusBar() {
        restoreMeTabStatusBar()
        styledProfiles.forEach { (row, saved) ->
            row.elevation = saved.originalElevation
            row.background = saved.background
            row.setPadding(saved.paddingLeft, saved.paddingTop, saved.paddingRight, saved.paddingBottom)
        }
        styledProfiles.clear()

        savedProfileInnerPaddings.forEach { (v, pad) ->
            v.setPadding(pad.left, pad.top, pad.right, pad.bottom)
        }
        savedProfileInnerPaddings.clear()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            clearedInnerFgs.forEach { (v, fg) ->
                v.foreground = fg
            }
        }
        clearedInnerFgs.clear()

        clearedProfileImageDrawables.forEach { (iv, drawable) ->
            iv.setImageDrawable(drawable)
        }
        clearedProfileImageDrawables.clear()

        savedProfileTouchDelegates.forEach { (v, td) ->
            v.touchDelegate = td
        }
        savedProfileTouchDelegates.clear()
        solidWhiteDrawableCache.clear()
    }

    private fun restoreAll() {
        restoreListRowsOnly()
        restoreProfileCardsAndStatusBar()

        hiddenDividers.forEach { (v, vis) -> v.visibility = vis }
        hiddenDividers.clear()

        clearedInnerBgs.forEach { (v, bg) ->
            val pl = v.paddingLeft
            val pt = v.paddingTop
            val pr = v.paddingRight
            val pb = v.paddingBottom
            v.background = bg
            v.setPadding(pl, pt, pr, pb)
        }
        clearedInnerBgs.clear()
    }

    private fun isMeProfileHeader(view: View, hDp: Float): Boolean {
        if (hDp >= 90f && containsProfileKeyword(view)) return true
        return false
    }

    private fun containsProfileKeyword(view: View): Boolean {
        if (view is TextView) {
            val t = view.text?.toString().orEmpty()
            if (t.contains("微信号") || t == "+ 状态" || t == "状态") return true
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                if (containsProfileKeyword(view.getChildAt(i))) return true
            }
        }
        return false
    }

    private fun hasRowVisualContent(view: View): Boolean {
        var hasImage = false
        var hasText = false
        fun walk(v: View) {
            if (hasImage && hasText) return
            if (v.visibility != View.VISIBLE) return
            if (v is ImageView && v.drawable != null && v.width > 0 && v.height > 0) {
                hasImage = true
            } else if (v is TextView && !v.text.isNullOrBlank()) {
                hasText = true
            } else {
                val n = v.javaClass.name
                if (n.contains("NoMeasuredTextView") || n.contains("NeatTextView")) {
                    hasText = true
                }
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        walk(view)
        return hasImage && hasText
    }

    private fun hasAnyText(view: View): Boolean {
        if (view is TextView && !view.text.isNullOrBlank()) return true
        val n = view.javaClass.name
        if (n.contains("NoMeasuredTextView") || n.contains("NeatTextView")) return true
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                if (hasAnyText(view.getChildAt(i))) return true
            }
        }
        return false
    }

    private fun isInsideChatting(view: View): Boolean {
        var cur: Any? = view.parent
        var depth = 0
        while (cur is View && depth < 12) {
            val name = cur.javaClass.name
            if (name.endsWith("ChattingContent") || name.endsWith("ChattingScrollLayout")) {
                return true
            }
            cur = cur.parent
            depth++
        }
        return false
    }

    private fun resolveBackdropSource(list: ViewGroup): View? {
        var cur: View? = list
        var depth = 0
        while (cur != null && depth < 5) {
            if (cur.background != null && cur.background !is ColorDrawable) return cur
            cur = cur.parent as? View
            depth++
        }
        return activity.window?.decorView
    }

    private fun isRecyclerView(view: View): Boolean {
        var current: Class<*>? = view.javaClass
        while (current != null && current != ViewGroup::class.java && current != Any::class.java) {
            if (current.simpleName.endsWith("RecyclerView")) return true
            current = current.superclass
        }
        return false
    }

    private fun computeSignature(cfg: HomeListCardConfig, isDark: Boolean): Int {
        var h = if (cfg.enabled) 1 else 0
        h = 31 * h + if (cfg.glassEnabled) 1 else 0
        h = 31 * h + cfg.cornerRadius
        h = 31 * h + cfg.blurRadius
        h = 31 * h + cfg.refraction
        h = 31 * h + if (cfg.dispersion) 1 else 0
        h = 31 * h + cfg.bgAlpha
        h = 31 * h + cfg.textColor.hashCode()
        h = 31 * h + cfg.sideMargin
        h = 31 * h + cfg.verticalGap
        h = 31 * h + if (cfg.profileEnabled) 1 else 0
        h = 31 * h + if (cfg.profileGlassEnabled) 1 else 0
        h = 31 * h + cfg.profileBlurRadius
        h = 31 * h + cfg.profileCornerRadius
        h = 31 * h + cfg.profileSideMargin
        h = 31 * h + cfg.profileVerticalPadding
        h = 31 * h + cfg.profileBgAlpha
        h = 31 * h + if (isDark) 1 else 0
        return h
    }

    private fun isNightMode(ctx: Context): Boolean =
        (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private class RowSavedState(
        val background: Drawable?,
        val paddingLeft: Int,
        val paddingTop: Int,
        val paddingRight: Int,
        val paddingBottom: Int,
        val originalElevation: Float,
        var signature: Int,
        var cardDrawable: LiquidGlassCardDrawable? = null,
        var desiredPaddingSet: Boolean = false,
        var desiredPaddingLeft: Int = 0,
        var desiredPaddingTop: Int = 0,
        var desiredPaddingRight: Int = 0,
        var desiredPaddingBottom: Int = 0
    )

    private data class SavedListDivider(
        val divider: Drawable?,
        val height: Int
    )

    private data class SavedCompactMetrics(
        val layoutHeight: Int,
        val minHeight: Int,
        val paddingLeft: Int,
        val paddingTop: Int,
        val paddingRight: Int,
        val paddingBottom: Int
    )

    private data class SavedPadding(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    )

    private data class SavedStatusBarField(
        val field: java.lang.reflect.Field,
        val paintRef: Paint?,
        val originalColor: Int
    )

    private data class SavedStatusBarState(
        val statusBarColor: Int,
        val contrastEnforced: Boolean?,
        val hadDrawsSystemBarBackgrounds: Boolean,
        val hadTranslucentStatus: Boolean,
        val originalSystemUiVisibility: Int,
        val originalLightStatusAppearance: Int?
    )

    companion object {
        private const val TAB_RESCAN_INTERVAL_MS = 200L
        private const val DISCOVERY_RESCAN_INTERVAL_MS = 900L
        private const val CHAT_OVERLAY_CHECK_INTERVAL_MS = 450L
        private const val ME_CHROME_AUDIT_INTERVAL_MS = 600L
        private const val ME_PROFILE_CLEAN_INTERVAL_MS = 450L
        private const val COMPACT_BANNER_CONTENT_DP = 36f
        private const val COMPACT_BANNER_INNER_PAD_V_DP = 2f
        private val DEVICE_STATUS_BANNER_KEYWORDS = listOf(
            "已登录",
            "Windows",
            "Mac",
            "iPad",
            "平板",
            "网页版",
            "手表微信",
            "车载微信",
            "手机通知已关闭",
            "手机静音"
        )
        private val customTextColorSetterCache = ConcurrentHashMap<Class<*>, Method>()
        private val customTextGetterCache = ConcurrentHashMap<Class<*>, Method>()
        private val NO_METHOD_SENTINEL: Method = Any::class.java.getMethod("toString")
    }
}

/**
 * Liquid Glass & white-backdrop-free immersification controller for WeChat's
 * contact / self profile page (`com.tencent.mm.plugin.profile.ui.ContactInfoUI`).
 */
private class ContactProfileCardController(
    private val activity: Activity,
    initialConfig: HomeListCardConfig
) {
    private var config: HomeListCardConfig = initialConfig
    private var styleSignature: Int = computeSignature(initialConfig, isNightMode(activity))
    private var attached = false
    private var destroyed = false
    private var lastFullScanMs = 0L
    private var lastChromeAuditMs = 0L

    private var trackedListRef = WeakReference<ViewGroup>(null)
    private val styledHeaders = WeakHashMap<View, RowSavedState>()
    private val styledRows = WeakHashMap<View, RowSavedState>()
    private val savedInnerPaddings = WeakHashMap<View, SavedPadding>()
    private val savedInnerTopMargins = WeakHashMap<View, Int>()
    private val savedInnerMinHeights = WeakHashMap<View, Int>()
    private val savedListTopMargins = WeakHashMap<ViewGroup, Int>()
    private var lockedExtraTopInsetDp: Int? = null
    private var userHasInteracted = false
    private val savedListDividers = WeakHashMap<ListView, SavedListDivider>()
    private val savedListOverscrolls = WeakHashMap<ListView, Drawable?>()
    private val clearedInnerBgs = WeakHashMap<View, Drawable?>()
    private val clearedInnerFgs = WeakHashMap<View, Drawable?>()
    private val clearedImageDrawables = WeakHashMap<ImageView, Drawable?>()
    private val hiddenDividers = WeakHashMap<View, Int>()
    private val syncedChromeBgs = WeakHashMap<View, Drawable?>()
    private val savedStatusBarLayouts = WeakHashMap<ViewGroup, Int>()
    private val savedStatusBarFields = WeakHashMap<ViewGroup, MutableList<SavedStatusBarField>>()
    private val solidWhiteDrawableCache = WeakHashMap<Drawable, Boolean>()
    private val tmpLoc = IntArray(2)
    private var savedStatusBar: SavedStatusBarState? = null
    private var needCancelPreDrawFrame = false
    private var consecutiveCancelledFrames = 0

    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        needCancelPreDrawFrame = false
        if (!destroyed && config.contactProfileEnabled) {
            onPreDrawTick()
        }
        if (needCancelPreDrawFrame && consecutiveCancelledFrames < 2) {
            consecutiveCancelledFrames++
            false
        } else {
            consecutiveCancelledFrames = 0
            true
        }
    }

    fun attach() {
        if (destroyed || attached) return
        val decor = activity.window?.decorView ?: return
        val vto = decor.viewTreeObserver
        if (vto.isAlive) {
            vto.addOnPreDrawListener(preDrawListener)
            attached = true
        }
        decor.post { if (!destroyed) scanAndApply(forceRefresh = true) }
    }

    fun updateConfig(next: HomeListCardConfig) {
        if (destroyed) return
        config = next
        if (!next.contactProfileEnabled) {
            restoreAll()
            return
        }
        val nextSig = computeSignature(next, isNightMode(activity))
        val changed = nextSig != styleSignature
        styleSignature = nextSig
        if (changed) {
            lockedExtraTopInsetDp = null
        }
        scanAndApply(forceRefresh = changed)
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        val decor = activity.window?.decorView
        if (decor != null && attached) {
            val vto = decor.viewTreeObserver
            if (vto.isAlive) vto.removeOnPreDrawListener(preDrawListener)
        }
        attached = false
        restoreAll()
        trackedListRef = WeakReference(null)
    }

    fun onDispatchTouch(ev: MotionEvent) {
        if (destroyed) return
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) {
            userHasInteracted = true
        }
    }

    private fun onPreDrawTick() {
        val decor = activity.window?.decorView ?: return
        if (!decor.isAttachedToWindow || decor.windowVisibility != View.VISIBLE) return
        val isDark = isNightMode(activity)
        val nextSig = computeSignature(config, isDark)
        val force = nextSig != styleSignature
        if (force) {
            styleSignature = nextSig
        }
        val now = SystemClock.uptimeMillis()
        val cachedList = trackedListRef.get()
        if (force) {
            lockedExtraTopInsetDp = null
        }
        val scrolling = cachedList != null && isListActivelyScrolledOrPressed(cachedList)
        if (!scrolling && (force || cachedList == null || !cachedList.isAttachedToWindow ||
            (now - lastFullScanMs) >= CONTACT_FULL_SCAN_INTERVAL_MS)
        ) {
            scanAndApply(forceRefresh = force)
            return
        }
        val activeList = cachedList ?: return
        if (activeList.isShown && activeList.visibility == View.VISIBLE) {
            applyToList(activeList, isDark, forceRefresh = force, isScrolling = scrolling)
        }
        if (!scrolling) {
            if (force || savedStatusBar == null || (now - lastChromeAuditMs) >= CONTACT_CHROME_AUDIT_INTERVAL_MS) {
                lastChromeAuditMs = now
                applyChromeImmersive(decor, activeList, isDark)
            } else if (activeList.isAttachedToWindow && activeList.width > 0 && activeList.height > 0) {
                // Keep top offset & pre-interaction scroll lock guarded synchronously every frame
                // (O(1) check) so WeChat's async post-launch rebind cannot jump or clip the card.
                applyMainListTopOffset(
                    decor = decor,
                    mainList = activeList,
                    statusBarH = resolveStatusBarHeightPx(),
                    density = activity.resources.displayMetrics.density
                )
            }
        }
    }

    private fun isListActivelyScrolledOrPressed(list: ViewGroup): Boolean {
        if (list.isPressed) return true
        // Before the user has actually touched the screen, do not treat WeChat's async
        // PullDownListView negative offset (first.top < 0) as user scrolling.
        if (!userHasInteracted) return false
        if (list.translationY != 0f || list.scrollY != 0) return true
        val parent = list.parent as? View
        if (parent != null && (parent.translationY != 0f || parent.scrollY != 0)) return true
        if (list is AbsListView) {
            if (list.firstVisiblePosition > 0) return true
            if (list.childCount > 0 && list.getChildAt(0).top != 0) return true
        }
        return false
    }

    private fun scanAndApply(forceRefresh: Boolean) {
        val decor = activity.window?.decorView ?: return
        if (!decor.isAttachedToWindow) return
        lastFullScanMs = SystemClock.uptimeMillis()
        val isDark = isNightMode(activity)
        val list = findMainProfileList(decor)
        trackedListRef = WeakReference(list)
        val scrolling = list != null && isListActivelyScrolledOrPressed(list)
        if (list != null && list.isShown && list.visibility == View.VISIBLE) {
            applyToList(list, isDark, forceRefresh, isScrolling = scrolling)
        }
        if (!scrolling) {
            lastChromeAuditMs = SystemClock.uptimeMillis()
            applyChromeImmersive(decor, list, isDark)
        }
    }

    private fun findMainProfileList(decor: View): ViewGroup? {
        val byId = decor.findViewById<View>(android.R.id.list)
        if (byId is ViewGroup && (byId is AbsListView || isRecyclerView(byId)) &&
            byId.visibility == View.VISIBLE
        ) {
            return byId
        }
        val screenW = activity.resources.displayMetrics.widthPixels
        var best: ViewGroup? = null
        var bestArea = 0L
        fun walk(v: View) {
            if (v.visibility != View.VISIBLE) return
            val tag = v.tag as? String
            if (tag != null && tag.startsWith("Hchat_")) return
            if ((v is AbsListView || isRecyclerView(v)) && v is ViewGroup) {
                if (v.width >= (screenW * 0.7f).roundToInt() && v.height >= (screenW * 0.25f).roundToInt()) {
                    val area = v.width.toLong() * v.height.toLong()
                    if (area > bestArea) {
                        bestArea = area
                        best = v
                    }
                    return
                }
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        walk(decor)
        return best
    }

    @Suppress("DEPRECATION")
    private fun applyChromeImmersive(decor: View, mainList: ViewGroup?, isDark: Boolean) {
        val window = activity.window ?: return
        val density = activity.resources.displayMetrics.density
        val hasWallpaper = mainList != null && hasNonColorBackgroundAncestor(mainList, isDark)
        val targetColor = if (hasWallpaper) {
            AndroidColor.TRANSPARENT
        } else {
            resolvePageBgColor(mainList, isDark)
        }

        if (savedStatusBar == null) {
            val attrs = window.attributes
            val lightStatusAppearance = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching {
                    window.insetsController?.systemBarsAppearance?.and(
                        WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                    )
                }.getOrNull()
            } else {
                null
            }
            savedStatusBar = SavedStatusBarState(
                statusBarColor = window.statusBarColor,
                contrastEnforced = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    window.isStatusBarContrastEnforced
                } else {
                    null
                },
                hadDrawsSystemBarBackgrounds =
                    (attrs.flags and WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS) != 0,
                hadTranslucentStatus =
                    (attrs.flags and WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS) != 0,
                originalSystemUiVisibility = decor.systemUiVisibility,
                originalLightStatusAppearance = lightStatusAppearance
            )
        }

        if ((window.attributes.flags and WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS) != 0) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS)
        }
        if ((window.attributes.flags and WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS) == 0) {
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        }
        if (window.statusBarColor != targetColor) {
            window.statusBarColor = targetColor
        }
        val statusBgView = decor.findViewById<View>(android.R.id.statusBarBackground)
        if (statusBgView != null) {
            val curBg = (statusBgView.background as? ColorDrawable)?.color
            if (curBg != targetColor) {
                statusBgView.setBackgroundColor(targetColor)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && window.isStatusBarContrastEnforced) {
            window.isStatusBarContrastEnforced = false
        }

        val lightIcons = !isDark
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                window.insetsController?.setSystemBarsAppearance(
                    if (lightIcons) WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS else 0,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                )
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val curFlags = decor.systemUiVisibility
            val nextFlags = if (lightIcons) {
                curFlags or View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
            } else {
                curFlags and View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
            }
            if (nextFlags != curFlags) {
                decor.systemUiVisibility = nextFlags
            }
        }

        // Sync DecorView, content root, list & immediate ancestors to page background so pulling
        // down never exposes a white windowBackground / header strip.
        val contentRoot = decor.findViewById<View>(android.R.id.content) ?: decor
        if (!hasWallpaper) {
            syncWhiteOrNullBgToTarget(decor, targetColor, isDark, replaceNull = true)
            if (contentRoot !== decor) {
                syncWhiteOrNullBgToTarget(contentRoot, targetColor, isDark, replaceNull = true)
            }
        }
        if (mainList != null) {
            if (!hasWallpaper && mainList.background == null) {
                syncWhiteOrNullBgToTarget(mainList, targetColor, isDark, replaceNull = true)
            } else {
                syncWhiteOrNullBgToTarget(mainList, targetColor, isDark, replaceNull = false)
            }
            if (!hasWallpaper) {
                var p: View? = mainList.parent as? View
                var pDepth = 0
                while (p != null && pDepth < 4) {
                    syncWhiteOrNullBgToTarget(p, targetColor, isDark, replaceNull = true)
                    p = p.parent as? View
                    pDepth++
                }
            }
            if (mainList is ListView) {
                if (!savedListDividers.containsKey(mainList)) {
                    savedListDividers[mainList] = SavedListDivider(mainList.divider, mainList.dividerHeight)
                }
                val curDiv = mainList.divider
                if (curDiv !is ColorDrawable || curDiv.color != AndroidColor.TRANSPARENT ||
                    mainList.dividerHeight != 0
                ) {
                    mainList.divider = ColorDrawable(AndroidColor.TRANSPARENT)
                    mainList.dividerHeight = 0
                }
                val osHeader = runCatching { mainList.overscrollHeader }.getOrNull()
                if (osHeader != null && isSolidWhiteOrLightCardDrawable(osHeader, isDark)) {
                    if (!savedListOverscrolls.containsKey(mainList)) {
                        savedListOverscrolls[mainList] = osHeader
                    }
                    mainList.overscrollHeader = ColorDrawable(targetColor)
                }
            }
            mainList.clipToPadding = false
        }

        val screenW = activity.resources.displayMetrics.widthPixels
        val maxDividerPx = (2.5f * density).roundToInt().coerceAtLeast(2)
        val statusBarH = resolveStatusBarHeightPx()
        val maxActionBarBottomY = statusBarH + (86f * density).roundToInt()

        fun walkChrome(v: View, depth: Int) {
            if (depth > 8 || v === mainList) return
            val tag = v.tag as? String
            if (tag != null && tag.startsWith("Hchat_")) return
            val clsName = v.javaClass.name
            if (clsName.contains("ComposeView")) return

            if (v is ViewGroup && clsName.contains("StatusBar", ignoreCase = true)) {
                syncDrawStatusBarLayout(v, targetColor, isDark)
            }

            // Hide hairline divider below the top action bar.
            if (v.visibility == View.VISIBLE && v !is ViewGroup && v !is TextView && v !is ImageView) {
                if (v.height in 1..maxDividerPx && v.width >= (screenW * 0.4f).roundToInt()) {
                    v.getLocationInWindow(tmpLoc)
                    if (tmpLoc[1] <= maxActionBarBottomY) {
                        if (!hiddenDividers.containsKey(v)) hiddenDividers[v] = v.visibility
                        v.visibility = View.INVISIBLE
                        return
                    }
                }
            }

            val isWideChromeNode = if (v is ImageView) {
                v.width >= (screenW * 0.65f).roundToInt() && v.height >= (36f * density).roundToInt()
            } else {
                v.width == 0 || v.width >= (screenW * 0.65f).roundToInt()
            }
            if (isWideChromeNode) {
                syncWhiteOrNullBgToTarget(v, targetColor, isDark, replaceNull = false)
                if (v is ImageView) {
                    val d = v.drawable
                    if (d != null && isSolidWhiteOrLightCardDrawable(d, isDark)) {
                        if (!clearedImageDrawables.containsKey(v)) clearedImageDrawables[v] = d
                        v.setImageDrawable(null)
                    }
                }
            }

            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    walkChrome(v.getChildAt(i), depth + 1)
                }
            }
        }

        walkChrome(decor, 0)

        // Position the profile list cleanly below the status bar + top action bar so the top
        // rounded border of the profile card is completely visible with a clean breathing gap.
        if (mainList != null && mainList.isAttachedToWindow && mainList.width > 0) {
            applyMainListTopOffset(decor, mainList, statusBarH, density)
        }
    }

    private fun applyMainListTopOffset(
        decor: View,
        mainList: ViewGroup,
        statusBarH: Int,
        density: Float
    ) {
        if (isListActivelyScrolledOrPressed(mainList)) return
        // Before the user interacts with the page, reset any async PullDownListView negative
        // scroll offset so WeChat never clips the top half of the avatar/card under the ActionBar.
        if (!userHasInteracted && mainList is ListView && mainList.childCount > 0) {
            val first = mainList.getChildAt(0)
            if (mainList.firstVisiblePosition > 0 || first.top < 0) {
                mainList.setSelectionFromTop(0, 0)
                needCancelPreDrawFrame = true
            }
        }
        val topChromeBottom = resolveTopActionBarBottomInWindow(decor, mainList, statusBarH, density)
        // Always anchor mainList cleanly 8dp below the top action bar. Never subtract
        // headerExtraTopInsetPx from safeTopInWindow so the top card can never be pulled up
        // underneath the ActionBar and clipped.
        val safeTopInWindow = topChromeBottom + (8f * density).roundToInt()
        val lp = mainList.layoutParams as? ViewGroup.MarginLayoutParams ?: return
        val baseMargin = savedListTopMargins.getOrPut(mainList) { lp.topMargin }
        // Only adjust topMargin when layout is settled (!isLayoutRequested) so we never double-add
        // delta before a pending layout pass updates getLocationInWindow().
        if (mainList.isLayoutRequested) return
        mainList.getLocationInWindow(tmpLoc)
        val currentTopInWin = tmpLoc[1]
        val deltaNeeded = safeTopInWindow - currentTopInWin
        if (kotlin.math.abs(deltaNeeded) < 2) return
        val desiredTopMargin = (lp.topMargin + deltaNeeded).coerceAtLeast(baseMargin)
        if (lp.topMargin != desiredTopMargin) {
            lp.topMargin = desiredTopMargin
            mainList.layoutParams = lp
            needCancelPreDrawFrame = true
        }
    }

    private fun resolveTopActionBarBottomInWindow(
        decor: View,
        mainList: ViewGroup,
        statusBarH: Int,
        density: Float
    ): Int {
        val screenW = activity.resources.displayMetrics.widthPixels
        val minBarBottom = statusBarH + (44f * density).roundToInt()
        val maxBarBottom = statusBarH + (64f * density).roundToInt()
        val maxBtnTopY = statusBarH + (54f * density).roundToInt()
        val minIconPx = (16f * density).roundToInt()
        val maxIconPx = (56f * density).roundToInt()
        var detectedBottom = 0

        fun walk(v: View, depth: Int) {
            if (depth > 8 || v === mainList || v.visibility != View.VISIBLE || v.height <= 0) return
            val tag = v.tag as? String
            if (tag != null && tag.startsWith("Hchat_")) return
            val clsName = v.javaClass.name
            if (clsName.contains("ActionBar", ignoreCase = true) ||
                clsName.contains("Toolbar", ignoreCase = true)
            ) {
                if (v.width >= (screenW * 0.6f).roundToInt()) {
                    v.getLocationInWindow(tmpLoc)
                    val bottom = tmpLoc[1] + v.height
                    if (tmpLoc[1] <= statusBarH + (16f * density).roundToInt() &&
                        bottom in minBarBottom..(maxBarBottom + (12f * density).roundToInt())
                    ) {
                        if (bottom > detectedBottom) detectedBottom = bottom
                    }
                }
            }
            if (v is ImageView && v.width in minIconPx..maxIconPx && v.height in minIconPx..maxIconPx) {
                v.getLocationInWindow(tmpLoc)
                val y = tmpLoc[1]
                if (y in statusBarH..maxBtnTopY) {
                    val bottom = y + v.height + (10f * density).roundToInt()
                    if (bottom > detectedBottom) detectedBottom = bottom
                }
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i), depth + 1)
            }
        }
        walk(decor, 0)
        return if (detectedBottom > 0) {
            detectedBottom.coerceIn(minBarBottom, maxBarBottom)
        } else {
            statusBarH + (50f * density).roundToInt()
        }
    }

    private fun applyToList(
        list: ViewGroup,
        isDark: Boolean,
        forceRefresh: Boolean,
        isScrolling: Boolean
    ) {
        val density = activity.resources.displayMetrics.density
        val backdropSource = resolveBackdropSource(list)
        for (i in 0 until list.childCount) {
            val child = list.getChildAt(i)
            if (child.visibility != View.VISIBLE) continue
            // Always strip pure white backgrounds on blank / pull-down spacer headers even when height == 0.
            if (child.height <= 0 || child.width <= 0) {
                if (!hasAnyText(child) && !hasAnyVisualImage(child)) {
                    clearBlankSpacerBackgrounds(child, isDark, depth = 0)
                }
                continue
            }
            processListChild(child, backdropSource, isDark, density, forceRefresh, isScrolling, depth = 0)
        }
    }

    private fun processListChild(
        view: View,
        backdropSource: View?,
        isDark: Boolean,
        density: Float,
        forceRefresh: Boolean,
        isScrolling: Boolean,
        depth: Int
    ) {
        val hDp = view.height / density
        val wDp = view.width / density
        if (wDp < 180f) return

        // 1. Contact / Self profile header card (avatar + nickname + WeChat ID / wxid / region).
        if (isContactProfileHeader(view, hDp, density)) {
            styleProfileHeader(view, backdropSource, isDark, density, forceRefresh, isScrolling)
            return
        }

        // 2. Unpack tall vertical container if it bundles multiple full-width preference rows.
        if (depth < 2 && hDp > 145f && view is ViewGroup && view.childCount >= 2) {
            val subRows = ArrayList<View>(view.childCount)
            for (i in 0 until view.childCount) {
                val c = view.getChildAt(i)
                val chDp = c.height / density
                if (c.visibility == View.VISIBLE &&
                    chDp in 36f..140f &&
                    c.width >= view.width * 0.8f &&
                    hasAnyText(c)
                ) {
                    subRows.add(c)
                }
            }
            if (subRows.size >= 2) {
                clearInnerSolidBackground(view)
                subRows.forEach { sub ->
                    processListChild(sub, backdropSource, isDark, density, forceRefresh, isScrolling, depth + 1)
                }
                return
            }
        }

        // 3. Blank spacing rows (no text and no visual images): clear any solid white fill so the
        // unified page background shows cleanly between cards.
        if (hDp < 32f || (!hasAnyText(view) && !hasAnyVisualImage(view))) {
            clearBlankSpacerBackgrounds(view, isDark, depth = 0)
            return
        }

        // 4. Functional / action rows ("朋友资料", "进群方式", "朋友圈", "视频号", "发消息", "音视频通话"...).
        if (hDp <= 260f) {
            styleContactItemRow(view, backdropSource, isDark, density, forceRefresh)
        }
    }

    private fun styleProfileHeader(
        header: View,
        backdropSource: View?,
        isDark: Boolean,
        density: Float,
        forceRefresh: Boolean,
        isScrolling: Boolean
    ) {
        val topGapDp = 6
        val bottomGapDp = 6
        val topGapPx = (topGapDp * density).roundToInt()
        val bottomGapPx = (bottomGapDp * density).roundToInt()
        val innerPadVPx = (config.contactProfileVerticalPadding * density).roundToInt()

        val existing = styledHeaders[header]
        val hasOurDrawable = header.background is LiquidGlassCardDrawable

        // During active scrolling/flinging or when header is partially scrolled off-screen,
        // never mutate paddings/margins/insets (zero requestLayout) so scrolling stays jitter-free.
        if ((isScrolling || header.top < 0) && existing != null && hasOurDrawable && !forceRefresh) {
            cleanHeaderBackgroundsOnly(header, isDark, density)
            return
        }

        // While stationary at the top, always run cleanHeaderDescendants (idempotent: zero writes
        // once collapsed) so async WeChat profile binds cannot re-introduce top spacer padding.
        val layoutMutated = cleanHeaderDescendants(header, isDark, density)
        if (layoutMutated) {
            needCancelPreDrawFrame = true
        }

        // While stationary at the top and layout is settled (no pending requestLayout from just
        // collapsing an async spacer/padding), keep the symmetric extra top inset up to date;
        // otherwise freeze to the last stable value so an unsettled frame never pushes the card down.
        val extraTopInsetDp = if (!isScrolling && !layoutMutated && !needCancelPreDrawFrame &&
            header.top >= 0 && header.height > 0
        ) {
            val measured = computeSymmetricExtraTopInsetDp(header, topGapPx, bottomGapPx, innerPadVPx, density)
            lockedExtraTopInsetDp = measured
            measured
        } else {
            lockedExtraTopInsetDp ?: 0
        }
        val headerSig = styleSignature * 31 + extraTopInsetDp

        val sidePx = (config.contactProfileSideMargin * density).roundToInt()
        if (existing != null && existing.signature == headerSig && hasOurDrawable && !forceRefresh) {
            val desiredL = existing.paddingLeft + sidePx
            val desiredR = existing.paddingRight + sidePx
            val desiredT = topGapPx + innerPadVPx
            val desiredB = bottomGapPx + innerPadVPx
            if (header.paddingLeft != desiredL || header.paddingTop != desiredT ||
                header.paddingRight != desiredR || header.paddingBottom != desiredB
            ) {
                header.setPadding(desiredL, desiredT, desiredR, desiredB)
                needCancelPreDrawFrame = true
            }
            return
        }

        val saved = existing ?: RowSavedState(
            background = header.background,
            paddingLeft = header.paddingLeft,
            paddingTop = header.paddingTop,
            paddingRight = header.paddingRight,
            paddingBottom = header.paddingBottom,
            originalElevation = header.elevation,
            signature = 0
        ).also { styledHeaders[header] = it }

        val style = LiquidGlassCardStyle(
            glassEnabled = config.contactProfileGlassEnabled,
            cornerRadiusDp = config.contactProfileCornerRadius,
            blurRadiusDp = config.contactProfileBlurRadius,
            bgAlpha = config.contactProfileBgAlpha,
            refractionDp = 0,
            dispersion = false,
            isDark = isDark,
            insetLeftDp = config.contactProfileSideMargin,
            insetTopDp = topGapDp + extraTopInsetDp,
            insetRightDp = config.contactProfileSideMargin,
            insetBottomDp = bottomGapDp
        )
        if (header.elevation != 0f) header.elevation = 0f
        val reusedCard = saved.cardDrawable
        val cardDrawable = if (reusedCard != null) {
            reusedCard.updateStyle(style)
            reusedCard
        } else {
            LiquidGlassCardDrawable(
                hostViewRef = WeakReference(header),
                initialBackdropSourceRef = backdropSource?.let(::WeakReference),
                initialStyle = style,
                density = density
            ).also { saved.cardDrawable = it }
        }
        if (header.background !== cardDrawable) {
            header.background = cardDrawable
        }

        val desiredL = saved.paddingLeft + sidePx
        val desiredR = saved.paddingRight + sidePx
        val desiredT = topGapPx + innerPadVPx
        val desiredB = bottomGapPx + innerPadVPx
        if (header.paddingLeft != desiredL || header.paddingTop != desiredT ||
            header.paddingRight != desiredR || header.paddingBottom != desiredB
        ) {
            header.setPadding(desiredL, desiredT, desiredR, desiredB)
            needCancelPreDrawFrame = true
        }

        saved.signature = headerSig
    }

    /**
     * Lightweight, layout-free pass for cached frames / active scrolling: strips re-bound solid
     * white backgrounds without mutating padding, margins, or visibility (zero requestLayout).
     */
    private fun cleanHeaderBackgroundsOnly(header: View, isDark: Boolean, density: Float) {
        if (header !is ViewGroup) return
        val headerW = header.width
        fun walk(v: View) {
            if (v.visibility != View.VISIBLE) return
            if (isSmallStatusPill(v, headerW, density)) return
            if (v is ImageView) {
                if (headerW > 0 && v.width >= headerW * 0.60f && v.height >= (45f * density).roundToInt()) {
                    clearInnerSolidBackground(v)
                    clearInnerForeground(v)
                    val d = v.drawable
                    if (d != null && isSolidWhiteOrLightCardDrawable(d, isDark)) {
                        if (!clearedImageDrawables.containsKey(v)) clearedImageDrawables[v] = d
                        v.setImageDrawable(null)
                    }
                }
                return
            }
            if (v is TextView) {
                if (headerW > 0 && v.width >= headerW * 0.55f && v.background != null) {
                    clearInnerSolidBackground(v)
                }
                return
            }
            val isWide = headerW <= 0 || v.width == 0 || v.width >= headerW * 0.45f ||
                v.layoutParams?.width == ViewGroup.LayoutParams.MATCH_PARENT
            if (isWide) {
                clearInnerSolidBackground(v)
                clearInnerForeground(v)
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        for (i in 0 until header.childCount) walk(header.getChildAt(i))
    }

    private fun computeSymmetricExtraTopInsetDp(
        header: View,
        topGapPx: Int,
        bottomGapPx: Int,
        innerPadVPx: Int,
        density: Float
    ): Int {
        if (header.height <= 0 || !header.isAttachedToWindow) return 0
        val bounds = measureHeaderContentBounds(header, density) ?: return 0
        val minContentTop = bounds.first
        val maxContentBottom = bounds.second
        val actualTopInner = minContentTop - topGapPx
        val actualBottomInner = (header.height - bottomGapPx - maxContentBottom).coerceAtLeast(innerPadVPx)
        val diff = actualTopInner - actualBottomInner
        return if (diff > (3f * density).roundToInt()) {
            (diff / density).roundToInt().coerceIn(0, 28)
        } else {
            0
        }
    }

    private fun measureHeaderContentBounds(header: View, density: Float): Pair<Int, Int>? {
        header.getLocationInWindow(tmpLoc)
        val headerTopWin = tmpLoc[1]
        val minImgPx = (14f * density).roundToInt()
        val maxImgPx = (100f * density).roundToInt()
        val loc = IntArray(2)
        var minTop = Int.MAX_VALUE
        var maxBottom = Int.MIN_VALUE

        fun walk(v: View) {
            if (v.visibility != View.VISIBLE || v.height <= 0 || v.width <= 0) return
            val isContentLeaf = (v is TextView && !v.text.isNullOrBlank()) ||
                (v is ImageView && v.drawable != null && v.width in minImgPx..maxImgPx && v.height in minImgPx..maxImgPx)
            if (isContentLeaf) {
                v.getLocationInWindow(loc)
                val relTop = loc[1] - headerTopWin
                val relBottom = relTop + v.height
                if (relTop < minTop) minTop = relTop
                if (relBottom > maxBottom) maxBottom = relBottom
                return
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        walk(header)
        if (minTop == Int.MAX_VALUE || maxBottom <= minTop) return null
        return minTop to maxBottom
    }

    private fun styleContactItemRow(
        row: View,
        backdropSource: View?,
        isDark: Boolean,
        density: Float,
        forceRefresh: Boolean
    ) {
        val existing = styledRows[row]
        val hasOurDrawable = row.background is LiquidGlassCardDrawable
        if (existing != null && existing.signature == styleSignature && hasOurDrawable && !forceRefresh) {
            cleanItemRowDescendants(row, isDark, density)
            return
        }

        val saved = existing ?: RowSavedState(
            background = row.background,
            paddingLeft = row.paddingLeft,
            paddingTop = row.paddingTop,
            paddingRight = row.paddingRight,
            paddingBottom = row.paddingBottom,
            originalElevation = row.elevation,
            signature = 0
        ).also { styledRows[row] = it }

        val gapTopDp = 3
        val gapBottomDp = 3
        val style = LiquidGlassCardStyle(
            glassEnabled = config.contactProfileGlassEnabled,
            cornerRadiusDp = config.contactProfileCornerRadius,
            blurRadiusDp = config.contactProfileBlurRadius,
            bgAlpha = config.contactProfileBgAlpha,
            refractionDp = 0,
            dispersion = false,
            isDark = isDark,
            insetLeftDp = config.contactProfileSideMargin,
            insetTopDp = gapTopDp,
            insetRightDp = config.contactProfileSideMargin,
            insetBottomDp = gapBottomDp
        )
        if (row.elevation != 0f) row.elevation = 0f
        row.background = LiquidGlassCardDrawable(
            hostViewRef = WeakReference(row),
            initialBackdropSourceRef = backdropSource?.let(::WeakReference),
            initialStyle = style,
            density = density
        )

        val sidePx = (config.contactProfileSideMargin * density).roundToInt()
        val topPx = (gapTopDp * density).roundToInt()
        val bottomPx = (gapBottomDp * density).roundToInt()
        val desiredL = saved.paddingLeft + sidePx
        val desiredR = saved.paddingRight + sidePx
        val desiredT = saved.paddingTop + topPx
        val desiredB = saved.paddingBottom + bottomPx
        if (row.paddingLeft != desiredL || row.paddingTop != desiredT ||
            row.paddingRight != desiredR || row.paddingBottom != desiredB
        ) {
            row.setPadding(desiredL, desiredT, desiredR, desiredB)
        }

        cleanItemRowDescendants(row, isDark, density)
        saved.signature = styleSignature
    }

    private fun cleanHeaderDescendants(header: View, isDark: Boolean, density: Float): Boolean {
        if (header !is ViewGroup) return false
        val headerW = header.width
        val maxDividerPx = (2.5f * density).roundToInt().coerceAtLeast(2)
        val excessTopPadPx = (6f * density).roundToInt()
        val excessBottomPadPx = (14f * density).roundToInt()
        val excessTopMarginPx = (6f * density).roundToInt()
        val minTopSpacerPx = (10f * density).roundToInt()
        var layoutMutated = false

        header.getLocationInWindow(tmpLoc)
        val headerTopWin = tmpLoc[1]
        val contentBounds = if (header.isAttachedToWindow && header.height > 0) {
            measureHeaderContentBounds(header, density)
        } else {
            null
        }
        val minContentTop = contentBounds?.first ?: Int.MAX_VALUE
        val nodeLoc = IntArray(2)

        fun collapseExcessTopMarginIfTopmost(v: View) {
            val lp = v.layoutParams as? ViewGroup.MarginLayoutParams ?: return
            if (lp.topMargin <= excessTopMarginPx) return
            if (contentBounds != null) {
                v.getLocationInWindow(nodeLoc)
                val relTop = nodeLoc[1] - headerTopWin
                // Only collapse topMargin on topmost wrapper / first row so inter-line spacing
                // between nickname / WeChat ID / region / wxid stays untouched.
                if (relTop > minContentTop + (8f * density).roundToInt()) return
            }
            if (!savedInnerTopMargins.containsKey(v)) {
                savedInnerTopMargins[v] = lp.topMargin
            }
            lp.topMargin = 0
            v.layoutParams = lp
            layoutMutated = true
        }

        fun walk(v: View, depth: Int) {
            if (v.visibility != View.VISIBLE) return
            if (isSmallStatusPill(v, headerW, density)) return

            if (v !is ViewGroup && v !is TextView && v !is ImageView) {
                val isLine = v.height in 1..maxDividerPx && (headerW <= 0 || v.width > headerW * 0.35f)
                if (isLine) {
                    if (!hiddenDividers.containsKey(v)) hiddenDividers[v] = v.visibility
                    v.visibility = View.INVISIBLE
                    return
                }
                // Collapse blank top spacer Views sitting above the avatar/nickname.
                if (depth <= 5 && v.height >= minTopSpacerPx && contentBounds != null) {
                    v.getLocationInWindow(nodeLoc)
                    val relBottom = (nodeLoc[1] - headerTopWin) + v.height
                    if (relBottom <= minContentTop + (4f * density).roundToInt()) {
                        if (!hiddenDividers.containsKey(v)) hiddenDividers[v] = v.visibility
                        v.visibility = View.GONE
                        layoutMutated = true
                        return
                    }
                }
                val isWide = headerW <= 0 || v.width == 0 || v.width >= headerW * 0.45f ||
                    v.layoutParams?.width == ViewGroup.LayoutParams.MATCH_PARENT
                if (isWide) {
                    clearInnerSolidBackground(v)
                    clearInnerForeground(v)
                }
                return
            }

            if (v is ImageView) {
                val isWideBackdrop = headerW > 0 &&
                    v.width >= headerW * 0.60f &&
                    v.height >= (45f * density).roundToInt()
                if (isWideBackdrop) {
                    clearInnerSolidBackground(v)
                    clearInnerForeground(v)
                    val d = v.drawable
                    if (d != null && isSolidWhiteOrLightCardDrawable(d, isDark)) {
                        if (!clearedImageDrawables.containsKey(v)) clearedImageDrawables[v] = d
                        v.setImageDrawable(null)
                    }
                } else if (depth <= 5) {
                    collapseExcessTopMarginIfTopmost(v)
                }
                return
            }

            if (v is TextView) {
                if (headerW > 0 && v.width >= headerW * 0.55f && v.background != null) {
                    clearInnerSolidBackground(v)
                }
                if (depth <= 5) {
                    collapseExcessTopMarginIfTopmost(v)
                }
                return
            }

            if (v is ViewGroup) {
                // Collapse any pure-blank placeholder ViewGroup sitting strictly above the avatar/nickname
                // (even when it wraps invisible/blank spacer children).
                if (depth <= 5 && v.height >= minTopSpacerPx && contentBounds != null &&
                    !hasAnyText(v) && !hasAnyVisualImage(v)
                ) {
                    v.getLocationInWindow(nodeLoc)
                    val relBottom = (nodeLoc[1] - headerTopWin) + v.height
                    if (relBottom <= minContentTop + (4f * density).roundToInt()) {
                        if (!hiddenDividers.containsKey(v)) hiddenDividers[v] = v.visibility
                        v.visibility = View.GONE
                        layoutMutated = true
                        return
                    }
                }
                val isWide = headerW <= 0 || v.width == 0 || v.width >= headerW * 0.45f ||
                    v.layoutParams?.width == ViewGroup.LayoutParams.MATCH_PARENT
                if (isWide) {
                    clearInnerSolidBackground(v)
                    clearInnerForeground(v)
                }
                if (depth <= 6) {
                    if (v.minimumHeight > 0 && isWide) {
                        if (!savedInnerMinHeights.containsKey(v)) {
                            savedInnerMinHeights[v] = v.minimumHeight
                        }
                        v.minimumHeight = 0
                        layoutMutated = true
                    }
                    if (v.paddingTop > excessTopPadPx || (isWide && v.paddingBottom > excessBottomPadPx)) {
                        val savedPad = savedInnerPaddings.getOrPut(v) {
                            SavedPadding(v.paddingLeft, v.paddingTop, v.paddingRight, v.paddingBottom)
                        }
                        val nextTop = if (v.paddingTop > excessTopPadPx || savedPad.top > excessTopPadPx) 0 else savedPad.top
                        val nextBottom = if (isWide && (v.paddingBottom > excessBottomPadPx || savedPad.bottom > excessBottomPadPx)) 0 else savedPad.bottom
                        if (v.paddingTop != nextTop || v.paddingBottom != nextBottom) {
                            v.setPadding(savedPad.left, nextTop, savedPad.right, nextBottom)
                            layoutMutated = true
                        }
                    }
                    collapseExcessTopMarginIfTopmost(v)
                }
                for (i in 0 until v.childCount) {
                    walk(v.getChildAt(i), depth + 1)
                }
            }
        }

        for (i in 0 until header.childCount) {
            walk(header.getChildAt(i), 1)
        }
        return layoutMutated
    }

    private fun cleanItemRowDescendants(row: View, isDark: Boolean, density: Float) {
        if (row !is ViewGroup) return
        val rowW = row.width
        val maxDividerPx = (2.5f * density).roundToInt().coerceAtLeast(2)

        fun walk(v: View) {
            if (v.visibility != View.VISIBLE) return
            if (v !is ViewGroup && v !is TextView && v !is ImageView) {
                val isLine = v.height in 1..maxDividerPx && (rowW <= 0 || v.width > rowW * 0.35f)
                if (isLine) {
                    if (!hiddenDividers.containsKey(v)) hiddenDividers[v] = v.visibility
                    v.visibility = View.INVISIBLE
                    return
                }
                val isWide = rowW <= 0 || v.width == 0 || v.width >= rowW * 0.45f ||
                    v.layoutParams?.width == ViewGroup.LayoutParams.MATCH_PARENT
                if (isWide) {
                    clearInnerSolidBackground(v)
                    clearInnerForeground(v)
                }
                return
            }
            if (v is ImageView) {
                val isWideBackdrop = rowW > 0 &&
                    v.width >= rowW * 0.70f &&
                    v.height >= (40f * density).roundToInt()
                if (isWideBackdrop) {
                    clearInnerSolidBackground(v)
                    val d = v.drawable
                    if (d != null && isSolidWhiteOrLightCardDrawable(d, isDark)) {
                        if (!clearedImageDrawables.containsKey(v)) clearedImageDrawables[v] = d
                        v.setImageDrawable(null)
                    }
                }
                return
            }
            if (v is ViewGroup) {
                val isWide = rowW <= 0 || v.width == 0 || v.width >= rowW * 0.45f ||
                    v.layoutParams?.width == ViewGroup.LayoutParams.MATCH_PARENT
                if (isWide) {
                    clearInnerSolidBackground(v)
                    clearInnerForeground(v)
                }
                for (i in 0 until v.childCount) {
                    walk(v.getChildAt(i))
                }
            } else if (v is TextView && rowW > 0 && v.width >= rowW * 0.55f && v.background != null) {
                clearInnerSolidBackground(v)
            }
        }

        for (i in 0 until row.childCount) {
            walk(row.getChildAt(i))
        }
    }

    private fun clearBlankSpacerBackgrounds(view: View, isDark: Boolean, depth: Int) {
        if (depth > 4 || view.visibility != View.VISIBLE) return
        val bg = view.background
        if (bg != null && bg !is LiquidGlassCardDrawable && isSolidWhiteOrLightCardDrawable(bg, isDark)) {
            clearInnerSolidBackground(view)
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                clearBlankSpacerBackgrounds(view.getChildAt(i), isDark, depth + 1)
            }
        }
    }

    private fun clearInnerSolidBackground(view: View) {
        val bg = view.background ?: return
        if (bg is LiquidGlassCardDrawable) return
        if (bg is ColorDrawable && bg.color == AndroidColor.TRANSPARENT) return
        if (!clearedInnerBgs.containsKey(view)) {
            clearedInnerBgs[view] = bg
        }
        val pl = view.paddingLeft
        val pt = view.paddingTop
        val pr = view.paddingRight
        val pb = view.paddingBottom
        view.background = null
        view.setPadding(pl, pt, pr, pb)
    }

    private fun clearInnerForeground(view: View) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            val fg = view.foreground ?: return
            if (!clearedInnerFgs.containsKey(view)) {
                clearedInnerFgs[view] = fg
            }
            view.foreground = null
        }
    }

    private fun syncWhiteOrNullBgToTarget(
        view: View,
        targetColor: Int,
        isDark: Boolean,
        replaceNull: Boolean
    ) {
        val bg = view.background
        if (bg == null) {
            if (!replaceNull) return
        } else {
            if (bg is LiquidGlassCardDrawable) return
            if (bg is ColorDrawable && bg.color == targetColor) return
            if (!isSolidWhiteOrLightCardDrawable(bg, isDark)) return
        }
        if (!syncedChromeBgs.containsKey(view)) {
            syncedChromeBgs[view] = bg
        }
        val pl = view.paddingLeft
        val pt = view.paddingTop
        val pr = view.paddingRight
        val pb = view.paddingBottom
        view.background = ColorDrawable(targetColor)
        view.setPadding(pl, pt, pr, pb)
    }

    private fun syncDrawStatusBarLayout(layout: ViewGroup, targetColor: Int, isDark: Boolean) {
        if (!savedStatusBarLayouts.containsKey(layout)) {
            val restoreColor = if (isDark) AndroidColor.rgb(0x19, 0x19, 0x19) else AndroidColor.WHITE
            savedStatusBarLayouts[layout] = restoreColor
        }
        val methodHandled = invokeStatusBarLayoutColor(layout, targetColor)
        var fieldMutated = false
        val savedList = savedStatusBarFields.getOrPut(layout) { ArrayList() }
        var cls: Class<*>? = layout.javaClass
        var hops = 0
        while (cls != null && cls != ViewGroup::class.java && cls != View::class.java && hops < 4) {
            val fields = runCatching { cls.declaredFields }.getOrNull() ?: break
            for (f in fields) {
                if (java.lang.reflect.Modifier.isStatic(f.modifiers)) continue
                val type = f.type
                if (type == Paint::class.java) {
                    runCatching {
                        f.isAccessible = true
                        val p = f.get(layout) as? Paint ?: return@runCatching
                        val c = p.color
                        if (c != targetColor && isStatusBarColorCandidate(c, isDark)) {
                            if (savedList.none { it.paintRef === p }) {
                                savedList.add(SavedStatusBarField(f, p, c))
                            }
                            p.color = targetColor
                            fieldMutated = true
                        }
                    }
                } else if (type == Integer.TYPE) {
                    runCatching {
                        f.isAccessible = true
                        val c = f.getInt(layout)
                        if (c != targetColor && isStatusBarColorCandidate(c, isDark)) {
                            if (savedList.none { it.field == f && it.paintRef == null }) {
                                savedList.add(SavedStatusBarField(f, null, c))
                            }
                            f.setInt(layout, targetColor)
                            fieldMutated = true
                        }
                    }
                }
            }
            cls = cls.superclass
            hops++
        }
        if (methodHandled || fieldMutated) {
            layout.invalidate()
        }
    }

    private fun invokeStatusBarLayoutColor(layout: ViewGroup, color: Int): Boolean {
        val m = KavaReflector.findMethodRecursive(layout.javaClass, "setStatusBarColor", Integer.TYPE)
            ?: KavaReflector.findMethodRecursive(
                layout.javaClass,
                "setStatusBarColor",
                Integer.TYPE,
                Boolean::class.javaPrimitiveType!!
            )
            ?: KavaReflector.findMethodRecursive(layout.javaClass, "K", Integer.TYPE, Boolean::class.javaPrimitiveType!!)
            ?: KavaReflector.findMethodRecursive(layout.javaClass, "L", Integer.TYPE, Boolean::class.javaPrimitiveType!!)
        if (m != null) {
            return runCatching {
                if (m.parameterTypes.size == 1) {
                    m.invoke(layout, color)
                } else {
                    m.invoke(layout, color, !isNightMode(activity))
                }
                true
            }.getOrDefault(false)
        }
        return false
    }

    private fun isStatusBarColorCandidate(color: Int, isDark: Boolean): Boolean {
        val a = AndroidColor.alpha(color)
        if (a < 230) return false
        val r = AndroidColor.red(color)
        val g = AndroidColor.green(color)
        val b = AndroidColor.blue(color)
        return if (!isDark) {
            r >= 242 && g >= 242 && b >= 242
        } else {
            r in 20..48 && g in 20..48 && b in 20..48
        }
    }

    private fun isSolidWhiteOrLightCardDrawable(drawable: Drawable, isDark: Boolean): Boolean {
        if (drawable is ColorDrawable) {
            val c = drawable.color
            val a = AndroidColor.alpha(c)
            if (a < 220) return false
            val r = AndroidColor.red(c)
            val g = AndroidColor.green(c)
            val b = AndroidColor.blue(c)
            return if (!isDark) {
                r >= 242 && g >= 242 && b >= 242
            } else {
                r in 22..48 && g in 22..48 && b in 22..48
            }
        }
        solidWhiteDrawableCache[drawable]?.let { return it }
        val result = runCatching {
            val bmp = Bitmap.createBitmap(4, 4, Bitmap.Config.ARGB_8888)
            try {
                val canvas = Canvas(bmp)
                val origBounds = drawable.copyBounds()
                drawable.setBounds(0, 0, 4, 4)
                drawable.draw(canvas)
                drawable.bounds = origBounds
                var solidMatches = 0
                for (y in 0 until 4) {
                    for (x in 0 until 4) {
                        val px = bmp.getPixel(x, y)
                        val a = AndroidColor.alpha(px)
                        val r = AndroidColor.red(px)
                        val g = AndroidColor.green(px)
                        val b = AndroidColor.blue(px)
                        val matched = if (!isDark) {
                            a >= 220 && r >= 242 && g >= 242 && b >= 242
                        } else {
                            a >= 220 && r in 22..48 && g in 22..48 && b in 22..48
                        }
                        if (matched) solidMatches++
                    }
                }
                solidMatches >= 14
            } finally {
                bmp.recycle()
            }
        }.getOrDefault(false)
        solidWhiteDrawableCache[drawable] = result
        return result
    }

    private fun isContactProfileHeader(view: View, hDp: Float, density: Float): Boolean {
        if (hDp < 88f) return false
        if (containsContactHeaderKeyword(view)) return true
        return hasLargeAvatar(view, density) && hasAnyText(view)
    }

    private fun containsContactHeaderKeyword(view: View): Boolean {
        if (view is TextView) {
            val t = view.text?.toString().orEmpty()
            if (t.contains("微信号") || t.contains("地区") || t.contains("昵称：") ||
                t.contains("昵称:") || t.contains("wxid") || t.contains("好友时间")
            ) {
                return true
            }
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                if (containsContactHeaderKeyword(view.getChildAt(i))) return true
            }
        }
        return false
    }

    private fun hasLargeAvatar(view: View, density: Float): Boolean {
        val minPx = (48f * density).roundToInt()
        val maxPx = (92f * density).roundToInt()
        if (view is ImageView && view.drawable != null &&
            view.width in minPx..maxPx && view.height in minPx..maxPx
        ) {
            return true
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                if (hasLargeAvatar(view.getChildAt(i), density)) return true
            }
        }
        return false
    }

    private fun isSmallStatusPill(view: View, headerWidth: Int, density: Float): Boolean {
        if (headerWidth <= 0) return false
        val maxPillH = (46f * density).roundToInt()
        if (view.height <= 0 || view.height > maxPillH) return false
        if (view.width <= 0 || view.width >= headerWidth * 0.62f) return false
        return containsPillText(view)
    }

    private fun containsPillText(view: View): Boolean {
        if (view is TextView) {
            val t = view.text?.toString().orEmpty()
            if (t.contains("状态") || t.contains("个朋友") || t.contains("位朋友")) return true
        }
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                if (containsPillText(view.getChildAt(i))) return true
            }
        }
        return false
    }

    private fun hasAnyText(view: View): Boolean {
        if (view.visibility != View.VISIBLE) return false
        if (view is TextView && !view.text.isNullOrBlank()) return true
        val n = view.javaClass.name
        if (n.contains("NoMeasuredTextView") || n.contains("NeatTextView")) return true
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                if (hasAnyText(view.getChildAt(i))) return true
            }
        }
        return false
    }

    private fun hasAnyVisualImage(view: View): Boolean {
        if (view.visibility != View.VISIBLE) return false
        if (view is ImageView && view.drawable != null && view.width > 0 && view.height > 0) return true
        if (view is ViewGroup) {
            for (i in 0 until view.childCount) {
                if (hasAnyVisualImage(view.getChildAt(i))) return true
            }
        }
        return false
    }

    private fun hasNonColorBackgroundAncestor(start: View, isDark: Boolean): Boolean {
        var cur: View? = start
        var depth = 0
        while (cur != null && depth < 6) {
            val bg = cur.background
            if (bg is BitmapDrawable && !isSolidWhiteOrLightCardDrawable(bg, isDark)) return true
            cur = cur.parent as? View
            depth++
        }
        return false
    }

    private fun resolvePageBgColor(mainList: ViewGroup?, isDark: Boolean): Int {
        var cur: View? = mainList
        var depth = 0
        while (cur != null && depth < 5) {
            val bg = cur.background
            if (bg is ColorDrawable && AndroidColor.alpha(bg.color) >= 240) {
                val r = AndroidColor.red(bg.color)
                val g = AndroidColor.green(bg.color)
                val b = AndroidColor.blue(bg.color)
                if (!isDark && !(r >= 242 && g >= 242 && b >= 242)) return bg.color
                if (isDark && bg.color != AndroidColor.TRANSPARENT &&
                    !(r in 22..48 && g in 22..48 && b in 22..48)
                ) {
                    return bg.color
                }
            }
            cur = cur.parent as? View
            depth++
        }
        return if (isDark) AndroidColor.rgb(0x11, 0x11, 0x11) else AndroidColor.rgb(0xED, 0xED, 0xED)
    }

    private fun resolveBackdropSource(list: ViewGroup): View? {
        var cur: View? = list
        var depth = 0
        while (cur != null && depth < 5) {
            if (cur.background is BitmapDrawable) return cur
            cur = cur.parent as? View
            depth++
        }
        return activity.window?.decorView
    }

    private fun resolveStatusBarHeightPx(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val top = activity.window?.decorView?.rootWindowInsets
                ?.getInsetsIgnoringVisibility(WindowInsets.Type.statusBars())?.top ?: 0
            if (top > 0) return top
        }
        val res = activity.resources
        val id = res.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) res.getDimensionPixelSize(id) else (28f * res.displayMetrics.density).roundToInt()
    }

    private fun isRecyclerView(view: View): Boolean {
        var current: Class<*>? = view.javaClass
        while (current != null && current != ViewGroup::class.java && current != Any::class.java) {
            if (current.simpleName.endsWith("RecyclerView")) return true
            current = current.superclass
        }
        return false
    }

    @Suppress("DEPRECATION")
    private fun restoreAll() {
        savedStatusBarLayouts.forEach { (layout, origColor) ->
            invokeStatusBarLayoutColor(layout, origColor)
            layout.invalidate()
        }
        savedStatusBarLayouts.clear()

        savedStatusBarFields.forEach { (layout, fields) ->
            fields.forEach { savedField ->
                runCatching {
                    if (savedField.paintRef != null) {
                        savedField.paintRef.color = savedField.originalColor
                    } else {
                        savedField.field.setInt(layout, savedField.originalColor)
                    }
                }
            }
            layout.invalidate()
        }
        savedStatusBarFields.clear()

        syncedChromeBgs.forEach { (v, origBg) ->
            val pl = v.paddingLeft
            val pt = v.paddingTop
            val pr = v.paddingRight
            val pb = v.paddingBottom
            v.background = origBg
            v.setPadding(pl, pt, pr, pb)
        }
        syncedChromeBgs.clear()

        savedListDividers.forEach { (lv, saved) ->
            lv.divider = saved.divider
            lv.dividerHeight = saved.height
        }
        savedListDividers.clear()

        savedListOverscrolls.forEach { (lv, origHeader) ->
            runCatching { lv.overscrollHeader = origHeader }
        }
        savedListOverscrolls.clear()

        styledHeaders.forEach { (row, saved) ->
            row.elevation = saved.originalElevation
            row.background = saved.background
            row.setPadding(saved.paddingLeft, saved.paddingTop, saved.paddingRight, saved.paddingBottom)
        }
        styledHeaders.clear()

        styledRows.forEach { (row, saved) ->
            row.elevation = saved.originalElevation
            row.background = saved.background
            row.setPadding(saved.paddingLeft, saved.paddingTop, saved.paddingRight, saved.paddingBottom)
        }
        styledRows.clear()

        savedListTopMargins.forEach { (list, origTopMargin) ->
            val lp = list.layoutParams as? ViewGroup.MarginLayoutParams
            if (lp != null && lp.topMargin != origTopMargin) {
                lp.topMargin = origTopMargin
                list.layoutParams = lp
            }
        }
        savedListTopMargins.clear()
        lockedExtraTopInsetDp = null
        userHasInteracted = false

        savedInnerMinHeights.forEach { (v, origMinH) ->
            v.minimumHeight = origMinH
        }
        savedInnerMinHeights.clear()

        savedInnerTopMargins.forEach { (v, origTopMargin) ->
            val lp = v.layoutParams as? ViewGroup.MarginLayoutParams
            if (lp != null && lp.topMargin != origTopMargin) {
                lp.topMargin = origTopMargin
                v.layoutParams = lp
            }
        }
        savedInnerTopMargins.clear()

        savedInnerPaddings.forEach { (v, pad) ->
            v.setPadding(pad.left, pad.top, pad.right, pad.bottom)
        }
        savedInnerPaddings.clear()

        clearedInnerBgs.forEach { (v, bg) ->
            val pl = v.paddingLeft
            val pt = v.paddingTop
            val pr = v.paddingRight
            val pb = v.paddingBottom
            v.background = bg
            v.setPadding(pl, pt, pr, pb)
        }
        clearedInnerBgs.clear()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            clearedInnerFgs.forEach { (v, fg) -> v.foreground = fg }
        }
        clearedInnerFgs.clear()

        clearedImageDrawables.forEach { (iv, d) -> iv.setImageDrawable(d) }
        clearedImageDrawables.clear()

        hiddenDividers.forEach { (v, vis) -> v.visibility = vis }
        hiddenDividers.clear()
        solidWhiteDrawableCache.clear()

        val saved = savedStatusBar ?: return
        savedStatusBar = null
        val window = activity.window ?: return
        runCatching {
            window.statusBarColor = saved.statusBarColor
            val statusBgView = window.decorView.findViewById<View>(android.R.id.statusBarBackground)
            statusBgView?.setBackgroundColor(saved.statusBarColor)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && saved.contrastEnforced != null) {
                window.isStatusBarContrastEnforced = saved.contrastEnforced
            }
            if (!saved.hadDrawsSystemBarBackgrounds) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            }
            if (saved.hadTranslucentStatus) {
                window.addFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_STATUS)
            }
            val wantDarkIcons = !isNightMode(activity)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                window.insetsController?.setSystemBarsAppearance(
                    if (wantDarkIcons) WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS else 0,
                    WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                )
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
                val decor = window.decorView
                val mask = View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
                val nextFlags = if (wantDarkIcons) {
                    decor.systemUiVisibility or mask
                } else {
                    decor.systemUiVisibility and mask.inv()
                }
                if (decor.systemUiVisibility != nextFlags) {
                    decor.systemUiVisibility = nextFlags
                }
            }
        }
    }

    private fun computeSignature(cfg: HomeListCardConfig, isDark: Boolean): Int {
        var h = if (cfg.contactProfileEnabled) 1 else 0
        h = 31 * h + if (cfg.contactProfileGlassEnabled) 1 else 0
        h = 31 * h + cfg.contactProfileBlurRadius
        h = 31 * h + cfg.contactProfileCornerRadius
        h = 31 * h + cfg.contactProfileSideMargin
        h = 31 * h + cfg.contactProfileVerticalPadding
        h = 31 * h + cfg.contactProfileBgAlpha
        h = 31 * h + if (isDark) 1 else 0
        return h
    }

    private fun isNightMode(ctx: Context): Boolean =
        (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private class RowSavedState(
        val background: Drawable?,
        val paddingLeft: Int,
        val paddingTop: Int,
        val paddingRight: Int,
        val paddingBottom: Int,
        val originalElevation: Float,
        var signature: Int,
        var cardDrawable: LiquidGlassCardDrawable? = null,
        var desiredPaddingSet: Boolean = false,
        var desiredPaddingLeft: Int = 0,
        var desiredPaddingTop: Int = 0,
        var desiredPaddingRight: Int = 0,
        var desiredPaddingBottom: Int = 0
    )

    private data class SavedListDivider(
        val divider: Drawable?,
        val height: Int
    )

    private data class SavedPadding(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    )

    private data class SavedStatusBarField(
        val field: java.lang.reflect.Field,
        val paintRef: Paint?,
        val originalColor: Int
    )

    private data class SavedStatusBarState(
        val statusBarColor: Int,
        val contrastEnforced: Boolean?,
        val hadDrawsSystemBarBackgrounds: Boolean,
        val hadTranslucentStatus: Boolean,
        val originalSystemUiVisibility: Int,
        val originalLightStatusAppearance: Int?
    )

    companion object {
        private const val CONTACT_FULL_SCAN_INTERVAL_MS = 2000L
        private const val CONTACT_CHROME_AUDIT_INTERVAL_MS = 400L
    }
}
