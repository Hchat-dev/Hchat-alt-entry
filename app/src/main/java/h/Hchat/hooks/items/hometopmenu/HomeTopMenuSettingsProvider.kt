package h.Hchat.hooks.items.hometopmenu

import h.Hchat.ui.FeatureSettingsProvider
import h.Hchat.ui.SimpleFeatureSettingsProvider

class HomeTopMenuSettingsProvider : SimpleFeatureSettingsProvider(
    HomeTopMenuSettings.FEATURE_ID,
    "主界面右上角菜单",
    "将微信主界面右上角加号下拉菜单改为毛玻璃圆角样式",
    FeatureSettingsProvider.CATEGORY_PRACTICAL
)
