package h.Hchat.hooks.items

import h.Hchat.utils.HLog

internal object AdFeatureLog {
    fun e(message: String) = HLog.e(message)
    fun e(message: String, error: Throwable?) = HLog.e(message, error)

    @Suppress("UNUSED_PARAMETER")
    inline fun isCaptureEnabled(): Boolean = false

    @Suppress("UNUSED_PARAMETER")
    inline fun boot(message: String) = Unit

    @Suppress("UNUSED_PARAMETER")
    inline fun event(message: String) = Unit
}
