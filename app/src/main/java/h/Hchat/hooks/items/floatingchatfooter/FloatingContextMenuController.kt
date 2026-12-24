package h.Hchat.hooks.items.floatingchatfooter

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.content.res.Configuration
import android.graphics.Color as AndroidColor
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.PorterDuff
import android.graphics.RenderEffect as AndroidRenderEffect
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.ListView
import android.widget.PopupWindow
import android.widget.RelativeLayout
import android.widget.TextView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.GraphicsLayerScope
import androidx.compose.ui.graphics.asComposeRenderEffect
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.layer.CompositingStrategy
import androidx.compose.ui.graphics.layer.GraphicsLayer
import androidx.compose.ui.graphics.layer.drawLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalGraphicsContext
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import de.robv.android.xposed.XC_MethodHook
import h.Hchat.hooks.api.core.WeChatApis
import h.Hchat.hooks.api.message.SingleMessageMenuLocator
import h.Hchat.hooks.core.DexInstallScheduler
import h.Hchat.hooks.core.FeatureContext
import h.Hchat.hooks.core.HookRegistry
import h.Hchat.ui.miuix.liquid.ChatEmbeddedComposeOwner
import h.Hchat.ui.miuix.liquid.ChatLiquidGlassParams
import h.Hchat.ui.miuix.liquid.chatLiquidGlassBackground
import h.Hchat.ui.miuix.liquid.rememberChatLiquidGlassHighlight
import h.Hchat.ui.miuix.liquid.rememberChatLiquidGlassRimBrush
import h.Hchat.ui.miuix.liquid.rememberChatLiquidGlassSurfaceBrush
import h.Hchat.ui.miuix.liquid.resolveOpaqueChatBackgroundColor
import h.Hchat.utils.KavaReflector
import java.lang.ref.WeakReference
import java.lang.reflect.Method
import java.lang.reflect.Modifier as ReflectModifier
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.blur.Backdrop
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

@Immutable
internal data class PopupGlassStyle(
    val glassEnabled: Boolean,
    val cornerRadiusDp: Int,
    val blurRadiusDp: Int,
    val bgAlpha: Int,
    val refractionDp: Int,
    val dispersion: Boolean,
    val textColorSpec: String
)

/**
 * Transforms WeChat's chat message long-press popup menu into a floating Liquid Glass
 * rounded card matching [FloatingChatFooterController], with customizable corner radius,
 * blur strength, background opacity, and text/icon color.
 */
