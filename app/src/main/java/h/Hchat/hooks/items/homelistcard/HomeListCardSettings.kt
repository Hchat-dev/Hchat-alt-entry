package h.Hchat.hooks.items.homelistcard

import android.content.Context
import android.content.SharedPreferences
import h.Hchat.hooks.items.floatingchatfooter.FloatingChatFooterSettings
import h.Hchat.preferences.HchatStorage

data class HomeListCardConfig(
    val enabled: Boolean,
    val glassEnabled: Boolean,
    val cornerRadius: Int,
    val blurRadius: Int,
    val refraction: Int,
    val dispersion: Boolean,
    val bgAlpha: Int,
    val textColor: String,
    val sideMargin: Int,
    val verticalGap: Int,
    val menuEnabled: Boolean,
    val menuGlassEnabled: Boolean,
    val menuCornerRadius: Int,
    val menuBlurRadius: Int,
    val menuRefraction: Int,
    val menuDispersion: Boolean,
    val menuBgAlpha: Int,
    val menuTextColor: String,
    val profileEnabled: Boolean,
    val profileGlassEnabled: Boolean,
    val profileBlurRadius: Int,
    val profileCornerRadius: Int,
    val profileSideMargin: Int,
    val profileVerticalPadding: Int,
    val profileBgAlpha: Int,
    val contactProfileEnabled: Boolean,
    val contactProfileGlassEnabled: Boolean,
    val contactProfileBlurRadius: Int,
    val contactProfileCornerRadius: Int,
    val contactProfileSideMargin: Int,
    val contactProfileVerticalPadding: Int,
    val contactProfileBgAlpha: Int
)

object HomeListCardSettings {
    const val FEATURE_ID = "home_list_card"
    const val PREFS_NAME = "Hchat_home_list_card_config"

    const val KEY_ENABLE = "enable"
    const val KEY_GLASS = "glass_enabled"
    const val KEY_CORNER_RADIUS = "corner_radius"
    const val KEY_BLUR_RADIUS = "blur_radius"
    const val KEY_REFRACTION = "refraction"
    const val KEY_DISPERSION = "dispersion"
    const val KEY_BG_ALPHA = "bg_alpha"
    const val KEY_TEXT_COLOR = "text_color"
    const val KEY_SIDE_MARGIN = "side_margin"
    const val KEY_VERTICAL_GAP = "vertical_gap"

    const val KEY_MENU_ENABLE = "menu_enable"
    const val KEY_MENU_GLASS = "menu_glass_enabled"
    const val KEY_MENU_CORNER_RADIUS = "menu_corner_radius"
    const val KEY_MENU_BLUR_RADIUS = "menu_blur_radius"
    const val KEY_MENU_REFRACTION = "menu_refraction"
    const val KEY_MENU_DISPERSION = "menu_dispersion"
    const val KEY_MENU_BG_ALPHA = "menu_bg_alpha"
    const val KEY_MENU_TEXT_COLOR = "menu_text_color"

    const val KEY_PROFILE_ENABLE = "profile_enable"
    const val KEY_PROFILE_GLASS = "profile_glass_enabled"
    const val KEY_PROFILE_BLUR_RADIUS = "profile_blur_radius"
    const val KEY_PROFILE_CORNER_RADIUS = "profile_corner_radius"
    const val KEY_PROFILE_SIDE_MARGIN = "profile_side_margin"
    const val KEY_PROFILE_VERTICAL_PADDING = "profile_vertical_padding"
    const val KEY_PROFILE_BG_ALPHA = "profile_bg_alpha"

    const val KEY_CONTACT_PROFILE_ENABLE = "contact_profile_enable"
    const val KEY_CONTACT_PROFILE_GLASS = "contact_profile_glass_enabled"
    const val KEY_CONTACT_PROFILE_BLUR_RADIUS = "contact_profile_blur_radius"
    const val KEY_CONTACT_PROFILE_CORNER_RADIUS = "contact_profile_corner_radius"
    const val KEY_CONTACT_PROFILE_SIDE_MARGIN = "contact_profile_side_margin"
    const val KEY_CONTACT_PROFILE_VERTICAL_PADDING = "contact_profile_vertical_padding"
    const val KEY_CONTACT_PROFILE_BG_ALPHA = "contact_profile_bg_alpha"

