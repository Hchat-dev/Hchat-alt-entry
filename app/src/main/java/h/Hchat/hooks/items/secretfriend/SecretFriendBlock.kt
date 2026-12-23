package h.Hchat.hooks.items.secretfriend

import android.app.Activity
import android.content.ContextWrapper
import android.content.Intent
import h.Hchat.hooks.items.secretfriend.SecretFriendState
import de.robv.android.xposed.XC_MethodHook
import java.util.concurrent.atomic.AtomicInteger

/**
 * 密友的 L3：禁止进入聊天 / 禁止查看资料（默认关）。
 *
 * 两道，照 WCX 的范式：
 *  1. `startActivity` 前置取消：Intent 里带 `Chat_User` / `Contact_User` 且命中名单 → 页面根本不创建；
 *  2. `Activity.onCreate` 的 **after** 里 finish()：兜内部跳转/参数改名绕过。
 *
 * ⚠️ 绝不能在 after 之前跳过 onCreate —— `super.onCreate()` 没执行会
 * `SuperNotCalledException` 直接崩微信。这是本功能唯一"宁可不拦也不能崩"的地方。
 */
object SecretFriendBlock {

    private const val TAG = "sf-block"
    private const val EXTRA_CHAT = "Chat_User"
    private const val EXTRA_CONTACT = "Contact_User"

    private val blocked = AtomicInteger(0)

    fun install(): Int {
        var n = 0
        n += SecretFriendHooks.hookAll(ContextWrapper::class.java, "startActivity", startHook)
        n += SecretFriendHooks.hookAll(Activity::class.java, "startActivity", startHook)
        n += SecretFriendHooks.hookAll(Activity::class.java, "onCreate", onCreateHook)
        if (n == 0) throw IllegalStateException("startActivity / onCreate 一个都没挂上")
        SecretFriendLog.i("$TAG: 挂载完成 $n 个入口")
        return n
    }

    /** 名单命中且对应的面开着 */
    private fun shouldBlock(intent: Intent?): Boolean {
        val i = intent ?: return false
        val chat = i.getStringExtra(EXTRA_CHAT)
        if (!chat.isNullOrBlank() &&
            SecretFriendState.surfaceOn(SecretFriendState.Surface.BLOCK_CHAT) &&
            SecretFriendState.isHiddenNow(chat)
        ) return true
        val contact = i.getStringExtra(EXTRA_CONTACT)
        if (!contact.isNullOrBlank() &&
            SecretFriendState.surfaceOn(SecretFriendState.Surface.BLOCK_PROFILE) &&
            SecretFriendState.isHiddenNow(contact)
        ) return true
        return false
    }

    private val startHook = object : XC_MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            try {
                if (!SecretFriendState.masterOn()) return
                for (a in param.args) {
                    val intent = a as? Intent ?: continue
                    if (shouldBlock(intent)) {
                        param.result = null
                        if (blocked.incrementAndGet() <= 20) SecretFriendLog.i("$TAG: 已拦截跳转")
                        return
                    }
                }
            } catch (t: Throwable) {
                SecretFriendLog.e("$TAG: 跳转拦截异常（已忽略）", t)
            }
        }
    }

    private val onCreateHook = object : XC_MethodHook() {
        override fun afterHookedMethod(param: MethodHookParam) {
            try {
                if (!SecretFriendState.masterOn()) return
                val act = param.thisObject as? Activity ?: return
                if (act.isFinishing) return
                val intent = act.intent ?: return
                if (!shouldBlock(intent)) return
                SecretFriendLog.i("$TAG: 页面已创建，直接 finish（${act.javaClass.name.takeLast(32)}）")
                act.finish()
            } catch (t: Throwable) {
                SecretFriendLog.e("$TAG: onCreate 兜底异常（已忽略）", t)
            }
        }
    }
}