internal class FloatingContextMenuController(
    private val context: FeatureContext,
    private val prefs: SharedPreferences,
    private val logger: (String, Throwable?) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val hooks = ArrayList<XC_MethodHook.Unhook>()
    private val hookedMenuMethods = Collections.newSetFromMap(ConcurrentHashMap<Method, Boolean>())
    private val activeHosts = Collections.synchronizedMap(WeakHashMap<View, PopupMenuGlassSession>())

    @Volatile
    private var active = true

    @Volatile
    private var popupHooksInstalled = false

    @Volatile
    private var lastContextMenuTriggerMs = 0L

    @Volatile
    private var lastTriggeredActivityRef: WeakReference<Activity>? = null

    @Volatile
    private var currentConfig: FloatingChatFooterConfig = FloatingChatFooterSettings.read(prefs)

    @Synchronized
    fun install() {
        if (!active) return
        currentConfig = FloatingChatFooterSettings.read(prefs)
        if (!popupHooksInstalled) {
            installPopupHooks()
        }
        DexInstallScheduler.schedule(
            "${FloatingChatFooterSettings.FEATURE_ID}_context_menu",
            "悬浮长按菜单"
        ) {
            installChatMenuTriggerHooks()
        }
    }

    fun updateConfig(config: FloatingChatFooterConfig) {
        currentConfig = config
        val style = config.toPopupGlassStyle()
        mainHandler.post {
            val sessions = synchronized(activeHosts) { activeHosts.values.toList() }
            if (!config.menuGlassEnabled) {
                sessions.forEach(PopupMenuGlassSession::destroy)
                synchronized(activeHosts) { activeHosts.clear() }
            } else {
                sessions.forEach { it.updateStyle(style) }
            }
        }
    }

    fun destroy() {
        active = false
        synchronized(this) {
            hooks.forEach { HookRegistry.get().unhook(it) }
            hooks.clear()
            hookedMenuMethods.clear()
            popupHooksInstalled = false
        }
        mainHandler.post {
            val sessions = synchronized(activeHosts) {
                activeHosts.values.toList().also { activeHosts.clear() }
            }
            sessions.forEach(PopupMenuGlassSession::destroy)
        }
    }

    private fun installPopupHooks() {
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
        val hookCallback = object : XC_MethodHook() {
            override fun afterHookedMethod(param: MethodHookParam) {
                if (!active) return
                val config = currentConfig
                if (!config.menuGlassEnabled) return
                val popup = param.thisObject as? PopupWindow ?: return
                val anchor = param.args?.getOrNull(0) as? View
                scheduleInspectPopup(popup, anchor)
            }
        }
        var ok = false
        if (showAtLocation != null) {
            runCatching {
                hooks.add(HookRegistry.get().hook(showAtLocation, hookCallback))
                ok = true
            }.onFailure { logger("安装 PopupWindow.showAtLocation Hook 失败", it) }
        }
        if (showAsDropDown != null) {
            runCatching {
                hooks.add(HookRegistry.get().hook(showAsDropDown, hookCallback))
                ok = true
            }.onFailure { logger("安装 PopupWindow.showAsDropDown Hook 失败", it) }
        }
        popupHooksInstalled = ok
    }

    private fun installChatMenuTriggerHooks(): Boolean {
        if (!active) return false
        val methods = runCatching {
            SingleMessageMenuLocator.menuCreateMethods(context) { msg, err ->
                logger("长按菜单定位提示: $msg", err)
            }
        }.getOrDefault(emptyList())
        var installedCount = 0
        methods.forEach { method ->
            if (ReflectModifier.isAbstract(method.modifiers) || method.declaringClass.isInterface) return@forEach
            if (!hookedMenuMethods.add(method)) {
                installedCount++
                return@forEach
            }
            runCatching {
                val unhook = HookRegistry.get().hook(
                    method,
                    object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            if (!active) return
                            lastContextMenuTriggerMs = SystemClock.uptimeMillis()
                            val anchorView = param.args?.getOrNull(1) as? View
                            val act = anchorView?.let { findActivity(it.context) }
                                ?: WeChatApis.currentActivity()?.currentActivity()
                            if (act != null) {
                                lastTriggeredActivityRef = WeakReference(act)
                            }
                        }
                    }
                )
                synchronized(this) {
                    hooks.add(unhook)
                }
                installedCount++
            }.onFailure {
                hookedMenuMethods.remove(method)
            }
        }
        return installedCount > 0
    }

    private fun scheduleInspectPopup(popup: PopupWindow, anchor: View?) {
        val contentView = popup.contentView ?: return
        val runInspect = {
            if (active && currentConfig.menuGlassEnabled && popup.isShowing) {
                inspectAndStylePopup(popup, contentView, anchor, currentConfig)
            }
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            runInspect()
            contentView.post(runInspect)
        } else {
            mainHandler.post(runInspect)
        }
    }

    private fun inspectAndStylePopup(
        popup: PopupWindow,
        contentView: View,
        anchor: View?,
        config: FloatingChatFooterConfig
    ) {
        if (!contentView.isAttachedToWindow) return
        val style = config.toPopupGlassStyle()
        val existing = synchronized(activeHosts) { activeHosts[contentView] }
        if (existing != null && !existing.isDestroyed) {
            existing.updateStyle(style)
            return
        }

        val activity = anchor?.let { findActivity(it.context) }
            ?: findActivity(contentView.context)
            ?: lastTriggeredActivityRef?.get()?.takeIf { !it.isFinishing && !it.isDestroyed }
            ?: WeChatApis.currentActivity()?.currentActivity()
            ?: return

        if (!isChatLongPressMenuPopup(contentView, anchor, activity)) return

        val decorView = activity.window?.decorView ?: return
        val session = PopupMenuGlassSession(
            popup = popup,
            contentView = contentView,
            sourceDecorView = decorView,
            initialStyle = style,
            onDetached = {
                synchronized(activeHosts) { activeHosts.remove(contentView) }
            }
        )
        synchronized(activeHosts) { activeHosts[contentView] = session }
        session.attach()
    }

    private fun isChatLongPressMenuPopup(
        contentView: View,
        anchor: View?,
        activity: Activity
    ): Boolean {
        if (hasHchatTag(contentView)) return false
        val labels = ArrayList<String>(16)
        collectVisibleTextLabels(contentView, labels, limit = 32)
        if (labels.size < 2) return false

        val matchedKeywords = labels.count { label ->
            val trimmed = label.trim()
            CHAT_MENU_KEYWORDS.any { kw -> trimmed == kw || trimmed.startsWith(kw) }
        }
        val recentlyTriggered = (SystemClock.uptimeMillis() - lastContextMenuTriggerMs) <= TRIGGER_WINDOW_MS
        val inChatUi = isChatActivityOrHasChattingContent(anchor, activity)
        if (!inChatUi && !recentlyTriggered) return false

        if (matchedKeywords >= 2) return true
        if (recentlyTriggered && matchedKeywords >= 1) return true
        return false
    }

    private fun isChatActivityOrHasChattingContent(anchor: View?, activity: Activity): Boolean {
        val actName = activity.javaClass.name
        if (actName.contains("Chatting", ignoreCase = true) || actName.contains("LauncherUI")) {
            val decor = activity.window?.decorView
            if (decor != null && findViewByClassSuffix(decor, "ChattingContent") != null) {
                return true
            }
        }
        var cur: Any? = anchor
        var depth = 0
        while (cur is View && depth < 14) {
            val name = cur.javaClass.name
            if (name.endsWith("ChattingContent") || name.endsWith("ChattingScrollLayout")) {
                return true
            }
            cur = cur.parent
            depth++
        }
        return false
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

    private fun findViewByClassSuffix(root: View, suffix: String): View? {
        if (root.javaClass.name.endsWith(suffix)) return root
        if (root is ViewGroup) {
            for (i in 0 until root.childCount) {
                findViewByClassSuffix(root.getChildAt(i), suffix)?.let { return it }
            }
        }
        return null
    }

    private fun findActivity(ctx: Context): Activity? {
        var current: Context? = ctx
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
    }

    private fun FloatingChatFooterConfig.toPopupGlassStyle(): PopupGlassStyle =
        PopupGlassStyle(
            glassEnabled = menuLiquidGlass,
            cornerRadiusDp = menuCornerRadius,
            blurRadiusDp = menuBlurRadius,
            bgAlpha = menuBgAlpha,
            refractionDp = menuRefraction,
            dispersion = menuDispersion,
            textColorSpec = menuTextColor
        )

    companion object {
        private const val TRIGGER_WINDOW_MS = 1200L
        private val CHAT_MENU_KEYWORDS = setOf(
            "复制",
            "转发",
            "收藏",
            "删除",
            "多选",
            "引用",
            "提醒",
            "翻译",
            "搜一搜",
            "撤回",
            "连续朗读",
            "全选",
            "转文字",
            "听筒播放",
            "扬声器播放",
            "静音播放",
            "编辑",
            "修改",
            "转圈",
            "拍一拍",
            "置顶",
            "保存"
        )
    }
}

