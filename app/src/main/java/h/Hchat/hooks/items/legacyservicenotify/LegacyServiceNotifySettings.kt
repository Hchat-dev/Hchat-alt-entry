package h.Hchat.hooks.items.legacyservicenotify

import android.content.Context
import android.content.SharedPreferences
import h.Hchat.preferences.HchatStorage

object LegacyServiceNotifySettings {
    const val PREFS_NAME = "Hchat_legacy_service_notify_config"
    const val KEY_ENABLE = "legacy_service_notify_enable"
    const val DEFAULT_ENABLE = true

    fun preferences(context: Context): SharedPreferences =
        HchatStorage.preferences(context, PREFS_NAME)
}
