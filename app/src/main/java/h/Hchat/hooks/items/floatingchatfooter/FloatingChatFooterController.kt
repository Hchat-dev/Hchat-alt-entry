package h.Hchat.hooks.items.floatingchatfooter

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Rect
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableContainer
import android.graphics.drawable.DrawableWrapper
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.NinePatchDrawable
import android.os.Build
import android.os.Looper
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.view.Window
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.AbsListView
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import h.Hchat.ui.miuix.liquid.ChatBackdropBand
import h.Hchat.ui.miuix.liquid.ChatEmbeddedComposeOwner
import h.Hchat.ui.miuix.liquid.ChatFooterChromeCoordinator
import h.Hchat.ui.miuix.liquid.ChatLiquidGlassParams
import h.Hchat.ui.miuix.liquid.LiquidGlassCardDrawable
import h.Hchat.ui.miuix.liquid.LiquidGlassCardStyle
import h.Hchat.ui.miuix.liquid.chatLiquidGlassBackground
import h.Hchat.ui.miuix.liquid.chatLiquidGlassDropShadow
import h.Hchat.ui.miuix.liquid.rememberChatFallbackSurfaceBrush
import h.Hchat.ui.miuix.liquid.rememberChatLiquidGlassHighlight
import h.Hchat.ui.miuix.liquid.rememberChatLiquidGlassRimBrush
import h.Hchat.ui.miuix.liquid.rememberChatLiquidGlassSurfaceBrush
import h.Hchat.ui.miuix.liquid.rememberOpaqueViewBackdrop
import h.Hchat.ui.miuix.liquid.resolveOpaqueChatBackgroundColor
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.roundToInt
import top.yukonga.miuix.kmp.theme.MiuixTheme
import top.yukonga.miuix.kmp.theme.darkColorScheme
import top.yukonga.miuix.kmp.theme.lightColorScheme

@Immutable
private data class FooterGlassCapsule(
    val left: Int,
    val top: Int,
    val right: Int,
    val bottom: Int,
    val cornerRadiusPx: Float
) {
    val width: Int get() = (right - left).coerceAtLeast(0)
    val height: Int get() = (bottom - top).coerceAtLeast(0)
}

private data class CapsuleLayoutResult(
    val topAnchorInWindow: Int,
    val coverTopLocal: Int
)

private data class ChatFooterViewRefs(
    val chatFooter: ViewGroup,
    val chattingScrollLayout: ViewGroup?,
    val chattingContent: ViewGroup?,
    val scrollList: View?,
    val rootContainer: ViewGroup?,
    val topAreaView: View?,
    val mainFooterContainer: ViewGroup?,
    val inputRowContainer: ViewGroup?,
    val inputRowBar: LinearLayout?,
    val centerSlot: View?,
    val inputEditPill: ViewGroup?,
    val inputEditText: View?,
    val voiceRecordButton: Button?,
    val voiceButton: View?,
    val emojiButton: View?,
    val plusButton: View?,
    val sendButton: Button?,
    val bottomSpacer: View?,
    val chatFooterBottom: ViewGroup?
)

/**
 * Turns WeChat's native [ChatFooter] input bar into transparent floating rounded
 * Liquid Glass capsules (unified capsule by default, or separated voice / input / emoji+ capsules)
 * backed by the real `ChattingContent` wallpaper and scrolling message list.
 *
 * Structural view resolution only — verified on WeChat 8.0.49 and 8.0.81 layout trees.
 */
