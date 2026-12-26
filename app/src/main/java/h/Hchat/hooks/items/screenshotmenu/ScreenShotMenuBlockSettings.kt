package h.Hchat.hooks.items.screenshotmenu

import android.content.Context
import android.content.SharedPreferences
import h.Hchat.preferences.HchatStorage

object ScreenShotMenuBlockSettings {
    const val PREFS_NAME = "Hchat_screenshot_menu_block"
    const val KEY_ENABLE = "screenshot_menu_block_enable"
    const val DEFAULT_ENABLE = true

    fun preferences(context: Context): SharedPreferences =
        HchatStorage.preferences(context.applicationContext ?: context, PREFS_NAME)
}
