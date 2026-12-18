package h.Hchat.hooks.items.legacyservicenotify

import android.app.Activity
import android.content.ComponentName
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import de.robv.android.xposed.XC_MethodHook
import h.Hchat.hooks.core.BaseFeature
import h.Hchat.hooks.core.FeatureContext
import h.Hchat.hooks.core.HookRegistry
import h.Hchat.utils.KavaReflector
import java.lang.reflect.Method

/**
 * 旧版服务号通知。
 *
 * 微信新版「服务号」入口会启动 Flutter 的 BrandServiceTimelineUI（信息流）。
 * 这里在 startActivity 层把 Intent 原地改写成 ChattingUI，并带上微信内置的
 * 模板消息聚合会话 BrandEcsTemplateMsg@fakeuser，回到「通知」列表。
 */
class LegacyServiceNotifyFeature : BaseFeature() {
    override fun featureId(): String = ID

    override fun name(): String = "旧版服务号通知"

    override fun onFeatureInit(context: FeatureContext) {
        registerSettingsProvider(LegacyServiceNotifySettingsProvider())
    }

    override fun onFeatureInstall(context: FeatureContext) {
        val loadPackageParam = context.loadPackageParam()
        val packageName = loadPackageParam.packageName ?: return
        if (!packageName.startsWith(WECHAT_PACKAGE_PREFIX)) return
        if (loadPackageParam.processName != null && loadPackageParam.processName != packageName) return

        val prefs = LegacyServiceNotifySettings.preferences(context.hostContext())
        val hook = object : XC_MethodHook() {
            override fun beforeHookedMethod(param: MethodHookParam) {
                if (!prefs.getBoolean(
                        LegacyServiceNotifySettings.KEY_ENABLE,
                        LegacyServiceNotifySettings.DEFAULT_ENABLE
                    )
                ) {
                    return
                }
                val intent = param.args?.firstOrNull() as? Intent ?: return
                LegacyServiceNotifyPolicy.rewrite(intent)
            }
        }

        val methods = linkedSetOf<Method>()
        listOf(
            findMethod(Activity::class.java, "startActivity", Intent::class.java),
            findMethod(Activity::class.java, "startActivity", Intent::class.java, Bundle::class.java),
            findMethod(ContextWrapper::class.java, "startActivity", Intent::class.java),
            findMethod(ContextWrapper::class.java, "startActivity", Intent::class.java, Bundle::class.java)
        ).forEach { method -> if (method != null) methods.add(method) }

        var installed = 0
        methods.forEach { method ->
            runCatching {
                HookRegistry.get().hook(method, hook)
                installed++
            }.onFailure { error ->
                logError("安装服务号入口 Hook 失败: ${method.toGenericString()}", error)
            }
        }
        if (installed == 0) {
            logError("旧版服务号通知 Hook 一个都没有安装", null)
        }
    }

    private fun findMethod(owner: Class<*>, name: String, vararg parameterTypes: Class<*>): Method? {
        return KavaReflector.findMethod(owner, name, *parameterTypes)
            ?: runCatching { owner.getDeclaredMethod(name, *parameterTypes) }.getOrNull()
    }

    companion object {
        const val ID = "legacy_service_notify"

        private const val WECHAT_PACKAGE_PREFIX = "com.tencent.mm"
    }
}

internal object LegacyServiceNotifyPolicy {
    const val WECHAT_PACKAGE = "com.tencent.mm"
    const val NEW_PAGE = "com.tencent.mm.ui.brandservice.BrandServiceTimelineUI"
    const val CHATTING_UI = "com.tencent.mm.ui.chatting.ChattingUI"
    const val FAKE_USER = "BrandEcsTemplateMsg@fakeuser"

    fun rewrite(intent: Intent): Boolean {
        val component = intent.component ?: return false
        if (!component.className.endsWith(NEW_PAGE)) return false
        val targetPackage = component.packageName ?: WECHAT_PACKAGE
        intent.component = ComponentName(targetPackage, CHATTING_UI)
        intent.putExtra("Chat_User", FAKE_USER)
        intent.putExtra("finish_direct", true)
        // 8.0.81 的「服务号 → 通知」入口额外带这个标记；缺少时 ChattingUI 会立刻退出。
        intent.putExtra("key_is_jump_from_brs_box", true)
        return true
    }
}