internal class FloatingChatFooterController(
    private val chatFooter: View,
    initialConfig: FloatingChatFooterConfig
) {
    private val context: Context = chatFooter.context
    private val activity: Activity? = findActivity(context)
    private val owner = ChatEmbeddedComposeOwner()

    private var configState by mutableStateOf(initialConfig)
    private var capsulesState by mutableStateOf<List<FooterGlassCapsule>>(emptyList())
    private var isDarkState by mutableStateOf(false)
    private var sourceViewState by mutableStateOf<View?>(null)
    private var scrollTrackState by mutableStateOf<View?>(null)
    private var backdropRefreshToken by mutableIntStateOf(0)
    private var refsCache: ChatFooterViewRefs? = null
    private var refsChildSnapshot = -1

    private var attached = false
    private var active = false
    private var destroyed = false
    private var contentBound = false
    private var windowBackgrounded = false
    private var layoutSyncScheduled = false

    private var fastPathValid = false
    private var lastAppliedConfig: FloatingChatFooterConfig? = null
    private var lastFooterW = -1
    private var lastFooterH = -1
    private var lastFooterLeft = Int.MIN_VALUE
    private var lastFooterTop = Int.MIN_VALUE
    private var lastFooterTransX = Float.NaN
    private var lastFooterTransY = Float.NaN
    private var lastInputRowH = -1
    private var lastTopAreaVis = -1
    private var lastTopAreaH = -1
    private var lastSpacerH = -1
    private var lastPanelVis = -1
    private var lastPanelH = -1
    private var lastScrollLayoutH = -1
    private var lastVoiceBtnVis = -1
    private var lastEmojiBtnVis = -1
    private var lastPlusBtnVis = -1
    private var lastSendBtnVis = -1
    private var lastVoiceRecVis = -1
    private var lastInputPillH = -1
    private var lastAppPanelShown = false
    private var lastAppPanelTopInWin = Int.MIN_VALUE
    private var lastAppPanelBottomInWin = Int.MIN_VALUE
    private var lastNativeBgAuditMs = 0L

    private val savedBackgrounds = WeakHashMap<View, SavedBackground>()
    private val savedForegrounds = WeakHashMap<View, Drawable?>()
    private val savedMaskVisibilities = WeakHashMap<View, Int>()
    private val savedTextColors = WeakHashMap<TextView, ColorStateList>()
    private val savedPaddings = WeakHashMap<View, SavedPadding>()
    private val savedMargins = WeakHashMap<View, SavedMargin>()
    private val savedHeights = WeakHashMap<View, Int>()
    private val savedClipChildren = WeakHashMap<ViewGroup, Boolean>()
    private val savedClipToPadding = WeakHashMap<ViewGroup, Boolean>()
    private val appliedPanelFallbackBg = WeakHashMap<View, Boolean>()
    private var styledAppPanelHostRef: WeakReference<ViewGroup>? = null
    private var savedAppPanelHostBg: SavedBackground? = null
    private var savedAppPanelHostPadding: SavedPadding? = null
    private val savedAppPanelInnerBgs = WeakHashMap<View, SavedBackground>()
    private val savedAppPanelDividers = WeakHashMap<View, Int>()
    private val savedAppPanelDotTranslations = WeakHashMap<View, Float>()
    private var lastAppPanelInnerScanMs = 0L
    private var hiddenFooterDividerRef: WeakReference<View>? = null
    private var originalFooterDividerVisibility: Int? = null
    private var savedNavBarState: SavedNavBarState? = null
    private var lastAppliedNavBarColor: Int = AndroidColor.TRANSPARENT
    private var cachedWallpaperDrawableRef: WeakReference<Drawable>? = null
    private var cachedWallpaperBottomColor: Int? = null

    private val tmpFooterLoc = IntArray(2)
    private val tmpLoc = IntArray(2)
    private val tmpVisibleFrame = Rect()

    private val layoutSyncRunnable = Runnable {
        layoutSyncScheduled = false
        if (!destroyed && attached) {
            applyCurrentState()
        }
    }

    private val resumeRefreshRunnable = Runnable {
        if (!destroyed && attached &&
            chatFooter.isAttachedToWindow &&
            chatFooter.windowVisibility == View.VISIBLE &&
            (active || savedNavBarState != null)
        ) {
            fastPathValid = false
            applyCurrentState()
            backdropRefreshToken++
        }
    }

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
            tag = FOOTER_GLASS_HOST_TAG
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
            // Never inflate ChatFooter's wrap_content height during FrameLayout pass 1.
            // FrameLayout pass 2 re-measures MATCH_PARENT children with EXACTLY(footerHeight).
            if (MeasureSpec.getMode(heightMeasureSpec) != MeasureSpec.EXACTLY) {
                setMeasuredDimension(0, 0)
                return
            }
            super.onMeasure(widthMeasureSpec, heightMeasureSpec)
        }

        override fun onWindowVisibilityChanged(visibility: Int) {
            super.onWindowVisibilityChanged(visibility)
            if (destroyed) return
            if (visibility != View.VISIBLE) {
                windowBackgrounded = true
                fastPathValid = false
                removeCallbacks(resumeRefreshRunnable)
            } else if (windowBackgrounded) {
                windowBackgrounded = false
                fastPathValid = false
                removeCallbacks(resumeRefreshRunnable)
                postOnAnimation(resumeRefreshRunnable)
            }
        }

        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            owner.install(this)
            owner.install(composeView)
            owner.installComposition(composeView)
        }
    }

    private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
        if (!destroyed && attached && !canSkipPreDraw()) {
            applyCurrentState()
        }
        true
    }

    private val navBarSettleRunnable = Runnable {
        if (!destroyed && attached && configState.immersiveNavBar &&
            chatFooter.isAttachedToWindow && chatFooter.windowVisibility == View.VISIBLE
        ) {
            val refs = refsCache ?: (chatFooter as? ViewGroup)?.let(::getOrResolveRefs)
            if (refs != null && isChatFooterOnScreen()) {
                applyImmersiveNavBar(refs)
            }
        }
    }

    private val layoutListener = View.OnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
        fastPathValid = false
        if (!destroyed && attached) {
            scheduleLayoutSync()
            if (configState.immersiveNavBar) {
                chatFooter.removeCallbacks(navBarSettleRunnable)
                chatFooter.postDelayed(navBarSettleRunnable, 150L)
            }
        }
    }

    fun updateConfig(config: FloatingChatFooterConfig) {
        checkMainThread()
        if (destroyed) return
        configState = config
        fastPathValid = false
        if (!config.enabled && !config.immersiveNavBar && !config.appPanelGlassEnabled) {
            detachListeners()
            attached = false
            restore()
            return
        }
        if (!attached && chatFooter.isAttachedToWindow) {
            attached = true
            attachListeners()
        }
        applyCurrentState()
    }

    fun notifyConversationChanged() {
        checkMainThread()
        if (destroyed || (!configState.enabled && !configState.immersiveNavBar && !configState.appPanelGlassEnabled)) return
        refsCache = null
        cachedWallpaperDrawableRef = null
        cachedWallpaperBottomColor = null
        fastPathValid = false
        backdropRefreshToken++
        if (!attached && chatFooter.isAttachedToWindow) {
            attached = true
            attachListeners()
        }
        scheduleLayoutSync()
    }

    fun notifyWindowResumed() {
        checkMainThread()
        if (destroyed || !attached ||
            (!configState.enabled && !configState.immersiveNavBar && !configState.appPanelGlassEnabled)
        ) return
        if (chatFooter.windowVisibility != View.VISIBLE) return
        fastPathValid = false
        host.removeCallbacks(resumeRefreshRunnable)
        host.postOnAnimation(resumeRefreshRunnable)
    }

    fun destroy() {
        checkMainThread()
        if (destroyed) return
        destroyed = true
        fastPathValid = false
        windowBackgrounded = false
        layoutSyncScheduled = false
        host.removeCallbacks(resumeRefreshRunnable)
        chatFooter.removeCallbacks(layoutSyncRunnable)
        chatFooter.removeCallbacks(navBarSettleRunnable)
        detachListeners()
        attached = false
        restore()
        (host.parent as? ViewGroup)?.removeView(host)
        refsCache = null
        sourceViewState = null
        scrollTrackState = null
        owner.clear(composeView)
        owner.clear(host)
        owner.destroy()
    }

    private fun scheduleLayoutSync() {
        if (destroyed || !attached || layoutSyncScheduled) return
        layoutSyncScheduled = true
        chatFooter.post(layoutSyncRunnable)
    }

    private fun attachListeners() {
        val vto = chatFooter.viewTreeObserver
        if (vto.isAlive) {
            vto.addOnPreDrawListener(preDrawListener)
        }
        chatFooter.addOnLayoutChangeListener(layoutListener)
    }

    private fun detachListeners() {
        val vto = chatFooter.viewTreeObserver
        if (vto.isAlive) {
            vto.removeOnPreDrawListener(preDrawListener)
        }
        chatFooter.removeOnLayoutChangeListener(layoutListener)
    }

    private fun canSkipPreDraw(): Boolean {
        if (!fastPathValid) return false
        val config = configState
        if (config != lastAppliedConfig) return false
        if (!config.enabled && !config.immersiveNavBar && !config.appPanelGlassEnabled) return false
        val footerGroup = chatFooter as? ViewGroup ?: return false
        if (!footerGroup.isAttachedToWindow ||
            footerGroup.windowVisibility != View.VISIBLE ||
            !footerGroup.isShown ||
            footerGroup.visibility != View.VISIBLE ||
            footerGroup.alpha <= 0.01f
        ) {
            return false
        }
        val refs = refsCache ?: return false
        if (refsChildSnapshot != footerGroup.childCount ||
            refs.chattingContent?.isAttachedToWindow != true
        ) {
            return false
        }
        if (isNightMode(activity ?: context) != isDarkState) return false
        if (config.immersiveNavBar) {
            val win = activity?.window
            if (win == null || savedNavBarState == null || win.navigationBarColor != lastAppliedNavBarColor) {
                return false
            }
            val navBgView = win.decorView.findViewById<View>(android.R.id.navigationBarBackground)
            val navBgColor = (navBgView?.background as? ColorDrawable)?.color
            if (navBgColor != null && navBgColor != lastAppliedNavBarColor) {
                return false
            }
        } else if (savedNavBarState != null) {
            return false
        }
        val bottomPanel = refs.chatFooterBottom
        val appPanelShownNow = config.appPanelGlassEnabled &&
            bottomPanel != null &&
            isBottomPanelExpanded(bottomPanel) &&
            isAppPlusPanelVisible(bottomPanel)
        if (appPanelShownNow != lastAppPanelShown) return false
        if (appPanelShownNow) {
            bottomPanel.getLocationInWindow(tmpLoc)
            val topInWin = tmpLoc[1]
            val bottomInWin = topInWin + bottomPanel.height
            if (topInWin != lastAppPanelTopInWin || bottomInWin != lastAppPanelBottomInWin) {
                return false
            }
        }
        if (!config.enabled) {
            return !active &&
                footerGroup.left == lastFooterLeft &&
                footerGroup.width == lastFooterW &&
                footerGroup.translationX == lastFooterTransX &&
                (refs.chatFooterBottom?.visibility ?: -1) == lastPanelVis &&
                (refs.chatFooterBottom?.height ?: 0) == lastPanelH
        }
        if (!active) return false
        if (host.parent !== footerGroup || host.visibility != View.VISIBLE) return false
        if (refs.scrollList?.isAttachedToWindow != true) return false
        val geomUnchanged = footerGroup.width == lastFooterW &&
            footerGroup.height == lastFooterH &&
            footerGroup.left == lastFooterLeft &&
            footerGroup.top == lastFooterTop &&
            footerGroup.translationX == lastFooterTransX &&
            footerGroup.translationY == lastFooterTransY &&
            (refs.inputRowContainer?.height ?: 0) == lastInputRowH &&
            (refs.topAreaView?.visibility ?: -1) == lastTopAreaVis &&
            (refs.topAreaView?.height ?: 0) == lastTopAreaH &&
            (refs.bottomSpacer?.height ?: 0) == lastSpacerH &&
            (refs.chatFooterBottom?.visibility ?: -1) == lastPanelVis &&
            (refs.chatFooterBottom?.height ?: 0) == lastPanelH &&
            (refs.chattingScrollLayout?.height ?: 0) == lastScrollLayoutH &&
            (refs.voiceButton?.visibility ?: -1) == lastVoiceBtnVis &&
            (refs.emojiButton?.visibility ?: -1) == lastEmojiBtnVis &&
            (refs.plusButton?.visibility ?: -1) == lastPlusBtnVis &&
            (refs.sendButton?.visibility ?: -1) == lastSendBtnVis &&
            (refs.voiceRecordButton?.visibility ?: -1) == lastVoiceRecVis &&
            (refs.inputEditPill?.height ?: 0) == lastInputPillH
        if (!geomUnchanged) return false
        val now = SystemClock.uptimeMillis()
        if ((now - lastNativeBgAuditMs) >= NATIVE_BG_AUDIT_INTERVAL_MS) {
            lastNativeBgAuditMs = now
            if (hasReappliedNativeInputBackground(refs)) return false
            if (appPanelShownNow && (now - lastAppPanelInnerScanMs) >= APP_PANEL_INNER_SCAN_INTERVAL_MS) {
                lastAppPanelInnerScanMs = now
                cleanAppPanelDescendants(
                    bottomPanel = bottomPanel,
                    backdropSource = refs.chattingContent,
                    config = config,
                    density = context.resources.displayMetrics.density,
                    isDark = isDarkState,
                    cardBottomLocalPx = -1
                )
            }
        }
        return true
    }

    private fun recordFastPathSnapshot(
        footerGroup: ViewGroup,
        refs: ChatFooterViewRefs,
        config: FloatingChatFooterConfig
    ) {
        lastAppliedConfig = config
        lastFooterW = footerGroup.width
        lastFooterH = footerGroup.height
        lastFooterLeft = footerGroup.left
        lastFooterTop = footerGroup.top
        lastFooterTransX = footerGroup.translationX
        lastFooterTransY = footerGroup.translationY
        lastInputRowH = refs.inputRowContainer?.height ?: 0
        lastTopAreaVis = refs.topAreaView?.visibility ?: -1
        lastTopAreaH = refs.topAreaView?.height ?: 0
        lastSpacerH = refs.bottomSpacer?.height ?: 0
        lastPanelVis = refs.chatFooterBottom?.visibility ?: -1
        lastPanelH = refs.chatFooterBottom?.height ?: 0
        lastScrollLayoutH = refs.chattingScrollLayout?.height ?: 0
        lastVoiceBtnVis = refs.voiceButton?.visibility ?: -1
        lastEmojiBtnVis = refs.emojiButton?.visibility ?: -1
        lastPlusBtnVis = refs.plusButton?.visibility ?: -1
        lastSendBtnVis = refs.sendButton?.visibility ?: -1
        lastVoiceRecVis = refs.voiceRecordButton?.visibility ?: -1
        lastInputPillH = refs.inputEditPill?.height ?: 0
        val bp = refs.chatFooterBottom
        lastAppPanelShown = config.appPanelGlassEnabled &&
            bp != null &&
            isBottomPanelExpanded(bp) &&
            isAppPlusPanelVisible(bp)
        if (lastAppPanelShown && bp != null) {
            bp.getLocationInWindow(tmpLoc)
            lastAppPanelTopInWin = tmpLoc[1]
            lastAppPanelBottomInWin = tmpLoc[1] + bp.height
        } else {
            lastAppPanelTopInWin = Int.MIN_VALUE
            lastAppPanelBottomInWin = Int.MIN_VALUE
        }
        lastNativeBgAuditMs = SystemClock.uptimeMillis()
        fastPathValid = true
    }

    private fun isChatFooterOnScreen(): Boolean {
        if (!chatFooter.isAttachedToWindow ||
            chatFooter.windowVisibility != View.VISIBLE ||
            !chatFooter.isShown
        ) {
            return false
        }
        if (chatFooter.visibility != View.VISIBLE || chatFooter.alpha <= 0.01f) return false
        if (chatFooter.width <= 0 || chatFooter.height <= 0) return false
        val screenWidth = context.resources.displayMetrics.widthPixels
        chatFooter.getLocationInWindow(tmpFooterLoc)
        val left = tmpFooterLoc[0]
        val right = left + chatFooter.width
        return right > 0 && left < screenWidth
    }

    private fun applyCurrentState() {
        val config = configState
        val footerGroup = chatFooter as? ViewGroup ?: run {
            restore()
            return
        }
        if ((!config.enabled && !config.immersiveNavBar && !config.appPanelGlassEnabled) ||
            !footerGroup.isAttachedToWindow
        ) {
            restore()
            return
        }
        // Preserve floating footer state while WeChat is simply backgrounded (onStop) so
        // foreground return never tears down margins/list padding or locks scrolling.
        if (footerGroup.windowVisibility != View.VISIBLE) {
            windowBackgrounded = true
            fastPathValid = false
            return
        }
        val refs = getOrResolveRefs(footerGroup)
        val onScreen = isChatFooterOnScreen() && refs.chattingContent != null
        if (!onScreen) {
            restore()
            return
        }

        val resumedFromBackground = windowBackgrounded
        if (resumedFromBackground) {
            windowBackgrounded = false
        }

        isDarkState = isNightMode(activity ?: context)

        if (config.immersiveNavBar) {
            applyImmersiveNavBar(refs)
        } else {
            restoreImmersiveNavBar()
        }

        if (!config.enabled || refs.inputRowBar == null) {
            restoreFloatingFooterVisuals(keepAppPanel = config.appPanelGlassEnabled)
            if (config.appPanelGlassEnabled) {
                val density = context.resources.displayMetrics.density
                val bp = refs.chatFooterBottom
                if (bp != null && isBottomPanelExpanded(bp) && isAppPlusPanelVisible(bp)) {
                    applyAppPanelGlass(bp, refs, config, density)
                } else {
                    restoreAppPanelGlass()
                }
            } else {
                restoreAppPanelGlass()
            }
            recordFastPathSnapshot(footerGroup, refs, config)
            return
        }

        val wasActive = active
        ensureHostMounted(footerGroup)
        if (!wasActive) {
            backdropRefreshToken++
        } else if (resumedFromBackground) {
            host.removeCallbacks(resumeRefreshRunnable)
            host.postOnAnimation(resumeRefreshRunnable)
        }
        applyVisualMutations(refs, config)
        hideFooterTopDividerIfPresent(footerGroup)
        bindComposeContentIfNeeded(refs)
        val capsuleLayout = updateCapsules(refs, config)
        val overlapPx = applyScrollOverlap(refs)
        val footerCoverPx = (overlapPx - capsuleLayout.coverTopLocal).coerceAtLeast(0)
        ChatFooterChromeCoordinator.updateFooter(
            chatFooter = footerGroup,
            active = true,
            topAnchorInWindow = capsuleLayout.topAnchorInWindow,
            footerCoverPx = footerCoverPx,
            backdropSourceView = refs.chattingContent,
            scrollList = refs.scrollList
        )
        active = true
        recordFastPathSnapshot(footerGroup, refs, config)
    }

    private fun restore() {
        restoreImmersiveNavBar()
        restoreFloatingFooterVisuals(keepAppPanel = false)
    }

    private fun restoreFloatingFooterVisuals(keepAppPanel: Boolean = false) {
        fastPathValid = false
        host.removeCallbacks(resumeRefreshRunnable)
        val hadMutations = active || host.parent != null || savedBackgrounds.isNotEmpty() ||
            savedForegrounds.isNotEmpty() || savedMaskVisibilities.isNotEmpty() ||
            savedTextColors.isNotEmpty() ||
            savedMargins.isNotEmpty() || savedPaddings.isNotEmpty() || savedHeights.isNotEmpty() ||
            savedClipChildren.isNotEmpty() || savedClipToPadding.isNotEmpty() ||
            (!keepAppPanel && (styledAppPanelHostRef != null || savedAppPanelInnerBgs.isNotEmpty() ||
                savedAppPanelDividers.isNotEmpty())) ||
            hiddenFooterDividerRef != null
        ChatFooterChromeCoordinator.clearFooter(chatFooter)
        if (!hadMutations) return

        active = false
        capsulesState = emptyList()
        if (host.visibility != View.GONE) {
            host.visibility = View.GONE
        }
        if (!keepAppPanel) {
            restoreAppPanelGlass()
        }
        restoreFooterDivider()

        savedBackgrounds.forEach { (view, saved) ->
            view.background = saved.drawable
            if (!savedPaddings.containsKey(view)) {
                view.setPadding(saved.left, saved.top, saved.right, saved.bottom)
            }
        }
        savedBackgrounds.clear()
        appliedPanelFallbackBg.clear()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            savedForegrounds.forEach { (view, fg) ->
                view.foreground = fg
            }
        }
        savedForegrounds.clear()

        savedMaskVisibilities.forEach { (view, vis) ->
            view.visibility = vis
        }
        savedMaskVisibilities.clear()

        savedTextColors.forEach { (tv, colors) ->
            tv.setTextColor(colors)
        }
        savedTextColors.clear()

        savedPaddings.forEach { (view, pad) ->
            view.setPadding(pad.left, pad.top, pad.right, pad.bottom)
        }
        savedPaddings.clear()

        savedMargins.forEach { (view, margin) ->
            val lp = view.layoutParams as? ViewGroup.MarginLayoutParams ?: return@forEach
            val nextLeft = if (margin.restoreLeft) margin.left else lp.leftMargin
            val nextTop = if (margin.restoreTop) margin.top else lp.topMargin
            val nextRight = if (margin.restoreRight) margin.right else lp.rightMargin
            val nextBottom = if (margin.restoreBottom) margin.bottom else lp.bottomMargin
            if (lp.leftMargin != nextLeft || lp.topMargin != nextTop ||
                lp.rightMargin != nextRight || lp.bottomMargin != nextBottom
            ) {
                lp.setMargins(nextLeft, nextTop, nextRight, nextBottom)
                view.layoutParams = lp
            }
        }
        savedMargins.clear()

        savedHeights.forEach { (view, height) ->
            val lp = view.layoutParams ?: return@forEach
            if (lp.height != height) {
                lp.height = height
                view.layoutParams = lp
            }
        }
        savedHeights.clear()

        savedClipChildren.forEach { (group, clip) -> group.clipChildren = clip }
        savedClipChildren.clear()

        savedClipToPadding.forEach { (group, clip) -> group.clipToPadding = clip }
        savedClipToPadding.clear()
    }

    private fun ensureHostMounted(footerGroup: ViewGroup) {
        if (host.parent !== footerGroup) {
            (host.parent as? ViewGroup)?.removeView(host)
            footerGroup.addView(
                host,
                0,
                FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
            )
            contentBound = false
        }
        if (host.visibility != View.VISIBLE) {
            host.visibility = View.VISIBLE
            backdropRefreshToken++
        }
    }

    private fun bindComposeContentIfNeeded(refs: ChatFooterViewRefs) {
        val sourceView = refs.chattingContent ?: return
        val scrollTrack = refs.scrollList
        if (sourceViewState !== sourceView) {
            sourceViewState = sourceView
        }
        if (scrollTrackState !== scrollTrack) {
            scrollTrackState = scrollTrack
        }
        if (contentBound) return
        contentBound = true
        owner.attach()
        composeView.setContent {
            CompositionLocalProvider(LocalNavigationEventDispatcherOwner provides owner) {
                val cfg = configState
                val capsules = capsulesState
                val isDark = isDarkState
                val currentSource = sourceViewState ?: return@CompositionLocalProvider
                val currentScroll = scrollTrackState
                val refreshToken = backdropRefreshToken
                val fallbackBg = remember(isDark, currentSource) {
                    resolveOpaqueChatBackgroundColor(
                        currentSource,
                        isDark = isDark,
                        defaultColor = if (isDark) Color(0xFF111111) else Color(0xFFEDEDED)
                    )
                }
                MiuixTheme(
                    colors = if (isDark) darkColorScheme() else lightColorScheme()
                ) {
                    FloatingChatFooterGlassContent(
                        sourceView = currentSource,
                        scrollTrackView = currentScroll,
                        opaqueBackgroundColor = fallbackBg,
                        refreshToken = refreshToken,
                        capsules = capsules,
                        config = cfg,
                        isDark = isDark
                    )
                }
            }
        }
    }

    private fun applyVisualMutations(refs: ChatFooterViewRefs, config: FloatingChatFooterConfig) {
        val density = context.resources.displayMetrics.density
        setClipDisabled(refs.chatFooter)
        refs.rootContainer?.let(::setClipDisabled)
        refs.mainFooterContainer?.let(::setClipDisabled)
        refs.inputRowContainer?.let(::setClipDisabled)
        refs.inputRowBar?.let(::setClipDisabled)
        if (refs.scrollList is ViewGroup) {
            saveAndSetClipToPadding(refs.scrollList, false)
            (refs.scrollList.parent as? ViewGroup)?.let { saveAndSetClipToPadding(it, false) }
        }

        makeBackgroundTransparent(refs.chatFooter)
        refs.rootContainer?.let(::makeBackgroundTransparent)
        refs.mainFooterContainer?.let(::makeBackgroundTransparent)
        refs.inputRowContainer?.let(::makeBackgroundTransparent)
        refs.inputEditPill?.let(::makeBackgroundTransparent)
        refs.voiceRecordButton?.let(::makeBackgroundTransparent)
        refs.sendButton?.let { btn ->
            makeBackgroundTransparent(btn)
            applyGlassSendButtonStyle(btn)
        }
        clearInputRowNativeBackgrounds(refs)

        val bottomPanel = refs.chatFooterBottom
        val appPanelVisible = config.appPanelGlassEnabled &&
            bottomPanel != null &&
            isBottomPanelExpanded(bottomPanel) &&
            isAppPlusPanelVisible(bottomPanel)
        if (appPanelVisible) {
            val panel = bottomPanel
            if (appliedPanelFallbackBg[panel] == true) {
                savedBackgrounds[panel]?.let { saved ->
                    panel.background = saved.drawable
                    panel.setPadding(saved.left, saved.top, saved.right, saved.bottom)
                }
                appliedPanelFallbackBg.remove(panel)
            }
            applyAppPanelGlass(panel, refs, config, density)
        } else {
            restoreAppPanelGlass()
            if (bottomPanel != null && isBottomPanelExpanded(bottomPanel)) {
                val panelHasOwnBg = bottomPanel.background != null ||
                    (0 until bottomPanel.childCount).any { idx ->
                        val child = bottomPanel.getChildAt(idx)
                        child.visibility == View.VISIBLE && child.background != null
                    }
                if (!panelHasOwnBg) {
                    saveBackgroundIfNeeded(bottomPanel)
                    val bgColor = if (isDarkState) {
                        AndroidColor.rgb(30, 30, 30)
                    } else {
                        AndroidColor.rgb(247, 247, 247)
                    }
                    bottomPanel.background = ColorDrawable(bgColor)
                    appliedPanelFallbackBg[bottomPanel] = true
                }
            } else if (bottomPanel != null && appliedPanelFallbackBg[bottomPanel] == true) {
                savedBackgrounds[bottomPanel]?.let { saved ->
                    bottomPanel.background = saved.drawable
                    bottomPanel.setPadding(saved.left, saved.top, saved.right, saved.bottom)
                }
                appliedPanelFallbackBg.remove(bottomPanel)
            }
        }

        refs.inputRowBar?.let { row ->
            val saved = savePaddingIfNeeded(row)
            val extraSideDp = if (config.unifiedBar) {
                maxOf(6, config.sideMargin + 2)
            } else {
                maxOf(4, config.sideMargin - 2)
            }
            val minSidePx = (extraSideDp * density).roundToInt()
            val desiredLeft = saved.left + minSidePx
            val desiredRight = saved.right + minSidePx
            if (row.paddingLeft != desiredLeft || row.paddingRight != desiredRight ||
                row.paddingTop != saved.top || row.paddingBottom != saved.bottom
            ) {
                row.setPadding(desiredLeft, saved.top, desiredRight, saved.bottom)
            }
        }
        val desiredInputLeftPx = (config.inputPaddingLeft * density).roundToInt()
        val desiredInputRightPx = (config.inputPaddingRight * density).roundToInt()
        val inputPill = refs.inputEditPill
        val inputEdit = refs.inputEditText
        if (inputPill != null) {
            val saved = savePaddingIfNeeded(inputPill)
            if (inputPill.paddingLeft != desiredInputLeftPx || inputPill.paddingRight != desiredInputRightPx ||
                inputPill.paddingTop != saved.top || inputPill.paddingBottom != saved.bottom
            ) {
                inputPill.setPadding(desiredInputLeftPx, saved.top, desiredInputRightPx, saved.bottom)
            }
            // Clear native horizontal padding on the inner EditText (and any wrapper between it and pill)
            // so custom left/right padding controls text placement accurately down to 0dp.
            if (inputEdit != null && inputEdit !== inputPill) {
                var cur: View? = inputEdit
                var hops = 0
                while (cur != null && cur !== inputPill && hops < 4) {
                    val savedInner = savePaddingIfNeeded(cur)
                    if (cur.paddingLeft != 0 || cur.paddingRight != 0 ||
                        cur.paddingTop != savedInner.top || cur.paddingBottom != savedInner.bottom
                    ) {
                        cur.setPadding(0, savedInner.top, 0, savedInner.bottom)
                    }
                    cur = cur.parent as? View
                    hops++
                }
            }
        } else if (inputEdit != null) {
            val saved = savePaddingIfNeeded(inputEdit)
            if (inputEdit.paddingLeft != desiredInputLeftPx || inputEdit.paddingRight != desiredInputRightPx ||
                inputEdit.paddingTop != saved.top || inputEdit.paddingBottom != saved.bottom
            ) {
                inputEdit.setPadding(desiredInputLeftPx, saved.top, desiredInputRightPx, saved.bottom)
            }
        }
        refs.voiceRecordButton?.let { btn ->
            val saved = savePaddingIfNeeded(btn)
            val minHorizontalPx = (12f * density).roundToInt()
            val desiredLeft = maxOf(saved.left, minHorizontalPx)
            val desiredRight = maxOf(saved.right, minHorizontalPx)
            if (btn.paddingLeft != desiredLeft || btn.paddingRight != desiredRight ||
                btn.paddingTop != saved.top || btn.paddingBottom != saved.bottom
            ) {
                btn.setPadding(desiredLeft, saved.top, desiredRight, saved.bottom)
            }
        }
        refs.centerSlot?.let { slot ->
            val lp = slot.layoutParams as? ViewGroup.MarginLayoutParams ?: return@let
            val saved = saveMarginIfNeeded(slot, lp, restoreLeft = true, restoreRight = true)
            val minGapPx = (6f * density).roundToInt()
            val desiredLeft = maxOf(saved.left, minGapPx)
            val desiredRight = maxOf(saved.right, minGapPx)
            if (lp.leftMargin != desiredLeft || lp.rightMargin != desiredRight) {
                lp.leftMargin = desiredLeft
                lp.rightMargin = desiredRight
                slot.layoutParams = lp
            }
        }
        refs.voiceRecordButton?.takeIf { it.parent === refs.inputRowBar }?.let { btn ->
            val lp = btn.layoutParams as? ViewGroup.MarginLayoutParams ?: return@let
            val saved = saveMarginIfNeeded(btn, lp, restoreLeft = true, restoreRight = true)
            val minGapPx = (6f * density).roundToInt()
            val desiredLeft = maxOf(saved.left, minGapPx)
            val desiredRight = maxOf(saved.right, minGapPx)
            if (lp.leftMargin != desiredLeft || lp.rightMargin != desiredRight) {
                lp.leftMargin = desiredLeft
                lp.rightMargin = desiredRight
                btn.layoutParams = lp
            }
        }

        // When the + app panel liquid box is expanded, collapse the bottom spacer so the box's
        // custom vertical margin controls the exact symmetric top & bottom gap without extra drift.
        val desiredLiftPx = if (appPanelVisible) {
            0
        } else {
            (config.bottomMargin * density).roundToInt()
        }
        val spacer = refs.bottomSpacer
        if (spacer != null) {
            saveHeightIfNeeded(spacer)
            val lp = spacer.layoutParams ?: return
            if (lp.height != desiredLiftPx) {
                lp.height = desiredLiftPx
                spacer.layoutParams = lp
            }
        } else {
            // WeChat 8.0.49 has no bottom spacer view inside mainFooterContainer.
            refs.inputRowContainer?.let { container ->
                val saved = savePaddingIfNeeded(container)
                val desiredBottom = saved.bottom + desiredLiftPx
                if (container.paddingBottom != desiredBottom ||
                    container.paddingLeft != saved.left ||
                    container.paddingTop != saved.top ||
                    container.paddingRight != saved.right
                ) {
                    container.setPadding(saved.left, saved.top, saved.right, desiredBottom)
                }
            }
        }
    }

    private fun updateCapsules(
        refs: ChatFooterViewRefs,
        config: FloatingChatFooterConfig
    ): CapsuleLayoutResult {
        val footer = refs.chatFooter
        val rowBar = refs.inputRowBar
        footer.getLocationInWindow(tmpFooterLoc)
        val footerLeft = tmpFooterLoc[0]
        val footerTop = tmpFooterLoc[1]
        if (rowBar == null || footer.width <= 0 || footer.height <= 0 || !rowBar.isShown) {
            capsulesState = emptyList()
            return CapsuleLayoutResult(topAnchorInWindow = footerTop, coverTopLocal = 0)
        }

        val density = context.resources.displayMetrics.density
        val footerWidth = footer.width
        val edgeInsetPx = (config.sideMargin * density).roundToInt().coerceAtLeast((2f * density).roundToInt())
        val gapPx = (6f * density).roundToInt()
        val basePillHeightPx = (40f * density).roundToInt()
        val configuredCornerPx = config.cornerRadius * density

        val voiceBtn = refs.voiceButton?.takeIf(::isVisibleOnScreen)
        val emojiBtn = refs.emojiButton?.takeIf(::isVisibleOnScreen)
        val plusBtn = refs.plusButton?.takeIf(::isVisibleOnScreen)
        val sendBtn = refs.sendButton?.takeIf(::isVisibleOnScreen)
        val centerTarget = when {
            refs.voiceRecordButton?.let(::isVisibleOnScreen) == true -> refs.voiceRecordButton
            refs.inputEditPill?.let(::isVisibleOnScreen) == true -> refs.inputEditPill
            else -> null
        }

        val centerRect = centerTarget?.let { localBoundsInFooter(it, footerLeft, footerTop) }
        val rowBottom = centerRect?.bottom
            ?: voiceBtn?.let { localBoundsInFooter(it, footerLeft, footerTop).bottom + (4f * density).roundToInt() }
            ?: localBoundsInFooter(rowBar, footerLeft, footerTop).bottom
        val pillHeight = when {
            centerRect != null && centerRect.height in (32f * density).roundToInt()..(48f * density).roundToInt() ->
                centerRect.height
            else -> basePillHeightPx
        }
        val pillTop = rowBottom - pillHeight
        val halfPill = pillHeight / 2f
        val pillCorner = configuredCornerPx.coerceAtMost(halfPill)

        val nextCapsules = ArrayList<FooterGlassCapsule>(4)

        if (config.unifiedBar) {
            val vPad = (4f * density).roundToInt()
            val top = (centerRect?.top ?: pillTop) - vPad
            val bottom = rowBottom + vPad
            val h = (bottom - top).toFloat()
            val left = edgeInsetPx
            val right = (footerWidth - edgeInsetPx).coerceAtLeast(left + (40f * density).roundToInt())
            nextCapsules.add(
                FooterGlassCapsule(
                    left = left,
                    top = top,
                    right = right,
                    bottom = bottom,
                    cornerRadiusPx = (h / 2f).coerceAtMost(configuredCornerPx)
                )
            )
        } else {
            var voiceCircle: FooterGlassCapsule? = null
            if (voiceBtn != null) {
                val vb = localBoundsInFooter(voiceBtn, footerLeft, footerTop)
                val cx = (vb.left + vb.right) / 2f
                var left = (cx - halfPill).roundToInt()
                if (left < edgeInsetPx) left = edgeInsetPx
                voiceCircle = FooterGlassCapsule(
                    left = left,
                    top = pillTop,
                    right = left + pillHeight,
                    bottom = rowBottom,
                    cornerRadiusPx = pillCorner
                )
                nextCapsules.add(voiceCircle)
            }

            var rightCapsule: FooterGlassCapsule? = null
            if (emojiBtn != null && plusBtn != null && sendBtn == null) {
                val eb = localBoundsInFooter(emojiBtn, footerLeft, footerTop)
                val pb = localBoundsInFooter(plusBtn, footerLeft, footerTop)
                val emojiCx = (eb.left + eb.right) / 2f
                val plusCx = (pb.left + pb.right) / 2f
                val padSide = (pillHeight * 0.50f).roundToInt()
                var left = (emojiCx - padSide).roundToInt()
                var right = (plusCx + padSide).roundToInt()
                if (right > footerWidth - edgeInsetPx) {
                    val shift = right - (footerWidth - edgeInsetPx)
                    right -= shift
                    left -= shift
                }
                rightCapsule = FooterGlassCapsule(
                    left = left,
                    top = pillTop,
                    right = right,
                    bottom = rowBottom,
                    cornerRadiusPx = pillCorner
                )
                nextCapsules.add(rightCapsule)
            } else if (emojiBtn != null) {
                val eb = localBoundsInFooter(emojiBtn, footerLeft, footerTop)
                val cx = (eb.left + eb.right) / 2f
                val left = (cx - halfPill).roundToInt().coerceAtLeast(edgeInsetPx)
                rightCapsule = FooterGlassCapsule(
                    left = left,
                    top = pillTop,
                    right = left + pillHeight,
                    bottom = rowBottom,
                    cornerRadiusPx = pillCorner
                )
                nextCapsules.add(rightCapsule)
            } else if (plusBtn != null && sendBtn == null) {
                val pb = localBoundsInFooter(plusBtn, footerLeft, footerTop)
                val cx = (pb.left + pb.right) / 2f
                val right = (cx + halfPill).roundToInt().coerceAtMost(footerWidth - edgeInsetPx)
                rightCapsule = FooterGlassCapsule(
                    left = right - pillHeight,
                    top = pillTop,
                    right = right,
                    bottom = rowBottom,
                    cornerRadiusPx = pillCorner
                )
                nextCapsules.add(rightCapsule)
            }

            var sendCapsule: FooterGlassCapsule? = null
            if (sendBtn != null) {
                val sb = localBoundsInFooter(sendBtn, footerLeft, footerTop)
                val hPad = (2f * density).roundToInt()
                var left = (sb.left - hPad).coerceAtLeast(edgeInsetPx)
                var right = (sb.right + hPad).coerceAtMost(footerWidth - edgeInsetPx)
                if (right - left < pillHeight) {
                    val cx = (sb.left + sb.right) / 2f
                    left = (cx - halfPill).roundToInt().coerceAtLeast(edgeInsetPx)
                    right = (left + pillHeight).coerceAtMost(footerWidth - edgeInsetPx)
                    left = (right - pillHeight).coerceAtLeast(edgeInsetPx)
                }
                if (rightCapsule != null && left < rightCapsule.right + gapPx) {
                    val overlap = rightCapsule.right + gapPx - left
                    val shiftRight = minOf(overlap, (footerWidth - edgeInsetPx - right).coerceAtLeast(0))
                    left += shiftRight
                    right += shiftRight
                    if (left < rightCapsule.right + gapPx) {
                        left = rightCapsule.right + gapPx
                    }
                }
                if (right > left + (20f * density).roundToInt()) {
                    sendCapsule = FooterGlassCapsule(
                        left = left,
                        top = pillTop,
                        right = right,
                        bottom = rowBottom,
                        cornerRadiusPx = pillCorner
                    )
                    nextCapsules.add(sendCapsule)
                }
            }

            if (centerRect != null) {
                val minLeft = if (voiceCircle != null) voiceCircle.right + gapPx else edgeInsetPx
                val maxRight = when {
                    rightCapsule != null -> rightCapsule.left - gapPx
                    sendCapsule != null -> sendCapsule.left - gapPx
                    sendBtn != null -> localBoundsInFooter(sendBtn, footerLeft, footerTop).left - gapPx
                    else -> footerWidth - edgeInsetPx
                }
                val left = centerRect.left.coerceAtLeast(minLeft)
                val right = centerRect.right.coerceAtMost(maxRight)
                if (right > left + (24f * density).roundToInt()) {
                    val top = centerRect.top.coerceAtMost(pillTop)
                    val bottom = centerRect.bottom.coerceAtLeast(rowBottom)
                    val h = (bottom - top).toFloat()
                    nextCapsules.add(
                        FooterGlassCapsule(
                            left = left,
                            top = top,
                            right = right,
                            bottom = bottom,
                            cornerRadiusPx = (h / 2f).coerceAtMost(configuredCornerPx)
                        )
                    )
                }
            }
        }

        if (nextCapsules != capsulesState) {
            capsulesState = nextCapsules
        }

        var coverTopLocal = nextCapsules.minOfOrNull { it.top } ?: 0
        val maxTopAreaPx = (200f * density).roundToInt()
        refs.topAreaView?.takeIf { isVisibleOnScreen(it) && it.height <= maxTopAreaPx }?.let { topArea ->
            val topAreaLocal = localBoundsInFooter(topArea, footerLeft, footerTop).top
            coverTopLocal = minOf(coverTopLocal, topAreaLocal)
        }
        return CapsuleLayoutResult(
            topAnchorInWindow = footerTop + coverTopLocal,
            coverTopLocal = coverTopLocal
        )
    }

    private fun applyScrollOverlap(refs: ChatFooterViewRefs): Int {
        val footer = refs.chatFooter
        val scrollLayout = refs.chattingScrollLayout ?: return 0
        if (footer.parent !== scrollLayout || scrollLayout.height <= 0 || footer.height <= 0) return 0

        val density = context.resources.displayMetrics.density
        val panel = refs.chatFooterBottom
        val mainContainer = refs.mainFooterContainer
        val mainChromeHeight = if (mainContainer != null) {
            var sum = mainContainer.paddingTop + mainContainer.paddingBottom
            for (i in 0 until mainContainer.childCount) {
                val child = mainContainer.getChildAt(i)
                if (child === panel || child === host) continue
                if (child.visibility != View.GONE && child.height > 0) {
                    val mlp = child.layoutParams as? ViewGroup.MarginLayoutParams
                    sum += child.height + (mlp?.topMargin ?: 0) + (mlp?.bottomMargin ?: 0)
                }
            }
            sum
        } else {
            (refs.inputRowContainer?.takeIf { it.visibility != View.GONE && it.height > 0 }?.height ?: 0) +
                (refs.bottomSpacer?.takeIf { it.visibility != View.GONE && it.height > 0 }?.height ?: 0)
        }
        val topAreaHeight = refs.topAreaView?.takeIf { it.visibility == View.VISIBLE && it.height > 0 }?.height ?: 0
        val measuredChromeHeight = topAreaHeight + mainChromeHeight
        val maxAllowedOverlap = minOf(
            (220f * density).roundToInt(),
            (scrollLayout.height * 0.35f).roundToInt()
        )
        val floatingHeight = if (measuredChromeHeight > 0) {
            measuredChromeHeight.coerceIn(0, maxAllowedOverlap)
        } else {
            // Fallback only if structural containers haven't measured yet.
            val panelOccupiedHeight = if (panel != null && panel.visibility != View.GONE && panel.height > 0) {
                panel.height
            } else {
                0
            }
            val nativeFooterHeight = refs.rootContainer?.height?.takeIf { it > 0 } ?: footer.height
            (nativeFooterHeight - panelOccupiedHeight).coerceIn(0, maxAllowedOverlap)
        }
        val lp = footer.layoutParams as? ViewGroup.MarginLayoutParams ?: return 0
        saveMarginIfNeeded(footer, lp, restoreTop = true)
        val desiredTopMargin = -floatingHeight
        if (lp.topMargin != desiredTopMargin) {
            lp.topMargin = desiredTopMargin
            footer.layoutParams = lp
        }
        refs.chattingContent?.let(::setClipDisabled)
        return floatingHeight
    }

    private fun hideFooterTopDividerIfPresent(root: ViewGroup) {
        val existing = hiddenFooterDividerRef?.get()
        if (existing != null && existing.isAttachedToWindow) {
            if (existing.visibility != View.INVISIBLE) existing.visibility = View.INVISIBLE
            return
        }
        val divider = findFooterTopDivider(root) ?: return
        hiddenFooterDividerRef = WeakReference(divider)
        originalFooterDividerVisibility = divider.visibility
        divider.visibility = View.INVISIBLE
    }

    private fun restoreFooterDivider() {
        val divider = hiddenFooterDividerRef?.get()
        val originalVis = originalFooterDividerVisibility
        if (divider != null && originalVis != null) {
            divider.visibility = originalVis
        }
        hiddenFooterDividerRef = null
        originalFooterDividerVisibility = null
    }

    private fun findFooterTopDivider(root: ViewGroup): View? {
        if (root.width <= 0) return null
        val minWidth = (root.width * 0.85f).toInt()
        fun walk(group: ViewGroup, depth: Int): View? {
            if (depth > 3) return null
            for (index in 0 until group.childCount) {
                val child = group.getChildAt(index)
                if (child === host) continue
                if (child.visibility != View.VISIBLE) continue
                if (child.top in 0..4 && child.height in 1..4 && child.width >= minWidth) {
                    return child
                }
                if (child is ViewGroup && child.top <= 4) {
                    walk(child, depth + 1)?.let { return it }
                }
            }
            return null
        }
        return walk(root, 0)
    }

    private fun isBottomPanelExpanded(panel: View): Boolean =
        panel.visibility == View.VISIBLE && panel.height > 0

    private fun isAppPlusPanelVisible(bottomPanel: ViewGroup): Boolean {
        var foundAppPanel = false
        var foundSmileyPanel = false
        var matchedKeywords = 0

        fun walk(v: View, depth: Int) {
            if (depth > 5 || v.visibility != View.VISIBLE || v.height <= 0) return
            val cls = v.javaClass.name
            if (cls.contains("AppPanel", ignoreCase = true)) {
                foundAppPanel = true
            } else if (cls.contains("Smiley", ignoreCase = true) ||
                cls.contains("EmojiPanel", ignoreCase = true)
            ) {
                foundSmileyPanel = true
            }
            if (v is TextView) {
                val t = v.text?.toString()?.trim().orEmpty()
                if (t in APP_PANEL_KEYWORDS) {
                    matchedKeywords++
                }
                return
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    walk(v.getChildAt(i), depth + 1)
                }
            }
        }

        for (i in 0 until bottomPanel.childCount) {
            walk(bottomPanel.getChildAt(i), 1)
        }
        if (foundAppPanel) return true
        if (foundSmileyPanel) return false
        return matchedKeywords >= 3
    }

    private fun applyAppPanelGlass(
        bottomPanel: ViewGroup,
        refs: ChatFooterViewRefs,
        config: FloatingChatFooterConfig,
        density: Float
    ) {
        val prevHost = styledAppPanelHostRef?.get()
        if (prevHost != null && prevHost !== bottomPanel) {
            restoreAppPanelGlass()
        }
        if (styledAppPanelHostRef?.get() !== bottomPanel) {
            savedAppPanelHostBg = SavedBackground(
                drawable = bottomPanel.background,
                left = bottomPanel.paddingLeft,
                top = bottomPanel.paddingTop,
                right = bottomPanel.paddingRight,
                bottom = bottomPanel.paddingBottom
            )
            savedAppPanelHostPadding = SavedPadding(
                left = bottomPanel.paddingLeft,
                top = bottomPanel.paddingTop,
                right = bottomPanel.paddingRight,
                bottom = bottomPanel.paddingBottom
            )
            styledAppPanelHostRef = WeakReference(bottomPanel)
        }
        setClipDisabled(bottomPanel)
        (bottomPanel.parent as? ViewGroup)?.let(::setClipDisabled)

        // Compute exact top & bottom visual gap and compensate any bottom area obscured by
        // system 3-button / gesture navigation bars so the bottom rounded corners are never clipped.
        bottomPanel.getLocationInWindow(tmpLoc)
        val panelTopInWin = tmpLoc[1]
        val panelBottomInWin = panelTopInWin + bottomPanel.height
        val safeBottomInWin = resolveVisibleWindowBottomInWindow()
        val clippedBottomPx = (panelBottomInWin - safeBottomInWin).coerceAtLeast(0)
        val clippedBottomDp = kotlin.math.ceil(clippedBottomPx / density).toInt()

        var existingTopGapDp = 0
        val inputRow = refs.inputRowBar
        if (inputRow != null && inputRow.isShown && inputRow.height > 0) {
            inputRow.getLocationInWindow(tmpLoc)
            val inputBottomInWin = tmpLoc[1] + inputRow.height
            val gapPx = (panelTopInWin - inputBottomInWin).coerceAtLeast(0)
            existingTopGapDp = (gapPx / density).roundToInt().coerceAtMost(24)
        }

        val hMarginDp = config.appPanelHorizontalMargin.coerceAtLeast(2)
        val desiredVMarginDp = config.appPanelVerticalMargin.coerceAtLeast(2)
        val insetTopDp = (desiredVMarginDp - existingTopGapDp).coerceAtLeast(2)
        val actualTopGapDp = existingTopGapDp + insetTopDp
        val insetBottomDp = clippedBottomDp + actualTopGapDp

        val panelStyle = LiquidGlassCardStyle(
            glassEnabled = config.appPanelLiquidGlass,
            cornerRadiusDp = config.appPanelCornerRadius,
            blurRadiusDp = config.appPanelBlurRadius,
            bgAlpha = config.appPanelBgAlpha,
            refractionDp = 0,
            dispersion = false,
            isDark = isDarkState,
            insetLeftDp = hMarginDp,
            insetTopDp = insetTopDp,
            insetRightDp = hMarginDp,
            insetBottomDp = insetBottomDp,
            shadowEnabled = true,
            uniformWhiteBorder = true
        )

        val existingBg = bottomPanel.background
        if (existingBg is LiquidGlassCardDrawable) {
            existingBg.updateStyle(panelStyle)
        } else {
            bottomPanel.background = LiquidGlassCardDrawable(
                hostViewRef = WeakReference(bottomPanel),
                initialBackdropSourceRef = refs.chattingContent?.let(::WeakReference),
                initialStyle = panelStyle,
                density = density
            )
        }

        val savedPad = savedAppPanelHostPadding ?: SavedPadding(0, 0, 0, 0)
        val sidePx = (hMarginDp * density).roundToInt()
        val topPx = ((insetTopDp - 4).coerceAtLeast(0) * density).roundToInt()
        val hasFixedHeight = (bottomPanel.layoutParams?.height ?: 0) > 0
        val padBottomDp = (if (hasFixedHeight) insetBottomDp else actualTopGapDp) + 10
        val bottomPx = (padBottomDp * density).roundToInt()
        val desiredL = savedPad.left + sidePx
        val desiredT = savedPad.top + topPx
        val desiredR = savedPad.right + sidePx
        val desiredB = savedPad.bottom + bottomPx
        if (bottomPanel.paddingLeft != desiredL || bottomPanel.paddingTop != desiredT ||
            bottomPanel.paddingRight != desiredR || bottomPanel.paddingBottom != desiredB
        ) {
            bottomPanel.setPadding(desiredL, desiredT, desiredR, desiredB)
        }

        val cardBottomLocalPx = bottomPanel.height - (insetBottomDp * density).roundToInt()
        cleanAppPanelDescendants(
            bottomPanel = bottomPanel,
            backdropSource = refs.chattingContent,
            config = config,
            density = density,
            isDark = isDarkState,
            cardBottomLocalPx = cardBottomLocalPx
        )
        lastAppPanelInnerScanMs = SystemClock.uptimeMillis()
    }

    private fun resolveVisibleWindowBottomInWindow(): Int {
        val decor = activity?.window?.decorView ?: return context.resources.displayMetrics.heightPixels
        val decorH = decor.height
        if (decorH <= 0) return context.resources.displayMetrics.heightPixels
        var safeBottom = decorH
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val navBottom = decor.rootWindowInsets
                ?.getInsetsIgnoringVisibility(WindowInsets.Type.navigationBars())?.bottom ?: 0
            if (navBottom in 1 until decorH / 2) {
                safeBottom = minOf(safeBottom, decorH - navBottom)
            }
        }
        decor.getWindowVisibleDisplayFrame(tmpVisibleFrame)
        if (tmpVisibleFrame.bottom in (decorH / 2)..decorH) {
            safeBottom = minOf(safeBottom, tmpVisibleFrame.bottom)
        }
        return safeBottom
    }

    private fun cleanAppPanelDescendants(
        bottomPanel: ViewGroup,
        backdropSource: ViewGroup?,
        config: FloatingChatFooterConfig,
        density: Float,
        isDark: Boolean,
        cardBottomLocalPx: Int
    ) {
        val panelW = bottomPanel.width
        val maxDividerPx = (2.5f * density).roundToInt().coerceAtLeast(2)
        val tileMinPx = (40f * density).roundToInt()
        val tileMaxPx = (82f * density).roundToInt()
        val minDotBottomGapPx = (10f * density).roundToInt()
        var panelTopInWin = 0
        if (cardBottomLocalPx > 0) {
            bottomPanel.getLocationInWindow(tmpLoc)
            panelTopInWin = tmpLoc[1]
        }

        val tileCornerDp = (config.appPanelCornerRadius * 0.72f).roundToInt().coerceIn(8, 24)
        val tileStyle = LiquidGlassCardStyle(
            glassEnabled = config.appPanelLiquidGlass,
            cornerRadiusDp = tileCornerDp,
            blurRadiusDp = config.appPanelBlurRadius,
            bgAlpha = config.appPanelBgAlpha,
            refractionDp = 0,
            dispersion = false,
            isDark = isDark,
            insetLeftDp = 4,
            insetTopDp = 4,
            insetRightDp = 4,
            insetBottomDp = 4,
            shadowEnabled = true,
            uniformWhiteBorder = true
        )

        fun keepDotInsideCard(dotView: View) {
            if (cardBottomLocalPx <= 0 || dotView.height <= 0) return
            val origTransY = savedAppPanelDotTranslations.getOrPut(dotView) { dotView.translationY }
            dotView.getLocationInWindow(tmpLoc)
            val currentBottomInPanel = (tmpLoc[1] - panelTopInWin) + dotView.height
            val naturalBottomInPanel = currentBottomInPanel - (dotView.translationY - origTransY)
            val maxAllowedBottom = (cardBottomLocalPx - minDotBottomGapPx).toFloat()
            val desiredTransY = if (naturalBottomInPanel > maxAllowedBottom) {
                origTransY - (naturalBottomInPanel - maxAllowedBottom)
            } else {
                origTransY
            }
            if (kotlin.math.abs(dotView.translationY - desiredTransY) > 0.5f) {
                dotView.translationY = desiredTransY
            }
        }

        fun applyLiquidTile(tileView: View) {
            val curBg = tileView.background
            if (curBg is LiquidGlassCardDrawable) {
                curBg.updateStyle(tileStyle)
                return
            }
            saveAppPanelInnerBgIfNeeded(tileView)
            val pl = tileView.paddingLeft
            val pt = tileView.paddingTop
            val pr = tileView.paddingRight
            val pb = tileView.paddingBottom
            if (tileView.elevation != 0f) tileView.elevation = 0f
            tileView.background = LiquidGlassCardDrawable(
                hostViewRef = WeakReference(tileView),
                initialBackdropSourceRef = backdropSource?.let(::WeakReference),
                initialStyle = tileStyle,
                density = density
            )
            tileView.setPadding(pl, pt, pr, pb)
            tileView.setTag(APP_PANEL_TILE_BG_TAG_ID, true)
            (tileView.parent as? ViewGroup)?.let { p ->
                setClipDisabled(p)
                (p.parent as? ViewGroup)?.let(::setClipDisabled)
            }
        }

        fun walk(v: View, depth: Int) {
            if (depth > 12 || v.visibility != View.VISIBLE) return
            val clsName = v.javaClass.name
            if (clsName.contains("DotView", ignoreCase = true) ||
                clsName.contains("PageIndicator", ignoreCase = true)
            ) {
                keepDotInsideCard(v)
                return
            }
            if (v !is ViewGroup && v !is TextView && v !is ImageView) {
                val isLine = v.height in 1..maxDividerPx && (panelW <= 0 || v.width >= panelW * 0.4f)
                if (isLine) {
                    if (!savedAppPanelDividers.containsKey(v)) savedAppPanelDividers[v] = v.visibility
                    v.visibility = View.INVISIBLE
                    return
                }
            }
            val bg = v.background
            val isSquareTile = v !is TextView &&
                v.width in tileMinPx..tileMaxPx &&
                v.height in tileMinPx..tileMaxPx &&
                kotlin.math.abs(v.width - v.height) <= (12f * density).roundToInt()

            if (isSquareTile && bg != null && !isTransparentDrawable(bg)) {
                applyLiquidTile(v)
                // If this tile is a ViewGroup wrapping an inner white background view of the same size,
                // strip the inner solid background while preserving the foreground icon ImageView drawable.
                if (v is ViewGroup) {
                    for (i in 0 until v.childCount) {
                        val child = v.getChildAt(i)
                        val cbg = child.background
                        if (cbg != null && cbg !is LiquidGlassCardDrawable && !isTransparentDrawable(cbg) &&
                            child.width >= v.width * 0.75f && child.height >= v.height * 0.75f
                        ) {
                            saveAppPanelInnerBgIfNeeded(child)
                            val cpl = child.paddingLeft
                            val cpt = child.paddingTop
                            val cpr = child.paddingRight
                            val cpb = child.paddingBottom
                            child.background = null
                            child.setPadding(cpl, cpt, cpr, cpb)
                        }
                    }
                }
                return
            }

            if (bg != null && bg !is LiquidGlassCardDrawable && !isTransparentDrawable(bg)) {
                if (v is ViewGroup && (panelW <= 0 || v.width == 0 || v.width >= panelW * 0.45f)) {
                    saveAppPanelInnerBgIfNeeded(v)
                    val pl = v.paddingLeft
                    val pt = v.paddingTop
                    val pr = v.paddingRight
                    val pb = v.paddingBottom
                    v.background = null
                    v.setPadding(pl, pt, pr, pb)
                }
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    walk(v.getChildAt(i), depth + 1)
                }
            }
        }

        for (i in 0 until bottomPanel.childCount) {
            walk(bottomPanel.getChildAt(i), 1)
        }
    }

    private fun saveAppPanelInnerBgIfNeeded(view: View) {
        if (!savedAppPanelInnerBgs.containsKey(view)) {
            savedAppPanelInnerBgs[view] = SavedBackground(
                drawable = view.background,
                left = view.paddingLeft,
                top = view.paddingTop,
                right = view.paddingRight,
                bottom = view.paddingBottom
            )
        }
    }

    private fun restoreAppPanelGlass() {
        val hostPanel = styledAppPanelHostRef?.get()
        val savedBg = savedAppPanelHostBg
        val savedPad = savedAppPanelHostPadding
        if (hostPanel != null) {
            if (savedBg != null) {
                hostPanel.background = savedBg.drawable
            }
            if (savedPad != null) {
                hostPanel.setPadding(savedPad.left, savedPad.top, savedPad.right, savedPad.bottom)
            }
        }
        styledAppPanelHostRef = null
        savedAppPanelHostBg = null
        savedAppPanelHostPadding = null

        savedAppPanelInnerBgs.forEach { (view, saved) ->
            view.setTag(APP_PANEL_TILE_BG_TAG_ID, null)
            view.background = saved.drawable
            view.setPadding(saved.left, saved.top, saved.right, saved.bottom)
        }
        savedAppPanelInnerBgs.clear()

        savedAppPanelDividers.forEach { (view, vis) ->
            view.visibility = vis
        }
        savedAppPanelDividers.clear()

        savedAppPanelDotTranslations.forEach { (view, origTransY) ->
            view.translationY = origTransY
        }
        savedAppPanelDotTranslations.clear()
    }

    private fun isVisibleOnScreen(view: View): Boolean =
        view.isShown && view.visibility == View.VISIBLE && view.width > 0 && view.height > 0

    private fun localBoundsInFooter(view: View, footerLeft: Int, footerTop: Int): SimpleRect {
        view.getLocationInWindow(tmpLoc)
        val left = tmpLoc[0] - footerLeft
        val top = tmpLoc[1] - footerTop
        return SimpleRect(left, top, left + view.width, top + view.height)
    }

    private fun getOrResolveRefs(footerGroup: ViewGroup): ChatFooterViewRefs {
        val cached = refsCache
        if (cached != null && refsChildSnapshot == footerGroup.childCount &&
            cached.inputRowBar?.isAttachedToWindow == true &&
            cached.chattingContent?.isAttachedToWindow == true &&
            cached.scrollList?.isAttachedToWindow == true
        ) {
            return cached
        }
        val resolved = resolveRefs(footerGroup)
        refsCache = resolved
        refsChildSnapshot = footerGroup.childCount
        return resolved
    }

    private fun resolveRefs(footerGroup: ViewGroup): ChatFooterViewRefs {
        val scrollLayout = (footerGroup.parent as? ViewGroup)?.takeIf {
            it.javaClass.name.endsWith("ChattingScrollLayout")
        }
        val chattingContent = scrollLayout?.let { parent ->
            (0 until parent.childCount)
                .map(parent::getChildAt)
                .filterIsInstance<ViewGroup>()
                .firstOrNull { child ->
                    child !== footerGroup && child.javaClass.name.endsWith("ChattingContent")
                }
        }
        val scrollList = chattingContent?.let(::findLargestScrollableList)
        val chatFooterBottom = findDescendantByClassSuffix(footerGroup, "ChatFooterBottom") as? ViewGroup
        val mainFooterContainer = chatFooterBottom?.parent as? ViewGroup
        val rootContainer = (0 until footerGroup.childCount)
            .map(footerGroup::getChildAt)
            .filterIsInstance<ViewGroup>()
            .firstOrNull { child ->
                child !== host && (chatFooterBottom == null || isDescendant(child, chatFooterBottom))
            }
        val topAreaView = if (rootContainer != null && mainFooterContainer != null) {
            (0 until rootContainer.childCount)
                .map(rootContainer::getChildAt)
                .firstOrNull { it !== mainFooterContainer && it.top <= mainFooterContainer.top }
        } else {
            null
        }

        val maxHeightScroll = findDescendantByClassSuffix(footerGroup, "MaxHeightScrollView") as? ViewGroup
        val inputEditText = maxHeightScroll?.let { scroll ->
            findDescendantByClassSuffix(scroll, "MMFlexEditText")
                ?: findFirstDescendant(scroll) { it is EditText }
        }
        val inputEditPill = inputEditText?.parent as? ViewGroup
        val inputRowBar = maxHeightScroll?.let(::findInputRowBar)
        val inputRowContainer = inputRowBar?.parent as? ViewGroup

        var centerSlot: View? = null
        var voiceRecordButton: Button? = null
        var voiceButton: View? = null
        var emojiButton: View? = null
        var plusButton: View? = null
        var sendButton: Button? = null

        if (inputRowBar != null && inputRowBar.childCount >= 3) {
            val childCount = inputRowBar.childCount
            val lastChild = inputRowBar.getChildAt(childCount - 1)
            val emojiChild = inputRowBar.getChildAt(childCount - 2)
            val leftChild = inputRowBar.getChildAt(0)

            voiceButton = findFirstDescendant(leftChild) { it is ImageButton && it.isShown }
                ?: findFirstDescendant(leftChild) { it is ImageButton }
            emojiButton = findFirstDescendant(emojiChild) { it is ImageButton && it.isShown }
                ?: findFirstDescendant(emojiChild) { it is ImageButton }
            plusButton = findFirstDescendant(lastChild) { it is ImageButton && it.isShown }
                ?: findFirstDescendant(lastChild) { it is ImageButton }
            sendButton = findFirstDescendant(lastChild) { it is Button } as? Button

            centerSlot = (0 until childCount)
                .map(inputRowBar::getChildAt)
                .firstOrNull { isDescendant(it, maxHeightScroll) }

            voiceRecordButton = (0 until childCount - 1)
                .map(inputRowBar::getChildAt)
                .firstNotNullOfOrNull { child ->
                    when {
                        child is Button -> child
                        child === centerSlot -> findFirstDescendant(child) { it is Button } as? Button
                        else -> null
                    }
                }
        }

        val bottomSpacer = mainFooterContainer?.let { container ->
            val panelIndex = container.indexOfChild(chatFooterBottom)
            if (panelIndex > 0) {
                (panelIndex - 1 downTo 0).asSequence()
                    .map(container::getChildAt)
                    .firstOrNull { view ->
                        view !is ViewGroup &&
                            view.id == View.NO_ID &&
                            (view.layoutParams?.height ?: 0) in 1..64
                    }
            } else {
                null
            }
        }

        return ChatFooterViewRefs(
            chatFooter = footerGroup,
            chattingScrollLayout = scrollLayout,
            chattingContent = chattingContent,
            scrollList = scrollList,
            rootContainer = rootContainer,
            topAreaView = topAreaView,
            mainFooterContainer = mainFooterContainer,
            inputRowContainer = inputRowContainer,
            inputRowBar = inputRowBar,
            centerSlot = centerSlot,
            inputEditPill = inputEditPill,
            inputEditText = inputEditText,
            voiceRecordButton = voiceRecordButton,
            voiceButton = voiceButton,
            emojiButton = emojiButton,
            plusButton = plusButton,
            sendButton = sendButton,
            bottomSpacer = bottomSpacer,
            chatFooterBottom = chatFooterBottom
        )
    }

    private fun findInputRowBar(maxHeightScroll: View): LinearLayout? {
        var current: View? = maxHeightScroll.parent as? View
        var depth = 0
        while (current is ViewGroup && depth < 6) {
            if (current is LinearLayout &&
                current.orientation == LinearLayout.HORIZONTAL &&
                current.childCount >= 3
            ) {
                val hasLeftIcon = findFirstDescendant(current.getChildAt(0)) { it is ImageButton } != null
                val hasRightIcon = findFirstDescendant(current.getChildAt(current.childCount - 1)) {
                    it is ImageButton || it is Button
                } != null
                if (hasLeftIcon && hasRightIcon) return current
            }
            current = current.parent as? View
            depth++
        }
        return null
    }

    private fun findLargestScrollableList(root: ViewGroup): View? {
        var best: View? = null
        var bestArea = 0L
        fun walk(view: View) {
            if (view.visibility != View.VISIBLE) return
            if (view is AbsListView || isRecyclerView(view)) {
                val area = view.width.toLong() * view.height.toLong()
                if (area > bestArea) {
                    bestArea = area
                    best = view
                }
                return
            }
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) walk(view.getChildAt(i))
            }
        }
        walk(root)
        return best
    }

    private fun isRecyclerView(view: View): Boolean {
        var current: Class<*>? = view.javaClass
        while (current != null && current != ViewGroup::class.java && current != Any::class.java) {
            if (current.simpleName.endsWith("RecyclerView")) return true
            current = current.superclass
        }
        return false
    }

    private fun findDescendantByClassSuffix(root: View, suffix: String): View? =
        findFirstDescendant(root) { it.javaClass.name.endsWith(suffix) }

    private fun findFirstDescendant(root: View, predicate: (View) -> Boolean): View? {
        if (root === host) return null
        if (predicate(root)) return root
        if (root is ViewGroup) {
            for (index in 0 until root.childCount) {
                findFirstDescendant(root.getChildAt(index), predicate)?.let { return it }
            }
        }
        return null
    }

    private fun isDescendant(ancestor: View, target: View): Boolean {
        var current: Any? = target
        while (current is View) {
            if (current === ancestor) return true
            current = current.parent
        }
        return false
    }

    private fun saveBackgroundIfNeeded(view: View): SavedBackground =
        savedBackgrounds.getOrPut(view) {
            SavedBackground(
                drawable = view.background,
                left = view.paddingLeft,
                top = view.paddingTop,
                right = view.paddingRight,
                bottom = view.paddingBottom
            )
        }

    private fun makeBackgroundTransparent(view: View) {
        val bg = view.background ?: return
        if (isTransparentDrawable(bg)) return
        val saved = saveBackgroundIfNeeded(view)
        view.background = null
        view.setPadding(saved.left, saved.top, saved.right, saved.bottom)
    }

    private fun applyGlassSendButtonStyle(button: Button) {
        if (!savedTextColors.containsKey(button)) {
            savedTextColors[button] = button.textColors
        }
        val desiredColor = desiredSendButtonTextColor()
        if (button.currentTextColor != desiredColor) {
            button.setTextColor(desiredColor)
        }
    }

    private fun desiredSendButtonTextColor(): Int =
        if (isDarkState) AndroidColor.rgb(242, 242, 247) else AndroidColor.rgb(25, 25, 25)

    private fun clearInputRowNativeBackgrounds(refs: ChatFooterViewRefs) {
        val rowBar = refs.inputRowBar ?: return
        makeBackgroundTransparent(rowBar)
        val centerSlot = refs.centerSlot

        fun walk(view: View, inCenterSlot: Boolean) {
            if (view === host) return
            val insideCenter = inCenterSlot || (centerSlot != null && view === centerSlot)
            makeBackgroundTransparent(view)
            if (view is Button && isSendButtonView(view, refs)) {
                applyGlassSendButtonStyle(view)
            }
            if (insideCenter) {
                clearDecorativeForegroundIfNeeded(view)
                hideDecorativeMaskImageViewIfNeeded(view)
            }
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) {
                    walk(view.getChildAt(index), insideCenter)
                }
            }
        }

        for (index in 0 until rowBar.childCount) {
            walk(rowBar.getChildAt(index), false)
        }
    }

    private fun hasReappliedNativeInputBackground(refs: ChatFooterViewRefs): Boolean {
        for ((view, _) in savedBackgrounds) {
            if (appliedPanelFallbackBg[view] == true) continue
            if (!view.isAttachedToWindow) continue
            val bg = view.background
            if (bg != null && !isTransparentDrawable(bg)) {
                return true
            }
        }
        for ((view, _) in savedMaskVisibilities) {
            if (view.isAttachedToWindow && view.visibility == View.VISIBLE) {
                return true
            }
        }
        val sendBtn = refs.sendButton
        if (sendBtn != null && sendBtn.isShown && sendBtn.currentTextColor != desiredSendButtonTextColor()) {
            return true
        }
        val rowBar = refs.inputRowBar ?: return false
        val rowBg = rowBar.background
        if (rowBg != null && !isTransparentDrawable(rowBg)) return true
        val centerSlot = refs.centerSlot

        fun hasDirtyView(view: View, inCenterSlot: Boolean): Boolean {
            if (view === host) return false
            if (view.visibility != View.VISIBLE) return false
            val insideCenter = inCenterSlot || (centerSlot != null && view === centerSlot)
            val bg = view.background
            if (bg != null && !isTransparentDrawable(bg)) return true
            if (insideCenter) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M &&
                    isDecorativeBackgroundDrawable(view.foreground)
                ) {
                    return true
                }
                if (view is ImageView && isDecorativeBackgroundDrawable(view.drawable)) {
                    return true
                }
            }
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) {
                    if (hasDirtyView(view.getChildAt(index), insideCenter)) return true
                }
            }
            return false
        }

        for (index in 0 until rowBar.childCount) {
            if (hasDirtyView(rowBar.getChildAt(index), false)) return true
        }
        return false
    }

    private fun isSendButtonView(view: View, refs: ChatFooterViewRefs): Boolean {
        val sendBtn = refs.sendButton
        if (sendBtn != null && (view === sendBtn || isDescendant(sendBtn, view))) {
            return true
        }
        val rowBar = refs.inputRowBar ?: return false
        if (rowBar.childCount > 0 && view is Button && view !== refs.voiceRecordButton) {
            val lastChild = rowBar.getChildAt(rowBar.childCount - 1)
            if (view === lastChild || isDescendant(lastChild, view)) {
                return true
            }
        }
        return false
    }

    private fun clearDecorativeForegroundIfNeeded(view: View) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
        val fg = view.foreground ?: return
        if (!isDecorativeBackgroundDrawable(fg)) return
        if (!savedForegrounds.containsKey(view)) {
            savedForegrounds[view] = fg
        }
        view.foreground = null
    }

    private fun hideDecorativeMaskImageViewIfNeeded(view: View) {
        if (view !is ImageView) return
        if (view.visibility != View.VISIBLE) return
        if (!isDecorativeBackgroundDrawable(view.drawable)) return
        if (!savedMaskVisibilities.containsKey(view)) {
            savedMaskVisibilities[view] = view.visibility
        }
        view.visibility = View.INVISIBLE
    }

    private fun isTransparentDrawable(drawable: Drawable?): Boolean =
        drawable is ColorDrawable && drawable.color == AndroidColor.TRANSPARENT

    private fun isDecorativeBackgroundDrawable(drawable: Drawable?, depth: Int = 0): Boolean {
        if (drawable == null || depth > 4) return false
        if (isTransparentDrawable(drawable)) return false
        if (drawable is ColorDrawable || drawable is GradientDrawable || drawable is NinePatchDrawable) {
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && drawable is DrawableWrapper) {
            return isDecorativeBackgroundDrawable(drawable.drawable, depth + 1)
        }
        if (drawable is LayerDrawable) {
            val count = drawable.numberOfLayers
            if (count <= 0) return false
            var hasVisibleDecoration = false
            for (index in 0 until count) {
                val layer = drawable.getDrawable(index)
                if (layer == null || isTransparentDrawable(layer)) continue
                if (!isDecorativeBackgroundDrawable(layer, depth + 1)) return false
                hasVisibleDecoration = true
            }
            return hasVisibleDecoration
        }
        if (drawable is DrawableContainer) {
            return isDecorativeBackgroundDrawable(drawable.current, depth + 1)
        }
        return false
    }

    private fun savePaddingIfNeeded(view: View): SavedPadding =
        savedPaddings.getOrPut(view) {
            SavedPadding(view.paddingLeft, view.paddingTop, view.paddingRight, view.paddingBottom)
        }

    private fun saveMarginIfNeeded(
        view: View,
        lp: ViewGroup.MarginLayoutParams,
        restoreLeft: Boolean = false,
        restoreTop: Boolean = false,
        restoreRight: Boolean = false,
        restoreBottom: Boolean = false
    ): SavedMargin {
        val existing = savedMargins[view]
        if (existing != null) {
            if (restoreLeft) existing.restoreLeft = true
            if (restoreTop) existing.restoreTop = true
            if (restoreRight) existing.restoreRight = true
            if (restoreBottom) existing.restoreBottom = true
            return existing
        }
        return SavedMargin(
            left = lp.leftMargin,
            top = lp.topMargin,
            right = lp.rightMargin,
            bottom = lp.bottomMargin,
            restoreLeft = restoreLeft,
            restoreTop = restoreTop,
            restoreRight = restoreRight,
            restoreBottom = restoreBottom
        ).also { savedMargins[view] = it }
    }

    private fun saveHeightIfNeeded(view: View) {
        if (!savedHeights.containsKey(view)) {
            savedHeights[view] = view.layoutParams?.height ?: ViewGroup.LayoutParams.WRAP_CONTENT
        }
    }

    private fun setClipDisabled(group: ViewGroup) {
        if (!savedClipChildren.containsKey(group)) savedClipChildren[group] = group.clipChildren
        if (!savedClipToPadding.containsKey(group)) savedClipToPadding[group] = group.clipToPadding
        if (group.clipChildren) group.clipChildren = false
        if (group.clipToPadding) group.clipToPadding = false
    }

    private fun saveAndSetClipToPadding(group: ViewGroup, clip: Boolean) {
        if (!savedClipToPadding.containsKey(group)) savedClipToPadding[group] = group.clipToPadding
        if (group.clipToPadding != clip) group.clipToPadding = clip
    }

    private fun findActivity(ctx: Context): Activity? {
        var current: Context? = ctx
        while (current is ContextWrapper) {
            if (current is Activity) return current
            current = current.baseContext
        }
        return null
    }

    @Suppress("DEPRECATION")
    private fun applyImmersiveNavBar(refs: ChatFooterViewRefs) {
        val window = activity?.window ?: return
        val content = refs.chattingContent ?: return
        val targetColor = resolveChatNavBarColor(content, refs.scrollList, isDarkState)

        if (savedNavBarState == null) {
            val attrs = window.attributes
            val lightNavAppearance = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching {
                    window.insetsController?.systemBarsAppearance?.and(
                        WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                    )
                }.getOrNull()
            } else {
                null
            }
            savedNavBarState = SavedNavBarState(
                navigationBarColor = window.navigationBarColor,
                navigationBarDividerColor = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    window.navigationBarDividerColor
                } else {
                    null
                },
                contrastEnforced = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    window.isNavigationBarContrastEnforced
                } else {
                    null
                },
                hadDrawsSystemBarBackgrounds =
                    (attrs.flags and WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS) != 0,
                hadTranslucentNavigation =
                    (attrs.flags and WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION) != 0,
                originalSystemUiVisibility = window.decorView.systemUiVisibility,
                originalLightNavAppearance = lightNavAppearance
            )
        }

        ChatNavBarColorLock.lock(window, targetColor)

        if ((window.attributes.flags and WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION) != 0) {
            window.clearFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
        }
        if ((window.attributes.flags and WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS) == 0) {
            window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        }
        ChatNavBarColorLock.runInternal {
            window.navigationBarColor = targetColor
        }
        val navBgView = window.decorView.findViewById<View>(android.R.id.navigationBarBackground)
        if (navBgView != null) {
            val curBgColor = (navBgView.background as? ColorDrawable)?.color
            if (curBgColor != targetColor) {
                navBgView.setBackgroundColor(targetColor)
            }
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P &&
            window.navigationBarDividerColor != AndroidColor.TRANSPARENT
        ) {
            window.navigationBarDividerColor = AndroidColor.TRANSPARENT
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && window.isNavigationBarContrastEnforced) {
            window.isNavigationBarContrastEnforced = false
        }

        val lightIcons = isLightColorArgb(targetColor)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching {
                window.insetsController?.setSystemBarsAppearance(
                    if (lightIcons) WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS else 0,
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                )
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val decor = window.decorView
            val curFlags = decor.systemUiVisibility
            val nextFlags = if (lightIcons) {
                curFlags or View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
            } else {
                curFlags and View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR.inv()
            }
            if (nextFlags != curFlags) {
                decor.systemUiVisibility = nextFlags
            }
        }
        lastAppliedNavBarColor = targetColor
    }

    @Suppress("DEPRECATION")
    private fun restoreImmersiveNavBar() {
        chatFooter.removeCallbacks(navBarSettleRunnable)
        val saved = savedNavBarState ?: return
        savedNavBarState = null
        val window = activity?.window ?: return
        ChatNavBarColorLock.unlock(window)
        runCatching {
            ChatNavBarColorLock.runInternal {
                window.navigationBarColor = saved.navigationBarColor
            }
            val navBgView = window.decorView.findViewById<View>(android.R.id.navigationBarBackground)
            navBgView?.setBackgroundColor(saved.navigationBarColor)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && saved.navigationBarDividerColor != null) {
                window.navigationBarDividerColor = saved.navigationBarDividerColor
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && saved.contrastEnforced != null) {
                window.isNavigationBarContrastEnforced = saved.contrastEnforced
            }
            if (!saved.hadDrawsSystemBarBackgrounds) {
                window.clearFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
            }
            if (saved.hadTranslucentNavigation) {
                window.addFlags(WindowManager.LayoutParams.FLAG_TRANSLUCENT_NAVIGATION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && saved.originalLightNavAppearance != null) {
                window.insetsController?.setSystemBarsAppearance(
                    saved.originalLightNavAppearance,
                    WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
                )
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val decor = window.decorView
                val mask = View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR
                val origBit = saved.originalSystemUiVisibility and mask
                val nextFlags = (decor.systemUiVisibility and mask.inv()) or origBit
                if (decor.systemUiVisibility != nextFlags) {
                    decor.systemUiVisibility = nextFlags
                }
            }
        }
    }

    private fun resolveChatNavBarColor(chattingContent: ViewGroup, scrollList: View?, isDark: Boolean): Int {
        val wallpaperDrawable = findChatWallpaperDrawable(chattingContent)
        if (wallpaperDrawable != null) {
            val cachedDrawable = cachedWallpaperDrawableRef?.get()
            val cachedColor = cachedWallpaperBottomColor
            if (cachedDrawable === wallpaperDrawable && cachedColor != null) {
                return cachedColor
            }
            val sampled = sampleDrawableBottomColor(wallpaperDrawable)
            if (sampled != null) {
                cachedWallpaperDrawableRef = WeakReference(wallpaperDrawable)
                cachedWallpaperBottomColor = sampled
                return sampled
            }
        }
        // Prefer direct opaque ColorDrawable on scrollList or chattingContent; avoid picking up
        // pure-white (#FFFFFF) outer window chrome when WeChat uses its default #EDEDED chat canvas.
        val directCandidates = listOfNotNull(scrollList, chattingContent)
        for (v in directCandidates) {
            val bg = v.background
            if (bg is ColorDrawable && AndroidColor.alpha(bg.color) >= 240) {
                val isThemeMatch = if (isDark) !isLightColorArgb(bg.color) else isLightColorArgb(bg.color)
                if (isThemeMatch) {
                    return bg.color
                }
            }
        }
        val resolved = resolveOpaqueChatBackgroundColor(
            chattingContent,
            isDark = isDark,
            defaultColor = if (isDark) Color(0xFF111111) else Color(0xFFEDEDED)
        ).toArgb()
        if (!isDark && resolved == AndroidColor.WHITE) {
            return AndroidColor.rgb(0xED, 0xED, 0xED)
        }
        return resolved
    }

    private fun findChatWallpaperDrawable(chattingContent: ViewGroup): Drawable? {
        val minW = (chattingContent.width * 0.85f).roundToInt().coerceAtLeast(1)
        val minH = (chattingContent.height * 0.70f).roundToInt().coerceAtLeast(1)
        val ownBg = chattingContent.background
        if (ownBg != null && ownBg !is ColorDrawable) return ownBg
        for (i in 0 until chattingContent.childCount) {
            val child = chattingContent.getChildAt(i)
            if (child.visibility != View.VISIBLE || child.width < minW || child.height < minH) continue
            if (child is ImageView) {
                val d = child.drawable
                if (d != null && d !is ColorDrawable) return d
            }
            val bg = child.background
            if (bg != null && bg !is ColorDrawable) return bg
        }
        return null
    }

    private fun sampleDrawableBottomColor(drawable: Drawable): Int? = runCatching {
        val size = 16
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bmp)
            val oldBounds = drawable.copyBounds()
            drawable.setBounds(0, 0, size, size)
            drawable.draw(canvas)
            drawable.bounds = oldBounds
            var rSum = 0L
            var gSum = 0L
            var bSum = 0L
            var count = 0L
            for (y in 12 until size) {
                for (x in 0 until size) {
                    val px = bmp.getPixel(x, y)
                    if (AndroidColor.alpha(px) < 16) continue
                    rSum += AndroidColor.red(px)
                    gSum += AndroidColor.green(px)
                    bSum += AndroidColor.blue(px)
                    count++
                }
            }
            if (count <= 0L) null else AndroidColor.rgb(
                (rSum / count).toInt(),
                (gSum / count).toInt(),
                (bSum / count).toInt()
            )
        } finally {
            bmp.recycle()
        }
    }.getOrNull()

    private fun isLightColorArgb(argb: Int): Boolean {
        val r = AndroidColor.red(argb) / 255.0
        val g = AndroidColor.green(argb) / 255.0
        val b = AndroidColor.blue(argb) / 255.0
        val luminance = 0.2126 * r + 0.7152 * g + 0.0722 * b
        return luminance >= 0.5
    }

    private fun isNightMode(ctx: Context): Boolean =
        (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    private fun checkMainThread() {
        check(Looper.myLooper() == Looper.getMainLooper())
    }

    private data class SimpleRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
        val height: Int get() = (bottom - top).coerceAtLeast(0)
    }

    private data class SavedBackground(
        val drawable: Drawable?,
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int
    )

    private data class SavedPadding(val left: Int, val top: Int, val right: Int, val bottom: Int)
    private class SavedMargin(
        val left: Int,
        val top: Int,
        val right: Int,
        val bottom: Int,
        var restoreLeft: Boolean,
        var restoreTop: Boolean,
        var restoreRight: Boolean,
        var restoreBottom: Boolean
    )

    private data class SavedNavBarState(
        val navigationBarColor: Int,
        val navigationBarDividerColor: Int?,
        val contrastEnforced: Boolean?,
        val hadDrawsSystemBarBackgrounds: Boolean,
        val hadTranslucentNavigation: Boolean,
        val originalSystemUiVisibility: Int,
        val originalLightNavAppearance: Int?
    )

    companion object {
        const val FOOTER_GLASS_HOST_TAG = "Hchat_FloatingChatFooterGlassHost"
        private const val NATIVE_BG_AUDIT_INTERVAL_MS = 250L
        private const val APP_PANEL_INNER_SCAN_INTERVAL_MS = 450L
        private const val APP_PANEL_TILE_BG_TAG_ID = 0x48435421
        private val APP_PANEL_KEYWORDS = setOf(
            "相册",
            "拍摄",
            "语音通话",
            "视频通话",
            "位置",
            "红包",
            "礼物",
            "转账",
            "收藏",
            "文件",
            "名片",
            "语音输入"
        )
    }
}

