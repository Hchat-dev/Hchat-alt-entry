package h.Hchat.hooks.items.legacyservicenotify

import h.Hchat.ui.FeatureSettingsProvider
import h.Hchat.ui.SimpleFeatureSettingsProvider

class LegacyServiceNotifySettingsProvider : SimpleFeatureSettingsProvider(
    LegacyServiceNotifyFeature.ID,
    "旧版服务号通知",
    "服务号入口直接进入旧版通知列表（模板消息会话）",
    FeatureSettingsProvider.CATEGORY_PRACTICAL
)
