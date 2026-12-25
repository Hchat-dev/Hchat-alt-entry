package h.Hchat.hooks.items.floatingchatfooter

import android.content.Context
import android.content.SharedPreferences
import android.graphics.Color as AndroidColor
import h.Hchat.preferences.HchatStorage

data class FloatingChatFooterConfig(
    val enabled: Boolean,
    val unifiedBar: Boolean,
    val immersiveNavBar: Boolean,
    val glassEnabled: Boolean,
    val blurRadius: Int,
    val glassAlpha: Int,
    val refraction: Int,
    val dispersion: Boolean,
    val cornerRadius: Int,
    val bottomMargin: Int,
    val sideMargin: Int,
    val inputPaddingLeft: Int,
    val inputPaddingRight: Int,
    val menuGlassEnabled: Boolean,
    val menuLiquidGlass: Boolean,
    val menuCornerRadius: Int,
    val menuBlurRadius: Int,
    val menuRefraction: Int,
    val menuDispersion: Boolean,
    val menuBgAlpha: Int,
    val menuTextColor: String,
    val appPanelGlassEnabled: Boolean,
    val appPanelLiquidGlass: Boolean,
    val appPanelCornerRadius: Int,
    val appPanelBlurRadius: Int,
    val appPanelBgAlpha: Int,
    val appPanelHorizontalMargin: Int,
    val appPanelVerticalMargin: Int
)

object FloatingChatFooterSettings {
    const val FEATURE_ID = "floating_chat_footer"
    const val PREFS_NAME = "Hchat_floating_chat_footer_config"

    const val KEY_ENABLE = "enable"
    const val KEY_UNIFIED_BAR = "unified_bar"
    const val KEY_IMMERSIVE_NAV_BAR = "immersive_nav_bar"
    const val KEY_GLASS = "glass_enabled"
    const val KEY_BLUR_RADIUS = "blur_radius"
    const val KEY_GLASS_ALPHA = "glass_alpha"
    const val KEY_REFRACTION = "refraction"
    const val KEY_DISPERSION = "dispersion"
    const val KEY_CORNER_RADIUS = "corner_radius"
    const val KEY_BOTTOM_MARGIN = "bottom_margin"
    const val KEY_SIDE_MARGIN = "side_margin"
    const val KEY_INPUT_PADDING_LEFT = "input_padding_left"
    const val KEY_INPUT_PADDING_RIGHT = "input_padding_right"
    const val KEY_STYLE_VERSION = "style_version"

    const val KEY_MENU_GLASS_ENABLE = "menu_glass_enable"
    const val KEY_MENU_LIQUID_GLASS = "menu_liquid_glass"
    const val KEY_MENU_CORNER_RADIUS = "menu_corner_radius"
    const val KEY_MENU_BLUR_RADIUS = "menu_blur_radius"
    const val KEY_MENU_REFRACTION = "menu_refraction"
    const val KEY_MENU_DISPERSION = "menu_dispersion"
    const val KEY_MENU_BG_ALPHA = "menu_bg_alpha"
    const val KEY_MENU_TEXT_COLOR = "menu_text_color"

    const val KEY_APP_PANEL_ENABLE = "app_panel_enable"
    const val KEY_APP_PANEL_LIQUID_GLASS = "app_panel_liquid_glass"
    const val KEY_APP_PANEL_CORNER_RADIUS = "app_panel_corner_radius"
    const val KEY_APP_PANEL_BLUR_RADIUS = "app_panel_blur_radius"
    const val KEY_APP_PANEL_BG_ALPHA = "app_panel_bg_alpha"
    const val KEY_APP_PANEL_HORIZONTAL_MARGIN = "app_panel_horizontal_margin"
    const val KEY_APP_PANEL_VERTICAL_MARGIN = "app_panel_vertical_margin"

    const val CURRENT_STYLE_VERSION = 2

