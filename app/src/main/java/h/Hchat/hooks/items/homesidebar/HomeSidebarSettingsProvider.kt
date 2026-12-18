package h.Hchat.hooks.items.homesidebar

import h.Hchat.ui.FeatureSettingsProvider
import h.Hchat.ui.SimpleFeatureSettingsProvider

class HomeSidebarSettingsProvider : SimpleFeatureSettingsProvider(
    HomeSidebarFeature.ID,
    "主页侧滑栏",
    "在主页左侧横滑呼出：头像/签名/时间/天气/钱包/动作/一言",
    FeatureSettingsProvider.CATEGORY_PRACTICAL
)
