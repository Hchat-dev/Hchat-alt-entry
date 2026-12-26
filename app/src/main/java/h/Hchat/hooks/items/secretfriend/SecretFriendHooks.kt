package h.Hchat.hooks.items.secretfriend

import de.robv.android.xposed.XC_MethodHook
import h.Hchat.hooks.core.HookRegistry
import h.Hchat.utils.KavaReflector
import java.lang.reflect.Method

internal object SecretFriendHooks {
    fun loadClass(classLoader: ClassLoader?, vararg names: String): Class<*>? {
        if (classLoader == null) return null
        for (name in names) {
            val type = KavaReflector.loadClass(name, classLoader)
            if (type != null) return type
        }
        return null
    }

    fun hook(method: Method?, callback: XC_MethodHook): Boolean {
        if (method == null) return false
        return runCatching {
            HookRegistry.get().hook(method, callback)
            true
        }.getOrDefault(false)
    }

    fun hookAll(owner: Class<*>, name: String, callback: XC_MethodHook): Int {
        var count = 0
        val seen = HashSet<Method>()
        var current: Class<*>? = owner
        while (current != null && current != Any::class.java) {
            for (method in current.declaredMethods) {
                if (method.name != name || !seen.add(method)) continue
                if (hook(method, callback)) count++
            }
            current = current.superclass
        }
        return count
    }
}