    const val DEFAULT_ENABLE = false
    const val DEFAULT_UNIFIED_BAR = true
    const val DEFAULT_IMMERSIVE_NAV_BAR = false
    const val DEFAULT_GLASS = true
    const val DEFAULT_BLUR_RADIUS = 6
    const val DEFAULT_GLASS_ALPHA = 24
    const val DEFAULT_REFRACTION = 30
    const val DEFAULT_DISPERSION = false
    const val DEFAULT_CORNER_RADIUS = 24
    const val DEFAULT_BOTTOM_MARGIN = 8
    const val DEFAULT_SIDE_MARGIN = 14
    const val DEFAULT_INPUT_PADDING_LEFT = 12
    const val DEFAULT_INPUT_PADDING_RIGHT = 12

    const val DEFAULT_MENU_GLASS_ENABLE = false
    const val DEFAULT_MENU_LIQUID_GLASS = true
    const val DEFAULT_MENU_CORNER_RADIUS = 24
    const val DEFAULT_MENU_BLUR_RADIUS = 6
    const val DEFAULT_MENU_REFRACTION = 14
    const val DEFAULT_MENU_DISPERSION = false
    const val DEFAULT_MENU_BG_ALPHA = 24
    const val DEFAULT_MENU_TEXT_COLOR = ""

    const val DEFAULT_APP_PANEL_ENABLE = false
    const val DEFAULT_APP_PANEL_LIQUID_GLASS = true
    const val DEFAULT_APP_PANEL_CORNER_RADIUS = 24
    const val DEFAULT_APP_PANEL_BLUR_RADIUS = 6
    const val DEFAULT_APP_PANEL_BG_ALPHA = 24
    const val DEFAULT_APP_PANEL_HORIZONTAL_MARGIN = 14
    const val DEFAULT_APP_PANEL_VERTICAL_MARGIN = 8

    const val MIN_BLUR_RADIUS = 0
    const val MAX_BLUR_RADIUS = 40
    const val MIN_GLASS_ALPHA = 0
    const val MAX_GLASS_ALPHA = 100
    const val MIN_REFRACTION = 0
    const val MAX_REFRACTION = 36
    const val MIN_CORNER_RADIUS = 8
    const val MAX_CORNER_RADIUS = 28
    const val MIN_BOTTOM_MARGIN = 0
    const val MAX_BOTTOM_MARGIN = 24
    const val MIN_SIDE_MARGIN = 0
    const val MAX_SIDE_MARGIN = 18
    const val MIN_INPUT_PADDING = 0
    const val MAX_INPUT_PADDING = 32

    const val MIN_MENU_CORNER_RADIUS = 8
    const val MAX_MENU_CORNER_RADIUS = 32
    const val MIN_MENU_BLUR_RADIUS = 0
    const val MAX_MENU_BLUR_RADIUS = 40
    const val MIN_MENU_BG_ALPHA = 0
    const val MAX_MENU_BG_ALPHA = 100

    const val MIN_APP_PANEL_CORNER_RADIUS = 6
    const val MAX_APP_PANEL_CORNER_RADIUS = 40
    const val MIN_APP_PANEL_BLUR_RADIUS = 0
    const val MAX_APP_PANEL_BLUR_RADIUS = 40
    const val MIN_APP_PANEL_BG_ALPHA = 0
    const val MAX_APP_PANEL_BG_ALPHA = 100
    const val MIN_APP_PANEL_MARGIN = 0
    const val MAX_APP_PANEL_MARGIN = 32

    fun preferences(context: Context): SharedPreferences =
        HchatStorage.preferences(context, PREFS_NAME)

