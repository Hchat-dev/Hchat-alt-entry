package h.Hchat.hooks.core

import h.Hchat.utils.KavaReflector
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.HookHandle
import java.lang.reflect.Executable
import java.lang.reflect.Member
import java.lang.reflect.Modifier
import java.util.IdentityHashMap
import java.util.concurrent.CancellationException
import java.util.function.BooleanSupplier

/**
 * 统一保存 Xposed hook 句柄，便于防御性卸载。
 */
class HookRegistry private constructor() {
    private val lock = Any()
    private val unhooks = IdentityHashMap<HookHandle, HookMonitor>()
    private val owner = ThreadLocal<String>()
    private var replacements = 0
    private val registrationFailures = LinkedHashMap<String, String>()
    private data class Slot(val target: Executable, val id: String)
    private val named = HashMap<Slot, HookHandle>()
    private val previous = HashMap<Slot, HookHandle>()
    private lateinit var framework: XposedInterface
    private val installationLease = ThreadLocal<Long>()
    @Volatile private var generation = 0L
    @Volatile private var retired = false
    private var reloadEnabled = false
    private var activeCalls = 0
    private var reloadBlocker: String? = null

    internal fun currentOwner(): String? = owner.get()

    internal fun <T> withOwner(id: String, action: () -> T): T {
        val outer = owner.get()
        owner.set(id)
        return try { action() } finally {
            if (outer == null) owner.remove() else owner.set(outer)
        }
    }

    internal fun hooks(): List<HookInfo> = synchronized(lock) {
        unhooks.map { (handle, monitor) ->
            val target = handle.executable
            monitor.snapshot("${target.declaringClass.simpleName}.${target.name}(${target.parameterCount})")
        }
    }

    internal fun replacements(): Int = synchronized(lock) { replacements }

    internal fun failures(): List<String> = synchronized(lock) { registrationFailures.values.toList() }

    private inline fun register(method: Executable, monitor: HookMonitor, action: () -> HookHandle): HookHandle {
        return try {
            action().also { unhooks[it] = monitor }
        } catch (error: Throwable) {
            val name = monitor.owner
            if (name !in registrationFailures && registrationFailures.size >= 32) {
                registrationFailures.remove(registrationFailures.keys.first())
            }
            registrationFailures[name] = "$name · ${method.name} · ${error.javaClass.simpleName}"
            throw error
        }
    }

    internal fun hasOwner(id: String): Boolean = synchronized(lock) { unhooks.values.any { it.owner == id } }

    internal fun unhookOwner(id: String): Boolean = synchronized(lock) {
        val handles = unhooks.entries.filter { it.value.owner == id }.map { it.key }
        var complete = true
        for (handle in handles) {
            try {
                unhook(handle)
            } catch (error: Throwable) {
                complete = false
                h.Hchat.utils.HLog.e("[Hchat:Hook] 解除失败: $id", error)
            }
        }
        complete
    }

    fun installationGeneration(): Long = installationLease.get() ?: generation

    fun isInstallationGenerationActive(generation: Long): Boolean = !retired && this.generation == generation

    fun <T> withInstallationGeneration(generation: Long, action: () -> T): T {
        val previous = installationLease.get()
        if (!isInstallationGenerationActive(generation) || previous != null && previous != generation) {
            throw CancellationException("安装代次已失效")
        }
        installationLease.set(generation)
        try { return action() }
        finally {
            if (previous == null) installationLease.remove() else installationLease.set(previous)
        }
    }

    fun bind(framework: XposedInterface) = synchronized(lock) {
        this.framework = framework
    }

    fun enableHotReload() = synchronized(lock) {
        check(!reloadEnabled && !retired && unhooks.isEmpty())
        reloadEnabled = true
    }

    fun preventHotReload(reason: String) = synchronized(lock) {
        if (reloadEnabled && reloadBlocker == null) reloadBlocker = reason
    }

    fun allowsHotReload(): Boolean = synchronized(lock) {
        reloadEnabled && !retired && reloadBlocker == null
    }

    fun retireForHotReload(release: BooleanSupplier): String? = synchronized(lock) {
        if (!reloadEnabled) return "当前进程不支持热重载"
        if (retired) return "旧代已退出"
        reloadBlocker?.let { return it }
        if (activeCalls != 0) return "Hook 回调正在执行"
        if (!release.asBoolean) return "配置存储尚未空闲"
        retired = true
        generation++
        unhooks.clear()
        named.clear()
        null
    }

    private fun guarded(callback: XposedInterface.Hooker) = XposedInterface.Hooker { chain ->
        val entered = synchronized(lock) {
            if (!retired) activeCalls++
            !retired
        }
        if (!entered) return@Hooker chain.proceed()
        try {
            callback.intercept(chain)
        } finally {
            synchronized(lock) { activeCalls-- }
        }
    }

