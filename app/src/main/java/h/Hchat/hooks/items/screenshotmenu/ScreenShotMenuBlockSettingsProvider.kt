package h.Hchat.hooks.items.screenshotmenu

import h.Hchat.ui.FeatureSettingsProvider
import h.Hchat.ui.SimpleFeatureSettingsProvider

class ScreenShotMenuBlockSettingsProvider : SimpleFeatureSettingsProvider(
    ScreenShotMenuBlockFeature.ID,
    "屏蔽截图悬浮菜单",
    "截图后不显示右下角「转发截图 / AI处理」悬浮操作条",
    FeatureSettingsProvider.CATEGORY_PRACTICAL
)
