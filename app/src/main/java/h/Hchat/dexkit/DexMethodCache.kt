package h.Hchat.dexkit

import android.content.Context
import android.content.SharedPreferences
import h.Hchat.dexkit.DexCacheStats.Outcome
import h.Hchat.hooks.api.runtime.WeChatVersionApi
import h.Hchat.preferences.HchatStorage
import org.luckypray.dexkit.wrap.DexMethod
import java.lang.reflect.Constructor
import java.lang.reflect.Method

object DexMethodCache {
    private const val CACHE_KEY = "cache.key"
    private val stats = DexCacheStats()

    fun statsSummary(): String = stats.summary()

    fun resetStats() = stats.reset()

    fun prefs(context: Context, name: String): SharedPreferences {
        return HchatStorage.preferences(context, name)
    }

    fun runtimeKey(context: Context, classLoader: ClassLoader): String {
        return WeChatVersionApi.buildCacheKey(context, classLoader)
    }

    fun load(
        prefs: SharedPreferences,
        runtimeKey: String,
        classLoader: ClassLoader,
        name: String
    ): Method? {
        return read(prefs, runtimeKey, name) { descriptor ->
            runCatching { DexMethod(descriptor).getMethodInstance(classLoader) }.getOrNull()
        }
    }

    /**
     * Reuses a descriptor located in another process of the same WeChat runtime.
     * The final cache-key segment is the process ClassLoader fingerprint; every
     * package, version, APK and Tinker segment before it must still match. The
     * descriptor is resolved again against the current process ClassLoader.
     */
    fun loadCrossProcess(
        prefs: SharedPreferences,
        runtimeKey: String,
        classLoader: ClassLoader,
        name: String
    ): Method? {
        return read(prefs, runtimeKey, name, crossProcess = true) { descriptor ->
            runCatching { DexMethod(descriptor).getMethodInstance(classLoader) }.getOrNull()
        }
    }

    fun save(
        prefs: SharedPreferences,
        runtimeKey: String,
        name: String,
        method: Method?
    ) {
        if (runtimeKey.isBlank() || method == null) return
        runCatching {
            val editor = prefs.edit()
            if (!sameRuntime(prefs.getString(CACHE_KEY, ""), runtimeKey)) {
                editor.clear()
            }
            editor
                .putString(CACHE_KEY, runtimeKey)
                .putString(name, method.toDexDescriptor())
                .apply()
        }
    }

    fun loadConstructor(
        prefs: SharedPreferences,
        runtimeKey: String,
        classLoader: ClassLoader,
        name: String
    ): Constructor<*>? {
        return read(prefs, runtimeKey, name) { descriptor ->
            runCatching { DexMethod(descriptor).getConstructorInstance(classLoader) }.getOrNull()
        }
    }

    fun saveConstructor(
        prefs: SharedPreferences,
        runtimeKey: String,
        name: String,
        constructor: Constructor<*>?
    ) {
        if (runtimeKey.isBlank() || constructor == null) return
        runCatching {
            val editor = prefs.edit()
            if (!sameRuntime(prefs.getString(CACHE_KEY, ""), runtimeKey)) {
                editor.clear()
            }
            editor
                .putString(CACHE_KEY, runtimeKey)
                .putString(name, constructor.toDexDescriptor())
                .apply()
        }
    }

    fun loadList(
        prefs: SharedPreferences,
        runtimeKey: String,
        classLoader: ClassLoader,
        name: String
    ): List<Method> {
        return read(prefs, runtimeKey, name) { descriptors ->
            resolveMethods(descriptors, classLoader)
        }.orEmpty()
    }

    fun loadListCrossProcess(
        prefs: SharedPreferences,
        runtimeKey: String,
        classLoader: ClassLoader,
        name: String
    ): List<Method> {
        return read(prefs, runtimeKey, name, crossProcess = true) { descriptors ->
            resolveMethods(descriptors, classLoader)
        }.orEmpty()
    }

    private fun resolveMethods(descriptors: String, classLoader: ClassLoader): List<Method> {
        return descriptors
            .split('\n')
            .mapNotNull { descriptor ->
                descriptor.takeIf { it.isNotBlank() }?.let {
                    runCatching { DexMethod(it).getMethodInstance(classLoader) }.getOrNull()
                }
            }
    }

