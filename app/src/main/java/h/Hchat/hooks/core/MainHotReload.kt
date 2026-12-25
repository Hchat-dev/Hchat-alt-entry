package h.Hchat.hooks.core

import android.content.Context
import h.Hchat.hooks.items.callmedialimit.CallMediaLimitFeature
import h.Hchat.hooks.items.fakelocation.FakeLocationFeature
import h.Hchat.hooks.items.fakescancamera.FakeScanCameraFeature
import h.Hchat.hooks.items.hotupdate.DisableHotUpdateFeature
import h.Hchat.hooks.items.miniprogramsplashad.SkipGlobalMiniProgramSplashAdsFeature
import h.Hchat.hooks.items.miniprogramvideoad.SkipMiniProgramVideoAdsFeature
import h.Hchat.hooks.items.moments.RemoveMomentsAdsFeature
import h.Hchat.hooks.items.patblock.PatBlockFeature
import h.Hchat.hooks.items.statuslimit.StatusTextLimitFeature
import h.Hchat.hooks.items.tablet.WeChatTabletFeature
import h.Hchat.hooks.items.typingreport.TypingReportBlockFeature
import h.Hchat.preferences.ConfigStore
import h.Hchat.preferences.TermsGate
import h.Hchat.utils.HLog
import java.io.File

object MainHotReload {
    private const val TAG = "[Hchat:MainReload]"
    private const val REQUEST = ".hchat-main-reload-once"

    fun requested(context: Context): Boolean = File(context.dataDir, REQUEST).isFile

    fun request(context: Context, enable: Boolean): Boolean = runCatching {
        val marker = File(context.dataDir, REQUEST)
        if (enable) {
            canStart(context) && (marker.isFile || marker.createNewFile())
        } else {
            !marker.exists() || marker.delete()
        }
    }.onFailure { HLog.e("$TAG 保存调试请求失败", it) }.getOrDefault(false)

    @JvmStatic
    fun consume(dataDir: String?): Boolean {
        if (dataDir.isNullOrBlank()) return false
        return runCatching {
            val marker = File(dataDir, REQUEST)
            marker.isFile && marker.delete()
        }.onFailure { HLog.e("$TAG 读取调试请求失败", it) }.getOrDefault(false)
    }

    @JvmStatic
    fun canStart(context: Context): Boolean = runCatching {
        TermsGate.isAccepted(context) && !WeChatTabletFeature.isEnabled(context) &&
            !DisableHotUpdateFeature.isEnabled(context)
    }.onFailure { HLog.e("$TAG 检查主进程启动条件失败", it) }.getOrDefault(false)

    @JvmStatic
    fun install(context: Context, loader: ClassLoader): Boolean {
        val config = ConfigStore(context)
        val installed = mutableListOf<String>()
        val failed = mutableListOf<String>()

        fun feature(id: String, enabled: () -> Boolean, install: () -> Boolean) {
            try {
                if (!config.getGlobalBoolean(id + "_enabled", true) || !enabled()) return
                if (install()) installed.add(id) else failed.add(id)
            } catch (error: Throwable) {
                failed.add(id)
                HLog.e("$TAG 安装失败: $id", error)
            }
        }

        feature(RemoveMomentsAdsFeature.ID, { RemoveMomentsAdsFeature.isEnabled(context) }) {
            RemoveMomentsAdsFeature.install(context, loader)
        }
        feature(StatusTextLimitFeature.ID, { StatusTextLimitFeature.isEnabled(context) }) {
            StatusTextLimitFeature.install(context, loader)
        }
        feature(SkipMiniProgramVideoAdsFeature.ID, { SkipMiniProgramVideoAdsFeature.isEnabled(context) }) {
            SkipMiniProgramVideoAdsFeature.install(context, loader)
        }
        feature(SkipGlobalMiniProgramSplashAdsFeature.ID, { SkipGlobalMiniProgramSplashAdsFeature.isEnabled(context) }) {
            SkipGlobalMiniProgramSplashAdsFeature.installCached(context, loader)
        }
        feature(FakeLocationFeature.ID, { FakeLocationFeature.isEnabled(context) }) {
            FakeLocationFeature.installCached(context, loader)
        }
        feature(PatBlockFeature.ID, { PatBlockFeature.isEnabled(context) }) {
            PatBlockFeature.installCached(context, loader)
        }
        feature(TypingReportBlockFeature.ID, { TypingReportBlockFeature.isEnabled(context) }) {
            TypingReportBlockFeature.installCached(context, loader)
        }
        feature(CallMediaLimitFeature.ID, { CallMediaLimitFeature.isEnabled(context) }) {
            CallMediaLimitFeature.installCached(context, loader)
        }
        feature(FakeScanCameraFeature.ID, { FakeScanCameraFeature.isEnabled(context) }) {
            FakeScanCameraFeature.installCached(context, loader)
        }

        HLog.i("$TAG 主进程调试模式已启动，再次重启恢复完整功能。已安装: $installed")
        if (failed.isNotEmpty()) HLog.e("$TAG 缓存未命中或安装失败: $failed")
        return failed.isEmpty()
    }
}