@Immutable
internal data class MenuCardBounds(
    val leftInHost: Int,
    val topInHost: Int,
    val width: Int,
    val height: Int,
    val screenLeft: Int,
    val screenTop: Int
)

/**
 * Reusable Liquid Glass popup card session shared by chat long-press menus and the home top-right "+" menu.
 */
internal class PopupMenuGlassSession(
    private val popup: PopupWindow,
    private val contentView: View,
    private val sourceDecorView: View,
    initialStyle: PopupGlassStyle,
    private val onDetached: () -> Unit
) {
    private val context: Context = contentView.context
    private val owner = ChatEmbeddedComposeOwner()

    private var styleState by mutableStateOf(initialStyle)
    private var cardBoundsState by mutableStateOf<MenuCardBounds?>(null)
    private var isDarkState by mutableStateOf(isNightMode(context))
    private var captureToken by mutableIntStateOf(0)

    private var hostParent: ViewGroup? = null
    private var cardView: View = contentView
    private var contentBound = false
    private var destroyed = false
    val isDestroyed: Boolean get() = destroyed

    private val tmpHostLoc = IntArray(2)
    private val tmpCardLoc = IntArray(2)

    private val composeView = ComposeView(context).apply {
        owner.install(this)
        isClickable = false
        isFocusable = false
        isFocusableInTouchMode = false
        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnDetachedFromWindow)
    }

    private val host = object : FrameLayout(context) {
        init {
            tag = MENU_GLASS_HOST_TAG
            owner.install(this)
            clipChildren = false
            clipToPadding = false
            isClickable = false
            isFocusable = false
            isFocusableInTouchMode = false
            descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(
                composeView,
                LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT, Gravity.FILL)
            )
        }

        override fun dispatchTouchEvent(ev: MotionEvent?): Boolean = false
        override fun onInterceptTouchEvent(ev: MotionEvent?): Boolean = false
        override fun onTouchEvent(event: MotionEvent?): Boolean = false

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            if (MeasureSpec.getMode(widthMeasureSpec) != MeasureSpec.EXACTLY ||
                MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.EXACTLY
            ) {
                val p = parent as? View
                val pw = p?.width ?: 0
                val ph = p?.height ?: 0
                if (pw > 0 && ph > 0) {
                    super.onMeasure(
                        MeasureSpec.makeMeasureSpec(pw, MeasureSpec.EXACTLY),
                        MeasureSpec.makeMeasureSpec(ph, MeasureSpec.EXACTLY)
                    )
                } else {
                    setMeasuredDimension(0, 0)
                }
                return
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            owner.install(this)
            owner.install(composeView)
            owner.installComposition(composeView)
        }
    }

    private val attachListener = object : View.OnAttachStateChangeListener {
        override fun onViewAttachedToWindow(v: View) = Unit
        override fun onViewDetachedFromWindow(v: View) {
            destroy()
        }
    }

    private val layoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        if (!destroyed) {
            syncVisualsAndBounds()
        }
    }

    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        if (!destroyed && contentView.isAttachedToWindow) {
            clearWindowAndViewElevation()
            applyMenuContentStyling()
            updateCardBoundsIfChanged()
        }
        true
    }

    fun attach() {
        if (destroyed || !contentView.isAttachedToWindow) return
        isDarkState = isNightMode(context)
        cardView = resolveMenuCardView(contentView)
        val mountParent = resolveOverlayMountParent(contentView, cardView) ?: return
        hostParent = mountParent

        popup.setBackgroundDrawable(ColorDrawable(AndroidColor.TRANSPARENT))
        clearWindowAndViewElevation()
        disableClippingUpwards(cardView, mountParent)
        mountHost(mountParent)
        contentView.addOnAttachStateChangeListener(attachListener)
        contentView.addOnLayoutChangeListener(layoutListener)
        if (cardView !== contentView) {
            cardView.addOnLayoutChangeListener(layoutListener)
        }
        val vto = contentView.viewTreeObserver
        if (vto.isAlive) {
            vto.addOnPreDrawListener(preDrawListener)
        }
        bindComposeContent()
        syncVisualsAndBounds()
        contentView.post {
            if (!destroyed) {
                clearWindowAndViewElevation()
                syncVisualsAndBounds()
                captureToken++
            }
        }
    }

    fun updateStyle(style: PopupGlassStyle) {
        if (destroyed) return
        styleState = style
        isDarkState = isNightMode(context)
        syncVisualsAndBounds()
        captureToken++
    }

    fun destroy() {
        if (destroyed) return
        destroyed = true
        contentView.removeOnAttachStateChangeListener(attachListener)
        contentView.removeOnLayoutChangeListener(layoutListener)
        if (cardView !== contentView) {
            cardView.removeOnLayoutChangeListener(layoutListener)
        }
        val vto = contentView.viewTreeObserver
        if (vto.isAlive) {
            vto.removeOnPreDrawListener(preDrawListener)
        }
        (host.parent as? ViewGroup)?.removeView(host)
        hostParent = null
        cardBoundsState = null
        owner.clear(composeView)
        owner.clear(host)
        owner.destroy()
        onDetached()
    }

    private fun clearWindowAndViewElevation() {
        runCatching {
            if (popup.elevation != 0f) {
                popup.elevation = 0f
            }
        }
        var cur: View? = cardView
        var depth = 0
        while (cur != null && depth < 8) {
            if (cur.elevation != 0f) cur.elevation = 0f
            if (cur.translationZ != 0f) cur.translationZ = 0f
            if (cur !== host && cur.outlineProvider != null) {
                cur.outlineProvider = null
            }
            cur = cur.parent as? View
            depth++
        }
        val root = contentView.rootView
        if (root != null) {
            if (root.elevation != 0f) root.elevation = 0f
            if (root.translationZ != 0f) root.translationZ = 0f
            if (root.outlineProvider != null) root.outlineProvider = null
            if (root.background != null) {
                val bg = root.background
                if (bg !is ColorDrawable || bg.color != AndroidColor.TRANSPARENT) {
                    root.background = null
                }
            }
        }
    }

    private fun mountHost(parent: ViewGroup) {
        if (host.parent !== parent) {
            (host.parent as? ViewGroup)?.removeView(host)
            val lp = when (parent) {
                is FrameLayout -> FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                is RelativeLayout -> RelativeLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                else -> ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            }
            parent.addView(host, 0, lp)
            contentBound = false
        }
        host.visibility = View.VISIBLE
    }

    private fun bindComposeContent() {
        if (contentBound) return
        contentBound = true
        owner.attach()
        composeView.setContent {
            CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner) {
                val style = styleState
                val bounds = cardBoundsState
                val isDark = isDarkState
                val token = captureToken
                val fallbackBg = remember(isDark, sourceDecorView) {
                    resolveOpaqueChatBackgroundColor(
                        sourceDecorView,
                        isDark = isDark,
                        defaultColor = if (isDark) Color(0xFF111111) else Color(0xFFEDEDED)
                    )
                }
                MiuixTheme(
                    colors = if (isDark) darkColorScheme() else lightColorScheme()
                ) {
                    if (bounds != null && bounds.width > 0 && bounds.height > 0) {
                        FloatingContextMenuGlassContent(
                            sourceDecorView = sourceDecorView,
                            bounds = bounds,
                            opaqueBackgroundColor = fallbackBg,
                            captureToken = token,
                            style = style,
                            isDark = isDark
                        )
                    }
                }
            }
        }
    }

    private fun syncVisualsAndBounds() {
        if (destroyed || !contentView.isAttachedToWindow) return
        cardView = resolveMenuCardView(contentView)
        applyMenuContentStyling()
        updateCardBoundsIfChanged()
    }

    private fun updateCardBoundsIfChanged() {
        val parent = hostParent ?: return
        if (!cardView.isAttachedToWindow || !parent.isAttachedToWindow) return
        val w = cardView.width
        val h = cardView.height
        if (w <= 0 || h <= 0) return
        parent.getLocationOnScreen(tmpHostLoc)
        cardView.getLocationOnScreen(tmpCardLoc)
        val next = MenuCardBounds(
            leftInHost = tmpCardLoc[0] - tmpHostLoc[0],
            topInHost = tmpCardLoc[1] - tmpHostLoc[1],
            width = w,
            height = h,
            screenLeft = tmpCardLoc[0],
            screenTop = tmpCardLoc[1]
        )
        if (next != cardBoundsState) {
            cardBoundsState = next
            captureToken++
        }
    }

    private fun applyMenuContentStyling() {
        val targetColor = resolveTargetTextColor(styleState, isDarkState)
        val dividerColor = AndroidColor.argb(
            30,
            AndroidColor.red(targetColor),
            AndroidColor.green(targetColor),
            AndroidColor.blue(targetColor)
        )
        val density = context.resources.displayMetrics.density
        val maxArrowWidthPx = (40f * density).roundToInt()
        val maxArrowHeightPx = (24f * density).roundToInt()
        val maxDividerThicknessPx = (2.5f * density).roundToInt().coerceAtLeast(2)

        fun styleTree(view: View, insideCard: Boolean) {
            if (view === host) return
            val inCard = insideCard || view === cardView

            if (!inCard && view is ImageView) {
                val w = view.width
                val h = view.height
                val isSmallArrow = (w in 1..maxArrowWidthPx && h in 1..maxArrowHeightPx) ||
                    (w == 0 && h == 0 && view.drawable != null)
                if (isSmallArrow) {
                    if (view.visibility != View.INVISIBLE) {
                        view.visibility = View.INVISIBLE
                    }
                    return
                }
            }

            if (inCard && view !is ViewGroup && view !is TextView && view !is ImageView) {
                val isThinLine = (view.height in 1..maxDividerThicknessPx && view.width > maxDividerThicknessPx * 4) ||
                    (view.width in 1..maxDividerThicknessPx && view.height > maxDividerThicknessPx * 4)
                if (isThinLine) {
                    val curBg = view.background
                    if (curBg !is ColorDrawable || curBg.color != dividerColor) {
                        view.background = ColorDrawable(dividerColor)
                    }
                    return
                }
            }

            if (view is ListView) {
                val curDivider = view.divider
                if (curDivider !is ColorDrawable || curDivider.color != dividerColor) {
                    val savedHeight = view.dividerHeight
                    view.divider = ColorDrawable(dividerColor)
                    if (savedHeight > 0) view.dividerHeight = savedHeight
                }
            }

            clearOpaqueBackgroundKeepPadding(view)

            if (inCard) {
                if (view is TextView) {
                    if (view.currentTextColor != targetColor) {
                        view.setTextColor(targetColor)
                    }
                } else if (view is ImageView && view.visibility == View.VISIBLE) {
                    view.setColorFilter(targetColor, PorterDuff.Mode.SRC_IN)
                }
            }

            if (view is ViewGroup) {
                for (i in 0 until view.childCount) {
                    styleTree(view.getChildAt(i), inCard)
                }
            }
        }

        styleTree(contentView, contentView === cardView)
    }

    private fun clearOpaqueBackgroundKeepPadding(view: View) {
        val bg = view.background ?: return
        if (bg is ColorDrawable && bg.color == AndroidColor.TRANSPARENT) return
        val pl = view.paddingLeft
        val pt = view.paddingTop
        val pr = view.paddingRight
        val pb = view.paddingBottom
        view.background = null
        view.setPadding(pl, pt, pr, pb)
    }

    private fun resolveTargetTextColor(style: PopupGlassStyle, isDark: Boolean): Int {
        val custom = FloatingChatFooterSettings.parseMenuTextColorOrNull(style.textColorSpec)
        if (custom != null) return custom
        return if (isDark) AndroidColor.rgb(242, 242, 247) else AndroidColor.rgb(28, 28, 30)
    }

    private fun resolveMenuCardView(root: View): View {
        val textViews = ArrayList<View>(16)
        fun collectTexts(v: View) {
            if (v === host || v.visibility != View.VISIBLE) return
            if (v is TextView && !v.text.isNullOrBlank()) {
                textViews.add(v)
                return
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) collectTexts(v.getChildAt(i))
            }
        }
        collectTexts(root)
        if (textViews.size < 2) return root

        var lca: View = textViews[0]
        for (i in 1 until textViews.size) {
            lca = lowestCommonAncestor(root, lca, textViews[i]) ?: root
        }

        var candidate = lca
        val parent = candidate.parent as? ViewGroup
        if (parent != null && parent !== root && isDescendant(root, parent)) {
            val hasOnlyCardSiblings = (0 until parent.childCount).all { idx ->
                val child = parent.getChildAt(idx)
                child === candidate || child !is ImageView
            }
            if (hasOnlyCardSiblings) {
                candidate = parent
            }
        }
        return candidate
    }

    private fun lowestCommonAncestor(root: View, a: View, b: View): View? {
        val ancestors = HashSet<View>()
        var cur: View? = a
        while (cur != null) {
            ancestors.add(cur)
            if (cur === root) break
            cur = cur.parent as? View
        }
        cur = b
        while (cur != null) {
            if (ancestors.contains(cur)) return cur
            if (cur === root) break
            cur = cur.parent as? View
        }
        return root
    }

    private fun resolveOverlayMountParent(root: View, card: View): ViewGroup? {
        val rootParent = root.parent as? ViewGroup
        if (rootParent is FrameLayout || rootParent is RelativeLayout) {
            return rootParent
        }
        if (root is FrameLayout || root is RelativeLayout) {
            return root
        }
        if (card is FrameLayout || card is RelativeLayout) {
            return card
        }
        return rootParent ?: (root as? ViewGroup)
    }

    private fun disableClippingUpwards(start: View, stopAt: ViewGroup) {
        var cur: View? = start
        while (cur != null) {
            if (cur is ViewGroup) {
                cur.clipChildren = false
                cur.clipToPadding = false
            }
            if (cur === stopAt) break
            cur = cur.parent as? View
        }
    }

    private fun isDescendant(ancestor: View, target: View): Boolean {
        var cur: Any? = target
        while (cur is View) {
            if (cur === ancestor) return true
            cur = cur.parent
        }
        return false
    }

    private fun isNightMode(ctx: Context): Boolean =
        (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    companion object {
        private const val MENU_GLASS_HOST_TAG = "Hchat_FloatingContextMenuGlassHost"
    }
}