    fun read(prefs: SharedPreferences): FloatingChatFooterConfig {
        if (prefs.getInt(KEY_STYLE_VERSION, 0) < CURRENT_STYLE_VERSION) {
            resetVisualStyle(prefs)
        }
        return FloatingChatFooterConfig(
            enabled = prefs.getBoolean(KEY_ENABLE, DEFAULT_ENABLE),
            unifiedBar = prefs.getBoolean(KEY_UNIFIED_BAR, DEFAULT_UNIFIED_BAR),
            immersiveNavBar = prefs.getBoolean(KEY_IMMERSIVE_NAV_BAR, DEFAULT_IMMERSIVE_NAV_BAR),
            glassEnabled = prefs.getBoolean(KEY_GLASS, DEFAULT_GLASS),
            blurRadius = normalizeBlurRadius(prefs.getInt(KEY_BLUR_RADIUS, DEFAULT_BLUR_RADIUS)),
            glassAlpha = normalizeGlassAlpha(prefs.getInt(KEY_GLASS_ALPHA, DEFAULT_GLASS_ALPHA)),
            refraction = normalizeRefraction(prefs.getInt(KEY_REFRACTION, DEFAULT_REFRACTION)),
            dispersion = prefs.getBoolean(KEY_DISPERSION, DEFAULT_DISPERSION),
            cornerRadius = normalizeCornerRadius(prefs.getInt(KEY_CORNER_RADIUS, DEFAULT_CORNER_RADIUS)),
            bottomMargin = normalizeBottomMargin(prefs.getInt(KEY_BOTTOM_MARGIN, DEFAULT_BOTTOM_MARGIN)),
            sideMargin = normalizeSideMargin(prefs.getInt(KEY_SIDE_MARGIN, DEFAULT_SIDE_MARGIN)),
            inputPaddingLeft = normalizeInputPadding(
                prefs.getInt(KEY_INPUT_PADDING_LEFT, DEFAULT_INPUT_PADDING_LEFT)
            ),
            inputPaddingRight = normalizeInputPadding(
                prefs.getInt(KEY_INPUT_PADDING_RIGHT, DEFAULT_INPUT_PADDING_RIGHT)
            ),
            menuGlassEnabled = prefs.getBoolean(KEY_MENU_GLASS_ENABLE, DEFAULT_MENU_GLASS_ENABLE),
            menuLiquidGlass = prefs.getBoolean(KEY_MENU_LIQUID_GLASS, DEFAULT_MENU_LIQUID_GLASS),
            menuCornerRadius = normalizeMenuCornerRadius(
                prefs.getInt(KEY_MENU_CORNER_RADIUS, DEFAULT_MENU_CORNER_RADIUS)
            ),
            menuBlurRadius = normalizeMenuBlurRadius(
                prefs.getInt(KEY_MENU_BLUR_RADIUS, DEFAULT_MENU_BLUR_RADIUS)
            ),
            menuRefraction = normalizeRefraction(
                prefs.getInt(KEY_MENU_REFRACTION, DEFAULT_MENU_REFRACTION)
            ),
            menuDispersion = prefs.getBoolean(KEY_MENU_DISPERSION, DEFAULT_MENU_DISPERSION),
            menuBgAlpha = normalizeMenuBgAlpha(
                prefs.getInt(KEY_MENU_BG_ALPHA, DEFAULT_MENU_BG_ALPHA)
            ),
            menuTextColor = cleanMenuTextColor(
                prefs.getString(KEY_MENU_TEXT_COLOR, DEFAULT_MENU_TEXT_COLOR)
            ),
            appPanelGlassEnabled = prefs.getBoolean(KEY_APP_PANEL_ENABLE, DEFAULT_APP_PANEL_ENABLE),
            appPanelLiquidGlass = prefs.getBoolean(KEY_APP_PANEL_LIQUID_GLASS, DEFAULT_APP_PANEL_LIQUID_GLASS),
            appPanelCornerRadius = normalizeAppPanelCornerRadius(
                prefs.getInt(KEY_APP_PANEL_CORNER_RADIUS, DEFAULT_APP_PANEL_CORNER_RADIUS)
            ),
            appPanelBlurRadius = normalizeAppPanelBlurRadius(
                prefs.getInt(KEY_APP_PANEL_BLUR_RADIUS, DEFAULT_APP_PANEL_BLUR_RADIUS)
            ),
            appPanelBgAlpha = normalizeAppPanelBgAlpha(
                prefs.getInt(KEY_APP_PANEL_BG_ALPHA, DEFAULT_APP_PANEL_BG_ALPHA)
            ),
            appPanelHorizontalMargin = normalizeAppPanelMargin(
                prefs.getInt(KEY_APP_PANEL_HORIZONTAL_MARGIN, DEFAULT_APP_PANEL_HORIZONTAL_MARGIN)
            ),
            appPanelVerticalMargin = normalizeAppPanelMargin(
                prefs.getInt(KEY_APP_PANEL_VERTICAL_MARGIN, DEFAULT_APP_PANEL_VERTICAL_MARGIN)
            )
        )
    }

