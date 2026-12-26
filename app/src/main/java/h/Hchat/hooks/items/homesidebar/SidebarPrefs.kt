package h.Hchat.hooks.items.homesidebar

import android.content.Context
import android.content.SharedPreferences
import h.Hchat.preferences.HchatStorage

/**
 * 主页侧滑栏的宿主内配置存储。
 * SidebarStore/SidebarData/SidebarGold 没有 Context 参数，因此由功能安装时初始化一次。
 */
object SidebarPrefs {
    const val PREFS_NAME = "Hchat_home_sidebar"
    const val KEY_ENABLE = "enabled"
    const val DEFAULT_ENABLE = true

    @Volatile
    private var prefs: SharedPreferences? = null

    fun preferences(context: Context): SharedPreferences =
        HchatStorage.preferences(context.applicationContext ?: context, PREFS_NAME)

    fun init(context: Context) {
        if (prefs != null) return
        synchronized(this) {
            if (prefs == null) {
                prefs = preferences(context)
            }
        }
    }

    private fun current(): SharedPreferences? = prefs

    fun getBool(key: String, def: Boolean): Boolean =
        runCatching { current()?.getBoolean(key, def) ?: def }.getOrDefault(def)

    fun putBool(key: String, value: Boolean) {
        runCatching { current()?.edit()?.putBoolean(key, value)?.apply() }
    }

    fun getString(key: String, def: String?): String? =
        runCatching { current()?.getString(key, def) ?: def }.getOrDefault(def)

    fun putString(key: String, value: String) {
        runCatching { current()?.edit()?.putString(key, value)?.apply() }
    }

    fun getInt(key: String, def: Int): Int =
        runCatching { current()?.getInt(key, def) ?: def }.getOrDefault(def)

    fun putInt(key: String, value: Int) {
        runCatching { current()?.edit()?.putInt(key, value)?.apply() }
    }

    fun getLong(key: String, def: Long): Long =
        runCatching { current()?.getLong(key, def) ?: def }.getOrDefault(def)

    fun putLong(key: String, value: Long) {
        runCatching { current()?.edit()?.putLong(key, value)?.apply() }
    }
}
