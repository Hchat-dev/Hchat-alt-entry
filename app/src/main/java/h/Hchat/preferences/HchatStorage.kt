package h.Hchat.preferences

import android.content.Context
import android.content.SharedPreferences
import h.Hchat.utils.HLog
import io.fastkv.FastKV
import io.fastkv.FastKVConfig
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

object HchatStorage {
    private const val TAG = "[Hchat:Storage]"
    private const val DIR_NAME = "Hchat"
    private val cache = ConcurrentHashMap<String, SharedPreferences>()
    private var reloadExecutor: ThreadPoolExecutor? = null
    @Volatile private var retired = false

    fun enableHotReload(): Boolean {
        if (cache.isNotEmpty() || reloadExecutor != null ||
            FastKVConfig::class.java.classLoader !== HchatStorage::class.java.classLoader
        ) return false
        val executor = ThreadPoolExecutor(0, Int.MAX_VALUE, 2, TimeUnit.SECONDS, SynchronousQueue())
        FastKVConfig.setExecutor(executor)
        reloadExecutor = executor
        return true
    }

    fun closeForHotReload(): Boolean {
        val executor = reloadExecutor ?: return false
        retired = true
        val entries = cache.entries.toList()
        cache.clear()
        for ((_, prefs) in entries) {
            runCatching { (prefs as FastKV).close() }
                .onFailure { HLog.e("$TAG 热重载关闭配置失败: ${it.message}", it) }
        }
        executor.shutdown()
        val terminated = runCatching { executor.awaitTermination(1500, TimeUnit.MILLISECONDS) }.getOrDefault(false)
        if (!terminated) executor.shutdownNow()
        reloadExecutor = null
        return true
    }

    @JvmStatic
    fun preferences(context: Context, name: String): SharedPreferences {
        if (retired) return RETIRED_PREFS
        val appContext = context.applicationContext ?: context
        val cacheKey = cacheKey(appContext, name)
        cache[cacheKey]?.let { return it }

        val created = create(appContext, name)
        if (retired) {
            runCatching { (created as FastKV).close() }
            return RETIRED_PREFS
        }
        val existing = cache.putIfAbsent(cacheKey, created)
        return existing ?: created
    }

    private object RETIRED_PREFS : SharedPreferences {
        private val noopEditor = object : SharedPreferences.Editor {
            override fun putString(key: String?, value: String?) = this
            override fun putStringSet(key: String?, values: MutableSet<String>?) = this
            override fun putInt(key: String?, value: Int) = this
            override fun putLong(key: String?, value: Long) = this
            override fun putFloat(key: String?, value: Float) = this
            override fun putBoolean(key: String?, value: Boolean) = this
            override fun remove(key: String?) = this
            override fun clear() = this
            override fun commit() = false
            override fun apply() {}
        }
        override fun getAll(): MutableMap<String, *> = mutableMapOf<String, Any>()
        override fun getString(key: String?, defValue: String?) = defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?) = defValues
        override fun getInt(key: String?, defValue: Int) = defValue
        override fun getLong(key: String?, defValue: Long) = defValue
        override fun getFloat(key: String?, defValue: Float) = defValue
        override fun getBoolean(key: String?, defValue: Boolean) = defValue
        override fun contains(key: String?) = false
        override fun edit(): SharedPreferences.Editor = noopEditor
        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) {}
    }

    @JvmStatic
    fun reopenIfFilesMissing(context: Context, name: String): SharedPreferences {
        if (retired) return RETIRED_PREFS
        val appContext = context.applicationContext ?: context
        val dir = storageDir(appContext)
        if (hasBackingFile(dir, name)) return preferences(appContext, name)

        val cacheKey = cacheKey(appContext, name)
        synchronized(cache) {
            if (retired) return RETIRED_PREFS
            if (hasBackingFile(dir, name)) return preferences(appContext, name)
            val stale = cache.remove(cacheKey)
            if (stale is FastKV) {
                runCatching { stale.close() }
                    .onFailure { HLog.e("$TAG 关闭失效配置失败: $name ${it.message}", it) }
            }
            return create(appContext, name).also { cache[cacheKey] = it }
        }
    }

    private fun create(context: Context, name: String): SharedPreferences {
        val dir = storageDir(context)
        return FastKV.Builder(dir.absolutePath, name).build()
    }

    private fun cacheKey(context: Context, name: String): String = "${context.packageName}:$name"

    private fun hasBackingFile(dir: File, name: String): Boolean {
        return FAST_KV_SUFFIXES.any { suffix -> File(dir, name + suffix).isFile }
    }

    @JvmStatic
    fun storageDir(context: Context): File {
        val base = try {
            context.dataDir
        } catch (_: Throwable) {
            context.filesDir
        }
        val dir = File(base, DIR_NAME)
        if (!dir.isDirectory && !dir.mkdirs()) {
            HLog.e("$TAG 创建目录失败: ${dir.absolutePath}")
        }
        return dir
    }

    private val FAST_KV_SUFFIXES = arrayOf(".kva", ".kvb", ".kvc")
}
