package h.Hchat.hooks.items.messagebubble

import android.content.SharedPreferences
import h.Hchat.hooks.items.floatingchatfooter.FloatingChatFooterSettings

object MessageBubbleSettings {
    const val PREFS_NAME = "Hchat_message_bubble_config"

    const val KEY_ENABLE = "message_bubble_enable"
    const val KEY_SEPARATE_DARK_MODE = "message_bubble_separate_dark_mode"

    const val KEY_LIQUID_ENABLE = "message_bubble_liquid_enable"
    const val KEY_LIQUID_GLASS = "message_bubble_liquid_glass"
    const val KEY_LIQUID_CORNER_RADIUS = "message_bubble_liquid_corner_radius"
    const val KEY_LIQUID_BLUR_RADIUS = "message_bubble_liquid_blur_radius"
    const val KEY_LIQUID_REFRACTION = "message_bubble_liquid_refraction"
    const val KEY_LIQUID_DISPERSION = "message_bubble_liquid_dispersion"
    const val KEY_LIQUID_BG_ALPHA = "message_bubble_liquid_bg_alpha"
    const val KEY_LIQUID_TEXT_COLOR = "message_bubble_liquid_text_color"
    const val KEY_LIQUID_VERTICAL_GAP = "message_bubble_liquid_vertical_gap"
    const val KEY_LIQUID_VERTICAL_PADDING = "message_bubble_liquid_vertical_padding"

    const val DEFAULT_ENABLE = false
    const val DEFAULT_SEPARATE_DARK_MODE = false

    const val DEFAULT_LIQUID_ENABLE = false
    const val DEFAULT_LIQUID_GLASS = true
    const val DEFAULT_LIQUID_CORNER_RADIUS = 24
    const val DEFAULT_LIQUID_BLUR_RADIUS = 6
    const val DEFAULT_LIQUID_REFRACTION = 0
    const val DEFAULT_LIQUID_DISPERSION = false
    const val DEFAULT_LIQUID_BG_ALPHA = 24
    const val DEFAULT_LIQUID_TEXT_COLOR = ""
    const val DEFAULT_LIQUID_VERTICAL_GAP = 2
    const val DEFAULT_LIQUID_VERTICAL_PADDING = 7

    const val MIN_LIQUID_CORNER_RADIUS = 6
    const val MAX_LIQUID_CORNER_RADIUS = 32
    const val MIN_LIQUID_BLUR_RADIUS = 0
    const val MAX_LIQUID_BLUR_RADIUS = 40
    const val MIN_LIQUID_REFRACTION = 0
    const val MAX_LIQUID_REFRACTION = 36
    const val MIN_LIQUID_BG_ALPHA = 0
    const val MAX_LIQUID_BG_ALPHA = 100
    const val MIN_LIQUID_VERTICAL_GAP = -8
    const val MAX_LIQUID_VERTICAL_GAP = 16
    const val MIN_LIQUID_VERTICAL_PADDING = 2
    const val MAX_LIQUID_VERTICAL_PADDING = 14

    fun normalizeLiquidCornerRadius(value: Int): Int =
        value.coerceIn(MIN_LIQUID_CORNER_RADIUS, MAX_LIQUID_CORNER_RADIUS)

    fun normalizeLiquidBlurRadius(value: Int): Int =
        value.coerceIn(MIN_LIQUID_BLUR_RADIUS, MAX_LIQUID_BLUR_RADIUS)

    fun normalizeLiquidRefraction(value: Int): Int =
        value.coerceIn(MIN_LIQUID_REFRACTION, MAX_LIQUID_REFRACTION)

    fun normalizeLiquidBgAlpha(value: Int): Int =
        value.coerceIn(MIN_LIQUID_BG_ALPHA, MAX_LIQUID_BG_ALPHA)

    fun normalizeLiquidVerticalGap(value: Int): Int =
        value.coerceIn(MIN_LIQUID_VERTICAL_GAP, MAX_LIQUID_VERTICAL_GAP)

    fun normalizeLiquidVerticalPadding(value: Int): Int =
        value.coerceIn(MIN_LIQUID_VERTICAL_PADDING, MAX_LIQUID_VERTICAL_PADDING)

    fun cleanLiquidTextColor(raw: String?): String =
        FloatingChatFooterSettings.cleanMenuTextColor(raw)

