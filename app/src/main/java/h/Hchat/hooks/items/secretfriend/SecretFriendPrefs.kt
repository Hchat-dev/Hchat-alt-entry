package h.Hchat.hooks.items.secretfriend

import android.content.Context
import android.content.SharedPreferences
import h.Hchat.preferences.HchatStorage

/** 密友功能在宿主内的配置存储；主进程与 :push 进程共享同一份 SP。 */
object SecretFriendPrefs {
    const val PREFS_NAME = "Hchat_secret_friend"

    @Volatile
    private var prefs: SharedPreferences? = null

    fun preferences(context: Context): SharedPreferences =
        HchatStorage.preferences(context.applicationContext ?: context, PREFS_NAME)

    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs == null) prefs = preferences(context)
        }
    }

    fun getBool(key: String, def: Boolean): Boolean =
        runCatching { prefs?.getBoolean(key, def) ?: def }.getOrDefault(def)

    fun putBool(key: String, value: Boolean) {
        runCatching { prefs?.edit()?.putBoolean(key, value)?.apply() }
    }

    fun getString(key: String, def: String?): String? =
        runCatching { prefs?.getString(key, def) ?: def }.getOrDefault(def)

    fun putString(key: String, value: String) {
        runCatching { prefs?.edit()?.putString(key, value)?.apply() }
    }

    fun getInt(key: String, def: Int): Int =
        runCatching { prefs?.getInt(key, def) ?: def }.getOrDefault(def)

    fun putInt(key: String, value: Int) {
        runCatching { prefs?.edit()?.putInt(key, value)?.apply() }
    }
}
