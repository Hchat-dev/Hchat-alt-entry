package h.Hchat.ui.miuix

import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import h.Hchat.hooks.items.floatingchatfooter.FloatingChatFooterSettings
import h.Hchat.ui.FeatureSettingsProvider
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme

@Composable
internal fun FloatingChatFooterMiuixPage(
    context: Context,
    provider: FeatureSettingsProvider,
    onBack: () -> Unit
) {
    val sp = remember { FloatingChatFooterSettings.preferences(context) }
    val initial = remember { FloatingChatFooterSettings.read(sp) }
    val glassSupported = remember { Build.VERSION.SDK_INT >= 33 }

    var enabled by remember { mutableStateOf(initial.enabled) }
    var unifiedBar by remember { mutableStateOf(initial.unifiedBar) }
    var immersiveNavBar by remember { mutableStateOf(initial.immersiveNavBar) }
    var glassEnabled by remember { mutableStateOf(initial.glassEnabled) }
    var blurRadius by remember { mutableIntStateOf(initial.blurRadius) }
    var glassAlpha by remember { mutableIntStateOf(initial.glassAlpha) }
    var refraction by remember { mutableIntStateOf(initial.refraction) }
    var dispersion by remember { mutableStateOf(initial.dispersion) }
    var cornerRadius by remember { mutableIntStateOf(initial.cornerRadius) }
    var bottomMargin by remember { mutableIntStateOf(initial.bottomMargin) }
    var sideMargin by remember { mutableIntStateOf(initial.sideMargin) }
    var inputPaddingLeft by remember { mutableIntStateOf(initial.inputPaddingLeft) }
    var inputPaddingRight by remember { mutableIntStateOf(initial.inputPaddingRight) }
    var menuGlassEnabled by remember { mutableStateOf(initial.menuGlassEnabled) }
    var menuLiquidGlass by remember { mutableStateOf(initial.menuLiquidGlass) }
    var menuCornerRadius by remember { mutableIntStateOf(initial.menuCornerRadius) }
    var menuBlurRadius by remember { mutableIntStateOf(initial.menuBlurRadius) }
    var menuRefraction by remember { mutableIntStateOf(initial.menuRefraction) }
    var menuDispersion by remember { mutableStateOf(initial.menuDispersion) }
    var menuBgAlpha by remember { mutableIntStateOf(initial.menuBgAlpha) }
    var menuTextColor by remember { mutableStateOf(initial.menuTextColor) }
    var appPanelGlassEnabled by remember { mutableStateOf(initial.appPanelGlassEnabled) }
    var appPanelLiquidGlass by remember { mutableStateOf(initial.appPanelLiquidGlass) }
    var appPanelCornerRadius by remember { mutableIntStateOf(initial.appPanelCornerRadius) }
    var appPanelBlurRadius by remember { mutableIntStateOf(initial.appPanelBlurRadius) }
    var appPanelBgAlpha by remember { mutableIntStateOf(initial.appPanelBgAlpha) }
    var appPanelHorizontalMargin by remember { mutableIntStateOf(initial.appPanelHorizontalMargin) }
    var appPanelVerticalMargin by remember { mutableIntStateOf(initial.appPanelVerticalMargin) }

    val listState = rememberLazyListState()
    val scrollBehavior = MiuixScrollBehavior()

    PageScaffold(
        title = provider.title(),
        largeTitle = provider.title(),
        scrollBehavior = scrollBehavior,
        bottomBar = { BottomActionBar("返回", onBack) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .nestedScroll(scrollBehavior.nestedScrollConnection),
            state = listState,
            contentPadding = PaddingValues(
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 84.dp
            )
        ) {
            item { SmallTitle(text = "基础设置") }
            item {
                SettingsCard {
                    SwitchRow(
                        checked = enabled,
                        title = "启用悬浮聊天底栏",
                        summary = "把聊天输入底栏改成悬浮胶囊，消息可从下方滑过",
                        onCheckedChange = {
                            enabled = it
                            sp.edit().putBoolean(FloatingChatFooterSettings.KEY_ENABLE, it).apply()
                        }
                    )
                    if (enabled) {
                        InsetDivider()
                        SwitchRow(
                            checked = unifiedBar,
                            title = "合并为整条胶囊",
                            summary = "开启后整排按钮连成一条，关闭后分开显示",
                            onCheckedChange = {
                                unifiedBar = it
                                sp.edit().putBoolean(FloatingChatFooterSettings.KEY_UNIFIED_BAR, it).apply()
                            }
                        )
                    }
                    InsetDivider()
                    SwitchRow(
                        checked = immersiveNavBar,
                        title = "沉浸式导航栏",
                        summary = "让聊天界面底部导航栏背景色与聊天背景一致",
                        onCheckedChange = {
                            immersiveNavBar = it
                            sp.edit().putBoolean(FloatingChatFooterSettings.KEY_IMMERSIVE_NAV_BAR, it).apply()
                        }
                    )
                }
            }

            if (enabled) {
                item { SmallTitle(text = "玻璃效果") }
                item {
                    SettingsCard {
                        SwitchRow(
                            checked = glassEnabled,
                            title = "液态玻璃",
                            summary = if (glassSupported) {
                                "开启背景模糊和折射，关闭后改用半透明底色"
                            } else {
                                "当前系统不支持实时模糊，将使用半透明底色"
                            },
                            onCheckedChange = {
                                glassEnabled = it
                                sp.edit().putBoolean(FloatingChatFooterSettings.KEY_GLASS, it).apply()
                            }
                        )
                        if (glassEnabled) {
                            InsetDivider()
                            FloatingFooterSliderRow(
                                label = "模糊强度 ${blurRadius}dp",
                                value = blurRadius,
                                valueRange = FloatingChatFooterSettings.MIN_BLUR_RADIUS..FloatingChatFooterSettings.MAX_BLUR_RADIUS,
                                keyPoints = listOf(0f, 8f, 16f, 24f, 32f, 40f),
                                onValueChange = {
                                    blurRadius = FloatingChatFooterSettings.normalizeBlurRadius(it)
                                },
                                onValueChangeFinished = {
                                    sp.edit().putInt(FloatingChatFooterSettings.KEY_BLUR_RADIUS, blurRadius).apply()
                                }
                            )
                            InsetDivider()
                            FloatingFooterSliderRow(
                                label = "边缘折射 ${refraction}dp",
                                value = refraction,
                                valueRange = FloatingChatFooterSettings.MIN_REFRACTION..FloatingChatFooterSettings.MAX_REFRACTION,
                                keyPoints = listOf(0f, 9f, 18f, 27f, 36f),
                                onValueChange = {
                                    refraction = FloatingChatFooterSettings.normalizeRefraction(it)
                                },
                                onValueChangeFinished = {
                                    sp.edit().putInt(FloatingChatFooterSettings.KEY_REFRACTION, refraction).apply()
                                }
                            )
                            InsetDivider()
                            FloatingFooterSliderRow(
                                label = "表面不透明度 ${glassAlpha}%",
                                value = glassAlpha,
                                valueRange = FloatingChatFooterSettings.MIN_GLASS_ALPHA..FloatingChatFooterSettings.MAX_GLASS_ALPHA,
                                keyPoints = listOf(0f, 25f, 50f, 75f, 100f),
                                onValueChange = {
                                    glassAlpha = FloatingChatFooterSettings.normalizeGlassAlpha(it)
                                },
                                onValueChangeFinished = {
                                    sp.edit().putInt(FloatingChatFooterSettings.KEY_GLASS_ALPHA, glassAlpha).apply()
                                }
                            )
                            InsetDivider()
                            SwitchRow(
                                checked = dispersion,
                                title = "边缘色散",
                                summary = "给玻璃边缘加上细微彩边，会略微增加耗电",
                                onCheckedChange = {
                                    dispersion = it
                                    sp.edit().putBoolean(FloatingChatFooterSettings.KEY_DISPERSION, it).apply()
                                }
                            )
                        } else {
                            InsetDivider()
                            FloatingFooterSliderRow(
                                label = "背景不透明度 ${glassAlpha}%",
                                value = glassAlpha,
                                valueRange = FloatingChatFooterSettings.MIN_GLASS_ALPHA..FloatingChatFooterSettings.MAX_GLASS_ALPHA,
                                keyPoints = listOf(0f, 25f, 50f, 75f, 100f),
                                onValueChange = {
                                    glassAlpha = FloatingChatFooterSettings.normalizeGlassAlpha(it)
                                },
                                onValueChangeFinished = {
                                    sp.edit().putInt(FloatingChatFooterSettings.KEY_GLASS_ALPHA, glassAlpha).apply()
                                }
                            )
                        }
                    }
                }

                item { SmallTitle(text = "尺寸与间距") }
                item {
                    SettingsCard {
                        FloatingFooterSliderRow(
                            label = "圆角 ${cornerRadius}dp",
                            value = cornerRadius,
                            valueRange = FloatingChatFooterSettings.MIN_CORNER_RADIUS..FloatingChatFooterSettings.MAX_CORNER_RADIUS,
                            keyPoints = listOf(8f, 13f, 18f, 23f, 28f),
                            onValueChange = {
                                cornerRadius = FloatingChatFooterSettings.normalizeCornerRadius(it)
                            },
                            onValueChangeFinished = {
                                sp.edit().putInt(FloatingChatFooterSettings.KEY_CORNER_RADIUS, cornerRadius).apply()
                            }
                        )
                        InsetDivider()
                        FloatingFooterSliderRow(
                            label = "底部间距 ${bottomMargin}dp",
                            value = bottomMargin,
                            valueRange = FloatingChatFooterSettings.MIN_BOTTOM_MARGIN..FloatingChatFooterSettings.MAX_BOTTOM_MARGIN,
                            keyPoints = listOf(0f, 6f, 12f, 18f, 24f),
                            onValueChange = {
                                bottomMargin = FloatingChatFooterSettings.normalizeBottomMargin(it)
                            },
                            onValueChangeFinished = {
                                sp.edit().putInt(FloatingChatFooterSettings.KEY_BOTTOM_MARGIN, bottomMargin).apply()
                            }
                        )
                        InsetDivider()
                        FloatingFooterSliderRow(
                            label = "左右边距 ${sideMargin}dp",
                            value = sideMargin,
                            valueRange = FloatingChatFooterSettings.MIN_SIDE_MARGIN..FloatingChatFooterSettings.MAX_SIDE_MARGIN,
                            keyPoints = listOf(0f, 6f, 12f, 18f),
                            onValueChange = {
                                sideMargin = FloatingChatFooterSettings.normalizeSideMargin(it)
                            },
                            onValueChangeFinished = {
                                sp.edit().putInt(FloatingChatFooterSettings.KEY_SIDE_MARGIN, sideMargin).apply()
                            }
                        )
                        InsetDivider()
                        FloatingFooterSliderRow(
                            label = "输入框左内边距 ${inputPaddingLeft}dp",
                            value = inputPaddingLeft,
                            valueRange = FloatingChatFooterSettings.MIN_INPUT_PADDING..FloatingChatFooterSettings.MAX_INPUT_PADDING,
                            keyPoints = listOf(0f, 8f, 16f, 24f, 32f),
                            onValueChange = {
                                inputPaddingLeft = FloatingChatFooterSettings.normalizeInputPadding(it)
                            },
                            onValueChangeFinished = {
                                sp.edit().putInt(FloatingChatFooterSettings.KEY_INPUT_PADDING_LEFT, inputPaddingLeft).apply()
                            }
                        )
                        InsetDivider()
                        FloatingFooterSliderRow(
                            label = "输入框右内边距 ${inputPaddingRight}dp",
                            value = inputPaddingRight,
                            valueRange = FloatingChatFooterSettings.MIN_INPUT_PADDING..FloatingChatFooterSettings.MAX_INPUT_PADDING,
                            keyPoints = listOf(0f, 8f, 16f, 24f, 32f),
                            onValueChange = {
                                inputPaddingRight = FloatingChatFooterSettings.normalizeInputPadding(it)
                            },
                            onValueChangeFinished = {
                                sp.edit().putInt(FloatingChatFooterSettings.KEY_INPUT_PADDING_RIGHT, inputPaddingRight).apply()
                            }
                        )
                        InsetDivider()
                        ActionRow(
                            title = "恢复默认样式",
                            summary = "还原圆角、间距和玻璃参数",
                            onClick = {
                                FloatingChatFooterSettings.resetVisualStyle(sp)
                                unifiedBar = FloatingChatFooterSettings.DEFAULT_UNIFIED_BAR
                                glassEnabled = FloatingChatFooterSettings.DEFAULT_GLASS
                                blurRadius = FloatingChatFooterSettings.DEFAULT_BLUR_RADIUS
                                glassAlpha = FloatingChatFooterSettings.DEFAULT_GLASS_ALPHA
                                refraction = FloatingChatFooterSettings.DEFAULT_REFRACTION
                                dispersion = FloatingChatFooterSettings.DEFAULT_DISPERSION
                                cornerRadius = FloatingChatFooterSettings.DEFAULT_CORNER_RADIUS
                                bottomMargin = FloatingChatFooterSettings.DEFAULT_BOTTOM_MARGIN
                                sideMargin = FloatingChatFooterSettings.DEFAULT_SIDE_MARGIN
                                inputPaddingLeft = FloatingChatFooterSettings.DEFAULT_INPUT_PADDING_LEFT
                                inputPaddingRight = FloatingChatFooterSettings.DEFAULT_INPUT_PADDING_RIGHT
                            }
                        )
                    }
                }
            }

            item { SmallTitle(text = "加号功能面板") }
            item {
                SettingsCard {
                    SwitchRow(
                        checked = appPanelGlassEnabled,
                        title = "加号面板液态框",
                        summary = "为聊天 + 号功能页加上与底栏一致的圆角液态毛玻璃框",
                        onCheckedChange = {
                            appPanelGlassEnabled = it
                            sp.edit().putBoolean(FloatingChatFooterSettings.KEY_APP_PANEL_ENABLE, it).apply()
                        }
                    )
                    if (appPanelGlassEnabled) {
                        InsetDivider()
                        SwitchRow(
                            checked = appPanelLiquidGlass,
                            title = "液态玻璃",
                            summary = if (glassSupported) {
                                "开启背景模糊与通透玻璃质感，关闭后改用半透明底色"
                            } else {
                                "当前系统不支持实时模糊，将使用半透明底色"
                            },
                            onCheckedChange = {
                                appPanelLiquidGlass = it
                                sp.edit().putBoolean(FloatingChatFooterSettings.KEY_APP_PANEL_LIQUID_GLASS, it).apply()
                            }
                        )
                        if (appPanelLiquidGlass) {
                            InsetDivider()
                            FloatingFooterSliderRow(
                                label = "模糊强度 ${appPanelBlurRadius}dp",
                                value = appPanelBlurRadius,
                                valueRange = FloatingChatFooterSettings.MIN_APP_PANEL_BLUR_RADIUS..FloatingChatFooterSettings.MAX_APP_PANEL_BLUR_RADIUS,
                                keyPoints = listOf(0f, 8f, 16f, 24f, 32f, 40f),
                                onValueChange = {
                                    appPanelBlurRadius = FloatingChatFooterSettings.normalizeAppPanelBlurRadius(it)
                                },
                                onValueChangeFinished = {
                                    sp.edit().putInt(FloatingChatFooterSettings.KEY_APP_PANEL_BLUR_RADIUS, appPanelBlurRadius).apply()
                                }
                            )
                        }
                        InsetDivider()
                        FloatingFooterSliderRow(
                            label = "背景不透明度 ${appPanelBgAlpha}%",
                            value = appPanelBgAlpha,
                            valueRange = FloatingChatFooterSettings.MIN_APP_PANEL_BG_ALPHA..FloatingChatFooterSettings.MAX_APP_PANEL_BG_ALPHA,
                            keyPoints = listOf(0f, 25f, 50f, 75f, 100f),
                            onValueChange = {
                                appPanelBgAlpha = FloatingChatFooterSettings.normalizeAppPanelBgAlpha(it)
                            },
                            onValueChangeFinished = {
                                sp.edit().putInt(FloatingChatFooterSettings.KEY_APP_PANEL_BG_ALPHA, appPanelBgAlpha).apply()
                            }
                        )
                        InsetDivider()
                        FloatingFooterSliderRow(
                            label = "圆角角度 ${appPanelCornerRadius}dp",
                            value = appPanelCornerRadius,
                            valueRange = FloatingChatFooterSettings.MIN_APP_PANEL_CORNER_RADIUS..FloatingChatFooterSettings.MAX_APP_PANEL_CORNER_RADIUS,
                            keyPoints = listOf(6f, 14f, 22f, 30f, 40f),
                            onValueChange = {
                                appPanelCornerRadius = FloatingChatFooterSettings.normalizeAppPanelCornerRadius(it)
                            },
                            onValueChangeFinished = {
                                sp.edit().putInt(FloatingChatFooterSettings.KEY_APP_PANEL_CORNER_RADIUS, appPanelCornerRadius).apply()
                            }
                        )
                        InsetDivider()
                        FloatingFooterSliderRow(
                            label = "左右间距 ${appPanelHorizontalMargin}dp",
                            value = appPanelHorizontalMargin,
                            valueRange = FloatingChatFooterSettings.MIN_APP_PANEL_MARGIN..FloatingChatFooterSettings.MAX_APP_PANEL_MARGIN,
                            keyPoints = listOf(0f, 8f, 16f, 24f, 32f),
                            onValueChange = {
                                appPanelHorizontalMargin = FloatingChatFooterSettings.normalizeAppPanelMargin(it)
                            },
                            onValueChangeFinished = {
                                sp.edit().putInt(FloatingChatFooterSettings.KEY_APP_PANEL_HORIZONTAL_MARGIN, appPanelHorizontalMargin).apply()
                            }
                        )
                        InsetDivider()
                        FloatingFooterSliderRow(
                            label = "上下间距 ${appPanelVerticalMargin}dp",
                            value = appPanelVerticalMargin,
                            valueRange = FloatingChatFooterSettings.MIN_APP_PANEL_MARGIN..FloatingChatFooterSettings.MAX_APP_PANEL_MARGIN,
                            keyPoints = listOf(0f, 8f, 16f, 24f, 32f),
                            onValueChange = {
                                appPanelVerticalMargin = FloatingChatFooterSettings.normalizeAppPanelMargin(it)
                            },
                            onValueChangeFinished = {
                                sp.edit().putInt(FloatingChatFooterSettings.KEY_APP_PANEL_VERTICAL_MARGIN, appPanelVerticalMargin).apply()
                            }
                        )
                        InsetDivider()
                        ActionRow(
                            title = "恢复加号面板默认样式",
                            summary = "还原圆角、模糊、透明度与上下左右间距",
                            onClick = {
                                FloatingChatFooterSettings.resetAppPanelStyle(sp)
                                appPanelLiquidGlass = FloatingChatFooterSettings.DEFAULT_APP_PANEL_LIQUID_GLASS
                                appPanelCornerRadius = FloatingChatFooterSettings.DEFAULT_APP_PANEL_CORNER_RADIUS
                                appPanelBlurRadius = FloatingChatFooterSettings.DEFAULT_APP_PANEL_BLUR_RADIUS
                                appPanelBgAlpha = FloatingChatFooterSettings.DEFAULT_APP_PANEL_BG_ALPHA
                                appPanelHorizontalMargin = FloatingChatFooterSettings.DEFAULT_APP_PANEL_HORIZONTAL_MARGIN
                                appPanelVerticalMargin = FloatingChatFooterSettings.DEFAULT_APP_PANEL_VERTICAL_MARGIN
                            }
                        )
                    }
                }
            }

            item { SmallTitle(text = "长按菜单") }
            item {
                SettingsCard {
                    SwitchRow(
                        checked = menuGlassEnabled,
                        title = "长按菜单毛玻璃",
                        summary = "将聊天长按菜单背景改成与底栏一致的毛玻璃圆角样式",
                        onCheckedChange = {
                            menuGlassEnabled = it
                            sp.edit().putBoolean(FloatingChatFooterSettings.KEY_MENU_GLASS_ENABLE, it).apply()
                        }
                    )
                    if (menuGlassEnabled) {
                        InsetDivider()
                        SwitchRow(
                            checked = menuLiquidGlass,
                            title = "液态玻璃",
                            summary = if (glassSupported) {
                                "开启背景模糊和折射，关闭后改用半透明底色"
                            } else {
                                "当前系统不支持实时模糊，将使用半透明底色"
                            },
                            onCheckedChange = {
                                menuLiquidGlass = it
                                sp.edit().putBoolean(FloatingChatFooterSettings.KEY_MENU_LIQUID_GLASS, it).apply()
                            }
                        )
                        if (menuLiquidGlass) {
                            InsetDivider()
                            FloatingFooterSliderRow(
                                label = "模糊强度 ${menuBlurRadius}dp",
                                value = menuBlurRadius,
                                valueRange = FloatingChatFooterSettings.MIN_MENU_BLUR_RADIUS..FloatingChatFooterSettings.MAX_MENU_BLUR_RADIUS,
                                keyPoints = listOf(0f, 8f, 16f, 24f, 32f, 40f),
                                onValueChange = {
                                    menuBlurRadius = FloatingChatFooterSettings.normalizeMenuBlurRadius(it)
                                },
                                onValueChangeFinished = {
                                    sp.edit().putInt(FloatingChatFooterSettings.KEY_MENU_BLUR_RADIUS, menuBlurRadius).apply()
                                }
                            )
                            InsetDivider()
                            FloatingFooterSliderRow(
                                label = "边缘折射 ${menuRefraction}dp",
                                value = menuRefraction,
                                valueRange = FloatingChatFooterSettings.MIN_REFRACTION..FloatingChatFooterSettings.MAX_REFRACTION,
                                keyPoints = listOf(0f, 9f, 18f, 27f, 36f),
                                onValueChange = {
                                    menuRefraction = FloatingChatFooterSettings.normalizeRefraction(it)
                                },
                                onValueChangeFinished = {
                                    sp.edit().putInt(FloatingChatFooterSettings.KEY_MENU_REFRACTION, menuRefraction).apply()
                                }
                            )
                            InsetDivider()
                            FloatingFooterSliderRow(
                                label = "表面不透明度 ${menuBgAlpha}%",
                                value = menuBgAlpha,
                                valueRange = FloatingChatFooterSettings.MIN_MENU_BG_ALPHA..FloatingChatFooterSettings.MAX_MENU_BG_ALPHA,
                                keyPoints = listOf(0f, 25f, 50f, 75f, 100f),
                                onValueChange = {
                                    menuBgAlpha = FloatingChatFooterSettings.normalizeMenuBgAlpha(it)
                                },
                                onValueChangeFinished = {
                                    sp.edit().putInt(FloatingChatFooterSettings.KEY_MENU_BG_ALPHA, menuBgAlpha).apply()
                                }
                            )
                            InsetDivider()
                            SwitchRow(
                                checked = menuDispersion,
                                title = "边缘色散",
                                summary = "给玻璃边缘加上细微彩边，会略微增加耗电",
                                onCheckedChange = {
                                    menuDispersion = it
                                    sp.edit().putBoolean(FloatingChatFooterSettings.KEY_MENU_DISPERSION, it).apply()
                                }
                            )
                        } else {
                            InsetDivider()
                            FloatingFooterSliderRow(
                                label = "背景不透明度 ${menuBgAlpha}%",
                                value = menuBgAlpha,
                                valueRange = FloatingChatFooterSettings.MIN_MENU_BG_ALPHA..FloatingChatFooterSettings.MAX_MENU_BG_ALPHA,
                                keyPoints = listOf(0f, 25f, 50f, 75f, 100f),
                                onValueChange = {
                                    menuBgAlpha = FloatingChatFooterSettings.normalizeMenuBgAlpha(it)
                                },
                                onValueChangeFinished = {
                                    sp.edit().putInt(FloatingChatFooterSettings.KEY_MENU_BG_ALPHA, menuBgAlpha).apply()
                                }
                            )
                        }
                        InsetDivider()
                        FloatingFooterSliderRow(
                            label = "菜单圆角 ${menuCornerRadius}dp",
                            value = menuCornerRadius,
                            valueRange = FloatingChatFooterSettings.MIN_MENU_CORNER_RADIUS..FloatingChatFooterSettings.MAX_MENU_CORNER_RADIUS,
                            keyPoints = listOf(8f, 14f, 20f, 26f, 32f),
                            onValueChange = {
                                menuCornerRadius = FloatingChatFooterSettings.normalizeMenuCornerRadius(it)
                            },
                            onValueChangeFinished = {
                                sp.edit().putInt(FloatingChatFooterSettings.KEY_MENU_CORNER_RADIUS, menuCornerRadius).apply()
                            }
                        )
                        InsetDivider()
                        ColorPickerRow(
                            title = "字体颜色",
                            summary = "留空自动适配深浅色，图标同步着色",
                            value = menuTextColor,
                            allowGradient = false,
                            onReset = {
                                menuTextColor = FloatingChatFooterSettings.DEFAULT_MENU_TEXT_COLOR
                                sp.edit().putString(
                                    FloatingChatFooterSettings.KEY_MENU_TEXT_COLOR,
                                    FloatingChatFooterSettings.DEFAULT_MENU_TEXT_COLOR
                                ).apply()
                            }
                        ) { input ->
                            val limited = input.take(9)
                            menuTextColor = limited
                            val cleaned = FloatingChatFooterSettings.cleanMenuTextColor(limited)
                            if (limited.isBlank() || cleaned.isNotEmpty()) {
                                sp.edit().putString(
                                    FloatingChatFooterSettings.KEY_MENU_TEXT_COLOR,
                                    cleaned
                                ).apply()
                            }
                        }
                        InsetDivider()
                        ActionRow(
                            title = "恢复长按菜单默认样式",
                            summary = "还原玻璃效果、圆角与字体颜色",
                            onClick = {
                                FloatingChatFooterSettings.resetMenuStyle(sp)
                                menuLiquidGlass = FloatingChatFooterSettings.DEFAULT_MENU_LIQUID_GLASS
                                menuCornerRadius = FloatingChatFooterSettings.DEFAULT_MENU_CORNER_RADIUS
                                menuBlurRadius = FloatingChatFooterSettings.DEFAULT_MENU_BLUR_RADIUS
                                menuRefraction = FloatingChatFooterSettings.DEFAULT_MENU_REFRACTION
                                menuDispersion = FloatingChatFooterSettings.DEFAULT_MENU_DISPERSION
                                menuBgAlpha = FloatingChatFooterSettings.DEFAULT_MENU_BG_ALPHA
                                menuTextColor = FloatingChatFooterSettings.DEFAULT_MENU_TEXT_COLOR
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingFooterSliderRow(
    label: String,
    value: Int,
    valueRange: IntRange,
    keyPoints: List<Float>,
    onValueChange: (Int) -> Unit,
    onValueChangeFinished: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 14.dp)
    ) {
        Text(
            text = label,
            color = MiuixTheme.colorScheme.onSurface,
            fontWeight = FontWeight.Medium
        )
        Slider(
            value = value.toFloat(),
            onValueChange = { onValueChange(it.toInt()) },
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp),
            valueRange = valueRange.first.toFloat()..valueRange.last.toFloat(),
            steps = (valueRange.last - valueRange.first - 1).coerceAtLeast(0),
            onValueChangeFinished = onValueChangeFinished,
            showKeyPoints = true,
            keyPoints = keyPoints
        )
    }
}