    const val DEFAULT_ENABLE = false
    const val DEFAULT_GLASS = true
    const val DEFAULT_CORNER_RADIUS = 48
    const val DEFAULT_BLUR_RADIUS = 6
    const val DEFAULT_REFRACTION = 0
    const val DEFAULT_DISPERSION = false
    const val DEFAULT_BG_ALPHA = 24
    const val DEFAULT_TEXT_COLOR = ""
    const val DEFAULT_SIDE_MARGIN = 10
    const val DEFAULT_VERTICAL_GAP = 6

    const val DEFAULT_MENU_ENABLE = false
    const val DEFAULT_MENU_GLASS = true
    const val DEFAULT_MENU_CORNER_RADIUS = 24
    const val DEFAULT_MENU_BLUR_RADIUS = 6
    const val DEFAULT_MENU_REFRACTION = 14
    const val DEFAULT_MENU_DISPERSION = false
    const val DEFAULT_MENU_BG_ALPHA = 24
    const val DEFAULT_MENU_TEXT_COLOR = ""

    const val DEFAULT_PROFILE_ENABLE = false
    const val DEFAULT_PROFILE_GLASS = true
    const val DEFAULT_PROFILE_BLUR_RADIUS = 6
    const val DEFAULT_PROFILE_CORNER_RADIUS = 24
    const val DEFAULT_PROFILE_SIDE_MARGIN = 10
    const val DEFAULT_PROFILE_VERTICAL_PADDING = 14
    const val DEFAULT_PROFILE_BG_ALPHA = 24

    const val DEFAULT_CONTACT_PROFILE_ENABLE = false
    const val DEFAULT_CONTACT_PROFILE_GLASS = true
    const val DEFAULT_CONTACT_PROFILE_BLUR_RADIUS = 6
    const val DEFAULT_CONTACT_PROFILE_CORNER_RADIUS = 24
    const val DEFAULT_CONTACT_PROFILE_SIDE_MARGIN = 10
    const val DEFAULT_CONTACT_PROFILE_VERTICAL_PADDING = 14
    const val DEFAULT_CONTACT_PROFILE_BG_ALPHA = 24

    const val MIN_CORNER_RADIUS = 6
    const val MAX_CORNER_RADIUS = 60
    const val MIN_BLUR_RADIUS = 0
    const val MAX_BLUR_RADIUS = 40
    const val MIN_REFRACTION = 0
    const val MAX_REFRACTION = 36
    const val MIN_BG_ALPHA = 0
    const val MAX_BG_ALPHA = 100
    const val MIN_SIDE_MARGIN = 0
    const val MAX_SIDE_MARGIN = 24
    const val MIN_VERTICAL_GAP = 0
    const val MAX_VERTICAL_GAP = 20

    const val MIN_MENU_CORNER_RADIUS = 8
    const val MAX_MENU_CORNER_RADIUS = 32
    const val MIN_PROFILE_SIDE_MARGIN = 0
    const val MAX_PROFILE_SIDE_MARGIN = 32
    const val MIN_PROFILE_VERTICAL_PADDING = 0
    const val MAX_PROFILE_VERTICAL_PADDING = 32

    fun preferences(context: Context): SharedPreferences =
        HchatStorage.preferences(context, PREFS_NAME)