    fun resetVisualStyle(prefs: SharedPreferences) {
        prefs.edit()
            .putInt(KEY_STYLE_VERSION, CURRENT_STYLE_VERSION)
            .putBoolean(KEY_UNIFIED_BAR, DEFAULT_UNIFIED_BAR)
            .putBoolean(KEY_GLASS, DEFAULT_GLASS)
            .putInt(KEY_BLUR_RADIUS, DEFAULT_BLUR_RADIUS)
            .putInt(KEY_GLASS_ALPHA, DEFAULT_GLASS_ALPHA)
            .putInt(KEY_REFRACTION, DEFAULT_REFRACTION)
            .putBoolean(KEY_DISPERSION, DEFAULT_DISPERSION)
            .putInt(KEY_CORNER_RADIUS, DEFAULT_CORNER_RADIUS)
            .putInt(KEY_BOTTOM_MARGIN, DEFAULT_BOTTOM_MARGIN)
            .putInt(KEY_SIDE_MARGIN, DEFAULT_SIDE_MARGIN)
            .putInt(KEY_INPUT_PADDING_LEFT, DEFAULT_INPUT_PADDING_LEFT)
            .putInt(KEY_INPUT_PADDING_RIGHT, DEFAULT_INPUT_PADDING_RIGHT)
            .apply()
    }

    fun resetMenuStyle(prefs: SharedPreferences) {
        prefs.edit()
            .putBoolean(KEY_MENU_LIQUID_GLASS, DEFAULT_MENU_LIQUID_GLASS)
            .putInt(KEY_MENU_CORNER_RADIUS, DEFAULT_MENU_CORNER_RADIUS)
            .putInt(KEY_MENU_BLUR_RADIUS, DEFAULT_MENU_BLUR_RADIUS)
            .putInt(KEY_MENU_REFRACTION, DEFAULT_MENU_REFRACTION)
            .putBoolean(KEY_MENU_DISPERSION, DEFAULT_MENU_DISPERSION)
            .putInt(KEY_MENU_BG_ALPHA, DEFAULT_MENU_BG_ALPHA)
            .putString(KEY_MENU_TEXT_COLOR, DEFAULT_MENU_TEXT_COLOR)
            .apply()
    }

    fun resetAppPanelStyle(prefs: SharedPreferences) {
        prefs.edit()
            .putBoolean(KEY_APP_PANEL_LIQUID_GLASS, DEFAULT_APP_PANEL_LIQUID_GLASS)
            .putInt(KEY_APP_PANEL_CORNER_RADIUS, DEFAULT_APP_PANEL_CORNER_RADIUS)
            .putInt(KEY_APP_PANEL_BLUR_RADIUS, DEFAULT_APP_PANEL_BLUR_RADIUS)
            .putInt(KEY_APP_PANEL_BG_ALPHA, DEFAULT_APP_PANEL_BG_ALPHA)
            .putInt(KEY_APP_PANEL_HORIZONTAL_MARGIN, DEFAULT_APP_PANEL_HORIZONTAL_MARGIN)
            .putInt(KEY_APP_PANEL_VERTICAL_MARGIN, DEFAULT_APP_PANEL_VERTICAL_MARGIN)
            .apply()
    }

    fun isLayoutPreferenceKey(key: String?): Boolean {
        return key == KEY_ENABLE ||
            key == KEY_UNIFIED_BAR ||
            key == KEY_IMMERSIVE_NAV_BAR ||
            key == KEY_GLASS ||
            key == KEY_BLUR_RADIUS ||
            key == KEY_GLASS_ALPHA ||
            key == KEY_REFRACTION ||
            key == KEY_DISPERSION ||
            key == KEY_CORNER_RADIUS ||
            key == KEY_BOTTOM_MARGIN ||
            key == KEY_SIDE_MARGIN ||
            key == KEY_INPUT_PADDING_LEFT ||
            key == KEY_INPUT_PADDING_RIGHT ||
            key == KEY_APP_PANEL_ENABLE ||
            key == KEY_APP_PANEL_LIQUID_GLASS ||
            key == KEY_APP_PANEL_CORNER_RADIUS ||
            key == KEY_APP_PANEL_BLUR_RADIUS ||
            key == KEY_APP_PANEL_BG_ALPHA ||
            key == KEY_APP_PANEL_HORIZONTAL_MARGIN ||
            key == KEY_APP_PANEL_VERTICAL_MARGIN
    }

