package h.Hchat.hooks.core

internal object RuntimeStats {
    data class Startup(
        val id: String,
        val label: String,
        val initNanos: Long = 0,
        val installNanos: Long = 0,
        val asyncNanos: Long = 0,
        val attempts: Int = 0,
        val state: String = "已初始化"
    )

    private val startup = LinkedHashMap<String, Startup>()
    private val switches = LinkedHashMap<String, String>()
    @Volatile var durationNanos = 0L
        private set

    @Synchronized fun begin() {
        startup.clear()
        switches.clear()
        durationNanos = 0
    }

    fun finish(start: Long) { durationNanos = System.nanoTime() - start }

    @Synchronized fun init(id: String, name: String, start: Long, success: Boolean) {
        startup[id] = Startup(id, name, System.nanoTime() - start, state = if (success) "已初始化" else "初始化失败")
    }

    @Synchronized fun install(id: String, start: Long, state: String) {
        val previous = startup[id] ?: return
        startup[id] = previous.copy(installNanos = System.nanoTime() - start, state = state)
    }

    @Synchronized fun async(id: String, start: Long) {
        val previous = startup[id] ?: return
        startup[id] = previous.copy(
            asyncNanos = previous.asyncNanos + (System.nanoTime() - start),
            attempts = previous.attempts + 1
        )
    }

    @Synchronized fun switch(id: String, state: String) { switches[id] = state }

    @Synchronized fun snapshot(): List<Startup> = startup.values.map { entry ->
        switches[entry.id]?.let { entry.copy(state = it) } ?: entry
    }
}
