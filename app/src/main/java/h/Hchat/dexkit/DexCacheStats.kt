package h.Hchat.dexkit

internal class DexCacheStats {
    enum class Outcome(val label: String) {
        HIT("命中"),
        NO_RUNTIME_KEY("运行键为空"),
        NO_CACHED_KEY("无缓存键"),
        NO_DESCRIPTOR("无描述符"),
        RUNTIME_MISMATCH("运行环境不匹配"),
        KEY_UPDATE_FAILED("缓存键更新失败"),
        RESOLUTION_FAILED("解析失败"),
        READ_ERROR("读取异常")
    }

    private val counts = LongArray(Outcome.entries.size)

    @Synchronized
    fun record(outcome: Outcome) {
        counts[outcome.ordinal]++
    }

    @Synchronized
    fun reset() {
        counts.fill(0L)
    }

    fun summary(): String {
        val snapshot = synchronized(this) { counts.copyOf() }
        val total = snapshot.sum()
        if (total == 0L) return "本进程暂无缓存读取记录"

        fun count(outcome: Outcome) = snapshot[outcome.ordinal]
        fun describe(outcome: Outcome) = "${outcome.label} ${count(outcome)}"
        fun group(label: String, vararg reasons: Outcome): String {
            val subtotal = reasons.sumOf(::count)
            if (subtotal == 0L) return "$label 0"
            val details = reasons.filter { count(it) > 0 }.joinToString("、", transform = ::describe)
            return "$label $subtotal（$details）"
        }

        val misses = group("未命中", Outcome.NO_RUNTIME_KEY, Outcome.NO_CACHED_KEY, Outcome.NO_DESCRIPTOR)
        val invalid = group(
            "失效", Outcome.RUNTIME_MISMATCH, Outcome.KEY_UPDATE_FAILED, Outcome.RESOLUTION_FAILED, Outcome.READ_ERROR
        )
        return "本进程读取 $total 次，${describe(Outcome.HIT)}\n$misses\n$invalid"
    }
}
