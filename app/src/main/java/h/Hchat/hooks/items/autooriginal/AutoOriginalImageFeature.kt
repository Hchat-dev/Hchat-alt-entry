package h.Hchat.hooks.items.autooriginal

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.TextView
import de.robv.android.xposed.XC_MethodHook
import h.Hchat.hooks.core.BaseFeature
import h.Hchat.hooks.core.FeatureContext
import h.Hchat.hooks.core.HookRegistry
import h.Hchat.preferences.HchatStorage
import h.Hchat.utils.HLog
import h.Hchat.utils.KavaReflector
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.ConcurrentHashMap

class AutoOriginalImageFeature : BaseFeature() {
    private var runtime: AutoOriginalImageRuntime? = null

    override fun featureId(): String = ID

    override fun name(): String = "自动勾选原图"

    override fun onFeatureInit(context: FeatureContext) {
        registerSettingsProvider(AutoOriginalImageSettingsProvider())
    }

    override fun onFeatureInstall(context: FeatureContext) {
        runtime = AutoOriginalImageRuntime(context)
        runtime?.install()
    }

    override fun onFeatureDestroy(context: FeatureContext) {
        runtime = null
    }

    companion object {
        const val ID = "auto_original_image"
    }
}

private class AutoOriginalImageRuntime(
    private val context: FeatureContext
) {
    private val prefs = HchatStorage.preferences(
        context.hostContext(),
        AutoOriginalImageSettings.PREFS_NAME
    )
    private val hookedMethods = ConcurrentHashMap.newKeySet<Method>()
    private val handledContainers: MutableSet<View> = Collections.newSetFromMap(WeakHashMap())

    fun install(): Boolean {
        var installed = 0
        TARGET_CLASSES.forEach { className ->
            val clazz = KavaReflector.loadClass(className, context.hostClassLoader()) ?: return@forEach
            val method = KavaReflector.findDeclaredMethod(clazz, "onCreate", Bundle::class.java)
                ?: return@forEach
            if (hookedMethods.contains(method)) {
                installed++
            } else if (hookMethod(method)) {
                installed++
            }
        }
        val sendBar = KavaReflector.loadClass(
            "com.tencent.mm.plugin.picker.chrome.LocalMediaPickerSendBarView",
            context.hostClassLoader()
        )
        val setCenter = sendBar?.declaredMethods?.firstOrNull {
            it.name == "setCenterContent" && it.parameterTypes.size == 1 &&
                it.parameterTypes[0] == View::class.java
        }
        if (setCenter != null) {
            if (hookedMethods.contains(setCenter) || hookHalfScreen(setCenter)) installed++
        }
        if (installed == 0) {
            HLog.e("$TAG 未找到图片发送页面 onCreate Hook 入口")
        }
        return installed > 0
    }

    private fun enabled(): Boolean = prefs.getBoolean(
        AutoOriginalImageSettings.KEY_ENABLE,
        AutoOriginalImageSettings.DEFAULT_ENABLE
    )

    private fun hookHalfScreen(method: Method): Boolean {
        return runCatching {
            HookRegistry.get().hook(method, object : XC_MethodHook() {
                override fun afterHookedMethod(param: MethodHookParam) {
                    if (!enabled()) return
                    val container = param.args?.firstOrNull() as? View ?: return
                    container.post { checkOriginal(container) }
                }
            })
            hookedMethods.add(method)
            true
        }.getOrElse {
            HLog.e("$TAG 半屏相册 setCenterContent Hook 安装失败", it)
            false
        }
    }

    private fun checkOriginal(container: View) {
        if (!enabled()) return
        if (!hasOriginalText(container)) return
        val box = findCheckBox(container) ?: return
        if (box.isChecked) return
        if (!handledContainers.add(container)) return
        runCatching { container.performClick() }
        android.util.Log.i("Hchat:AutoOriginalImage", "半屏相册自动勾选原图: checked=${box.isChecked}")
    }

    private fun hasOriginalText(root: View): Boolean {
        var found = false
        fun walk(v: View) {
            if (found) return
            if (v is TextView && v.text?.toString()?.contains("原图") == true) {
                found = true
                return
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) walk(v.getChildAt(i))
            }
        }
        walk(root)
        return found
    }

    private fun findCheckBox(root: View): CheckBox? {
        if (root is CheckBox) return root
        if (root is ViewGroup) {
            for (i in root.childCount - 1 downTo 0) {
                findCheckBox(root.getChildAt(i))?.let { return it }
            }
        }
        return null
    }

    private fun hookMethod(method: Method): Boolean {
        if (Modifier.isAbstract(method.modifiers) || method.declaringClass.isInterface) {
            return false
        }
        return runCatching {
            HookRegistry.get().hook(method, object : XC_MethodHook() {
                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (!prefs.getBoolean(
                            AutoOriginalImageSettings.KEY_ENABLE,
                            AutoOriginalImageSettings.DEFAULT_ENABLE
                        )
                    ) {
                        return
                    }
                    val activity = param.thisObject as? Activity ?: return
                    val intent = activity.intent
                    if (!isChatImageSend(intent)) return
                    intent.putExtra("key_send_raw_image", true)
                    intent.putExtra("send_raw_img", true)
                }
            })
            hookedMethods.add(method)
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
