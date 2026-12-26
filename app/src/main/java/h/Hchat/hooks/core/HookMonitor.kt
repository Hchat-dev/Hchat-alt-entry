package h.Hchat.hooks.core

import io.github.libxposed.api.XposedInterface.Chain
import io.github.libxposed.api.XposedInterface.Hooker
import java.util.concurrent.atomic.AtomicLong

internal data class HookInfo(
    val owner: String,
    val name: String,
    val priority: Int,
    val samples: Long,
    val totalNanos: Long,
    val peakNanos: Long,
    val errors: Int,
    val cooling: Boolean,
    val nativeHook: Boolean = true
)

internal class HookMonitor(val owner: String, private val priority: Int, private val callback: Hooker) : Hooker, Runnable {
    private val sequence = AtomicLong()
    private var samples = 0L
    private var total = 0L
    private var peak = 0L
    private var errors = 0
    private var burst = 0
    private var window = 0L
    @Volatile private var resumeAt = 0L

    @Synchronized
    fun snapshot(name: String) = HookInfo(owner, name, priority, samples, total, peak, errors, cooling(), callback !is MethodHook)

    @Synchronized
    override fun run() {
        val now = System.nanoTime()
        errors++
        if (burst == 0 || now - window >= 10_000_000_000L) {
            window = now
            burst = 0
        }
        if (++burst >= 5) {
            resumeAt = now + 30_000_000_000L
            burst = 0
        }
    }

    private fun cooling(): Boolean {
        val until = resumeAt
        return until != 0L && System.nanoTime() - until < 0
    }

    private fun dispatch(chain: Chain): Any? =
        if (callback is MethodHook) callback.invoke(chain, this) else callback.intercept(chain)

    override fun intercept(chain: Chain): Any? {
        if (cooling()) return chain.proceed()
        if (!sampling || sequence.getAndIncrement() % 64L != 0L) return dispatch(chain)
        val probe = TimedChain(chain)
        val start = System.nanoTime()
        try {
            return dispatch(probe)
        } catch (error: Throwable) {
            if (callback !is MethodHook && error !== probe.downstreamError) run()
            throw error
        } finally {
            val elapsed = (System.nanoTime() - start - probe.downstreamNanos).coerceAtLeast(0L)
            synchronized(this) {
                samples++
                total += elapsed
                peak = maxOf(peak, elapsed)
            }
        }
    }

    private class TimedChain(private val delegate: Chain) : Chain by delegate {
        var downstreamNanos = 0L
        var downstreamError: Throwable? = null

        private inline fun measure(action: () -> Any?): Any? {
            val start = System.nanoTime()
            try {
                return action()
            } catch (error: Throwable) {
                downstreamError = error
                throw error
            } finally {
                downstreamNanos += System.nanoTime() - start
            }
        }

        override fun proceed() = measure { delegate.proceed() }
        override fun proceed(args: Array<out Any?>) = measure { delegate.proceed(args) }
        override fun proceedWith(thisObject: Any) = measure { delegate.proceedWith(thisObject) }
        override fun proceedWith(thisObject: Any, args: Array<out Any?>) = measure { delegate.proceedWith(thisObject, args) }
    }

    companion object {
        @Volatile var sampling = false
    }
}