internal object ChatNavBarColorLock {
    private val lockedColors = WeakHashMap<Window, Int>()
    private val applyingInternal = ThreadLocal<Boolean>()

    @Synchronized
    fun lock(window: Window, color: Int) {
        lockedColors[window] = color
    }

    @Synchronized
    fun unlock(window: Window) {
        lockedColors.remove(window)
    }

    @Synchronized
    fun clearAll() {
        lockedColors.clear()
    }

    @Synchronized
    fun lockedColorFor(window: Window): Int? = lockedColors[window]

    fun isApplyingInternal(): Boolean = applyingInternal.get() == true

    fun runInternal(block: () -> Unit) {
        val prev = applyingInternal.get()
        applyingInternal.set(true)
        try {
            block()
        } finally {
            if (prev == true) applyingInternal.set(true) else applyingInternal.remove()
        }
    }
}

@Composable
private fun FloatingChatFooterGlassContent(
    sourceView: View,
    scrollTrackView: View?,
    opaqueBackgroundColor: Color,
    refreshToken: Int,
    capsules: List<FooterGlassCapsule>,
    config: FloatingChatFooterConfig,
    isDark: Boolean
) {
    if (capsules.isEmpty()) return
    val density = LocalDensity.current
    val effectiveGlass = config.glassEnabled && Build.VERSION.SDK_INT >= 33
    val tintAlpha = (config.glassAlpha / 100f).coerceIn(0f, 1f)
    val topSurfaceColor = if (isDark) {
        Color(0xFF2C2C2E).copy(alpha = (tintAlpha * 0.92f).coerceIn(0.05f, 0.90f))
    } else {
        Color.White.copy(alpha = (tintAlpha * 0.88f).coerceIn(0.05f, 0.90f))
    }
    val bottomSurfaceColor = if (isDark) {
        Color(0xFF1C1C1E).copy(alpha = (tintAlpha * 0.62f).coerceIn(0.04f, 0.86f))
    } else {
        Color(0xFFF0F2F7).copy(alpha = (tintAlpha * 0.50f).coerceIn(0.04f, 0.86f))
    }
    val rimBrush = rememberChatLiquidGlassRimBrush(isDark)
    val surfaceBrush = rememberChatLiquidGlassSurfaceBrush(topSurfaceColor, bottomSurfaceColor)
    val fallbackSurfaceBrush = rememberChatFallbackSurfaceBrush(topSurfaceColor, bottomSurfaceColor)
    val glassParams = remember(config.blurRadius, config.refraction, config.dispersion) {
        ChatLiquidGlassParams(
            blurRadiusDp = config.blurRadius,
            refractionDp = config.refraction,
            dispersion = config.dispersion
        )
    }
    val backdrop = if (effectiveGlass) {
        rememberOpaqueViewBackdrop(
            sourceView = sourceView,
            scrollTrackView = scrollTrackView,
            fillColorArgb = opaqueBackgroundColor.toArgb(),
            blurRadiusDp = config.blurRadius,
            band = ChatBackdropBand.BOTTOM,
            refreshToken = refreshToken
        )
    } else {
        null
    }
    val highlight = if (effectiveGlass) {
        rememberChatLiquidGlassHighlight(alpha = if (isDark) 0.62f else 0.95f)
    } else {
        null
    }

    Box(modifier = Modifier.fillMaxSize()) {
        capsules.forEach { capsule ->
            val cornerDp = with(density) { capsule.cornerRadiusPx.toDp() }
            val widthDp = with(density) { capsule.width.toDp() }
            val heightDp = with(density) { capsule.height.toDp() }
            val shape = remember(cornerDp) { RoundedCornerShape(cornerDp) }
            Box(
                modifier = Modifier
                    .offset { IntOffset(capsule.left, capsule.top) }
                    .width(widthDp)
                    .height(heightDp)
                    .graphicsLayer()
                    .chatLiquidGlassDropShadow(
                        shape = shape,
                        isDark = isDark,
                        shadowRadius = 8.dp,
                        shadowAlphaLight = 0.09f,
                        shadowAlphaDark = 0.30f
                    )
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .chatLiquidGlassBackground(
                            shape = shape,
                            backdrop = backdrop,
                            highlight = highlight,
                            params = glassParams,
                            surfaceBrush = surfaceBrush,
                            fallbackSurfaceBrush = fallbackSurfaceBrush,
                            rimBrush = rimBrush,
                            borderWidth = 0.7.dp
                        )
                )
            }
        }
    }
}