    fun read(prefs: SharedPreferences): HomeListCardConfig =
        HomeListCardConfig(
            enabled = prefs.getBoolean(KEY_ENABLE, DEFAULT_ENABLE),
            glassEnabled = prefs.getBoolean(KEY_GLASS, DEFAULT_GLASS),
            cornerRadius = normalizeCornerRadius(prefs.getInt(KEY_CORNER_RADIUS, DEFAULT_CORNER_RADIUS)),
            blurRadius = normalizeBlurRadius(prefs.getInt(KEY_BLUR_RADIUS, DEFAULT_BLUR_RADIUS)),
            refraction = normalizeRefraction(prefs.getInt(KEY_REFRACTION, DEFAULT_REFRACTION)),
            dispersion = prefs.getBoolean(KEY_DISPERSION, DEFAULT_DISPERSION),
            bgAlpha = normalizeBgAlpha(prefs.getInt(KEY_BG_ALPHA, DEFAULT_BG_ALPHA)),
            textColor = cleanColor(prefs.getString(KEY_TEXT_COLOR, DEFAULT_TEXT_COLOR)),
            sideMargin = normalizeSideMargin(prefs.getInt(KEY_SIDE_MARGIN, DEFAULT_SIDE_MARGIN)),
            verticalGap = normalizeVerticalGap(prefs.getInt(KEY_VERTICAL_GAP, DEFAULT_VERTICAL_GAP)),
            menuEnabled = prefs.getBoolean(KEY_MENU_ENABLE, DEFAULT_MENU_ENABLE),
            menuGlassEnabled = prefs.getBoolean(KEY_MENU_GLASS, DEFAULT_MENU_GLASS),
            menuCornerRadius = normalizeMenuCornerRadius(
                prefs.getInt(KEY_MENU_CORNER_RADIUS, DEFAULT_MENU_CORNER_RADIUS)
            ),
            menuBlurRadius = normalizeBlurRadius(
                prefs.getInt(KEY_MENU_BLUR_RADIUS, DEFAULT_MENU_BLUR_RADIUS)
            ),
            menuRefraction = normalizeRefraction(
                prefs.getInt(KEY_MENU_REFRACTION, DEFAULT_MENU_REFRACTION)
            ),
            menuDispersion = prefs.getBoolean(KEY_MENU_DISPERSION, DEFAULT_MENU_DISPERSION),
            menuBgAlpha = normalizeBgAlpha(
                prefs.getInt(KEY_MENU_BG_ALPHA, DEFAULT_MENU_BG_ALPHA)
            ),
            menuTextColor = cleanColor(prefs.getString(KEY_MENU_TEXT_COLOR, DEFAULT_MENU_TEXT_COLOR)),
            profileEnabled = prefs.getBoolean(KEY_PROFILE_ENABLE, DEFAULT_PROFILE_ENABLE),
            profileGlassEnabled = prefs.getBoolean(KEY_PROFILE_GLASS, DEFAULT_PROFILE_GLASS),
            profileBlurRadius = normalizeBlurRadius(
                prefs.getInt(KEY_PROFILE_BLUR_RADIUS, DEFAULT_PROFILE_BLUR_RADIUS)
            ),
            profileCornerRadius = normalizeCornerRadius(
                prefs.getInt(KEY_PROFILE_CORNER_RADIUS, DEFAULT_PROFILE_CORNER_RADIUS)
            ),
            profileSideMargin = normalizeProfileSideMargin(
                prefs.getInt(KEY_PROFILE_SIDE_MARGIN, DEFAULT_PROFILE_SIDE_MARGIN)
            ),
            profileVerticalPadding = normalizeProfileVerticalPadding(
                prefs.getInt(KEY_PROFILE_VERTICAL_PADDING, DEFAULT_PROFILE_VERTICAL_PADDING)
            ),
            profileBgAlpha = normalizeBgAlpha(
                prefs.getInt(KEY_PROFILE_BG_ALPHA, DEFAULT_PROFILE_BG_ALPHA)
            ),
            contactProfileEnabled = prefs.getBoolean(
                KEY_CONTACT_PROFILE_ENABLE,
                DEFAULT_CONTACT_PROFILE_ENABLE
            ),
            contactProfileGlassEnabled = prefs.getBoolean(
                KEY_CONTACT_PROFILE_GLASS,
                DEFAULT_CONTACT_PROFILE_GLASS
            ),
            contactProfileBlurRadius = normalizeBlurRadius(
                prefs.getInt(KEY_CONTACT_PROFILE_BLUR_RADIUS, DEFAULT_CONTACT_PROFILE_BLUR_RADIUS)
            ),
            contactProfileCornerRadius = normalizeCornerRadius(
                prefs.getInt(KEY_CONTACT_PROFILE_CORNER_RADIUS, DEFAULT_CONTACT_PROFILE_CORNER_RADIUS)
            ),
            contactProfileSideMargin = normalizeProfileSideMargin(
                prefs.getInt(KEY_CONTACT_PROFILE_SIDE_MARGIN, DEFAULT_CONTACT_PROFILE_SIDE_MARGIN)
            ),
            contactProfileVerticalPadding = normalizeProfileVerticalPadding(
                prefs.getInt(KEY_CONTACT_PROFILE_VERTICAL_PADDING, DEFAULT_CONTACT_PROFILE_VERTICAL_PADDING)
            ),
            contactProfileBgAlpha = normalizeBgAlpha(
                prefs.getInt(KEY_CONTACT_PROFILE_BG_ALPHA, DEFAULT_CONTACT_PROFILE_BG_ALPHA)
            )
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
            .putInt(KEY_SIDE_MARGIN, DEFAULT_SIDE_MARGIN)
            .putInt(KEY_VERTICAL_GAP, DEFAULT_VERTICAL_GAP)
            .apply()
    }

