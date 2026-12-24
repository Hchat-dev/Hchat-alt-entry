package h.Hchat.hooks.items.conversationtabs

/** Immutable configuration; compiled once when the selected tab or settings change. */
enum class ConversationTabKind(val title: String, val defaultIcon: String) {
    ALL("全部", "💬"), UNREAD("未读", "🔔"), GROUP("群聊", "👥"),
    PRIVATE("私聊", "👤"), OFFICIAL("公众号", "📰"), CUSTOM("自定义", "⭐")
}

enum class ConversationTabDisplay(val title: String) {
    NAME("只显示名称"), ICON("只显示图标"), BOTH("图标和名称")
}

data class ConversationTab(
    val id: String,
    val name: String,
    val kind: ConversationTabKind,
    val icon: String = kind.defaultIcon,
    val iconPath: String = "",
    val display: ConversationTabDisplay = ConversationTabDisplay.BOTH,
    val conversationIds: Set<String> = emptySet()
)

data class ConversationTabsConfig(
    val enabled: Boolean = DEFAULT_ENABLE,
    val tabs: List<ConversationTab> = defaults(),
    val glassEnabled: Boolean = DEFAULT_GLASS,
    val blurRadius: Int = DEFAULT_BLUR_RADIUS,
    val cornerRadius: Int = DEFAULT_CORNER_RADIUS,
    val hideLabels: Boolean = DEFAULT_HIDE_LABELS,
    val showBadges: Boolean = DEFAULT_SHOW_BADGES,
    val vibrationEnabled: Boolean = DEFAULT_VIBRATION_ENABLED,
    val vibrationStrength: Int = DEFAULT_VIBRATION_STRENGTH,
    val sideMargin: Int = DEFAULT_SIDE_MARGIN,
    val verticalPadding: Int = DEFAULT_VERTICAL_PADDING,
    val bottomSpacing: Int = DEFAULT_BOTTOM_SPACING
) {
    fun resetVisualStyle(): ConversationTabsConfig = copy(
        glassEnabled = DEFAULT_GLASS,
        blurRadius = DEFAULT_BLUR_RADIUS,
        cornerRadius = DEFAULT_CORNER_RADIUS,
        hideLabels = DEFAULT_HIDE_LABELS,
        showBadges = DEFAULT_SHOW_BADGES,
        vibrationEnabled = DEFAULT_VIBRATION_ENABLED,
        vibrationStrength = DEFAULT_VIBRATION_STRENGTH,
        sideMargin = DEFAULT_SIDE_MARGIN,
        verticalPadding = DEFAULT_VERTICAL_PADDING,
        bottomSpacing = DEFAULT_BOTTOM_SPACING
    )

    companion object {
        const val MAX_TABS = 20

        const val DEFAULT_ENABLE = false
        const val DEFAULT_GLASS = true
        const val DEFAULT_BLUR_RADIUS = 8
        const val DEFAULT_CORNER_RADIUS = 24
        const val DEFAULT_HIDE_LABELS = false
        const val DEFAULT_SHOW_BADGES = false
        const val DEFAULT_VIBRATION_ENABLED = true
        const val DEFAULT_VIBRATION_STRENGTH = 50
        const val DEFAULT_SIDE_MARGIN = 10
        const val DEFAULT_VERTICAL_PADDING = 4
        const val DEFAULT_BOTTOM_SPACING = 6

        const val MIN_BLUR_RADIUS = 0
        const val MAX_BLUR_RADIUS = 40
        const val MIN_CORNER_RADIUS = 0
        const val MAX_CORNER_RADIUS = 40
        const val MIN_VIBRATION_STRENGTH = 1
        const val MAX_VIBRATION_STRENGTH = 100
        const val MIN_SIDE_MARGIN = 0
        const val MAX_SIDE_MARGIN = 32
        const val MIN_VERTICAL_PADDING = 0
        const val MAX_VERTICAL_PADDING = 16
        const val MIN_BOTTOM_SPACING = 0
        const val MAX_BOTTOM_SPACING = 32

        fun normalizeBlurRadius(value: Int): Int = value.coerceIn(MIN_BLUR_RADIUS, MAX_BLUR_RADIUS)
        fun normalizeCornerRadius(value: Int): Int = value.coerceIn(MIN_CORNER_RADIUS, MAX_CORNER_RADIUS)
        fun normalizeVibrationStrength(value: Int): Int =
            value.coerceIn(MIN_VIBRATION_STRENGTH, MAX_VIBRATION_STRENGTH)
        fun normalizeSideMargin(value: Int): Int = value.coerceIn(MIN_SIDE_MARGIN, MAX_SIDE_MARGIN)
        fun normalizeVerticalPadding(value: Int): Int =
            value.coerceIn(MIN_VERTICAL_PADDING, MAX_VERTICAL_PADDING)
        fun normalizeBottomSpacing(value: Int): Int =
            value.coerceIn(MIN_BOTTOM_SPACING, MAX_BOTTOM_SPACING)

        fun defaults(): List<ConversationTab> = ConversationTabKind.values()
            .filter { it != ConversationTabKind.CUSTOM }
            .map { ConversationTab(it.name.lowercase(), it.title, it) }

        fun normalize(config: ConversationTabsConfig): ConversationTabsConfig {
            val tabs = config.tabs.distinctBy { it.id }.filter { it.id.isNotBlank() }
                .take(MAX_TABS).map { tab ->
                    tab.copy(
                        name = tab.name.trim().take(24).ifBlank { tab.kind.title },
                        icon = tab.icon.trim().take(16).ifBlank { tab.kind.defaultIcon },
                        conversationIds = tab.conversationIds.map(String::trim)
                            .filter(String::isNotEmpty).toSet()
                    )
                }.toMutableList()
            // Always retain a way to return to the complete native conversation list.
            if (tabs.none { it.kind == ConversationTabKind.ALL }) {
                if (tabs.size == MAX_TABS) tabs.removeAt(tabs.lastIndex)
                tabs.add(0, defaults().first())
            }
            return config.copy(
                tabs = tabs,
                blurRadius = normalizeBlurRadius(config.blurRadius),
                cornerRadius = normalizeCornerRadius(config.cornerRadius),
                vibrationStrength = normalizeVibrationStrength(config.vibrationStrength),
                sideMargin = normalizeSideMargin(config.sideMargin),
                verticalPadding = normalizeVerticalPadding(config.verticalPadding),
                bottomSpacing = normalizeBottomSpacing(config.bottomSpacing)
            )
        }
    }
}