    fun saveList(
        prefs: SharedPreferences,
        runtimeKey: String,
        name: String,
        methods: List<Method>
    ) {
        if (runtimeKey.isBlank() || methods.isEmpty()) return
        runCatching {
            val editor = prefs.edit()
            if (!sameRuntime(prefs.getString(CACHE_KEY, ""), runtimeKey)) {
                editor.clear()
            }
            editor
                .putString(CACHE_KEY, runtimeKey)
                .putString(name, methods.distinctBy { it.toGenericString() }.joinToString("\n") { it.toDexDescriptor() })
                .apply()
        }
    }

    fun clear(
        prefs: SharedPreferences,
        runtimeKey: String,
        name: String
    ) {
        runCatching {
            val editor = prefs.edit()
            if (!sameRuntime(prefs.getString(CACHE_KEY, ""), runtimeKey)) {
                editor.clear().putString(CACHE_KEY, runtimeKey)
            }
            editor.remove(name).apply()
        }
    }

    private fun Method.toDexDescriptor(): String {
        return buildString {
            append('L')
            append(declaringClass.name.replace('.', '/'))
            append(";->")
            append(name)
            append('(')
            parameterTypes.forEach { append(it.toDexType()) }
            append(')')
            append(returnType.toDexType())
        }
    }

    private fun Constructor<*>.toDexDescriptor(): String {
        return buildString {
            append('L')
            append(declaringClass.name.replace('.', '/'))
            append(";-><init>(")
            parameterTypes.forEach { append(it.toDexType()) }
            append(")V")
        }
    }

    private fun Class<*>.toDexType(): String {
        if (isPrimitive) {
            return when (this) {
                java.lang.Void.TYPE -> "V"
                java.lang.Boolean.TYPE -> "Z"
                java.lang.Byte.TYPE -> "B"
                java.lang.Character.TYPE -> "C"
                java.lang.Short.TYPE -> "S"
                java.lang.Integer.TYPE -> "I"
                java.lang.Long.TYPE -> "J"
                java.lang.Float.TYPE -> "F"
                java.lang.Double.TYPE -> "D"
                else -> "V"
            }
        }
        if (isArray) return name.replace('.', '/')
        return "L${name.replace('.', '/')};"
    }

    private inline fun <T> read(
        prefs: SharedPreferences,
        runtimeKey: String,
        name: String,
        crossProcess: Boolean = false,
        resolve: (String) -> T?
    ): T? {
        var outcome = Outcome.READ_ERROR
        try {
            if (runtimeKey.isBlank()) {
                outcome = Outcome.NO_RUNTIME_KEY
                return null
            }
            val cachedKey = prefs.getString(CACHE_KEY, "").orEmpty()
            val matches = if (crossProcess) {
                sameRuntimeAcrossProcesses(cachedKey, runtimeKey)
            } else {
                sameRuntime(cachedKey, runtimeKey)
            }
            val canRead = matches || (!crossProcess && updateRuntimeKey(prefs, runtimeKey))
            val descriptor = if (canRead) prefs.getString(name, "") else null
            if (descriptor.isNullOrBlank()) {
                outcome = when {
                    !canRead && !crossProcess -> Outcome.KEY_UPDATE_FAILED
                    cachedKey.isBlank() -> Outcome.NO_CACHED_KEY
                    !matches -> Outcome.RUNTIME_MISMATCH
                    else -> Outcome.NO_DESCRIPTOR
                }
                return null
            }
            val result = resolve(descriptor)
            outcome = if (result == null || (result is List<*> && result.isEmpty())) {
                Outcome.RESOLUTION_FAILED
            } else {
                Outcome.HIT
            }
            return result
        } finally {
            stats.record(outcome)
        }
    }

    private fun updateRuntimeKey(prefs: SharedPreferences, runtimeKey: String): Boolean {
        val updated = runCatching {
            prefs.edit()
                .clear()
                .putString(CACHE_KEY, runtimeKey)
                .commit()
        }.getOrDefault(false)
        return updated && prefs.getString(CACHE_KEY, "") == runtimeKey
    }

    private fun sameRuntimeAcrossProcesses(cachedRuntimeKey: String, runtimeKey: String): Boolean {
        if (cachedRuntimeKey.isBlank() || runtimeKey.isBlank()) return false
        return DexCacheIdentity.sameRuntime(cachedRuntimeKey, runtimeKey)
    }

    private fun sameRuntime(cachedRuntimeKey: String?, runtimeKey: String): Boolean =
        DexCacheIdentity.sameRuntime(cachedRuntimeKey, runtimeKey)
}