@Composable
private fun FloatingContextMenuGlassContent(
    sourceDecorView: View,
    bounds: MenuCardBounds,
    opaqueBackgroundColor: Color,
    captureToken: Int,
    style: PopupGlassStyle,
    isDark: Boolean
) {
    val density = LocalDensity.current
    val effectiveGlass = style.glassEnabled && Build.VERSION.SDK_INT >= 33
    val tintAlpha = (style.bgAlpha / 100f).coerceIn(0f, 1f)
    val topSurfaceColor = if (isDark) {
        Color(0xFF2C2C2E).copy(alpha = (tintAlpha * 0.92f).coerceIn(0.02f, 0.94f))
    } else {
        Color.White.copy(alpha = (tintAlpha * 0.88f).coerceIn(0.02f, 0.94f))
    }
    val bottomSurfaceColor = if (isDark) {
        Color(0xFF1C1C1E).copy(alpha = (tintAlpha * 0.65f).coerceIn(0.02f, 0.90f))
    } else {
        Color(0xFFF0F2F7).copy(alpha = (tintAlpha * 0.55f).coerceIn(0.02f, 0.90f))
    }
    val rimBrush = rememberChatLiquidGlassRimBrush(isDark)
    val surfaceBrush = rememberChatLiquidGlassSurfaceBrush(topSurfaceColor, bottomSurfaceColor)
    val fallbackSurfaceBrush = remember(topSurfaceColor, bottomSurfaceColor) {
        Brush.verticalGradient(colors = listOf(topSurfaceColor, bottomSurfaceColor))
    }
    val glassParams = remember(style.blurRadiusDp, style.refractionDp, style.dispersion) {
        ChatLiquidGlassParams(
            blurRadiusDp = style.blurRadiusDp,
            refractionDp = style.refractionDp,
            dispersion = style.dispersion
        )
    }
    val backdrop = if (effectiveGlass) {
        rememberPopupRegionBackdrop(
            sourceView = sourceDecorView,
            bounds = bounds,
            fillColorArgb = opaqueBackgroundColor.toArgb(),
            blurRadiusDp = style.blurRadiusDp,
            captureToken = captureToken
        )
    } else {
        null
    }
    val highlight = if (effectiveGlass) {
        rememberChatLiquidGlassHighlight(alpha = if (isDark) 0.62f else 0.95f)
    } else {
        null
    }

    val widthDp = with(density) { bounds.width.toDp() }
    val heightDp = with(density) { bounds.height.toDp() }
    val maxCornerDp = with(density) { (minOf(bounds.width, bounds.height) / 2f).toDp() }
    val cornerDp = style.cornerRadiusDp.dp.coerceAtMost(maxCornerDp)
    val shape = remember(cornerDp) { RoundedCornerShape(cornerDp) }

    // Note: No outer dropShadow here so PopupWindow rectangular bounds never clip shadows into hard edges.
    Box(modifier = Modifier.fillMaxSize()) {
        Box(
            modifier = Modifier
                .offset { IntOffset(bounds.leftInHost, bounds.topInHost) }
                .width(widthDp)
                .height(heightDp)
                .chatLiquidGlassBackground(
                    shape = shape,
                    backdrop = backdrop,
                    highlight = highlight,
                    params = glassParams,
                    surfaceBrush = surfaceBrush,
                    fallbackSurfaceBrush = fallbackSurfaceBrush,
                    rimBrush = rimBrush,
                    borderWidth = 0.75.dp
                )
        )
    }
}

