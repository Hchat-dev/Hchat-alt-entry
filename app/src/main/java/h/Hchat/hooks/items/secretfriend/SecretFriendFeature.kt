package h.Hchat.hooks.items.secretfriend

import h.Hchat.hooks.core.BaseFeature
import h.Hchat.hooks.core.FeatureContext

/**
 * 密友：一份 wxid 名单，名单里的人在整个微信里「不存在」。
 *
 * L1 SQL 改写覆盖会话/搜索/通讯录/新的朋友/未读/赞评/群数/微信运动；
 * L3 禁止进入聊天/查看资料；L4 主进程和 :push 进程的通知抑制；
 * 另含会话逐行通知抑制、通讯录与朋友圈 MVVM 内存列表过滤，以及三击主页标题临时显隐。
 */
class SecretFriendFeature : BaseFeature() {
    override fun featureId(): String = ID

    override fun name(): String = "密友功能"

    override fun onFeatureInit(context: FeatureContext) {
        registerSettingsProvider(SecretFriendSettingsProvider())
    }

    override fun onFeatureInstall(context: FeatureContext) {
        val packageName = context.loadPackageParam().packageName ?: return
        if (!packageName.startsWith(WECHAT_PACKAGE_PREFIX)) return
        val processName = context.loadPackageParam().processName
        if (processName != null && processName != packageName) return

        SecretFriendRuntime.init(context.hostContext())
        val classLoader = context.hostClassLoader()
        var channels = 0

        runCatching { SecretFriendSql.install(context, classLoader) }
            .onSuccess { channels++ }
            .onFailure { logError("密友 SQL 通道安装失败", it) }

        runCatching { SecretFriendNotify.install(classLoader) }
            .onSuccess { channels++ }
            .onFailure { logError("密友通知抑制安装失败", it) }

        runCatching { SecretFriendBlock.install() }
            .onSuccess { channels++ }
            .onFailure { logError("密友页面拦截安装失败", it) }

        runCatching { SecretFriendCallBlock.install(classLoader) }
            .onSuccess { channels++ }
            .onFailure { logError("密友语音视频通话拦截安装失败", it) }

        runCatching { SecretFriendGesture.install(classLoader) }
            .onSuccess { channels++ }
            .onFailure { logError("密友三击手势安装失败", it) }

        runCatching { SecretFriendRowNotify.install(classLoader) }
            .onSuccess { channels++ }
            .onFailure { logError("密友逐行通知抑制安装失败", it) }

        runCatching { SecretFriendContacts.install(classLoader) }
            .onSuccess { channels++ }
            .onFailure { logError("密友通讯录列表过滤安装失败", it) }

        runCatching { SecretFriendMoments.install(classLoader) }
            .onSuccess { channels++ }
            .onFailure { logError("密友朋友圈时间线过滤安装失败", it) }

        if (channels == 0) {
            logError("密友功能所有通道都未安装", null)
        }
    }

    companion object {
        const val ID = "secret_friend"
        private const val WECHAT_PACKAGE_PREFIX = "com.tencent.mm"
    }
}
