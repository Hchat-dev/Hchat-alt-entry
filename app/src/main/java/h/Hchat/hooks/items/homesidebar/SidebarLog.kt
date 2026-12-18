package h.Hchat.hooks.items.homesidebar

import h.Hchat.utils.HLog

/** 主页侧滑栏日志：普通过程写入 logcat，失败统一走 HLog.e。 */
internal object SidebarLog {
    private const val TAG = "Hchat:HomeSidebar"

    fun i(message: String) {
        runCatching { android.util.Log.i(TAG, message) }
    }

    fun w(message: String) {
        HLog.e(message)
    }
}
