package h.Hchat.hooks.items.messagebubble

import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.content.res.Configuration
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PorterDuff
import android.graphics.PorterDuffColorFilter
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.DrawableContainer
import android.graphics.drawable.DrawableWrapper
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.NinePatchDrawable
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import de.robv.android.xposed.XC_MethodHook
import h.Hchat.R
import h.Hchat.dexkit.DexMethodCache
import h.Hchat.hooks.api.model.WeChatMessage
import h.Hchat.hooks.api.model.WeChatMessageTypes
import h.Hchat.hooks.core.BaseFeature
import h.Hchat.hooks.core.DexInstallScheduler
import h.Hchat.hooks.core.FeatureContext
import h.Hchat.hooks.core.HookRegistry
import h.Hchat.hooks.items.messagetextcolor.MessageTextColorSettings
import h.Hchat.preferences.HchatStorage
import h.Hchat.ui.miuix.liquid.LiquidGlassCardDrawable
import h.Hchat.ui.miuix.liquid.LiquidGlassCardStyle
import h.Hchat.utils.HLog
import kotlin.math.roundToInt
import h.Hchat.utils.KavaReflector
import org.luckypray.dexkit.query.FindMethod
import org.luckypray.dexkit.query.matchers.MethodMatcher
import java.lang.ref.WeakReference
import java.lang.reflect.Field
import java.lang.reflect.Method
import java.util.ArrayDeque
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

class MessageBubbleFeature : BaseFeature() {
    private var renderer: MessageBubbleRenderer? = null

    override fun featureId(): String = ID

    override fun name(): String = "消息气泡"

    override fun onFeatureInit(context: FeatureContext) {
        registerSettingsProvider(MessageBubbleSettingsProvider())
    }

    override fun onFeatureInstall(context: FeatureContext) {
        renderer = MessageBubbleRenderer(context)
        DexInstallScheduler.schedule(ID, name()) {
            renderer?.install() == true
        }
    }

    companion object {
        const val ID = "message_bubble"
    }
}

