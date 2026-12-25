package h.Hchat.hooks.core

open class MethodHook(priority: Int) {
    open fun beforeHookedMethod(param: MethodHookParam) {}
    class MethodHookParam { var args: Array<Any?>? = null; var result: Any? = null }
}
