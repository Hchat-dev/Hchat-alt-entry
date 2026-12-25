package h.Hchat.hooks.core

import h.Hchat.utils.KavaReflector
import io.github.libxposed.api.XposedInterface
import io.github.libxposed.api.XposedInterface.HookHandle
import java.lang.reflect.Executable
import java.lang.reflect.Member
import java.lang.reflect.Modifier
import java.util.concurrent.CancellationException
import java.util.function.BooleanSupplier

/**
 * 统一保存 Xposed hook 句柄，便于防御性卸载。
 */
class HookRegistry private constructor() {
    private val lock = Any()
    private val unhooks = ArrayList<HookHandle>()
    private lateinit var framework: XposedInterface
    private val installationLease = ThreadLocal<Long>()
    @Volatile private var generation = 0L
    @Volatile private var retired = false
    private var reloadEnabled = false
    private var activeCalls = 0
    private var reloadBlocker: String? = null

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
        null
    }

    private fun guarded(callback: MethodHook) = XposedInterface.Hooker { chain ->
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

    fun hook(method: Member, callback: MethodHook): HookHandle = synchronized(lock) {
        require(method is Executable) { "只能 Hook 方法或构造器: $method" }
        if (!isInstallationGenerationActive(installationGeneration())) {
            throw CancellationException("安装代次已失效")
        }
        framework.hook(method)
            .setPriority(callback.priority)
            .setExceptionMode(XposedInterface.ExceptionMode.PASSTHROUGH)
            .intercept(if (reloadEnabled) guarded(callback) else callback)
            .also { unhooks.add(it) }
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
        synchronized(lock) { unhooks.remove(unhook) }
    }

    fun unhookAll() {
        val previous = synchronized(lock) {
            generation++
            unhooks.toList().also { unhooks.clear() }
        }
        for (unhook in previous) {
            try {
                unhook.unhook()
            } catch (_: Throwable) {
            }
        }
    }

    companion object {
        private val INSTANCE = HookRegistry()

        @JvmStatic
        fun get(): HookRegistry = INSTANCE
    }
}
