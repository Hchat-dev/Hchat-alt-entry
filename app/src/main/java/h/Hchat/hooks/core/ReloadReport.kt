package h.Hchat.hooks.core

import h.Hchat.utils.HLog
import java.util.function.BooleanSupplier

class ReloadReport {
    private val installed = mutableListOf<String>()
    private val skipped = mutableListOf<String>()
    private val failed = mutableListOf<String>()
    private val started = System.nanoTime()
    private var elapsed = 0L
    val complete: Boolean get() = failed.isEmpty()

    fun attempt(id: String, enabled: BooleanSupplier, install: BooleanSupplier): Boolean {
        val registry = HookRegistry.get()
        val name = names[id] ?: id
        try {
            if (!enabled.asBoolean) {
                skipped.add(name)
                return true
            }
            if (registry.withOwner(id) { install.asBoolean }) {
                installed.add(name)
                return true
            }
            failed.add(name)
        } catch (error: Throwable) {
            failed.add("$name（异常）")
            HLog.e("[Hchat:Reload] 安装失败: $id", error)
        } finally {
            elapsed = System.nanoTime() - started
        }
        if (!registry.unhookOwner(id)) registry.preventHotReload("$name 未完全卸载")
        return false
    }

    fun summary(): String = buildString {
        append(when {
            !complete && installed.isEmpty() -> "恢复失败"
            !complete -> "部分成功"
            installed.isEmpty() -> "无已开启的功能"
            else -> "全部成功"
        })
        append(" · 安装 ${elapsed / 1_000_000} ms")
        if (installed.isNotEmpty()) append("\n已安装 ${installed.size}：${installed.joinToString("、")}")
        if (skipped.isNotEmpty()) append("\n未开启 ${skipped.size}：${skipped.joinToString("、")}")
        if (!complete) append("\n未恢复 ${failed.size}：${failed.joinToString("、")}。请重启回完整模式检查定位缓存。")
    }

    companion object {
        private val names = mapOf(
            "remove_moments_ads" to "去除朋友圈广告",
            "status_text_limit" to "解除状态词长度限制",
            "skip_mini_program_video_ads" to "跳过小程序视频广告",
            "skip_global_mini_program_splash_ads" to "跳过全局小程序开屏广告",
            "fake_location" to "虚拟定位",
            "disable_pat" to "禁止拍一拍",
            "block_typing_report" to "拦截正在输入上报",
            "call_media_limit" to "移除通话媒体限制",
            "fake_scan_camera" to "模拟相机扫码",
            "fake_mini_program_base_lib" to "兼容低版本小程序"
        )
    }
}