    fun resetMenuStyle(prefs: SharedPreferences) {
        prefs.edit()
            .putBoolean(KEY_MENU_GLASS, DEFAULT_MENU_GLASS)
            .putInt(KEY_MENU_CORNER_RADIUS, DEFAULT_MENU_CORNER_RADIUS)
            .putInt(KEY_MENU_BLUR_RADIUS, DEFAULT_MENU_BLUR_RADIUS)
            .putInt(KEY_MENU_REFRACTION, DEFAULT_MENU_REFRACTION)
            .putBoolean(KEY_MENU_DISPERSION, DEFAULT_MENU_DISPERSION)
            .putInt(KEY_MENU_BG_ALPHA, DEFAULT_MENU_BG_ALPHA)
            .putString(KEY_MENU_TEXT_COLOR, DEFAULT_MENU_TEXT_COLOR)
            .apply()
    }

    fun resetProfileStyle(prefs: SharedPreferences) {
        prefs.edit()
            .putBoolean(KEY_PROFILE_GLASS, DEFAULT_PROFILE_GLASS)
            .putInt(KEY_PROFILE_BLUR_RADIUS, DEFAULT_PROFILE_BLUR_RADIUS)
            .putInt(KEY_PROFILE_CORNER_RADIUS, DEFAULT_PROFILE_CORNER_RADIUS)
            .putInt(KEY_PROFILE_SIDE_MARGIN, DEFAULT_PROFILE_SIDE_MARGIN)
            .putInt(KEY_PROFILE_VERTICAL_PADDING, DEFAULT_PROFILE_VERTICAL_PADDING)
            .putInt(KEY_PROFILE_BG_ALPHA, DEFAULT_PROFILE_BG_ALPHA)
            .apply()
    }

    fun resetContactProfileStyle(prefs: SharedPreferences) {
        prefs.edit()
            .putBoolean(KEY_CONTACT_PROFILE_GLASS, DEFAULT_CONTACT_PROFILE_GLASS)
            .putInt(KEY_CONTACT_PROFILE_BLUR_RADIUS, DEFAULT_CONTACT_PROFILE_BLUR_RADIUS)
            .putInt(KEY_CONTACT_PROFILE_CORNER_RADIUS, DEFAULT_CONTACT_PROFILE_CORNER_RADIUS)
            .putInt(KEY_CONTACT_PROFILE_SIDE_MARGIN, DEFAULT_CONTACT_PROFILE_SIDE_MARGIN)
            .putInt(KEY_CONTACT_PROFILE_VERTICAL_PADDING, DEFAULT_CONTACT_PROFILE_VERTICAL_PADDING)
            .putInt(KEY_CONTACT_PROFILE_BG_ALPHA, DEFAULT_CONTACT_PROFILE_BG_ALPHA)
            .apply()
    }

