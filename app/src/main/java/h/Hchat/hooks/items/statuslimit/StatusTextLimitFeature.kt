package h.Hchat.hooks.items.statuslimit

import android.content.Context
import h.Hchat.hooks.core.LiveHookFeature
import h.Hchat.hooks.core.FeatureContext
import h.Hchat.hooks.core.HookRegistry
import h.Hchat.preferences.HchatStorage
import h.Hchat.utils.HLog
import h.Hchat.utils.KavaReflector

class StatusTextLimitFeature : LiveHookFeature(StatusTextLimitSettings.PREFS_NAME, StatusTextLimitSettings.KEY_ENABLE) {
    override fun featureId(): String = ID

    override fun name(): String = "解除状态词长度限制"

    override fun onFeatureInit(context: FeatureContext) {
        registerSettingsProvider(StatusTextLimitSettingsProvider())
    }

    override fun enabled(context: FeatureContext) = isEnabled(context.hostContext())

    override fun installHooks(context: FeatureContext) =
        install(context.hostContext(), context.hostClassLoader())

    companion object {
        const val ID = "status_text_limit"
        private const val TAG = "[Hchat:StatusTextLimit]"
        private const val STATUS_ACTIVITY = "com.tencent.mm.plugin.textstatus.ui.TextStatusDoWhatActivityV2"
        private const val WECHAT_DEFAULT_LIMIT = 10
        private const val HCHAT_LIMIT = 2000

        @JvmStatic
        fun isEnabled(context: Context?): Boolean {
            if (context == null) return false
            val sp = HchatStorage.preferences(context, StatusTextLimitSettings.PREFS_NAME)
            return sp.getBoolean(StatusTextLimitSettings.KEY_ENABLE, StatusTextLimitSettings.DEFAULT_ENABLE)
        }

        @JvmStatic
        fun install(context: Context?, classLoader: ClassLoader?): Boolean {
            if (context == null || classLoader == null) return false
            synchronized(this) {
                val activityClass = KavaReflector.loadClass(STATUS_ACTIVITY, classLoader)
                if (activityClass == null) {
                    HLog.e("$TAG 未找到状态词编辑页类")
                    return false
                }
                val constructors = KavaReflector.declaredConstructors(activityClass)
                if (constructors.isEmpty()) {
                    HLog.e("$TAG 未找到状态词编辑页构造方法")
                    return false
                }
                constructors.forEach { constructor ->
                    HookRegistry.get().intercept(constructor, ID) { chain ->
                        val result = chain.proceed()
                        runCatching {
                            if (isEnabled(context)) expandLimit(chain.thisObject)
                        }.onFailure { HLog.e("状态词长度后置回调失败", it) }
                        result
                    }
                }
                return true
            }
        }

        private fun expandLimit(activity: Any?) {
            if (activity == null) return
            var changed = false
            KavaReflector.declaredFields(activity.javaClass)
                .asSequence()
                .filter { it.type == Integer.TYPE && !KavaReflector.isStatic(it) }
                .filter { KavaReflector.readField(it, activity) == WECHAT_DEFAULT_LIMIT }
                .forEach { field ->
                    if (KavaReflector.writeField(field, activity, HCHAT_LIMIT)) {
                        changed = true
                    }
                }
            if (!changed) {
                HLog.e("$TAG 未找到可修改的状态词长度字段")
            }
        }
    }
}
