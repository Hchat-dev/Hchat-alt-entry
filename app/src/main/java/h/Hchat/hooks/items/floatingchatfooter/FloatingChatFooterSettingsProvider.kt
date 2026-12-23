package h.Hchat.hooks.items.floatingchatfooter

import h.Hchat.ui.FeatureSettingsProvider
import h.Hchat.ui.SimpleFeatureSettingsProvider

class FloatingChatFooterSettingsProvider : SimpleFeatureSettingsProvider(
    FloatingChatFooterSettings.FEATURE_ID,
    "悬浮聊天底栏",
    "将聊天输入底栏显示为悬浮样式",
    FeatureSettingsProvider.CATEGORY_PRACTICAL
)
