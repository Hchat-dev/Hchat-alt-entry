package h.Hchat.hooks.items.autooriginal

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.os.Bundle
import h.Hchat.hooks.core.FeatureContext
import h.Hchat.hooks.core.HookRegistry
import h.Hchat.hooks.core.LiveHookFeature
import h.Hchat.preferences.HchatStorage
import h.Hchat.utils.HLog
import h.Hchat.utils.KavaReflector
import java.lang.reflect.Method
import java.lang.reflect.Modifier

class AutoOriginalImageFeature : LiveHookFeature(
    AutoOriginalImageSettings.PREFS_NAME,
    AutoOriginalImageSettings.KEY_ENABLE
) {
    override fun featureId(): String = ID

    override fun name(): String = "自动勾选原图"

    override fun onFeatureInit(context: FeatureContext) {
        registerSettingsProvider(AutoOriginalImageSettingsProvider())
    }

    override fun enabled(context: FeatureContext): Boolean = isEnabled(context.hostContext())

    override fun installHooks(context: FeatureContext): Boolean =
        install(context.hostContext(), context.hostClassLoader())

    companion object {
        const val ID = "auto_original_image"

        @JvmStatic
        fun isEnabled(context: Context?): Boolean {
            if (context == null) return false
            return HchatStorage.preferences(context, AutoOriginalImageSettings.PREFS_NAME)
                .getBoolean(AutoOriginalImageSettings.KEY_ENABLE, AutoOriginalImageSettings.DEFAULT_ENABLE)
        }

        @JvmStatic
        fun install(context: Context?, classLoader: ClassLoader?): Boolean {
            if (context == null || classLoader == null) return false
            return AutoOriginalImageRuntime(context, classLoader).install()
        }
    }
}

private class AutoOriginalImageRuntime(
    private val context: Context,
    private val classLoader: ClassLoader
) {
    fun install(): Boolean {
        var installed = 0
        TARGET_CLASSES.forEach { className ->
            val clazz = KavaReflector.loadClass(className, classLoader) ?: return@forEach
            val method = KavaReflector.findDeclaredMethod(clazz, "onCreate", Bundle::class.java)
                ?: return@forEach
            if (hookMethod(method)) installed++
        }
        if (installed == 0) {
            HLog.e("$TAG 未找到图片发送页面 onCreate Hook 入口")
        }
        return installed > 0
    }

    private fun hookMethod(method: Method): Boolean {
        if (Modifier.isAbstract(method.modifiers) || method.declaringClass.isInterface) {
            return false
        }
        return runCatching {
            HookRegistry.get().intercept(method, "auto_original_image.on_create") { chain ->
                runCatching {
                    if (AutoOriginalImageFeature.isEnabled(context)) {
                        val activity = chain.thisObject as? Activity
                        val intent = activity?.intent
                        if (intent != null && isChatImageSend(intent)) {
                            intent.putExtra("key_send_raw_image", true)
                            intent.putExtra("send_raw_img", true)
                        }
                    }
                }.onFailure { HLog.e("自动发送原图前置回调失败", it) }
                chain.proceed()
            }
            true
        }.getOrElse {
            HLog.e("$TAG 安装图片发送页面 Hook 失败: ${method.toGenericString()}", it)
            false
        }
    }

    private fun isChatImageSend(intent: Intent): Boolean {
        return intent.getIntExtra("query_source_type", 3) == CHAT_SOURCE_TYPE &&
            !intent.getStringExtra("GalleryUI_ToUser").isNullOrBlank()
    }

    companion object {
        private const val TAG = "[Hchat:AutoOriginalImage]"
        private const val CHAT_SOURCE_TYPE = 3
        private val TARGET_CLASSES = listOf(
            "com.tencent.mm.plugin.gallery.ui.AlbumPreviewUI",
            "com.tencent.mm.plugin.gallery.ui.ImagePreviewUI"
        )
    }
}
