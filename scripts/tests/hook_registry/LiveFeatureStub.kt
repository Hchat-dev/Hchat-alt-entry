package h.Hchat.hooks.core

import android.content.Context

class FeatureContext(private val host: Context) {
    fun hostContext() = host
}

abstract class BaseFeature {
    private var owner: FeatureContext? = null
    fun context() = owner
    fun install(context: FeatureContext) {
        owner = context
        onFeatureInstall(context)
    }
    abstract fun featureId(): String
    abstract fun onFeatureInstall(context: FeatureContext)
    abstract fun onFeatureDestroy(context: FeatureContext)
}