    fun isMenuPreferenceKey(key: String?): Boolean {
        return key == KEY_MENU_GLASS_ENABLE ||
            key == KEY_MENU_LIQUID_GLASS ||
            key == KEY_MENU_CORNER_RADIUS ||
            key == KEY_MENU_BLUR_RADIUS ||
            key == KEY_MENU_REFRACTION ||
            key == KEY_MENU_DISPERSION ||
            key == KEY_MENU_BG_ALPHA ||
            key == KEY_MENU_TEXT_COLOR
    }

    fun normalizeBlurRadius(value: Int): Int = value.coerceIn(MIN_BLUR_RADIUS, MAX_BLUR_RADIUS)
    fun normalizeGlassAlpha(value: Int): Int = value.coerceIn(MIN_GLASS_ALPHA, MAX_GLASS_ALPHA)
    fun normalizeRefraction(value: Int): Int = value.coerceIn(MIN_REFRACTION, MAX_REFRACTION)
    fun normalizeCornerRadius(value: Int): Int = value.coerceIn(MIN_CORNER_RADIUS, MAX_CORNER_RADIUS)
    fun normalizeBottomMargin(value: Int): Int = value.coerceIn(MIN_BOTTOM_MARGIN, MAX_BOTTOM_MARGIN)
    fun normalizeSideMargin(value: Int): Int = value.coerceIn(MIN_SIDE_MARGIN, MAX_SIDE_MARGIN)
    fun normalizeInputPadding(value: Int): Int = value.coerceIn(MIN_INPUT_PADDING, MAX_INPUT_PADDING)
    fun normalizeMenuCornerRadius(value: Int): Int =
        value.coerceIn(MIN_MENU_CORNER_RADIUS, MAX_MENU_CORNER_RADIUS)
    fun normalizeMenuBlurRadius(value: Int): Int =
        value.coerceIn(MIN_MENU_BLUR_RADIUS, MAX_MENU_BLUR_RADIUS)
    fun normalizeMenuBgAlpha(value: Int): Int =
        value.coerceIn(MIN_MENU_BG_ALPHA, MAX_MENU_BG_ALPHA)
    fun normalizeAppPanelCornerRadius(value: Int): Int =
        value.coerceIn(MIN_APP_PANEL_CORNER_RADIUS, MAX_APP_PANEL_CORNER_RADIUS)
    fun normalizeAppPanelBlurRadius(value: Int): Int =
        value.coerceIn(MIN_APP_PANEL_BLUR_RADIUS, MAX_APP_PANEL_BLUR_RADIUS)
    fun normalizeAppPanelBgAlpha(value: Int): Int =
        value.coerceIn(MIN_APP_PANEL_BG_ALPHA, MAX_APP_PANEL_BG_ALPHA)
    fun normalizeAppPanelMargin(value: Int): Int =
        value.coerceIn(MIN_APP_PANEL_MARGIN, MAX_APP_PANEL_MARGIN)

    fun cleanMenuTextColor(raw: String?): String {
        val trimmed = raw?.trim().orEmpty()
        if (trimmed.isEmpty()) return ""
        val hex = if (trimmed.startsWith("#")) trimmed else "#$trimmed"
        val body = hex.substring(1)
        if ((body.length != 6 && body.length != 8) || !body.all { it in '0'..'9' || it in 'a'..'f' || it in 'A'..'F' }) {
            return ""
        }
        return "#" + body.uppercase()
    }

    fun parseMenuTextColorOrNull(raw: String?): Int? {
        val cleaned = cleanMenuTextColor(raw)
        if (cleaned.isEmpty()) return null
        return runCatching { AndroidColor.parseColor(cleaned) }.getOrNull()
    }
}
