import h.Hchat.hooks.core.HookRegistry
import h.Hchat.hooks.core.MethodHook
import h.Hchat.utils.HLog
import io.github.libxposed.api.XposedInterface
import java.lang.reflect.Executable
import java.util.concurrent.CancellationException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

private class Handle(
    private val method: Executable,
    private val slot: String?,
    val callback: XposedInterface.Hooker
) : XposedInterface.HookHandle {
    var active = true
    var fail = false
    var replaced = false
    override fun getId() = slot
    override fun getExecutable() = method
    override fun replaceHook(hooker: XposedInterface.Hooker): Handle {
        check(active && !fail)
        replaced = true
        active = false
        return Handle(method, slot, hooker)
    }
    override fun unhook() {
        if (fail) error("simulated framework failure")
        active = false
    }
}

private class Framework : XposedInterface {
    val failures = mutableListOf<Throwable>()
    var priority: Int? = null
    var failAfter: Int? = null
    var lastHandle: Handle? = null
    lateinit var lastHooker: XposedInterface.Hooker

    override fun log(priority: Int, tag: String, message: String, error: Throwable) {
        failures.add(error)
    }

    override fun hook(method: Executable) = object : XposedInterface.HookBuilder {
        private var mode: XposedInterface.ExceptionMode? = null
        private var id: String? = null
        override fun setId(value: String) = apply { id = value }
        override fun setPriority(value: Int) = apply { priority = value }
        override fun setExceptionMode(value: XposedInterface.ExceptionMode) = apply { mode = value }
        override fun intercept(hooker: XposedInterface.Hooker): Handle {
            check(mode == if (id == null) XposedInterface.ExceptionMode.PASSTHROUGH else XposedInterface.ExceptionMode.PROTECTIVE)
            if (hooker is MethodHook) check(priority == hooker.priority)
            lastHooker = hooker
            failAfter?.let { remaining ->
                if (remaining == 0) error("simulated installation failure")
                failAfter = remaining - 1
            }
            return Handle(method, id, hooker).also { lastHandle = it }
        }
    }
}

private val target = String::class.java.getMethod("substring", Int::class.javaPrimitiveType)

private class Call(private val next: (Int) -> Any?) : XposedInterface.Chain {
    var calls = 0
    override fun getExecutable() = target
    override fun getThisObject() = "abcd"
    override fun getArgs() = listOf<Any>(1)
    override fun proceed(): Any? = proceed(args.toTypedArray())
    override fun proceed(args: Array<out Any?>): Any? {
        check(++calls == 1)
        return next(args.single() as Int)
    }
}

private fun verifyChain(framework: Framework) {
    val modified = object : MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            check(param.method == target && param.thisObject == "abcd")
            check(param.getObjectExtra("index") == null)
            param.setObjectExtra("index", param.args[0])
            param.args[0] = 2
        }
        override fun afterHookedMethod(param: MethodHookParam) {
            check(!param.hasThrowable() && param.getObjectExtra("index") == 1)
            param.result = "[${param.result}]"
        }
    }
    repeat(2) {
        val call = Call { "abcd".substring(it) }
        check(modified.intercept(call) == "[cd]" && call.calls == 1)
    }
    val skipped = Call { error("unexpected proceed") }
    val early = object : MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) { param.result = null }
        override fun afterHookedMethod(param: MethodHookParam) { param.result = "short" }
    }
    check(early.intercept(skipped) == "short" && skipped.calls == 0)
    val original = IllegalArgumentException("original")
    val replacement = IllegalStateException("replacement")
    val recover = object : MethodHook() {
        override fun afterHookedMethod(param: MethodHookParam) {
            check(param.throwable === original && param.hasThrowable())
            param.result = "recovered"
        }
    }
    check(recover.intercept(Call { throw original }) == "recovered")
    val reject = object : MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) { param.throwable = replacement }
    }
    check(runCatching { reject.intercept(skipped) }.exceptionOrNull() === replacement && skipped.calls == 0)
    check(framework.failures.isEmpty())
    val broken = object : MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            param.result = "ignored"
            throw replacement
        }
        override fun afterHookedMethod(param: MethodHookParam) {
            param.result = "ignored"
            throw replacement
        }
    }
    check(broken.intercept(Call { "original" }) == "original")
    check(runCatching { broken.intercept(Call { throw original }) }.exceptionOrNull() === original)
    check(framework.failures == List(4) { replacement })
}

