package h.Hchat.hooks.items.advancedpin

import h.Hchat.ui.FeatureSettingsProvider
import h.Hchat.ui.SimpleFeatureSettingsProvider

class AdvancedPinSettingsProvider : SimpleFeatureSettingsProvider(
    AdvancedPinFeature.ID,
    "高级置顶",
    "长按会话可将其置顶到微信原生置顶会话之上",
    FeatureSettingsProvider.CATEGORY_PRACTICAL
)
