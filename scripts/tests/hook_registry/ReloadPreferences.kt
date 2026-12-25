package h.Hchat.preferences

import android.content.Context

object TermsGate {
    fun isAccepted(context: Context) = context.accepted
}

class ConfigStore(private val context: Context) {
    fun getGlobalBoolean(key: String, fallback: Boolean) = fallback && key !in context.disabledKeys
}