private fun verifyHotReload(registry: HookRegistry, framework: Framework, blocked: Boolean) {
    check(!registry.allowsHotReload())
    check(registry.retireForHotReload { error("not enabled") } != null)
    registry.enableHotReload()
    check(registry.allowsHotReload())
    val generation = registry.installationGeneration()
    val callback = object : MethodHook(XposedInterface.PRIORITY_HIGHEST) {
        override fun beforeHookedMethod(param: MethodHookParam) { param.args[0] = 2 }
    }
    val handle = registry.hook(target, callback) as Handle
    val snapshot = framework.lastHooker
    check(framework.priority == XposedInterface.PRIORITY_HIGHEST)
    if (blocked) {
        registry.preventHotReload("worker started")
        registry.preventHotReload("another worker")
        check(!registry.allowsHotReload())
        check(registry.retireForHotReload { error("worker active") } == "worker started")
        check(registry.isInstallationGenerationActive(generation) && handle.active)
        check(snapshot.intercept(Call { it }) == 2)
        return
    }
    val entered = CountDownLatch(1)
    val resume = CountDownLatch(1)
    val pending = FutureTask {
        snapshot.intercept(Call { index ->
            entered.countDown()
            check(resume.await(5, TimeUnit.SECONDS))
            index
        })
    }
    Thread(pending).start()
    try {
        check(entered.await(5, TimeUnit.SECONDS))
        check(registry.retireForHotReload { error("in-flight call") } != null)
    } finally {
        resume.countDown()
    }
    check(pending.get(5, TimeUnit.SECONDS) == 2)
    check(registry.retireForHotReload { false } != null)
    check(runCatching { registry.retireForHotReload { error("state rejected") } }.isFailure)
    check(registry.isInstallationGenerationActive(generation) && registry.size() == 1)
    check(snapshot.intercept(Call { it }) == 2)
    val failure = IllegalStateException("original failed")
    check(runCatching { snapshot.intercept(Call { throw failure }) }.exceptionOrNull() === failure)
    check(registry.retireForHotReload { true } == null)
    check(!registry.allowsHotReload())
    check(registry.size() == 0 && !registry.isInstallationGenerationActive(generation))
    check(!registry.isInstallationGenerationActive(registry.installationGeneration()))
    check(registry.retireForHotReload { error("already retired") } != null)
    check(runCatching { registry.hook(target, callback) }.exceptionOrNull() is CancellationException)
    check(snapshot.intercept(Call { it }) == 1)
    check(handle.active)
    handle.unhook()
}

private fun verifyNamed(registry: HookRegistry, fail: Boolean) {
    registry.enableHotReload()
    val original = registry.intercept(target, "first") { it.proceed() } as Handle
    val replaced = registry.intercept(target, "first") { 2 } as Handle
    check(!original.active && original.replaced && registry.size() == 1)
    original.unhook()
    check(replaced.active && replaced.callback.intercept(Call { error("unexpected proceed") }) == 2)
    replaced.fail = true
    check(runCatching { registry.intercept(target, "first") { 3 } }.isFailure)
    check(replaced.active && registry.size() == 1)
    replaced.fail = false
    val sibling = registry.intercept(target, "second") { it.proceed() } as Handle
    val other = registry.intercept(String::class.java.getMethod("length"), "first") { it.proceed() } as Handle
    check(registry.size() == 3 && sibling.id != replaced.id && other.id == replaced.id)
    val low = registry.intercept(target, "first", XposedInterface.PRIORITY_LOWEST) { it.proceed() } as Handle
    check(low.id != replaced.id && replaced.active && registry.size() == 4)
    registry.unhook(low)
    check(!low.active && replaced.active && registry.size() == 3)
    registry.unhookAll()
    check(!other.active && !sibling.active && !replaced.active)
    val retained = Handle(target, original.id, original.callback)
    val obsolete = Handle(target, sibling.id, sibling.callback)
    val legacy = Handle(target, null, original.callback)
    var restored: Handle? = null
    obsolete.fail = fail
    val result = runCatching {
        registry.restoreHooks(listOf(retained, obsolete, legacy), {}) {
            check(!legacy.active && retained.active)
            restored = registry.intercept(target, "first") { it.proceed() } as Handle
            true
        }
    }
    check(retained.replaced && !obsolete.replaced)
    if (fail) {
        check(result.isFailure && !registry.allowsHotReload())
        check(registry.size() == 0 && restored?.active == false)
    } else {
        check(result.getOrThrow() && restored?.active == true && !obsolete.active)
        check(registry.size() == 1 && registry.retireForHotReload { true } == null)
        check(restored.callback.intercept(Call { it }) == 1)
        check(runCatching { registry.intercept(target, "first") { 3 } }.exceptionOrNull() is CancellationException)
    }
    println("PASS: named hooks, atomic handoff, independent slots, cleanup failure=$fail")
}

