package h.Hchat.utils

object HLog {
    @JvmStatic
    fun e(message: String, error: Throwable) {
        System.err.println(message)
        error.printStackTrace(System.err)
    }
}
