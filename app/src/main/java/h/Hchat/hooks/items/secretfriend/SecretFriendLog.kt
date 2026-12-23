package h.Hchat.hooks.items.secretfriend

import h.Hchat.utils.HLog

internal object SecretFriendLog {
    private const val TAG = "Hchat:SecretFriend"

    fun v(message: String) {
        runCatching { android.util.Log.v(TAG, message) }
    }

    fun i(message: String) {
        runCatching { android.util.Log.i(TAG, message) }
    }

    fun w(message: String) {
        runCatching { android.util.Log.w(TAG, message) }
    }

    fun e(message: String, throwable: Throwable? = null) {
        HLog.e(message, throwable)
    }
}
