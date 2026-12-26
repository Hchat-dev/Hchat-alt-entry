package h.Hchat.hooks.items.hometopmenu

import android.content.Context
import android.content.SharedPreferences
import h.Hchat.hooks.items.floatingchatfooter.FloatingChatFooterSettings
import h.Hchat.preferences.HchatStorage

data class HomeTopMenuConfig(
    val enabled: Boolean,
    val glassEnabled: Boolean,
    val cornerRadius: Int,
    val blurRadius: Int,
    val refraction: Int,
    val dispersion: Boolean,
    val bgAlpha: Int,
    val textColor: String
)

object HomeTopMenuSettings {
    const val FEATURE_ID = "home_top_menu"
    const val PREFS_NAME = "Hchat_home_top_menu_config"

    const val KEY_ENABLE = "enable"
    const val KEY_GLASS = "glass_enabled"
    const val KEY_CORNER_RADIUS = "corner_radius"
    const val KEY_BLUR_RADIUS = "blur_radius"
    const val KEY_REFRACTION = "refraction"
    const val KEY_DISPERSION = "dispersion"
    const val KEY_BG_ALPHA = "bg_alpha"
    const val KEY_TEXT_COLOR = "text_color"

    const val DEFAULT_ENABLE = false
    const val DEFAULT_GLASS = true
    const val DEFAULT_CORNER_RADIUS = 24
    const val DEFAULT_BLUR_RADIUS = 6
    const val DEFAULT_REFRACTION = 14
    const val DEFAULT_DISPERSION = false
    const val DEFAULT_BG_ALPHA = 24
    const val DEFAULT_TEXT_COLOR = ""

    const val MIN_CORNER_RADIUS = 8
    const val MAX_CORNER_RADIUS = 32
    const val MIN_BLUR_RADIUS = 0
    const val MAX_BLUR_RADIUS = 40
    const val MIN_REFRACTION = 0
    const val MAX_REFRACTION = 36
    const val MIN_BG_ALPHA = 0
    const val MAX_BG_ALPHA = 100

    fun preferences(context: Context): SharedPreferences =
        HchatStorage.preferences(context, PREFS_NAME)

    fun read(prefs: SharedPreferences): HomeTopMenuConfig =
        HomeTopMenuConfig(
            enabled = prefs.getBoolean(KEY_ENABLE, DEFAULT_ENABLE),
            glassEnabled = prefs.getBoolean(KEY_GLASS, DEFAULT_GLASS),
            cornerRadius = normalizeCornerRadius(prefs.getInt(KEY_CORNER_RADIUS, DEFAULT_CORNER_RADIUS)),
            blurRadius = normalizeBlurRadius(prefs.getInt(KEY_BLUR_RADIUS, DEFAULT_BLUR_RADIUS)),
            refraction = normalizeRefraction(prefs.getInt(KEY_REFRACTION, DEFAULT_REFRACTION)),
            dispersion = prefs.getBoolean(KEY_DISPERSION, DEFAULT_DISPERSION),
            bgAlpha = normalizeBgAlpha(prefs.getInt(KEY_BG_ALPHA, DEFAULT_BG_ALPHA)),
            textColor = cleanColor(prefs.getString(KEY_TEXT_COLOR, DEFAULT_TEXT_COLOR))
        )

    fun resetStyle(prefs: SharedPreferences) {
        prefs.edit()
            .putBoolean(KEY_GLASS, DEFAULT_GLASS)
            .putInt(KEY_CORNER_RADIUS, DEFAULT_CORNER_RADIUS)
            .putInt(KEY_BLUR_RADIUS, DEFAULT_BLUR_RADIUS)
            .putInt(KEY_REFRACTION, DEFAULT_REFRACTION)
            .putBoolean(KEY_DISPERSION, DEFAULT_DISPERSION)
            .putInt(KEY_BG_ALPHA, DEFAULT_BG_ALPHA)
            .putString(KEY_TEXT_COLOR, DEFAULT_TEXT_COLOR)
            .apply()
    }

    fun isPreferenceKey(key: String?): Boolean =
        key == KEY_ENABLE ||
            key == KEY_GLASS ||
            key == KEY_CORNER_RADIUS ||
            key == KEY_BLUR_RADIUS ||
            key == KEY_REFRACTION ||
            key == KEY_DISPERSION ||
            key == KEY_BG_ALPHA ||
            key == KEY_TEXT_COLOR

    fun normalizeCornerRadius(value: Int): Int = value.coerceIn(MIN_CORNER_RADIUS, MAX_CORNER_RADIUS)
    fun normalizeBlurRadius(value: Int): Int = value.coerceIn(MIN_BLUR_RADIUS, MAX_BLUR_RADIUS)
    fun normalizeRefraction(value: Int): Int = value.coerceIn(MIN_REFRACTION, MAX_REFRACTION)
    fun normalizeBgAlpha(value: Int): Int = value.coerceIn(MIN_BG_ALPHA, MAX_BG_ALPHA)
    fun cleanColor(raw: String?): String = FloatingChatFooterSettings.cleanMenuTextColor(raw)
}
