package h.Hchat.hooks.items.secretfriend

import android.app.Application
import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedHelpers
import de.robv.android.xposed.callbacks.XC_LoadPackage
import h.Hchat.hooks.core.HookRegistry

/**
 * :push 进程的轻量入口。Hchat 的普通 Feature 只在主进程加载，但密友的
 * 消息通知抑制必须同时挂在 :push 进程；这里只安装这一个最小通道。
 */
object SecretFriendPushEntry {
    private const val TAG = "[Hchat:SecretFriendPush]"

    @JvmStatic
    fun install(lpparam: XC_LoadPackage.LoadPackageParam) {
        val process = lpparam.processName ?: return
        if (!process.contains(":push")) return
        runCatching {
            HookRegistry.get().add(
                XposedHelpers.findAndHookMethod(
                    Application::class.java,
                    "onCreate",
                    object : XC_MethodHook() {
                        override fun afterHookedMethod(param: MethodHookParam) {
                            val app = param.thisObject as? Application ?: return
                            runCatching {
                                SecretFriendRuntime.init(app)
                                SecretFriendNotify.install(lpparam.classLoader)
                            }.onFailure {
                                SecretFriendLog.e("$TAG 通知抑制安装失败", it)
                            }
                        }
                    }
                )
            )
        }.onFailure {
            SecretFriendLog.e("$TAG Application Hook 安装失败", it)
        }
    }
}
