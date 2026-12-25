package android.os

class Bundle {
    private val values = mutableMapOf<String, Any?>()

    fun putString(key: String, value: String?) {
        values[key] = value
    }

    fun putParcelable(key: String, value: Any?) {
        values[key] = value
    }

    @Suppress("DEPRECATION", "UNCHECKED_CAST")
    fun <T> getParcelable(key: String): T? = values[key] as? T

    fun getString(key: String): String? = values[key] as? String
}

class Message {
    var arg1 = 0
    var data = Bundle()

    companion object {
        fun obtain() = Message()
    }
}

class Messenger(private val receiver: (Message) -> Unit) {
    fun send(message: Message) = receiver(message)
}

object Process {
    fun myPid() = 4321
}