    fun isContactProfilePreferenceKey(key: String?): Boolean =
        key == KEY_CONTACT_PROFILE_ENABLE ||
            key == KEY_CONTACT_PROFILE_GLASS ||
            key == KEY_CONTACT_PROFILE_BLUR_RADIUS ||
            key == KEY_CONTACT_PROFILE_CORNER_RADIUS ||
            key == KEY_CONTACT_PROFILE_SIDE_MARGIN ||
            key == KEY_CONTACT_PROFILE_VERTICAL_PADDING ||
            key == KEY_CONTACT_PROFILE_BG_ALPHA

    fun isListPreferenceKey(key: String?): Boolean =
        key == KEY_ENABLE ||
            key == KEY_GLASS ||
            key == KEY_CORNER_RADIUS ||
            key == KEY_BLUR_RADIUS ||
            key == KEY_REFRACTION ||
            key == KEY_DISPERSION ||
            key == KEY_BG_ALPHA ||
            key == KEY_TEXT_COLOR ||
            key == KEY_SIDE_MARGIN ||
            key == KEY_VERTICAL_GAP ||
            key == KEY_PROFILE_ENABLE ||
            key == KEY_PROFILE_GLASS ||
            key == KEY_PROFILE_BLUR_RADIUS ||
            key == KEY_PROFILE_CORNER_RADIUS ||
            key == KEY_PROFILE_SIDE_MARGIN ||
            key == KEY_PROFILE_VERTICAL_PADDING ||
            key == KEY_PROFILE_BG_ALPHA

    fun isMenuPreferenceKey(key: String?): Boolean =
        key == KEY_MENU_ENABLE ||
            key == KEY_MENU_GLASS ||
            key == KEY_MENU_CORNER_RADIUS ||
            key == KEY_MENU_BLUR_RADIUS ||
            key == KEY_MENU_REFRACTION ||
            key == KEY_MENU_DISPERSION ||
            key == KEY_MENU_BG_ALPHA ||
            key == KEY_MENU_TEXT_COLOR

    fun normalizeCornerRadius(value: Int): Int = value.coerceIn(MIN_CORNER_RADIUS, MAX_CORNER_RADIUS)
    fun normalizeMenuCornerRadius(value: Int): Int =
        value.coerceIn(MIN_MENU_CORNER_RADIUS, MAX_MENU_CORNER_RADIUS)
    fun normalizeBlurRadius(value: Int): Int = value.coerceIn(MIN_BLUR_RADIUS, MAX_BLUR_RADIUS)
    fun normalizeRefraction(value: Int): Int = value.coerceIn(MIN_REFRACTION, MAX_REFRACTION)
    fun normalizeBgAlpha(value: Int): Int = value.coerceIn(MIN_BG_ALPHA, MAX_BG_ALPHA)
    fun normalizeSideMargin(value: Int): Int = value.coerceIn(MIN_SIDE_MARGIN, MAX_SIDE_MARGIN)
    fun normalizeVerticalGap(value: Int): Int = value.coerceIn(MIN_VERTICAL_GAP, MAX_VERTICAL_GAP)
    fun normalizeProfileSideMargin(value: Int): Int =
        value.coerceIn(MIN_PROFILE_SIDE_MARGIN, MAX_PROFILE_SIDE_MARGIN)
    fun normalizeProfileVerticalPadding(value: Int): Int =
        value.coerceIn(MIN_PROFILE_VERTICAL_PADDING, MAX_PROFILE_VERTICAL_PADDING)
    fun cleanColor(raw: String?): String = FloatingChatFooterSettings.cleanMenuTextColor(raw)
    fun parseColorOrNull(raw: String?): Int? = FloatingChatFooterSettings.parseMenuTextColorOrNull(raw)
}