private class MessageBubbleRenderer(
    private val context: FeatureContext
) {
    private val prefs = HchatStorage.preferences(context.hostContext(), MessageBubbleSettings.PREFS_NAME)
    private val textColorPrefs = HchatStorage.preferences(
        context.hostContext(),
        MessageTextColorSettings.PREFS_NAME
    )
    private val methodPrefs = DexMethodCache.prefs(context.hostContext(), METHOD_CACHE_PREFS)
    private val holderRootFieldCache = ConcurrentHashMap<Class<*>, Field>()
    private val holderClickAreaFieldCache = ConcurrentHashMap<Class<*>, Field>()
    private val holderViewFieldsCache = ConcurrentHashMap<Class<*>, List<Field>>()
    private val holderMainContainerMethodCache = ConcurrentHashMap<Class<*>, Method>()
    private val holderWithoutMainContainerMethod = ConcurrentHashMap.newKeySet<Class<*>>()
    private val messageNestedFieldCache = ConcurrentHashMap<Class<*>, List<Field>>()
    private val nativeMessageClassCache = ConcurrentHashMap<Class<*>, Boolean>()
    private val neatTextViewClassCache = ConcurrentHashMap<Class<*>, Boolean>()
    private val bindStates = ThreadLocal<ArrayDeque<BindState>>()
    private val savedRowVerticalPaddings = Collections.synchronizedMap(WeakHashMap<View, Pair<Int, Int>>())
    private val activeLiquidBubbleViews = Collections.synchronizedMap(WeakHashMap<View, WeakReference<View>>())
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var cachedConfigSnapshot: BubbleConfigSnapshot = readConfigSnapshot()
    @Volatile private var cachedCustomTextColorEnabled: Boolean = textColorPrefs.getBoolean(
        MessageTextColorSettings.KEY_ENABLE,
        MessageTextColorSettings.DEFAULT_ENABLE
    )
    private val textColorPrefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (key == null || key == MessageTextColorSettings.KEY_ENABLE) {
            cachedCustomTextColorEnabled = textColorPrefs.getBoolean(
                MessageTextColorSettings.KEY_ENABLE,
                MessageTextColorSettings.DEFAULT_ENABLE
            )
        }
    }
    private val liquidPrefListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        cachedConfigSnapshot = readConfigSnapshot()
        if (key != null && key.startsWith("message_bubble_liquid_")) {
            val snap = cachedConfigSnapshot
            mainHandler.post {
                val entries = synchronized(activeLiquidBubbleViews) { activeLiquidBubbleViews.entries.toList() }
                val verticalPadDp = snap.liquidVerticalPadding
                val verticalGapDp = snap.liquidVerticalGap
                val touchedRoots = HashSet<View>()
                entries.forEach { (v, rootRef) ->
                    if (v.isAttachedToWindow && v.background is LiquidGlassCardDrawable) {
                        if (key == MessageBubbleSettings.KEY_LIQUID_VERTICAL_PADDING) {
                            val st = v.getTag(R.id.hchat_message_bubble_original) as? OriginalState
                            if (st != null) {
                                applyLiquidBubblePadding(v, st, v.resources.displayMetrics.density, verticalPadDp)
                                v.requestLayout()
                            }
                        }
                        if (key == MessageBubbleSettings.KEY_LIQUID_VERTICAL_GAP) {
                            val r = rootRef.get()
                            if (r != null && r.isAttachedToWindow && touchedRoots.add(r)) {
                                applyRowVerticalGap(r, verticalGapDp, r.resources.displayMetrics.density)
                            }
                        }
                        v.invalidate()
                    }
                }
            }
        }
    }
    private val bubbleViewIds by lazy {
        BUBBLE_VIEW_RESOURCES.associateWith { name ->
            context.hostContext().resources.getIdentifier(name, "id", HOST_PACKAGE)
        }.filterValues { it != 0 }
    }
    @Volatile private var adapterBindInstalled = false

    @Synchronized
    fun install(): Boolean {
        if (adapterBindInstalled) return true
        prefs.registerOnSharedPreferenceChangeListener(liquidPrefListener)
        textColorPrefs.registerOnSharedPreferenceChangeListener(textColorPrefListener)
        cachedConfigSnapshot = readConfigSnapshot()
        if (cachedConfigSnapshot.imageEnabled) {
            val useDarkAssets = isDarkMode(context.hostContext()) && cachedConfigSnapshot.separateDarkMode
            MessageBubbleStore.preload(context.hostContext(), useDarkAssets)
        }
        if (bubbleViewIds.isEmpty()) {
            HLog.e("$TAG 未找到聊天气泡资源: ${BUBBLE_VIEW_RESOURCES.joinToString()}")
            return false
        }
        val method = locateAdapterBindMethod() ?: run {
            HLog.e("$TAG 定位聊天消息绑定方法失败")
            return false
        }
        return runCatching {
            HookRegistry.get().hook(method, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    val state = captureBindState(param.args)
                    state.root?.let(::restoreBoundBubble)
                    val stack = bindStates.get() ?: ArrayDeque<BindState>().also(bindStates::set)
                    stack.addLast(state)
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    val stack = bindStates.get()
                    val state = stack?.pollLast() ?: return
                    if (stack.isEmpty()) bindStates.remove()
                    val boundHolder = state.root?.tag?.takeIf(::isNativeMessageHolder)
                        ?: state.nativeHolder
                    applyBubble(param.args, state.copy(nativeHolder = boundHolder))
                }
            })
            adapterBindInstalled = true
            true
        }.getOrElse {
            HLog.e("$TAG 安装聊天气泡 Hook 失败: ${it.message}", it)
            false
        }
    }

    private fun captureBindState(args: Array<Any?>?): BindState {
        val holder = args?.firstOrNull { it != null && findRootView(it) != null }
        val root = holder?.let(::findRootView)
        val nativeHolder = root?.tag?.takeIf(::isNativeMessageHolder)
        return BindState(root, nativeHolder)
    }

    private fun restoreBoundBubble(root: View) {
        when (val bound = root.getTag(R.id.hchat_message_bubble_target)) {
            is View -> restoreOriginal(bound)
            is Collection<*> -> bound.filterIsInstance<View>().forEach(::restoreOriginal)
        }
        root.setTag(R.id.hchat_message_bubble_target, null)
        savedRowVerticalPaddings.remove(root)?.let { (origTop, origBottom) ->
            if (root.paddingTop != origTop || root.paddingBottom != origBottom) {
                root.setPadding(root.paddingLeft, origTop, root.paddingRight, origBottom)
            }
        }
    }

    private fun applyBubble(args: Array<Any?>?, state: BindState) {
        val root = state.root ?: return
        val cfg = cachedConfigSnapshot
        if (!cfg.liquidEnabled && !cfg.imageEnabled) return

        val message = resolveNativeMessageFromArgs(args)
        val messageType = message?.let {
            parseInt(readMessageValue(it, "getType", "field_type", "type"))
        }
        val messageContent = message?.let {
            readMessageValue(it, "getContent", "field_content", "content")?.toString()
        }.orEmpty()
        val isQuoteMessage = isQuoteMessage(messageType, messageContent)
        val isGroupSolitaireMessage = isGroupSolitaireMessage(messageType, messageContent)
        val isSystemMessage = messageType?.let(::isSystemBubbleMessageType) == true
        val isPatMessage = messageType != null && messageType in PAT_MESSAGE_TYPES
        val isStandardSupported = isSupportedBubbleMessage(
            messageType,
            messageContent,
            isQuoteMessage,
            isGroupSolitaireMessage,
            isSystemMessage
        )
        val isLiquidAppCard = !isStandardSupported && cfg.liquidEnabled &&
            isLiquidAppCardMessage(messageType, messageContent)
        if (!isStandardSupported && !isLiquidAppCard) {
            return
        }
        val targets = resolveBubbleTargets(
            root,
            state.nativeHolder,
            messageType,
            isQuoteMessage,
            isGroupSolitaireMessage,
            isSystemMessage,
            isPatMessage,
            isLiquidAppCard,
            messageContent
        )
        if (targets.isEmpty()) return

        val messageOutgoing = message?.let {
            parseInt(readMessageValue(it, "getIsSend", "field_isSend", "isSend"))?.let { value -> value != 0 }
        }
        val darkMode = isDarkMode(root.context)
        if (cfg.liquidEnabled) {
            val customLiquidColor = cfg.customLiquidTextColor
            val customTextColorActive = cachedCustomTextColorEnabled
            val liquidBubbleKind = resolveBubbleKind(messageType, messageContent)
            val isRedPacketBubble = liquidBubbleKind == MessageBubbleKind.RED_PACKET
            val isTransferBubble = liquidBubbleKind == MessageBubbleKind.TRANSFER
            val isPaymentBubble = isRedPacketBubble || isTransferBubble
            val effectiveTextColor = when {
                customLiquidColor != null -> customLiquidColor
                isPaymentBubble -> Color.rgb(25, 25, 25)
                isLiquidAppCard -> if (darkMode) Color.rgb(242, 242, 247) else Color.rgb(25, 25, 25)
                !customTextColorActive -> if (darkMode) Color.rgb(242, 242, 247) else Color.rgb(25, 25, 25)
                else -> null
            }
            val associatedTextTargets = if (messageType?.let(WeChatMessageTypes::isVoice) == true) {
                resolveVoiceTextTargets(root, state.nativeHolder)
            } else {
                emptyList()
            }
            val backdropSource = findChattingContentBackdrop(root)
            val density = root.resources.displayMetrics.density
            val style = if (darkMode) cfg.darkStyle else cfg.lightStyle
            var associatedTextBound = false
            val applied = ArrayList<View>(targets.size)
            targets.forEach { target ->
                val additionalTextTargets = if (!associatedTextBound) associatedTextTargets else emptyList()
                applyLiquidDrawable(
                    root = root,
                    view = target,
                    backdropSource = backdropSource,
                    style = style,
                    density = density,
                    verticalPaddingDp = cfg.liquidVerticalPadding,
                    targetTextColor = effectiveTextColor,
                    forceTextColor = customLiquidColor != null || isPaymentBubble,
                    includeTextWithBackground = isPaymentBubble,
                    tintTransferIcons = isTransferBubble,
                    clearInnerCardBackgrounds = isLiquidAppCard,
                    additionalTextTargets = additionalTextTargets
                )
                if (additionalTextTargets.isNotEmpty()) associatedTextBound = true
                applied += target
            }
            if (applied.isNotEmpty()) {
                root.setTag(R.id.hchat_message_bubble_target, applied)
                applyRowVerticalGap(root, cfg.liquidVerticalGap, density)
                if (root is ViewGroup) {
                    if (root.clipChildren) root.clipChildren = false
                    if (root.clipToPadding) root.clipToPadding = false
                }
            }
            return
        }

        val separateDark = cfg.separateDarkMode
        var kind = resolveBubbleKind(messageType, messageContent)
        val layoutDirection = if (kind == MessageBubbleKind.SYSTEM) {
            null
        } else {
            directionFromLayout(root, targets.first())
        }
        if (kind == MessageBubbleKind.GENERAL &&
            messageType == null &&
            layoutDirection == null &&
            targets.any(::isSystemTextTarget)
        ) {
            kind = MessageBubbleKind.SYSTEM
        }
        val outgoing = if (kind == MessageBubbleKind.SYSTEM) {
            false
        } else {
            messageOutgoing ?: layoutDirection ?: return
        }
        val customTextColorActive = cachedCustomTextColorEnabled &&
            (messageType?.let(WeChatMessageTypes::isText) == true ||
                messageType?.let(WeChatMessageTypes::isVoice) == true || isGroupSolitaireMessage ||
                isQuoteMessage || isChatRecordMessage(messageType, messageContent) ||
                (messageType != null && messageType in VOIP_MESSAGE_TYPES))
        val autoTextContrast = kind != MessageBubbleKind.GENERAL || !customTextColorActive
        val associatedTextTargets = if (messageType?.let(WeChatMessageTypes::isVoice) == true) {
            resolveVoiceTextTargets(root, state.nativeHolder)
        } else {
            emptyList()
        }
        var associatedTextBound = false
        val applied = ArrayList<View>(targets.size)
        targets.forEach { target ->
            val choice = resolveDrawable(target.context, kind, outgoing, darkMode, separateDark)
                ?: return@forEach
            val additionalTextTargets = if (!associatedTextBound) associatedTextTargets else emptyList()
            applyDrawable(
                target,
                choice.drawable,
                choice.slot,
                autoTextContrast,
                additionalTextTargets
            )
            if (additionalTextTargets.isNotEmpty()) associatedTextBound = true
            applied += target
        }
        if (applied.isNotEmpty()) root.setTag(R.id.hchat_message_bubble_target, applied)
    }

    private fun resolveDrawable(
        context: Context,
        kind: MessageBubbleKind,
        outgoing: Boolean,
        darkMode: Boolean,
        separateDark: Boolean
    ): DrawableChoice? {
        val useDark = darkMode && separateDark
        val candidates = ArrayList<MessageBubbleSlot>()
        fun addCandidate(candidateKind: MessageBubbleKind, candidateDark: Boolean) {
            val slot = MessageBubbleSlot.resolve(candidateKind, outgoing, candidateDark)
            if (slot !in candidates) candidates += slot
        }
        addCandidate(kind, useDark)
        if (useDark) addCandidate(kind, false)
        candidates.forEach { slot ->
            MessageBubbleStore.createDrawable(context, slot)?.let { return DrawableChoice(it, slot) }
        }
        return null
    }

    private fun resolveBubbleKind(messageType: Int?, messageContent: String): MessageBubbleKind {
        if (messageType != null && isSystemBubbleMessageType(messageType)) {
            return MessageBubbleKind.SYSTEM
        }
        val content = messageContent.lowercase()
        val isAppMessage = messageType?.let { WeChatMessageTypes.isApp(it) } == true ||
            content.contains("<appmsg") || content.contains("<wcpayinfo")
        if (!isAppMessage) {
            return MessageBubbleKind.GENERAL
        }
        if (content.contains("receivehongbao") ||
            content.contains("wxhb_personalreceive") ||
            content.contains("hongbao") ||
            content.contains("/hongbao/") ||
            RED_PACKET_TYPE_PATTERN.containsMatchIn(content)
        ) {
            return MessageBubbleKind.RED_PACKET
        }
        if ((content.contains("<wcpayinfo") &&
                (content.contains("<transferid>") || content.contains("<transcationid>") ||
                    content.contains("<transactionid>") || content.contains("transfer_id=") ||
                    content.contains("trans_id=") || content.contains("transferoperation"))) ||
            TRANSFER_TYPE_PATTERN.containsMatchIn(content)
        ) {
            return MessageBubbleKind.TRANSFER
        }
        return MessageBubbleKind.GENERAL
    }

    private fun isSupportedBubbleMessage(
        messageType: Int?,
        messageContent: String,
        isQuoteMessage: Boolean,
        isGroupSolitaireMessage: Boolean,
        isSystemMessage: Boolean
    ): Boolean {
        if (messageType == null) return false
        if (WeChatMessageTypes.isText(messageType) ||
            WeChatMessageTypes.isVoice(messageType) ||
            isSystemMessage ||
            messageType in VOIP_MESSAGE_TYPES
        ) {
            return true
        }
        if (isGroupSolitaireMessage) return true
        if (isQuoteMessage && !isChatRecordMessage(messageType, messageContent)) return true
        return when (resolveBubbleKind(messageType, messageContent)) {
            MessageBubbleKind.RED_PACKET,
            MessageBubbleKind.TRANSFER -> true
            else -> false
        }
    }

    private fun isSystemBubbleMessageType(messageType: Int): Boolean {
        return WeChatMessageTypes.isSystem(messageType) ||
            messageType in EXTRA_SYSTEM_BUBBLE_MESSAGE_TYPES
    }

    private fun isQuoteMessage(messageType: Int?, messageContent: String): Boolean {
        val isAppMessage = messageType?.let { WeChatMessageTypes.isApp(it) } == true ||
            messageContent.contains("<appmsg", ignoreCase = true)
        if (!isAppMessage) return false
        return QUOTE_TYPE_PATTERN.containsMatchIn(messageContent) ||
            messageContent.contains("<refermsg", ignoreCase = true)
    }

    private fun isChatRecordMessage(messageType: Int?, messageContent: String): Boolean {
        val isAppMessage = messageType?.let { WeChatMessageTypes.isApp(it) } == true ||
            messageContent.contains("<appmsg", ignoreCase = true)
        return isAppMessage && CHAT_RECORD_TYPE_PATTERN.containsMatchIn(messageContent)
    }

    private fun isGroupSolitaireMessage(messageType: Int?, messageContent: String): Boolean {
        val isAppMessage = messageType?.let { WeChatMessageTypes.isApp(it) } == true ||
            messageContent.contains("<appmsg", ignoreCase = true)
        return isAppMessage && (
            GROUP_SOLITAIRE_TYPE_PATTERN.containsMatchIn(messageContent) ||
                messageContent.contains("solitaire", ignoreCase = true)
        )
    }

    private fun isLiquidAppCardMessage(messageType: Int?, messageContent: String): Boolean {
        if (messageType == null) return false
        if (WeChatMessageTypes.isImage(messageType) ||
            WeChatMessageTypes.isVideo(messageType) ||
            WeChatMessageTypes.isEmoji(messageType) ||
            WeChatMessageTypes.isVideoAccount(messageType)
        ) {
            return false
        }
        val isAppMessage = WeChatMessageTypes.isApp(messageType) ||
            messageContent.contains("<appmsg", ignoreCase = true)
        if (!isAppMessage) return false
        val appSubType = APP_SUBTYPE_PATTERN.find(messageContent)
            ?.groupValues
            ?.getOrNull(1)
            ?.toIntOrNull()
        if (appSubType != null && appSubType in EXCLUDED_LIQUID_APP_CARD_SUBTYPES) {
            return false
        }
        if (appSubType != null && appSubType in LIQUID_APP_CARD_SUBTYPES) {
            return true
        }
        // Fallback for link/share/article/mini-program/card AppMsgs carrying a visible title.
        return messageContent.contains("<title>", ignoreCase = true) &&
            !messageContent.contains("<emoji", ignoreCase = true) &&
            !messageContent.contains("<finderFeed", ignoreCase = true) &&
            !messageContent.contains("<finderLive", ignoreCase = true)
    }

    private fun resolveBubbleTargets(
        root: View,
        holder: Any?,
        messageType: Int?,
        isQuoteMessage: Boolean,
        isGroupSolitaireMessage: Boolean,
        isSystemMessage: Boolean,
        isPatMessage: Boolean,
        isLiquidAppCard: Boolean,
        messageContent: String
    ): List<View> {
        if (isQuoteMessage) {
            return resolveQuoteBodyTarget(root, messageContent)?.let(::listOf).orEmpty()
        }
        if (isSystemMessage) {
            return resolveSystemBubbleTargets(root, holder, isPatMessage)
        }
        if (isGroupSolitaireMessage) {
            val textBubbleId = bubbleViewIds[TEXT_BUBBLE_VIEW_RESOURCE]
            if (textBubbleId != null) {
                (holderViewsById(holder)[textBubbleId] ?: root.findViewById<View>(textBubbleId))
                    ?.takeIf { isBubbleCandidate(it, root) }
                    ?.let { return listOf(it) }
            }
        }
        val rawClickArea = findHolderView(holder, "clickArea", holderClickAreaFieldCache)
        val clickArea = rawClickArea?.takeIf { isBubbleCandidate(it, root) }
        if (clickArea != null) return listOf(clickArea)
        if (isLiquidAppCard && rawClickArea != null && isViewWithinRoot(rawClickArea, root)) {
            findAppCardBackgroundTarget(rawClickArea, root)?.let { return listOf(it) }
        }

        val holderViews = holderViewsById(holder)
        val specialized = LinkedHashSet<View>()
        SPECIALIZED_BUBBLE_VIEW_RESOURCES.forEach { name ->
            val id = bubbleViewIds[name] ?: return@forEach
            if (name == TEXT_BUBBLE_VIEW_RESOURCE && messageType == VOICE_MESSAGE_TYPE) return@forEach
            (holderViews[id] ?: root.findViewById<View>(id))
                ?.takeIf { isBubbleCandidate(it, root) }
                ?.let(specialized::add)
        }
        if (specialized.isNotEmpty()) return specialized.toList()

        holderMainContainerView(holder)
            ?.takeIf { isBubbleCandidate(it, root) }
            ?.let { return listOf(it) }

        val defaultId = bubbleViewIds[DEFAULT_BUBBLE_VIEW_RESOURCE] ?: return emptyList()
        val defaultView = root.findViewById<View>(defaultId)
        defaultView?.takeIf { isBubbleCandidate(it, root) }?.let { return listOf(it) }
        if (isLiquidAppCard && defaultView != null && isViewWithinRoot(defaultView, root)) {
            findAppCardBackgroundTarget(defaultView, root)?.let { return listOf(it) }
        }
        return emptyList()
    }

    private fun findAppCardBackgroundTarget(container: View, root: View): View? {
        if (container.visibility != View.VISIBLE) return null
        if (container.background != null && isViewWithinRoot(container, root)) {
            return container
        }
        if (container is ViewGroup) {
            for (i in 0 until container.childCount) {
                val child = container.getChildAt(i)
                if (child.visibility != View.VISIBLE) continue
                if (child is ViewGroup && child.background != null && isViewWithinRoot(child, root)) {
                    return child
                }
            }
            for (i in 0 until container.childCount) {
                val child = container.getChildAt(i)
                if (child is ViewGroup && child.visibility == View.VISIBLE) {
                    findAppCardBackgroundTarget(child, root)?.let { return it }
                }
            }
        }
        return null
    }

    private fun resolveSystemBubbleTargets(root: View, holder: Any?, isPatMessage: Boolean): List<View> {
        if (isPatMessage) {
            val patTargets = resolvePatBubbleTargets(root)
            if (patTargets.isNotEmpty()) return patTargets
        }
        val textBubbleId = bubbleViewIds[TEXT_BUBBLE_VIEW_RESOURCE]
        if (textBubbleId != null) {
            holderViewsById(holder)[textBubbleId]
                ?.takeIf { isViewWithinRoot(it, root) }
                ?.let { return listOf(it) }
            root.findViewById<View>(textBubbleId)
                ?.takeIf { isViewWithinRoot(it, root) }
                ?.let { return listOf(it) }
        }
        return findFoldSystemBubbleTarget(root, root)?.let(::listOf).orEmpty()
    }

    private fun resolvePatBubbleTargets(root: View): List<View> {
        val container = bubbleViewIds[PAT_BUBBLE_CONTAINER_RESOURCE]
            ?.let { root.findViewById<View>(it) }
            ?.takeIf { isViewWithinRoot(it, root) }
            ?: root
        val targets = ArrayList<View>()
        collectPatBubbleTargets(container, root, targets)
        return targets
    }

    private fun collectPatBubbleTargets(view: View, root: View, out: MutableList<View>) {
        if (view.javaClass.name == PAT_BUBBLE_TEXT_VIEW_CLASS &&
            view.background != null &&
            isViewWithinRoot(view, root)
        ) {
            out += view
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                collectPatBubbleTargets(view.getChildAt(index), root, out)
            }
        }
    }

    private fun findFoldSystemBubbleTarget(view: View, root: View): View? {
        if (view.javaClass.name == FOLD_SYSTEM_VIEW_CLASS) {
            if (view is TextView && isViewWithinRoot(view, root)) return view
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) {
                    val child = view.getChildAt(index)
                    if (child is TextView && isViewWithinRoot(child, root)) return child
                }
            }
        }
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                findFoldSystemBubbleTarget(view.getChildAt(index), root)?.let { return it }
            }
        }
        return null
    }

    private fun resolveQuoteBodyTarget(root: View, messageContent: String): View? {
        val textBubbleId = bubbleViewIds[TEXT_BUBBLE_VIEW_RESOURCE] ?: return null
        val candidates = ArrayList<View>()
        collectViewsById(root, textBubbleId, candidates)
        val valid = candidates.filter { isBubbleCandidate(it, root) }
        if (valid.isEmpty()) return null

        val title = normalizeVisibleText(WeChatMessage.xmlTag(messageContent, "title"))
        if (title.isNotEmpty()) {
            valid.firstOrNull { view ->
                val text = normalizeVisibleText(readVisibleText(view))
                text == title || textContainsMessage(text, title)
            }?.let { return it }
        }
        return valid.first()
    }

    private fun collectViewsById(view: View, targetId: Int, out: MutableList<View>) {
        if (view.id == targetId) out += view
        if (view is ViewGroup) {
            for (index in 0 until view.childCount) {
                collectViewsById(view.getChildAt(index), targetId, out)
            }
        }
    }

    private fun resolveVoiceTextTargets(root: View, holder: Any?): List<TextTarget> {
        val textViewId = bubbleViewIds[TEXT_BUBBLE_VIEW_RESOURCE] ?: return emptyList()
        val view = holderViewsById(holder)[textViewId] ?: root.findViewById(textViewId) ?: return emptyList()
        if (!isViewWithinRoot(view, root)) return emptyList()
        return textTarget(view)?.let(::listOf).orEmpty()
    }

    private fun readVisibleText(view: View): String {
        val textView = KavaReflector.invokeMethod(view, "getWrappedTextView") as? TextView
            ?: view as? TextView
        KavaReflector.invokeMethod(view, "a")
            ?.let { it as? CharSequence }
            ?.toString()
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
        KavaReflector.readField(view, "x")
            ?.let { it as? CharSequence }
            ?.toString()
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }
        return view.contentDescription?.toString().orEmpty()
            .ifBlank { textView?.text?.toString().orEmpty() }
    }

    private fun normalizeVisibleText(value: String): String {
        var result = value
        repeat(2) {
            result = result
                .replace("&lt;", "<", ignoreCase = true)
                .replace("&gt;", ">", ignoreCase = true)
                .replace("&quot;", "\"", ignoreCase = true)
                .replace("&apos;", "'", ignoreCase = true)
                .replace("&amp;", "&", ignoreCase = true)
        }
        return buildString(result.length) {
            for (char in result) {
                when (char) {
                    '\u200B', '\u200C', '\u200D', '\u200E', '\u200F', '\u2060', '\uFEFF', '\uFFFC' -> Unit
                    '\u00A0', '\u2007', '\u202F' -> append(' ')
                    else -> append(char)
                }
            }
        }
            .replace(Regex("[ \\t\\x0B\\f\\r]+"), " ")
            .replace(Regex(" *\\n *"), "\n")
            .trim()
    }

    private fun textContainsMessage(text: String, target: String): Boolean {
        if (target.length < 2 || text.length > target.length * 3 + 12) return false
        return text.contains(target)
    }

    private fun isBubbleCandidate(view: View, root: View): Boolean {
        return view.background != null && isViewWithinRoot(view, root)
    }

    private fun isSystemTextTarget(view: View): Boolean {
        return view.id == bubbleViewIds[TEXT_BUBBLE_VIEW_RESOURCE]
    }

    private fun holderMainContainerView(holder: Any?): View? {
        holder ?: return null
        val holderClass = holder.javaClass
        holderMainContainerMethodCache[holderClass]?.let {
            return KavaReflector.invoke(it, holder) as? View
        }
        if (holderWithoutMainContainerMethod.contains(holderClass)) return null
        var current: Class<*>? = holderClass
        while (current != null && current != Any::class.java) {
            val method = KavaReflector.declaredMethods(current).firstOrNull {
                it.name == "getMainContainerView" &&
                    it.parameterTypes.isEmpty() &&
                    View::class.java.isAssignableFrom(it.returnType)
            }
            if (method != null) {
                holderMainContainerMethodCache[holderClass] = method
                return KavaReflector.invoke(method, holder) as? View
            }
            current = current.superclass
        }
        holderWithoutMainContainerMethod += holderClass
        return null
    }

    private fun findHolderView(
        holder: Any?,
        fieldName: String,
        cache: ConcurrentHashMap<Class<*>, Field>
    ): View? {
        holder ?: return null
        cache[holder.javaClass]?.let { return KavaReflector.readField(it, holder) as? View }
        var current: Class<*>? = holder.javaClass
        while (current != null && current != Any::class.java) {
            val field = KavaReflector.declaredFields(current).firstOrNull {
                it.name == fieldName && View::class.java.isAssignableFrom(it.type)
            }
            if (field != null) {
                cache[holder.javaClass] = field
                return KavaReflector.readField(field, holder) as? View
            }
            current = current.superclass
        }
        return null
    }

    private fun holderViewsById(holder: Any?): Map<Int, View> {
        holder ?: return emptyMap()
        val fields = holderViewFieldsCache[holder.javaClass] ?: run {
            val result = ArrayList<Field>()
            var current: Class<*>? = holder.javaClass
            while (current != null && current != Any::class.java) {
                result += KavaReflector.declaredFields(current).filter { field ->
                    View::class.java.isAssignableFrom(field.type)
                }
                current = current.superclass
            }
            result.also { holderViewFieldsCache.putIfAbsent(holder.javaClass, it) }
        }
        return buildMap {
            fields.forEach { field ->
                val view = KavaReflector.readField(field, holder) as? View ?: return@forEach
                if (view.id != View.NO_ID) putIfAbsent(view.id, view)
            }
        }
    }

    private fun isNativeMessageHolder(value: Any): Boolean {
        return value.javaClass.name.startsWith(CHATTING_VIEW_ITEMS_PACKAGE)
    }

    private fun isViewWithinRoot(view: View, root: View): Boolean {
        if (view === root) return true
        var current = view.parent
        var depth = 0
        while (current is View && depth < 16) {
            if (current === root) return true
            current = current.parent
            depth++
        }
        return false
    }

    private fun applyDrawable(
        view: View,
        drawable: Drawable,
        slot: MessageBubbleSlot,
        autoTextContrast: Boolean,
        additionalTextTargets: List<TextTarget>
    ) {
        val recommendedTextColor = if (autoTextContrast) {
            MessageBubbleStore.recommendedTextColor(view.context, slot)
        } else {
            null
        }
        val textColorStates = recommendedTextColor?.let { color ->
            val targets = LinkedHashMap<TextView, TextTarget>()
            collectTextTargets(view).forEach { target -> targets.putIfAbsent(target.textView, target) }
            additionalTextTargets.forEach { target -> targets.putIfAbsent(target.textView, target) }
            targets.values.mapNotNull { target ->
                createTextColorState(target, color)
            }
        }.orEmpty()
        val state = OriginalState(
            background = view.background,
            paddingLeft = view.paddingLeft,
            paddingTop = view.paddingTop,
            paddingRight = view.paddingRight,
            paddingBottom = view.paddingBottom,
            textColorStates = textColorStates
        )
        view.setTag(R.id.hchat_message_bubble_original, state)
        view.background = drawable
        val textBubbleId = bubbleViewIds[TEXT_BUBBLE_VIEW_RESOURCE]
        if (textBubbleId != null && view.id == textBubbleId) {
            val drawablePadding = Rect()
            val hasHorizontalPadding = drawable.getPadding(drawablePadding) &&
                drawablePadding.left + drawablePadding.right > 0
            val left = if (hasHorizontalPadding) {
                drawablePadding.left
            } else {
                (state.paddingLeft + state.paddingRight) / 2
            }
            val right = if (hasHorizontalPadding) {
                drawablePadding.right
            } else {
                state.paddingLeft + state.paddingRight - left
            }
            view.setPadding(left, state.paddingTop, right, state.paddingBottom)
        } else {
            view.setPadding(state.paddingLeft, state.paddingTop, state.paddingRight, state.paddingBottom)
        }
        recommendedTextColor?.let { color ->
            textColorStates.forEach { textState -> applyTextContrast(textState, color) }
        }
        view.invalidate()
    }

    private fun applyLiquidDrawable(
        root: View,
        view: View,
        backdropSource: View?,
        style: LiquidGlassCardStyle,
        density: Float,
        verticalPaddingDp: Int,
        targetTextColor: Int?,
        forceTextColor: Boolean,
        includeTextWithBackground: Boolean,
        tintTransferIcons: Boolean,
        clearInnerCardBackgrounds: Boolean,
        additionalTextTargets: List<TextTarget>
    ) {
        val textColorStates = targetTextColor?.let { color ->
            val targets = LinkedHashMap<TextView, TextTarget>()
            collectTextTargets(view, includeTextWithBackground).forEach { target ->
                targets.putIfAbsent(target.textView, target)
            }
            additionalTextTargets.forEach { target -> targets.putIfAbsent(target.textView, target) }
            targets.values.mapNotNull { target ->
                if (forceTextColor) {
                    TextColorState(
                        target = target,
                        textColors = target.textView.textColors,
                        linkTextColors = target.textView.linkTextColors,
                        changeTextColor = true,
                        changeLinkColor = false,
                        appliedColor = color,
                        originalAlpha = if (includeTextWithBackground && target.textView.alpha < 0.99f) {
                            target.textView.alpha
                        } else {
                            null
                        }
                    )
                } else {
                    createTextColorState(target, color)
                }
            }
        }.orEmpty()

        val iconTintStates = if (tintTransferIcons && targetTextColor != null) {
            collectTransferIconTargets(view, density).map { imageView ->
                ImageColorFilterState(
                    imageView = imageView,
                    originalColorFilter = imageView.colorFilter,
                    originalAlpha = if (imageView.alpha < 0.99f) imageView.alpha else null
                )
            }
        } else {
            emptyList()
        }

        val clearedInnerBgs = ArrayList<InnerBgState>(6)
        val clearedInnerFgs = ArrayList<InnerFgState>(2)
        val clearedCardStates = ArrayList<CardViewBgState>(2)
        val hiddenBgImages = ArrayList<HiddenViewState>(2)
        val clearedCustomColorFields = ArrayList<CustomColorFieldState>(4)
        if (clearInnerCardBackgrounds && view is ViewGroup) {
            clearInnerAppCardBackgrounds(
                container = view,
                isDark = style.isDark,
                density = density,
                outBgs = clearedInnerBgs,
                outFgs = clearedInnerFgs,
                outCardViews = clearedCardStates,
                outHiddenImages = hiddenBgImages,
                outCustomFields = clearedCustomColorFields
            )
            if (view.clipChildren) view.clipChildren = false
            if (view.clipToPadding) view.clipToPadding = false
        }

        val textBubbleId = bubbleViewIds[TEXT_BUBBLE_VIEW_RESOURCE]
        val isTextBubble = textBubbleId != null && view.id == textBubbleId
        val origMinHeight = view.minimumHeight
        val origTextMinHeight = when {
            !isTextBubble -> null
            view is TextView -> view.minHeight
            isMessageNeatTextView(view) -> KavaReflector.invokeMethod(view, "getMinHeight") as? Int
            else -> null
        }

        val state = OriginalState(
            background = view.background,
            paddingLeft = view.paddingLeft,
            paddingTop = view.paddingTop,
            paddingRight = view.paddingRight,
            paddingBottom = view.paddingBottom,
            textColorStates = textColorStates,
            originalElevation = view.elevation,
            originalMinimumHeight = if (isTextBubble) origMinHeight else null,
            originalTextMinHeight = origTextMinHeight,
            imageColorFilterStates = iconTintStates,
            clearedInnerBackgrounds = clearedInnerBgs,
            clearedInnerForegrounds = clearedInnerFgs,
            clearedCardViewStates = clearedCardStates,
            hiddenBgImages = hiddenBgImages,
            clearedCustomColorFields = clearedCustomColorFields
        )
        view.setTag(R.id.hchat_message_bubble_original, state)
        if (view.elevation != 0f) view.elevation = 0f
        if (isTextBubble) {
            if (view.minimumHeight != 0) view.minimumHeight = 0
            if (view is TextView) {
                if (view.minHeight != 0) view.minHeight = 0
            } else if (isMessageNeatTextView(view)) {
                KavaReflector.invokeMethod(view, "setMinHeight", 0)
            }
        }
        val viewContext = view.context
        val liquidDrawable = LiquidGlassCardDrawable(
            hostViewRef = WeakReference(view),
            initialBackdropSourceRef = backdropSource?.let(::WeakReference),
            initialStyle = style,
            density = density,
            styleProvider = { readCurrentLiquidStyle(viewContext) }
        )
        view.background = liquidDrawable
        activeLiquidBubbleViews[view] = WeakReference(root)
        applyLiquidBubblePadding(view, state, density, verticalPaddingDp, equalizeHorizontal = clearInnerCardBackgrounds)
        if (clearInnerCardBackgrounds && view is ViewGroup) {
            val recheckPass = Runnable {
                if (view.isAttachedToWindow &&
                    view.getTag(R.id.hchat_message_bubble_original) === state
                ) {
                    var changed = false
                    if (view.background !== liquidDrawable) {
                        view.background = liquidDrawable
                        applyLiquidBubblePadding(view, state, density, verticalPaddingDp, equalizeHorizontal = true)
                        changed = true
                    }
                    val beforeCount = state.clearedInnerBackgrounds.size +
                        state.clearedInnerForegrounds.size +
                        state.clearedCardViewStates.size +
                        state.hiddenBgImages.size +
                        state.clearedCustomColorFields.size
                    clearInnerAppCardBackgrounds(
                        container = view,
                        isDark = style.isDark,
                        density = density,
                        outBgs = state.clearedInnerBackgrounds,
                        outFgs = state.clearedInnerForegrounds,
                        outCardViews = state.clearedCardViewStates,
                        outHiddenImages = state.hiddenBgImages,
                        outCustomFields = state.clearedCustomColorFields
                    )
                    val afterCount = state.clearedInnerBackgrounds.size +
                        state.clearedInnerForegrounds.size +
                        state.clearedCardViewStates.size +
                        state.hiddenBgImages.size +
                        state.clearedCustomColorFields.size
                    if (changed || afterCount > beforeCount) {
                        view.invalidate()
                    }
                }
            }
            view.post(recheckPass)
            view.postDelayed(recheckPass, 120L)
        }
        targetTextColor?.let { color ->
            textColorStates.forEach { textState -> applyTextContrast(textState, color) }
            if (iconTintStates.isNotEmpty()) {
                val filter = PorterDuffColorFilter(color, PorterDuff.Mode.SRC_IN)
                iconTintStates.forEach { iconState ->
                    iconState.imageView.colorFilter = filter
                    if (iconState.originalAlpha != null) {
                        iconState.imageView.alpha = 1f
                    }
                    iconState.imageView.invalidate()
                }
            }
        }
        view.invalidate()
    }

    private fun clearInnerAppCardBackgrounds(
        container: ViewGroup,
        isDark: Boolean,
        density: Float,
        outBgs: MutableList<InnerBgState>,
        outFgs: MutableList<InnerFgState>,
        outCardViews: MutableList<CardViewBgState>,
        outHiddenImages: MutableList<HiddenViewState>,
        outCustomFields: MutableList<CustomColorFieldState>
    ) {
        val smallBadgePx = (44f * density).roundToInt()
        val maxDividerPx = (3f * density).roundToInt().coerceAtLeast(2)

        fun isSmallBadge(v: View): Boolean {
            val w = v.width.takeIf { it > 0 } ?: v.layoutParams?.width ?: 0
            val h = v.height.takeIf { it > 0 } ?: v.layoutParams?.height ?: 0
            return w in 1..smallBadgePx && h in 1..smallBadgePx
        }

        fun clearViewBg(v: View, forceAnyDrawable: Boolean) {
            val bg = v.background ?: return
            if (bg is LiquidGlassCardDrawable || isTransparentDrawable(bg)) return
            if (!forceAnyDrawable && !isPlainCardBackgroundDrawable(bg, isDark, depth = 0)) return
            if (outBgs.none { it.view === v }) {
                outBgs += InnerBgState(
                    view = v,
                    background = bg,
                    paddingLeft = v.paddingLeft,
                    paddingTop = v.paddingTop,
                    paddingRight = v.paddingRight,
                    paddingBottom = v.paddingBottom
                )
            }
            val pl = v.paddingLeft
            val pt = v.paddingTop
            val pr = v.paddingRight
            val pb = v.paddingBottom
            v.background = null
            v.setPadding(pl, pt, pr, pb)
        }

        fun clearViewFg(v: View, forceAnyDrawable: Boolean) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) return
            val fg = v.foreground ?: return
            if (isTransparentDrawable(fg)) return
            if (!forceAnyDrawable && !isPlainCardBackgroundDrawable(fg, isDark, depth = 0)) return
            if (outFgs.none { it.view === v }) {
                outFgs += InnerFgState(view = v, foreground = fg)
            }
            v.foreground = null
        }

        fun isCardSurfaceColor(c: Int): Boolean {
            if (Color.alpha(c) < 220) return false
            val r = Color.red(c)
            val g = Color.green(c)
            val b = Color.blue(c)
            val neutral = kotlin.math.abs(r - g) <= 18 && kotlin.math.abs(g - b) <= 18
            return if (!isDark) neutral && r >= 235 else neutral && r in 16..58
        }

        fun clearCustomSelfDrawnCardColor(v: ViewGroup) {
            val clsName = v.javaClass.name
            if (clsName.startsWith("android.") || clsName.startsWith("androidx.")) return
            var cls: Class<*>? = v.javaClass
            var hops = 0
            while (cls != null && cls != ViewGroup::class.java && cls != View::class.java && hops < 3) {
                if (cls.name.startsWith("android.") || cls.name.startsWith("androidx.")) break
                for (f in KavaReflector.declaredFields(cls)) {
                    if (KavaReflector.isStatic(f)) continue
                    val t = f.type
                    if (t == Paint::class.java) {
                        runCatching {
                            f.isAccessible = true
                            val p = f.get(v) as? Paint ?: return@runCatching
                            val c = p.color
                            if (c != Color.TRANSPARENT && isCardSurfaceColor(c)) {
                                if (outCustomFields.none { it.view === v && it.paintRef === p }) {
                                    outCustomFields += CustomColorFieldState(v, f, p, c)
                                }
                                p.color = Color.TRANSPARENT
                            }
                        }
                    } else if (t == Integer.TYPE) {
                        runCatching {
                            f.isAccessible = true
                            val c = f.getInt(v)
                            if (c != Color.TRANSPARENT && isCardSurfaceColor(c)) {
                                if (outCustomFields.none { it.view === v && it.field == f && it.paintRef == null }) {
                                    outCustomFields += CustomColorFieldState(v, f, null, c)
                                }
                                f.setInt(v, Color.TRANSPARENT)
                            }
                        }
                    }
                }
                cls = cls.superclass
                hops++
            }
        }

        fun clearCardViewIfNeeded(v: ViewGroup) {
            val clsName = v.javaClass.name
            if (!clsName.contains("CardView", ignoreCase = true)) return
            val getBg = KavaReflector.findMethodRecursive(v.javaClass, "getCardBackgroundColor")
            val setBgColor = KavaReflector.findMethodRecursive(v.javaClass, "setCardBackgroundColor", Integer.TYPE)
            val setBgState = KavaReflector.findMethodRecursive(v.javaClass, "setCardBackgroundColor", ColorStateList::class.java)
            val getElev = KavaReflector.findMethodRecursive(v.javaClass, "getCardElevation")
            val setElev = KavaReflector.findMethodRecursive(v.javaClass, "setCardElevation", java.lang.Float.TYPE)
            if (setBgColor == null && setBgState == null) return
            val origBg = getBg?.let { runCatching { it.invoke(v) as? ColorStateList }.getOrNull() }
            val origElev = getElev?.let { runCatching { it.invoke(v) as? Float }.getOrNull() }
            if (outCardViews.none { it.view === v }) {
                outCardViews += CardViewBgState(v, origBg, origElev)
            }
            runCatching {
                when {
                    setBgColor != null -> setBgColor.invoke(v, Color.TRANSPARENT)
                    setBgState != null -> setBgState.invoke(v, ColorStateList.valueOf(Color.TRANSPARENT))
                }
                setElev?.invoke(v, 0f)
            }
        }

        // Also clear self-drawn white background color on the container itself (if WeChat custom ViewGroup).
        clearCustomSelfDrawnCardColor(container)

        fun walk(v: View, depth: Int) {
            if (depth > 7 || v.visibility != View.VISIBLE) return
            if (v is TextView) {
                if (!isSmallBadge(v)) {
                    clearViewBg(v, forceAnyDrawable = false)
                }
                return
            }
            if (v is ImageView) {
                // Keep cover thumbnails and source icons untouched; only strip large card backgrounds
                // or full-card backdrop ImageViews covering >= 85% of the card.
                if (!isSmallBadge(v) && (v.width <= 0 || container.width <= 0 || v.width >= container.width * 0.7f)) {
                    clearViewBg(v, forceAnyDrawable = true)
                    clearViewFg(v, forceAnyDrawable = true)
                }
                if (container.width > 0 && container.height > 0 &&
                    v.width >= container.width * 0.85f &&
                    v.height >= container.height * 0.85f &&
                    v.drawable != null
                ) {
                    if (outHiddenImages.none { it.view === v }) {
                        outHiddenImages += HiddenViewState(v, v.visibility)
                    }
                    v.visibility = View.INVISIBLE
                }
                return
            }
            if (v is ViewGroup) {
                if (!isSmallBadge(v)) {
                    clearCardViewIfNeeded(v)
                    clearCustomSelfDrawnCardColor(v)
                    // Inside a share/link card, wide ViewGroup containers never hold cover photos
                    // (photos live on ImageView.drawable), so strip any opaque card background drawable
                    // including obfuscated WeChat custom drawables / VectorDrawables / white BitmapDrawables.
                    clearViewBg(v, forceAnyDrawable = true)
                    clearViewFg(v, forceAnyDrawable = true)
                    if (v.elevation != 0f) v.elevation = 0f
                }
                for (i in 0 until v.childCount) {
                    walk(v.getChildAt(i), depth + 1)
                }
                return
            }
            // Plain non-group decorative background View (skip thin 1~2dp hairline dividers).
            val isThinLine = v.height in 1..maxDividerPx && v.width > maxDividerPx * 4
            if (!isThinLine && !isSmallBadge(v)) {
                clearViewBg(v, forceAnyDrawable = true)
                clearViewFg(v, forceAnyDrawable = true)
            }
        }

        for (i in 0 until container.childCount) {
            walk(container.getChildAt(i), 1)
        }
    }

    private fun isTransparentDrawable(drawable: Drawable): Boolean =
        drawable is ColorDrawable && Color.alpha(drawable.color) == 0

    private fun isPlainCardBackgroundDrawable(drawable: Drawable, isDark: Boolean, depth: Int): Boolean {
        if (depth > 4) return false
        if (drawable is BitmapDrawable) return false
        if (drawable is ColorDrawable) {
            val c = drawable.color
            if (Color.alpha(c) < 16) return false
            val r = Color.red(c)
            val g = Color.green(c)
            val b = Color.blue(c)
            val isNeutral = kotlin.math.abs(r - g) <= 22 && kotlin.math.abs(g - b) <= 22
            return if (!isDark) {
                isNeutral && r >= 210
            } else {
                isNeutral && r <= 72
            }
        }
        if (drawable is NinePatchDrawable || drawable is GradientDrawable) {
            return true
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && drawable is DrawableWrapper) {
            val inner = drawable.drawable ?: return false
            return isPlainCardBackgroundDrawable(inner, isDark, depth + 1)
        }
        if (drawable is DrawableContainer) {
            val cur = drawable.current
            return isPlainCardBackgroundDrawable(cur, isDark, depth + 1)
        }
        if (drawable is LayerDrawable) {
            val count = drawable.numberOfLayers
            if (count <= 0) return false
            var matched = false
            for (i in 0 until count) {
                val layer = drawable.getDrawable(i) ?: continue
                if (isTransparentDrawable(layer)) continue
                if (!isPlainCardBackgroundDrawable(layer, isDark, depth + 1)) return false
                matched = true
            }
            return matched
        }
        val clsName = drawable.javaClass.name
        return clsName.contains("RoundRect", ignoreCase = true) ||
            clsName.contains("MaterialShape", ignoreCase = true) ||
            clsName.contains("PaintDrawable", ignoreCase = true) ||
            clsName.contains("ShapeDrawable", ignoreCase = true) ||
            clsName.contains("RippleDrawable", ignoreCase = true)
    }

    private fun applyLiquidBubblePadding(
        view: View,
        state: OriginalState,
        density: Float,
        verticalPaddingDp: Int,
        equalizeHorizontal: Boolean = false
    ) {
        val shadowInsetPx = (LIQUID_BUBBLE_SHADOW_INSET_DP * density).roundToInt()
        val textBubbleId = bubbleViewIds[TEXT_BUBBLE_VIEW_RESOURCE]
        if (textBubbleId != null && view.id == textBubbleId) {
            val left = (state.paddingLeft + state.paddingRight) / 2
            val right = state.paddingLeft + state.paddingRight - left
            val vertPx = (verticalPaddingDp * density).roundToInt()
            view.setPadding(
                left + shadowInsetPx,
                vertPx + shadowInsetPx,
                right + shadowInsetPx,
                vertPx + shadowInsetPx
            )
        } else if (equalizeHorizontal) {
            val avgH = (state.paddingLeft + state.paddingRight) / 2
            view.setPadding(
                avgH + shadowInsetPx,
                state.paddingTop + shadowInsetPx,
                avgH + shadowInsetPx,
                state.paddingBottom + shadowInsetPx
            )
        } else {
            view.setPadding(
                state.paddingLeft + shadowInsetPx,
                state.paddingTop + shadowInsetPx,
                state.paddingRight + shadowInsetPx,
                state.paddingBottom + shadowInsetPx
            )
        }
    }

    private fun applyRowVerticalGap(root: View, verticalGapDp: Int, density: Float) {
        val orig = savedRowVerticalPaddings[root] ?: (root.paddingTop to root.paddingBottom).also {
            savedRowVerticalPaddings[root] = it
        }
        // Compensate the extra transparent shadow margin added around the bubble (6dp vs baseline 3dp)
        // so rows stay just as compact while giving the 8dp Gaussian outer shadow full breathing room.
        val shadowCompPx = ((LIQUID_BUBBLE_SHADOW_INSET_DP - 3).coerceAtLeast(0) * density).roundToInt()
        val gapPx = (verticalGapDp * density).roundToInt()
        val topDelta = gapPx / 2 - shadowCompPx
        val bottomDelta = gapPx - gapPx / 2 - shadowCompPx
        val nextTop = (orig.first + topDelta).coerceAtLeast(0)
        val nextBottom = (orig.second + bottomDelta).coerceAtLeast(0)
        if (root.paddingTop != nextTop || root.paddingBottom != nextBottom) {
            root.setPadding(root.paddingLeft, nextTop, root.paddingRight, nextBottom)
        }
    }

    private fun readCurrentLiquidStyle(ctx: Context): LiquidGlassCardStyle {
        val snap = cachedConfigSnapshot
        return if (isDarkMode(ctx)) snap.darkStyle else snap.lightStyle
    }

    private fun readConfigSnapshot(): BubbleConfigSnapshot {
        val liquidEnabled = prefs.getBoolean(
            MessageBubbleSettings.KEY_LIQUID_ENABLE,
            MessageBubbleSettings.DEFAULT_LIQUID_ENABLE
        )
        val imageEnabled = prefs.getBoolean(
            MessageBubbleSettings.KEY_ENABLE,
            MessageBubbleSettings.DEFAULT_ENABLE
        )
        val separateDarkMode = prefs.getBoolean(
            MessageBubbleSettings.KEY_SEPARATE_DARK_MODE,
            MessageBubbleSettings.DEFAULT_SEPARATE_DARK_MODE
        )
        val glassEnabled = prefs.getBoolean(
            MessageBubbleSettings.KEY_LIQUID_GLASS,
            MessageBubbleSettings.DEFAULT_LIQUID_GLASS
        )
        val cornerRadiusDp = MessageBubbleSettings.normalizeLiquidCornerRadius(
            prefs.getInt(
                MessageBubbleSettings.KEY_LIQUID_CORNER_RADIUS,
                MessageBubbleSettings.DEFAULT_LIQUID_CORNER_RADIUS
            )
        )
        val blurRadiusDp = MessageBubbleSettings.normalizeLiquidBlurRadius(
            prefs.getInt(
                MessageBubbleSettings.KEY_LIQUID_BLUR_RADIUS,
                MessageBubbleSettings.DEFAULT_LIQUID_BLUR_RADIUS
            )
        )
        val bgAlpha = MessageBubbleSettings.normalizeLiquidBgAlpha(
            prefs.getInt(
                MessageBubbleSettings.KEY_LIQUID_BG_ALPHA,
                MessageBubbleSettings.DEFAULT_LIQUID_BG_ALPHA
            )
        )
        val refractionDp = MessageBubbleSettings.normalizeLiquidRefraction(
            prefs.getInt(
                MessageBubbleSettings.KEY_LIQUID_REFRACTION,
                MessageBubbleSettings.DEFAULT_LIQUID_REFRACTION
            )
        )
        val dispersion = prefs.getBoolean(
            MessageBubbleSettings.KEY_LIQUID_DISPERSION,
            MessageBubbleSettings.DEFAULT_LIQUID_DISPERSION
        )
        val verticalGap = MessageBubbleSettings.normalizeLiquidVerticalGap(
            prefs.getInt(
                MessageBubbleSettings.KEY_LIQUID_VERTICAL_GAP,
                MessageBubbleSettings.DEFAULT_LIQUID_VERTICAL_GAP
            )
        )
        val verticalPadding = MessageBubbleSettings.normalizeLiquidVerticalPadding(
            prefs.getInt(
                MessageBubbleSettings.KEY_LIQUID_VERTICAL_PADDING,
                MessageBubbleSettings.DEFAULT_LIQUID_VERTICAL_PADDING
            )
        )
        val customTextColor = MessageBubbleSettings.parseLiquidTextColorOrNull(
            prefs.getString(
                MessageBubbleSettings.KEY_LIQUID_TEXT_COLOR,
                MessageBubbleSettings.DEFAULT_LIQUID_TEXT_COLOR
            )
        )
        val lightStyle = LiquidGlassCardStyle(
            glassEnabled = glassEnabled,
            cornerRadiusDp = cornerRadiusDp,
            blurRadiusDp = blurRadiusDp,
            bgAlpha = bgAlpha,
            refractionDp = refractionDp,
            dispersion = dispersion,
            isDark = false,
            insetLeftDp = LIQUID_BUBBLE_SHADOW_INSET_DP,
            insetTopDp = LIQUID_BUBBLE_SHADOW_INSET_DP,
            insetRightDp = LIQUID_BUBBLE_SHADOW_INSET_DP,
            insetBottomDp = LIQUID_BUBBLE_SHADOW_INSET_DP
        )
        val darkStyle = lightStyle.copy(isDark = true)
        return BubbleConfigSnapshot(
            liquidEnabled = liquidEnabled,
            imageEnabled = imageEnabled,
            separateDarkMode = separateDarkMode,
            liquidVerticalGap = verticalGap,
            liquidVerticalPadding = verticalPadding,
            customLiquidTextColor = customTextColor,
            lightStyle = lightStyle,
            darkStyle = darkStyle
        )
    }

    private fun findChattingContentBackdrop(view: View): View? {
        var cur: Any? = view.parent
        var depth = 0
        while (cur is View && depth < 20) {
            if (cur.javaClass.name.endsWith("ChattingContent")) {
                return cur
            }
            cur = cur.parent
            depth++
        }
        return null
    }

    private fun collectTextTargets(
        root: View,
        includeWithBackground: Boolean = false
    ): List<TextTarget> {
        val targets = LinkedHashMap<TextView, View>()
        fun collect(view: View) {
            val target = textTarget(view)
            if (target != null && (includeWithBackground || view === root || view.background == null)) {
                targets.putIfAbsent(target.textView, target.owner)
            }
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) collect(view.getChildAt(index))
            }
        }
        collect(root)
        return targets.map { (textView, owner) -> TextTarget(owner, textView) }
    }

    private fun collectTransferIconTargets(root: View, density: Float): List<ImageView> {
        val maxIconPx = (72f * density).roundToInt()
        val icons = ArrayList<ImageView>()
        fun collect(view: View) {
            if (view is ImageView && view.drawable != null && view.visibility == View.VISIBLE) {
                val w = view.width.takeIf { it > 0 } ?: view.layoutParams?.width ?: 0
                val h = view.height.takeIf { it > 0 } ?: view.layoutParams?.height ?: 0
                val isIconSized = (w <= 0 || w <= maxIconPx) && (h <= 0 || h <= maxIconPx)
                if (isIconSized) {
                    icons += view
                }
            }
            if (view is ViewGroup) {
                for (index in 0 until view.childCount) collect(view.getChildAt(index))
            }
        }
        collect(root)
        return icons
    }

    private fun textTarget(view: View): TextTarget? {
        val textView = when {
            isMessageNeatTextView(view) -> {
                KavaReflector.invokeMethod(view, "getWrappedTextView") as? TextView
                    ?: view as? TextView
            }
            view is TextView -> view
            else -> null
        } ?: return null
        return TextTarget(view, textView)
    }

    private fun createTextColorState(target: TextTarget, recommendedColor: Int): TextColorState? {
        val textColorNeedsChange = hasInsufficientContrast(target.textView.currentTextColor, recommendedColor)
        val linkColorNeedsChange = hasInsufficientContrast(
            target.textView.linkTextColors.defaultColor,
            recommendedColor
        )
        if (!textColorNeedsChange && !linkColorNeedsChange) return null
        return TextColorState(
            target = target,
            textColors = target.textView.textColors,
            linkTextColors = target.textView.linkTextColors,
            changeTextColor = textColorNeedsChange,
            changeLinkColor = linkColorNeedsChange,
            appliedColor = recommendedColor
        )
    }

    private fun applyTextContrast(state: TextColorState, color: Int) {
        val target = state.target
        if (state.changeTextColor) setTargetTextColor(target, color)
        if (state.changeLinkColor) target.textView.setLinkTextColor(color)
        if (state.originalAlpha != null) {
            target.textView.alpha = 1f
            if (target.owner !== target.textView) target.owner.alpha = 1f
        }
        target.textView.invalidate()
        target.owner.invalidate()
    }

    private fun restoreTextColor(state: TextColorState) {
        val target = state.target
        val messageTextColorActive = target.owner.getTag(R.id.hchat_message_text_color_applied) == true ||
            target.textView.getTag(R.id.hchat_message_text_color_applied) == true
        if (state.changeTextColor &&
            !messageTextColorActive &&
            target.textView.currentTextColor == state.appliedColor
        ) {
            if (isMessageNeatTextView(target.owner)) {
                KavaReflector.invokeMethod(target.owner, "setTextColor", state.textColors.defaultColor)
            }
            target.textView.setTextColor(state.textColors)
        }
        if (state.changeLinkColor &&
            !messageTextColorActive &&
            target.textView.linkTextColors.defaultColor == state.appliedColor
        ) {
            target.textView.setLinkTextColor(state.linkTextColors)
        }
        if (state.originalAlpha != null) {
            target.textView.alpha = state.originalAlpha
            if (target.owner !== target.textView) target.owner.alpha = state.originalAlpha
        }
        target.textView.invalidate()
        target.owner.invalidate()
    }

    private fun setTargetTextColor(target: TextTarget, color: Int) {
        if (isMessageNeatTextView(target.owner)) {
            KavaReflector.invokeMethod(target.owner, "setTextColor", color)
        }
        target.textView.setTextColor(color)
    }

    private fun isMessageNeatTextView(view: View): Boolean {
        val clazz = view.javaClass
        neatTextViewClassCache[clazz]?.let { return it }
        var current: Class<*>? = clazz
        var matched = false
        while (current != null && current != Any::class.java) {
            val name = current.name
            if (name == "com.tencent.mm.ui.widget.MMNeat7extView" ||
                name == "com.tencent.neattextview.textview.view.NeatTextView" ||
                name.contains("NeatTextView")
            ) {
                matched = true
                break
            }
            current = current.superclass
        }
        neatTextViewClassCache.putIfAbsent(clazz, matched)
        return matched
    }

    private fun hasInsufficientContrast(textColor: Int, recommendedColor: Int): Boolean {
        val backgroundColor = if (relativeLuminance(recommendedColor) < 0.5) Color.WHITE else Color.BLACK
        val opaqueTextColor = compositeOver(textColor, backgroundColor)
        val lighter = maxOf(relativeLuminance(opaqueTextColor), relativeLuminance(backgroundColor))
        val darker = minOf(relativeLuminance(opaqueTextColor), relativeLuminance(backgroundColor))
        return (lighter + 0.05) / (darker + 0.05) < MIN_TEXT_CONTRAST
    }

    private fun compositeOver(foreground: Int, background: Int): Int {
        val alpha = Color.alpha(foreground) / 255.0
        if (alpha >= 1.0) return foreground
        fun channel(foregroundChannel: Int, backgroundChannel: Int): Int {
            return (foregroundChannel * alpha + backgroundChannel * (1.0 - alpha)).toInt()
        }
        return Color.rgb(
            channel(Color.red(foreground), Color.red(background)),
            channel(Color.green(foreground), Color.green(background)),
            channel(Color.blue(foreground), Color.blue(background))
        )
    }

    private fun relativeLuminance(color: Int): Double {
        fun channel(value: Int): Double {
            val normalized = value / 255.0
            return if (normalized <= 0.04045) normalized / 12.92
            else Math.pow((normalized + 0.055) / 1.055, 2.4)
        }
        return 0.2126 * channel(Color.red(color)) +
            0.7152 * channel(Color.green(color)) +
            0.0722 * channel(Color.blue(color))
    }

    private fun restoreOriginal(view: View) {
        activeLiquidBubbleViews.remove(view)
        val state = view.getTag(R.id.hchat_message_bubble_original) as? OriginalState ?: return
        if (state.originalElevation != null && view.elevation != state.originalElevation) {
            view.elevation = state.originalElevation
        }
        if (state.originalMinimumHeight != null && view.minimumHeight != state.originalMinimumHeight) {
            view.minimumHeight = state.originalMinimumHeight
        }
        if (state.originalTextMinHeight != null) {
            if (view is TextView) {
                view.minHeight = state.originalTextMinHeight
            } else if (isMessageNeatTextView(view)) {
                KavaReflector.invokeMethod(view, "setMinHeight", state.originalTextMinHeight)
            }
        }
        view.background = state.background
        view.setPadding(state.paddingLeft, state.paddingTop, state.paddingRight, state.paddingBottom)
        state.textColorStates.forEach(::restoreTextColor)
        state.imageColorFilterStates.forEach { iconState ->
            iconState.imageView.colorFilter = iconState.originalColorFilter
            if (iconState.originalAlpha != null) {
                iconState.imageView.alpha = iconState.originalAlpha
            }
            iconState.imageView.invalidate()
        }
        state.clearedInnerBackgrounds.forEach { inner ->
            inner.view.background = inner.background
            inner.view.setPadding(inner.paddingLeft, inner.paddingTop, inner.paddingRight, inner.paddingBottom)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            state.clearedInnerForegrounds.forEach { inner ->
                inner.view.foreground = inner.foreground
            }
        }
        state.clearedCardViewStates.forEach { card ->
            runCatching {
                if (card.cardBackgroundColor != null) {
                    KavaReflector.findMethodRecursive(
                        card.view.javaClass,
                        "setCardBackgroundColor",
                        ColorStateList::class.java
                    )?.invoke(card.view, card.cardBackgroundColor)
                }
                if (card.cardElevation != null) {
                    KavaReflector.findMethodRecursive(
                        card.view.javaClass,
                        "setCardElevation",
                        java.lang.Float.TYPE
                    )?.invoke(card.view, card.cardElevation)
                }
            }
        }
        state.hiddenBgImages.forEach { hidden ->
            hidden.view.visibility = hidden.visibility
        }
        state.clearedCustomColorFields.forEach { cf ->
            runCatching {
                if (cf.paintRef != null) {
                    cf.paintRef.color = cf.originalColor
                } else {
                    cf.field.isAccessible = true
                    cf.field.setInt(cf.view, cf.originalColor)
                }
            }
        }
        view.setTag(R.id.hchat_message_bubble_original, null)
        view.invalidate()
    }

    private fun resolveNativeMessageFromArgs(args: Array<Any?>?): Any? {
        args ?: return null
        for (index in 1 until args.size) {
            resolveNativeMessage(args[index])?.let { return it }
        }
        return null
    }

    private fun resolveNativeMessage(source: Any?): Any? {
        return resolveNativeMessage(
            source,
            Collections.newSetFromMap(WeakHashMap<Any, Boolean>()),
            depth = 0
        )
    }

    private fun resolveNativeMessage(source: Any?, visited: MutableSet<Any>, depth: Int): Any? {
        if (source == null || depth > 4 || !visited.add(source)) return null
        val className = source.javaClass.name
        if (isLikelyNativeMessage(source)) return source
        if (className.startsWith("java.") || className.startsWith("android.")) return null
        if (source is View || source is ViewGroup) return null
        if (source is Collection<*>) {
            for (item in source) {
                resolveNativeMessage(item, visited, depth + 1)?.let { return it }
            }
            return null
        }
        for (field in messageNestedFields(source.javaClass)) {
            val value = KavaReflector.readField(field, source) ?: continue
            resolveNativeMessage(value, visited, depth + 1)?.let { return it }
        }
        return null
    }

    private fun isLikelyNativeMessage(value: Any): Boolean {
        val clazz = value.javaClass
        nativeMessageClassCache[clazz]?.let { return it }
        val result = KavaReflector.findFieldRecursive(clazz, "field_msgId") != null &&
            KavaReflector.findFieldRecursive(clazz, "field_msgSvrId") != null &&
            KavaReflector.findFieldRecursive(clazz, "field_type") != null &&
            KavaReflector.findFieldRecursive(clazz, "field_isSend") != null
        nativeMessageClassCache.putIfAbsent(clazz, result)
        return result
    }

    private fun messageNestedFields(type: Class<*>): List<Field> {
        return messageNestedFieldCache[type] ?: run {
            val fields = ArrayList<Field>()
            var current: Class<*>? = type
            while (current != null && current != Any::class.java) {
                fields += KavaReflector.declaredFields(current).filter { field ->
                    val fieldType = field.type
                    !fieldType.isPrimitive &&
                        !fieldType.isArray &&
                        fieldType != String::class.java &&
                        !Number::class.java.isAssignableFrom(fieldType)
                }
                current = current.superclass
            }
            fields.also { messageNestedFieldCache.putIfAbsent(type, it) }
        }
    }

    private fun readMessageValue(source: Any, getter: String, fieldName: String, fallbackField: String): Any? {
        KavaReflector.invoke(KavaReflector.findMethod(source.javaClass, getter), source)?.let { return it }
        KavaReflector.readField(source, fieldName)?.let { return it }
        return KavaReflector.readField(source, fallbackField)
    }

    private fun directionFromLayout(root: View, target: View): Boolean? {
        val rootWidth = root.width.takeIf { it > 0 } ?: root.measuredWidth
        val targetWidth = target.width.takeIf { it > 0 } ?: target.measuredWidth
        if (rootWidth <= 0 || targetWidth <= 0) return null
        val rootLocation = IntArray(2)
        val targetLocation = IntArray(2)
        root.getLocationOnScreen(rootLocation)
        target.getLocationOnScreen(targetLocation)
        val rootCenter = rootLocation[0] + rootWidth / 2f
        val targetCenter = targetLocation[0] + targetWidth / 2f
        if (kotlin.math.abs(targetCenter - rootCenter) < rootWidth * 0.08f) return null
        return targetCenter > rootCenter
    }

    private fun parseInt(value: Any?): Int? {
        return when (value) {
            is Number -> value.toInt()
            is String -> value.trim().toIntOrNull()
            else -> null
        }
    }

    private fun findRootView(holder: Any): View? {
        (KavaReflector.readField(holder, "itemView") as? View)?.let { return it }
        return KavaReflector.readField(findRootField(holder.javaClass), holder) as? View
    }

    private fun findRootField(clazz: Class<*>): Field? {
        holderRootFieldCache[clazz]?.let { return it }
        var current: Class<*>? = clazz
        while (current != null && current != Any::class.java) {
            val field = KavaReflector.declaredFields(current).firstOrNull {
                it.name == "itemView" || it.type == View::class.java
            }
            if (field != null) {
                holderRootFieldCache[clazz] = field
                return field
            }
            current = current.superclass
        }
        return null
    }

    private fun locateAdapterBindMethod(): Method? {
        val cacheKey = methodCacheKey()
        DexMethodCache.load(methodPrefs, cacheKey, context.hostClassLoader(), CACHE_ADAPTER_BIND)
            ?.takeIf(::isMessageViewBindCandidate)
            ?.let { return it }
        val matches = findMethodsByStrings("MicroMsg.MvvmChattingItem", "[onBindView]")
        val method = matches.firstOrNull(::isMessageViewBindCandidate)
        if (method != null) {
            DexMethodCache.save(methodPrefs, cacheKey, CACHE_ADAPTER_BIND, method)
        } else {
            DexMethodCache.clear(methodPrefs, cacheKey, CACHE_ADAPTER_BIND)
        }
        return method
    }

    private fun findMethodsByStrings(vararg strings: String): List<Method> {
        return runCatching {
            context.dexKitBridge().findMethod(
                FindMethod().apply {
                    matcher(MethodMatcher().apply { usingStrings(strings.toList()) })
                }
            ).mapNotNull { data ->
                runCatching { data.getMethodInstance(context.hostClassLoader()) }.getOrNull()
            }
        }.getOrElse {
            HLog.e("$TAG 定位聊天消息绑定方法异常: ${it.message}", it)
            emptyList()
        }
    }

    private fun isMessageViewBindCandidate(method: Method): Boolean {
        val types = method.parameterTypes
        return types.size >= 3 &&
            types.any { it == Integer.TYPE || it == java.lang.Integer::class.java } &&
            types.any { findRootField(it) != null }
    }

    private fun methodCacheKey(): String {
        return DexMethodCache.runtimeKey(context.hostContext(), context.hostClassLoader())
            .takeIf { it.isNotBlank() }
            ?.let { "$it|$CACHE_SCHEMA" }
            .orEmpty()
    }

    private fun isDarkMode(context: Context): Boolean {
        return (context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES
    }

    private data class BubbleConfigSnapshot(
        val liquidEnabled: Boolean,
        val imageEnabled: Boolean,
        val separateDarkMode: Boolean,
        val liquidVerticalGap: Int,
        val liquidVerticalPadding: Int,
        val customLiquidTextColor: Int?,
        val lightStyle: LiquidGlassCardStyle,
        val darkStyle: LiquidGlassCardStyle
    )

    private data class InnerBgState(
        val view: View,
        val background: Drawable?,
        val paddingLeft: Int,
        val paddingTop: Int,
        val paddingRight: Int,
        val paddingBottom: Int
    )

    private data class InnerFgState(
        val view: View,
        val foreground: Drawable?
    )

    private data class CardViewBgState(
        val view: ViewGroup,
        val cardBackgroundColor: ColorStateList?,
        val cardElevation: Float?
    )

    private data class HiddenViewState(
        val view: View,
        val visibility: Int
    )

    private data class CustomColorFieldState(
        val view: ViewGroup,
        val field: Field,
        val paintRef: Paint?,
        val originalColor: Int
    )

    private data class OriginalState(
        val background: Drawable?,
        val paddingLeft: Int,
        val paddingTop: Int,
        val paddingRight: Int,
        val paddingBottom: Int,
        val textColorStates: List<TextColorState>,
        val originalElevation: Float? = null,
        val originalMinimumHeight: Int? = null,
        val originalTextMinHeight: Int? = null,
        val imageColorFilterStates: List<ImageColorFilterState> = emptyList(),
        val clearedInnerBackgrounds: MutableList<InnerBgState> = ArrayList(),
        val clearedInnerForegrounds: MutableList<InnerFgState> = ArrayList(),
        val clearedCardViewStates: MutableList<CardViewBgState> = ArrayList(),
        val hiddenBgImages: MutableList<HiddenViewState> = ArrayList(),
        val clearedCustomColorFields: MutableList<CustomColorFieldState> = ArrayList()
    )

    private data class ImageColorFilterState(
        val imageView: ImageView,
        val originalColorFilter: ColorFilter?,
        val originalAlpha: Float? = null
    )

    private data class TextTarget(
        val owner: View,
        val textView: TextView
    )

    private data class TextColorState(
        val target: TextTarget,
        val textColors: ColorStateList,
        val linkTextColors: ColorStateList,
        val changeTextColor: Boolean,
        val changeLinkColor: Boolean,
        val appliedColor: Int,
        val originalAlpha: Float? = null
    )

    private data class DrawableChoice(
        val drawable: Drawable,
        val slot: MessageBubbleSlot
    )

    private data class BindState(
        val root: View?,
        val nativeHolder: Any?
    )

    private companion object {
        const val TAG = "[Hchat:MessageBubble]"
        const val LIQUID_BUBBLE_SHADOW_INSET_DP = 6
        const val HOST_PACKAGE = "com.tencent.mm"
        const val CHATTING_VIEW_ITEMS_PACKAGE = "com.tencent.mm.ui.chatting.viewitems."
        const val FOLD_SYSTEM_VIEW_CLASS =
            "com.tencent.mm.ui.chatting.viewitems.foldItem.ChattingItemFoldSys\$ExpandTextView"
        const val DEFAULT_BUBBLE_VIEW_RESOURCE = "bkg"
        const val TEXT_BUBBLE_VIEW_RESOURCE = "bkl"
        const val PAT_BUBBLE_CONTAINER_RESOURCE = "kpw"
        const val PAT_BUBBLE_TEXT_VIEW_CLASS = "com.tencent.mm.ui.widget.MMNeat7extView"
        const val METHOD_CACHE_PREFS = "Hchat_message_bubble_method_cache"
        const val CACHE_SCHEMA = "message_bubble_v3"
        const val CACHE_ADAPTER_BIND = "adapter_bind"
        const val VOICE_MESSAGE_TYPE = 34
        const val MIN_TEXT_CONTRAST = 4.5
        val VOIP_MESSAGE_TYPES = setOf(50, 1000052, 1000053)
        val RED_PACKET_TYPE_PATTERN = Regex("<type>\\s*2001\\s*</type>")
        val TRANSFER_TYPE_PATTERN = Regex("<type>\\s*(2000|2011)\\s*</type>")
        val QUOTE_TYPE_PATTERN = Regex("<type>\\s*57\\s*</type>", RegexOption.IGNORE_CASE)
        val CHAT_RECORD_TYPE_PATTERN = Regex("<type>\\s*19\\s*</type>", RegexOption.IGNORE_CASE)
        val GROUP_SOLITAIRE_TYPE_PATTERN = Regex("<type>\\s*53\\s*</type>", RegexOption.IGNORE_CASE)
        val APP_SUBTYPE_PATTERN = Regex("<type>\\s*(\\d+)\\s*</type>", RegexOption.IGNORE_CASE)
        val LIQUID_APP_CARD_SUBTYPES = setOf(3, 4, 5, 6, 16, 17, 19, 24, 33, 36, 39, 44, 48, 76, 92, 104)
        val EXCLUDED_LIQUID_APP_CARD_SUBTYPES = setOf(8, 15, 51, 63, 82)
        val EXTRA_SYSTEM_BUBBLE_MESSAGE_TYPES = setOf(
            64,
            570425393,
            603979825,
            889192497,
            922746929,
            -1879048191,
            1077936177
        )
        val PAT_MESSAGE_TYPES = setOf(889192497, 922746929)
        val SPECIALIZED_BUBBLE_VIEW_RESOURCES = listOf(
            TEXT_BUBBLE_VIEW_RESOURCE,
            "brp",
            "brl",
            "bro",
            "bs0",
            "bs2"
        )
        val BUBBLE_VIEW_RESOURCES = listOf(
            DEFAULT_BUBBLE_VIEW_RESOURCE,
            PAT_BUBBLE_CONTAINER_RESOURCE
        ) + SPECIALIZED_BUBBLE_VIEW_RESOURCES
    }
}
