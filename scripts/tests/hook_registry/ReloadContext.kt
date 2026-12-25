package android.content

import java.io.File

class Context(val dataDir: File) {
    var accepted = false
    val enabled = mutableSetOf<String>()
    val disabledKeys = mutableSetOf<String>()
    val attempts = mutableListOf<String>()
    var cacheMiss: String? = null
    var failure: String? = null

    fun install(id: String, loader: ClassLoader): Boolean {
        check(loader === javaClass.classLoader)
        attempts.add(id)
        if (id == failure) error("simulated installation failure")
        return id != cacheMiss
    }
}