    fun parseLiquidTextColorOrNull(raw: String?): Int? =
        FloatingChatFooterSettings.parseMenuTextColorOrNull(raw)

    fun resetLiquidStyle(prefs: SharedPreferences) {
        prefs.edit()
            .putBoolean(KEY_LIQUID_GLASS, DEFAULT_LIQUID_GLASS)
            .putInt(KEY_LIQUID_CORNER_RADIUS, DEFAULT_LIQUID_CORNER_RADIUS)
            .putInt(KEY_LIQUID_BLUR_RADIUS, DEFAULT_LIQUID_BLUR_RADIUS)
            .putInt(KEY_LIQUID_REFRACTION, DEFAULT_LIQUID_REFRACTION)
            .putBoolean(KEY_LIQUID_DISPERSION, DEFAULT_LIQUID_DISPERSION)
            .putInt(KEY_LIQUID_BG_ALPHA, DEFAULT_LIQUID_BG_ALPHA)
            .putString(KEY_LIQUID_TEXT_COLOR, DEFAULT_LIQUID_TEXT_COLOR)
            .putInt(KEY_LIQUID_VERTICAL_GAP, DEFAULT_LIQUID_VERTICAL_GAP)
            .putInt(KEY_LIQUID_VERTICAL_PADDING, DEFAULT_LIQUID_VERTICAL_PADDING)
            .apply()
    }
}

enum class MessageBubbleSlot(
    val fileName: String,
    val displayName: String,
    val kind: MessageBubbleKind,
    val outgoing: Boolean,
    val darkMode: Boolean
) {
    LEFT_LIGHT("left_light.image", "左侧浅色气泡", MessageBubbleKind.GENERAL, false, false),
    RIGHT_LIGHT("right_light.image", "右侧浅色气泡", MessageBubbleKind.GENERAL, true, false),
    LEFT_DARK("left_dark.image", "左侧深色气泡", MessageBubbleKind.GENERAL, false, true),
    RIGHT_DARK("right_dark.image", "右侧深色气泡", MessageBubbleKind.GENERAL, true, true),
    RED_PACKET_LEFT_LIGHT("red_packet_left_light.image", "红包左侧浅色气泡", MessageBubbleKind.RED_PACKET, false, false),
    RED_PACKET_RIGHT_LIGHT("red_packet_right_light.image", "红包右侧浅色气泡", MessageBubbleKind.RED_PACKET, true, false),
    RED_PACKET_LEFT_DARK("red_packet_left_dark.image", "红包左侧深色气泡", MessageBubbleKind.RED_PACKET, false, true),
    RED_PACKET_RIGHT_DARK("red_packet_right_dark.image", "红包右侧深色气泡", MessageBubbleKind.RED_PACKET, true, true),
    TRANSFER_LEFT_LIGHT("transfer_left_light.image", "转账左侧浅色气泡", MessageBubbleKind.TRANSFER, false, false),
    TRANSFER_RIGHT_LIGHT("transfer_right_light.image", "转账右侧浅色气泡", MessageBubbleKind.TRANSFER, true, false),
    TRANSFER_LEFT_DARK("transfer_left_dark.image", "转账左侧深色气泡", MessageBubbleKind.TRANSFER, false, true),
    TRANSFER_RIGHT_DARK("transfer_right_dark.image", "转账右侧深色气泡", MessageBubbleKind.TRANSFER, true, true),
    SYSTEM_LIGHT("system_light.image", "系统消息浅色气泡", MessageBubbleKind.SYSTEM, false, false),
    SYSTEM_DARK("system_dark.image", "系统消息深色气泡", MessageBubbleKind.SYSTEM, false, true);

    companion object {
        fun resolve(kind: MessageBubbleKind, outgoing: Boolean, darkMode: Boolean): MessageBubbleSlot {
            return values().first {
                it.kind == kind && it.darkMode == darkMode &&
                    (kind == MessageBubbleKind.SYSTEM || it.outgoing == outgoing)
            }
        }

        fun resolve(outgoing: Boolean, darkMode: Boolean): MessageBubbleSlot {
            return resolve(MessageBubbleKind.GENERAL, outgoing, darkMode)
        }
    }
}

enum class MessageBubbleKind(val displayName: String) {
    GENERAL("普通消息"),
    RED_PACKET("红包消息"),
    TRANSFER("转账消息"),
    SYSTEM("系统消息")
}
