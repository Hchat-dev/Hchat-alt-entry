package h.Hchat.hooks.core

import android.content.Context
import io.github.libxposed.api.XposedInterface.HookHandle
import java.lang.reflect.Method

class FeatureContext {
    fun hostClassLoader() = javaClass.classLoader!!
    fun hostContext() = Context()
}
open class MethodHook {
    open fun afterHookedMethod(param: MethodHookParam) = Unit
    class MethodHookParam(val thisObject: Any, var result: Any?, val throwable: Throwable? = null) {
        fun hasThrowable() = throwable != null
    }
}
class HookRegistry private constructor() {
    private inner class Registration(val method: Method, val callback: MethodHook) : HookHandle {
        override fun unhook() {
            if (hooks[method]?.remove(this) == true) unhooks++
        }
    }
    private val hooks = linkedMapOf<Method, MutableList<Registration>>()
    var failOn: String? = null
    var unhooks = 0
        private set
    val count get() = hooks.values.sumOf { it.size }
    fun hook(method: Method, callback: MethodHook): HookHandle {
        if (method.name == failOn) error("Simulated hook failure: ${method.name}")
        return Registration(method, callback).also { hooks.getOrPut(method) { arrayListOf() }.add(it) }
    }
    fun unhook(hook: HookHandle) = hook.unhook()
    fun invoke(owner: Any, method: Method): Any? {
        val result = method.invoke(owner)
        val param = MethodHook.MethodHookParam(owner, result)
        hooks[method]?.toList()?.forEach { it.callback.afterHookedMethod(param) }
        return param.result
    }
    fun dispatch(owner: Any, method: Method, result: Any?, error: Throwable? = null) {
        val param = MethodHook.MethodHookParam(owner, result, error)
        hooks[method]?.toList()?.forEach { it.callback.afterHookedMethod(param) }
    }
    fun reset() { hooks.clear(); failOn = null; unhooks = 0 }
    companion object { private val registry = HookRegistry(); fun get() = registry }
}