fun main(args: Array<String>) {
    val registry = HookRegistry.get()
    val framework = Framework()
    registry.bind(framework)
    HLog.bind(framework)
    if (args.singleOrNull() == "preflight") {
        val named = Handle(target, "hchat.chain.v1.50.test") { it.proceed() }
        val legacy = Handle(target, null) { it.proceed() }
        val failure = IllegalStateException("storage unavailable")
        val result = runCatching {
            registry.restoreHooks(listOf(named, legacy), { throw failure }) { error("unexpected restore") }
        }
        check(result.exceptionOrNull() === failure && !named.active && !legacy.active)
        println("PASS: setup failure releases old hooks")
        return
    }
    if (args.singleOrNull() in listOf("named", "failed")) {
        verifyNamed(registry, args.single() == "failed")
        return
    }
    if (args.singleOrNull() == "blocked") {
        verifyHotReload(registry, framework, blocked = true)
        println("PASS: API 102 worker veto keeps active hooks")
        return
    }
    verifyChain(framework)
    val method = String::class.java.getMethod("length")
    val callback = object : MethodHook() {}
    val permanent = registry.hook(method, object : MethodHook(XposedInterface.PRIORITY_HIGHEST) {}) as Handle
    check(framework.priority == XposedInterface.PRIORITY_HIGHEST)
    framework.failAfter = 1
    check(runCatching { registry.hookAllMethods(String::class.java, "substring", callback) }.isFailure)
    check(registry.size() == 1 && framework.lastHandle?.active == false)
    framework.failAfter = null
    val constructors = registry.hookAllConstructors(String::class.java, callback)
    check(constructors.size == String::class.java.declaredConstructors.size)
    constructors.forEach(registry::unhook)
    check(registry.size() == 1 && permanent.active)
    repeat(1_000) {
        val first = registry.hook(method, callback) as Handle
        val second = registry.hook(method, callback) as Handle
        check(framework.priority == XposedInterface.PRIORITY_DEFAULT)
        check(registry.size() == 3)
        registry.unhook(first)
        registry.unhook(second)
        check(!first.active && !second.active)
        check(registry.size() == 1) { "Unloaded plugin retained by global registry" }
        check(permanent.active) { "Unrelated hook removed" }
    }
    registry.unhook(null)
    val failing = registry.hook(method, callback) as Handle
    failing.fail = true
    check(runCatching { registry.unhook(failing) }.isFailure)
    check(registry.size() == 2) { "Failed unhook lost the handle needed to retry" }
    failing.fail = false
    registry.unhook(failing)
    registry.unhook(failing)
    check(registry.size() == 1)
    registry.withInstallationGeneration(registry.installationGeneration()) {
        registry.unhookAll()
        check(runCatching { registry.hook(method, callback) }.exceptionOrNull() is CancellationException)
    }
    check(registry.size() == 0 && !permanent.active)
    verifyHotReload(registry, framework, blocked = false)
    println("PASS: API 102 in-flight veto, failed release, retirement and stale chain passthrough")
    println("PASS: API 102 chain, priority, rollback, generation, 1000 reload cycles and failed-unhook retry")
}