@Composable
private fun rememberPopupRegionBackdrop(
    sourceView: View,
    bounds: MenuCardBounds,
    fillColorArgb: Int,
    blurRadiusDp: Int,
    captureToken: Int
): Backdrop {
    val graphicsContext = LocalGraphicsContext.current
    val density = LocalDensity.current
    val layoutDirection = LocalLayoutDirection.current

    val backdrop = remember(sourceView) {
        val raw = graphicsContext.createGraphicsLayer()
        val blurred = graphicsContext.createGraphicsLayer().apply {
            compositingStrategy = CompositingStrategy.Offscreen
        }
        PopupRegionBackdrop(rawLayer = raw, blurredLayer = blurred)
    }

    DisposableEffect(backdrop) {
        onDispose {
            runCatching { graphicsContext.releaseGraphicsLayer(backdrop.rawLayer) }
            runCatching { graphicsContext.releaseGraphicsLayer(backdrop.blurredLayer) }
        }
    }

    backdrop.capture(
        sourceView = sourceView,
        bounds = bounds,
        fillColorArgb = fillColorArgb,
        blurRadiusDp = blurRadiusDp,
        density = density,
        layoutDirection = layoutDirection,
        captureToken = captureToken
    )
    return backdrop
}

@Stable
private class PopupRegionBackdrop(
    val rawLayer: GraphicsLayer,
    val blurredLayer: GraphicsLayer
) : Backdrop {
    private var version by mutableIntStateOf(0)
    private var hasRecorded = false
    private var recordedScaleX = MENU_CAPTURE_SCALE
    private var recordedScaleY = MENU_CAPTURE_SCALE
    private var recordedFillColor = AndroidColor.rgb(237, 237, 237)
    private var lastSignature = 0
    private var appliedBlurDp = -1
    private var appliedBlurDensity = Float.NaN
    private var blurredValid = false
    private val tmpSrcLoc = IntArray(2)

    override val isCoordinatesDependent: Boolean = false
    override val offsetResidualX: Float = 0f
    override val offsetResidualY: Float = 0f

    fun capture(
        sourceView: View,
        bounds: MenuCardBounds,
        fillColorArgb: Int,
        blurRadiusDp: Int,
        density: Density,
        layoutDirection: LayoutDirection,
        captureToken: Int
    ) {
        if (!sourceView.isAttachedToWindow || bounds.width <= 0 || bounds.height <= 0) return

        val blurChanged = appliedBlurDp != blurRadiusDp || appliedBlurDensity != density.density
        if (blurChanged) {
            appliedBlurDp = blurRadiusDp
            appliedBlurDensity = density.density
            if (Build.VERSION.SDK_INT >= 31) {
                val satMatrix = ColorMatrix().apply { setSaturation(1.38f) }
                val satEffect = AndroidRenderEffect.createColorFilterEffect(
                    ColorMatrixColorFilter(satMatrix)
                )
                val combined = if (blurRadiusDp > 0) {
                    val radiusPx = (blurRadiusDp * density.density * MENU_CAPTURE_SCALE * 0.72f)
                        .coerceIn(0.8f, 40f)
                    val blurEffect = AndroidRenderEffect.createBlurEffect(
                        radiusPx,
                        radiusPx,
                        Shader.TileMode.CLAMP
                    )
                    AndroidRenderEffect.createChainEffect(blurEffect, satEffect)
                } else {
                    satEffect
                }
                blurredLayer.renderEffect = combined.asComposeRenderEffect()
            }
            blurredValid = false
        }

        val sig = arrayOf(
            bounds.screenLeft,
            bounds.screenTop,
            bounds.width,
            bounds.height,
            fillColorArgb,
            captureToken
        ).contentHashCode()

        val needRawCapture = !hasRecorded || sig != lastSignature
        if (!needRawCapture && !blurChanged && blurredValid) return

        val layerW = (bounds.width * MENU_CAPTURE_SCALE).roundToInt().coerceAtLeast(1)
        val layerH = (bounds.height * MENU_CAPTURE_SCALE).roundToInt().coerceAtLeast(1)
        val scaleX = layerW.toFloat() / bounds.width.toFloat()
        val scaleY = layerH.toFloat() / bounds.height.toFloat()

        if (needRawCapture) {
            sourceView.getLocationOnScreen(tmpSrcLoc)
            val offsetX = bounds.screenLeft - tmpSrcLoc[0]
            val offsetY = bounds.screenTop - tmpSrcLoc[1]
            val ok = runCatching {
                rawLayer.record(density, layoutDirection, IntSize(layerW, layerH)) {
                    drawIntoCanvas { canvas ->
                        val nativeCanvas = canvas.nativeCanvas
                        nativeCanvas.drawColor(fillColorArgb)
                        val saveCount = nativeCanvas.save()
                        nativeCanvas.scale(scaleX, scaleY)
                        nativeCanvas.translate(-offsetX.toFloat(), -offsetY.toFloat())
                        nativeCanvas.clipRect(
                            offsetX,
                            offsetY,
                            offsetX + bounds.width,
                            offsetY + bounds.height
                        )
                        sourceView.draw(nativeCanvas)
                        nativeCanvas.restoreToCount(saveCount)
                    }
                }
                true
            }.getOrDefault(false)
            if (!ok) return
            hasRecorded = true
            recordedScaleX = scaleX
            recordedScaleY = scaleY
            recordedFillColor = fillColorArgb
            lastSignature = sig
        }

        blurredValid = runCatching {
            blurredLayer.record(density, layoutDirection, IntSize(layerW, layerH)) {
                drawLayer(rawLayer)
            }
            true
        }.getOrDefault(false)
        version++
    }

    override fun DrawScope.drawBackdrop(
        density: Density,
        coordinates: LayoutCoordinates?,
        layerBlock: (GraphicsLayerScope.() -> Unit)?,
        downscaleFactor: Int
    ) {
        @Suppress("UNUSED_EXPRESSION") version
        drawRect(Color(recordedFillColor))
        if (!hasRecorded) return
        val activeLayer = if (blurredValid) blurredLayer else rawLayer
        val drawScaleX = 1f / (downscaleFactor.coerceAtLeast(1) * recordedScaleX)
        val drawScaleY = 1f / (downscaleFactor.coerceAtLeast(1) * recordedScaleY)
        scale(drawScaleX, drawScaleY, Offset.Zero) {
            drawLayer(activeLayer)
        }
    }

    companion object {
        private const val MENU_CAPTURE_SCALE = 0.35f
    }
}
