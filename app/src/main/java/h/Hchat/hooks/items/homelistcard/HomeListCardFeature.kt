package h.Hchat.hooks.items.homelistcard

import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.AbsListView
import android.widget.ImageView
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
            if (!active || !isLauncherActivity(activity)) return
            mainHandler.post {
                if (!active || activity.isFinishing || activity.isDestroyed) return@post
                syncActivity(activity, config)
            }
        }

        override fun onActivityDestroyed(activity: Activity) {
            if (!isLauncherActivity(activity)) return
            mainHandler.post {
                controllers.remove(activity)?.destroy()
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
        if (!listChanged && !menuChanged) return@OnSharedPreferenceChangeListener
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
            if (!listChanged) return@post
            val cur = WeChatApis.currentActivity()?.currentActivity()
            if (cur != null && isLauncherActivity(cur)) {
                syncActivity(cur, next)
            }
            controllers.values.toList().forEach { it.updateConfig(next) }
            if (!next.enabled) {
                controllers.values.toList().forEach(LauncherListCardController::destroy)
                controllers.clear()
            }
        }
    }

    fun install() {
        prefs.registerOnSharedPreferenceChangeListener(prefListener)
        application?.registerActivityLifecycleCallbacks(activityCallbacks)
        installListMenuPopupHooks()
        mainHandler.post {
            if (!active) return@post
            val cur = WeChatApis.currentActivity()?.currentActivity()
            if (cur != null && isLauncherActivity(cur)) {
                syncActivity(cur, config)
            }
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
        if (!cfg.enabled) {
            controllers.remove(activity)?.destroy()
            return
        }
        val controller = controllers.getOrPut(activity) {
            LauncherListCardController(activity, cfg).also { it.attach() }
        }
        controller.updateConfig(cfg)
    }

    private fun isLauncherActivity(activity: Activity): Boolean {
        val name = activity.javaClass.name
        return name == "com.tencent.mm.ui.LauncherUI" || name == "com.tencent.mm.ui.HomeUI"
    }
}

private class LauncherListCardController(
    private val activity: Activity,
    initialConfig: HomeListCardConfig
) {
    private var config: HomeListCardConfig = initialConfig
    private var styleSignature: Int = computeSignature(initialConfig, isNightMode(activity))
    private var attached = false
    private var destroyed = false
    private var lastFullScanMs = 0L

    private val styledRows = WeakHashMap<View, RowSavedState>()
    private val styledListViews = WeakHashMap<ListView, SavedListDivider>()
    private val hiddenDividers = WeakHashMap<View, Int>()
    private val clearedInnerBgs = WeakHashMap<View, Drawable?>()
    private val savedTextColors = WeakHashMap<TextView, ColorStateList>()
    private val savedCustomTextColors = WeakHashMap<View, Int>()
    private val trackedLists = ArrayList<WeakReference<ViewGroup>>(6)

    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        if (!destroyed && config.enabled) {
            onPreDrawTick()
        }
        true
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
        if (!next.enabled) {
            restoreAll()
            return
        }
        val nextSig = computeSignature(next, isNightMode(activity))
        val changed = nextSig != styleSignature
        styleSignature = nextSig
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
        trackedLists.clear()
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
        if (force || trackedLists.isEmpty() || (now - lastFullScanMs) >= FULL_SCAN_INTERVAL_MS) {
            scanAndApply(forceRefresh = force)
            return
        }
        // Fast path: only inspect visible direct children of already-discovered home tab lists.
        var hasAlive = false
        for (i in trackedLists.indices) {
            val list = trackedLists[i].get() ?: continue
            if (!list.isAttachedToWindow) continue
            hasAlive = true
            if (list.isShown && list.visibility == View.VISIBLE && !isInsideChatting(list)) {
                applyToListContainer(list, isDark, forceRefresh = false)
            }
        }
        if (!hasAlive) {
            scanAndApply(forceRefresh = false)
        }
    }

    private fun scanAndApply(forceRefresh: Boolean) {
        val decor = activity.window?.decorView ?: return
        if (!decor.isAttachedToWindow) return
        lastFullScanMs = SystemClock.uptimeMillis()
        val isDark = isNightMode(activity)
        val found = ArrayList<ViewGroup>(6)
        discoverHomeListContainers(decor, found)
        trackedLists.clear()
        found.forEach { list ->
            trackedLists.add(WeakReference(list))
            if (list.isShown && list.visibility == View.VISIBLE) {
                applyToListContainer(list, isDark, forceRefresh)
            }
        }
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

    private fun applyToListContainer(list: ViewGroup, isDark: Boolean, forceRefresh: Boolean) {
        val density = activity.resources.displayMetrics.density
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
        val backdropSource = resolveBackdropSource(list)

        for (i in 0 until list.childCount) {
            val child = list.getChildAt(i)
            if (child.visibility != View.VISIBLE || child.height <= 0 || child.width <= 0) continue
            processPotentialRow(child, backdropSource, isDark, density, forceRefresh, depth = 0)
        }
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
        row.background = LiquidGlassCardDrawable(
            hostViewRef = WeakReference(row),
            initialBackdropSourceRef = backdropSource?.let(::WeakReference),
            initialStyle = style,
            density = density
        )

        val sidePx = (config.sideMargin * density).roundToInt()
        val topPx = (halfGapDp * density).roundToInt()
        val bottomPx = ((config.verticalGap - halfGapDp) * density).roundToInt()
        val desiredL = saved.paddingLeft + sidePx
        val desiredT = saved.paddingTop + topPx
        val desiredR = saved.paddingRight + sidePx
        val desiredB = saved.paddingBottom + bottomPx
        if (row.paddingLeft != desiredL || row.paddingTop != desiredT ||
            row.paddingRight != desiredR || row.paddingBottom != desiredB
        ) {
            row.setPadding(desiredL, desiredT, desiredR, desiredB)
        }

        // Clear nested solid white/dark row container backgrounds & hide 1~2dp bottom hairline dividers.
        cleanRowDescendants(row, density)

        // Apply custom text color if configured.
        val customColor = HomeListCardSettings.parseColorOrNull(config.textColor)
        if (customColor != null) {
            applyRowTextColor(row, customColor)
        }
        saved.signature = styleSignature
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

    private fun restoreAll() {
        styledRows.forEach { (row, saved) ->
            row.elevation = saved.originalElevation
            row.background = saved.background
            row.setPadding(saved.paddingLeft, saved.paddingTop, saved.paddingRight, saved.paddingBottom)
        }
        styledRows.clear()

        styledListViews.forEach { (lv, saved) ->
            lv.divider = saved.divider
            lv.dividerHeight = saved.height
        }
        styledListViews.clear()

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

    private fun isMeProfileHeader(view: View, hDp: Float): Boolean {
        if (hDp >= 120f && containsProfileKeyword(view)) return true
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
        var signature: Int
    )

    private data class SavedListDivider(
        val divider: Drawable?,
        val height: Int
    )

    companion object {
        private const val FULL_SCAN_INTERVAL_MS = 700L
        private val customTextColorSetterCache = ConcurrentHashMap<Class<*>, Method>()
        private val NO_METHOD_SENTINEL: Method = Any::class.java.getMethod("toString")
    }
}