    fun restoreHooks(handles: List<HookHandle>, prepare: Runnable, restore: BooleanSupplier): Boolean {
        try {
            prepare.run()
        } catch (error: Throwable) {
            runCatching { releaseOld(handles) }.onFailure(error::addSuppressed)
            throw error
        }
        val obsolete = ArrayList<HookHandle>()
        synchronized(lock) {
            check(reloadEnabled && !retired && unhooks.isEmpty() && previous.isEmpty())
            for (handle in handles) {
                val id = handle.id
                if (id != null && id.startsWith(CHAIN_ID)) {
                    previous.put(Slot(handle.executable, id), handle)?.let(obsolete::add)
                } else {
                    obsolete.add(handle)
                }
            }
        }
        try {
            releaseOld(obsolete)
            val restored = restore.asBoolean
            releaseOld(takePrevious())
            return restored
        } catch (error: Throwable) {
            preventHotReload("旧 Hook 交接失败")
            runCatching { releaseOld(takePrevious()) }.onFailure(error::addSuppressed)
            unhookAll()
            throw error
        }
    }

    private fun takePrevious() = synchronized(lock) {
        previous.values.toList().also { previous.clear() }
    }

    private fun releaseOld(handles: List<HookHandle>) {
        var failure: IllegalStateException? = null
        for (handle in handles) {
            try {
                handle.unhook()
            } catch (error: Throwable) {
                if (failure == null) failure = IllegalStateException("旧 Hook 未完全释放，请重启进程", error)
                else failure.addSuppressed(error)
            }
        }
        if (failure != null) throw failure
    }

    @JvmOverloads
    fun intercept(
        method: Executable,
        id: String,
        priority: Int = XposedInterface.PRIORITY_DEFAULT,
        callback: XposedInterface.Hooker
    ): HookHandle = synchronized(lock) {
        require(id.isNotBlank())
        if (!isInstallationGenerationActive(installationGeneration())) {
            throw CancellationException("安装代次已失效")
        }
        val slot = Slot(method, "$CHAIN_ID$priority.$id")
        val monitor = HookMonitor(owner.get() ?: id.substringBefore('.'), priority, callback)
        val hooker = if (reloadEnabled) guarded(monitor) else monitor
        val active = named[slot]
        val existing = active ?: previous[slot]
        val handle = register(method, monitor) {
            existing?.replaceHook(hooker) ?: framework.hook(method)
                .setId(slot.id)
                .setPriority(priority)
                .setExceptionMode(XposedInterface.ExceptionMode.PROTECTIVE)
                .intercept(hooker)
        }
        if (active != null) {
            replacements++
            if (active !== handle) unhooks.remove(active)
        }
        previous.remove(slot)
        named[slot] = handle
        handle
    }

    fun hook(method: Member, callback: MethodHook): HookHandle = synchronized(lock) {
        require(method is Executable) { "只能 Hook 方法或构造器: $method" }
        if (!isInstallationGenerationActive(installationGeneration())) {
            throw CancellationException("安装代次已失效")
        }
        val monitor = HookMonitor(owner.get() ?: "shared", callback.priority, callback)
        register(method, monitor) {
            framework.hook(method)
                .setPriority(callback.priority)
                .setExceptionMode(XposedInterface.ExceptionMode.PASSTHROUGH)
                .intercept(if (reloadEnabled) guarded(monitor) else monitor)
        }
    }

    fun hookAllMethods(owner: Class<*>, name: String, callback: MethodHook): Set<HookHandle> =
        hookAll(KavaReflector.declaredMethods(owner).filter { it.name == name && !Modifier.isAbstract(it.modifiers) }, callback)

    fun hookAllConstructors(owner: Class<*>, callback: MethodHook): Set<HookHandle> =
        hookAll(KavaReflector.declaredConstructors(owner), callback)

    private fun hookAll(methods: List<Executable>, callback: MethodHook): Set<HookHandle> = synchronized(lock) {
        val installed = linkedSetOf<HookHandle>()
        try {
            methods.mapTo(installed) { hook(it, callback) }
        } catch (error: Throwable) {
            installed.forEach { handle -> runCatching { unhook(handle) } }
            throw error
        }
    }

    fun size(): Int = synchronized(lock) { unhooks.size }

    fun unhook(unhook: HookHandle?) {
        if (unhook == null) return
        unhook.unhook()
        // Xposed 解除回调后，还必须释放模块注册表持有的句柄及脚本解释器。
        synchronized(lock) {
            unhooks.remove(unhook)
            named.values.removeAll { it === unhook }
        }
    }

    fun unhookAll() {
        val installed = synchronized(lock) {
            generation++
            named.clear()
            unhooks.keys.toList().also { unhooks.clear() }
        }
        for (unhook in installed) {
            try {
                unhook.unhook()
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        private const val CHAIN_ID = "hchat.chain.v1."
        private val INSTANCE = HookRegistry()

        @JvmStatic
        fun get(): HookRegistry = INSTANCE
    }
}
