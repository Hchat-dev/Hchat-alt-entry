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
import h.Hchat.hooks.items.homelistcard.HomeListCardSettings
import h.Hchat.hooks.items.hometopmenu.HomeTopMenuSettings
import h.Hchat.ui.FeatureSettingsProvider
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.Slider
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.math.roundToInt

@Composable
internal fun HomeTopMenuMiuixPage(
    context: Context,
    provider: FeatureSettingsProvider,
    onBack: () -> Unit
) {
    val sp = remember { HomeTopMenuSettings.preferences(context) }
    val initial = remember { HomeTopMenuSettings.read(sp) }
    val glassSupported = remember { Build.VERSION.SDK_INT >= 33 }

    var enabled by remember { mutableStateOf(initial.enabled) }
    var glassEnabled by remember { mutableStateOf(initial.glassEnabled) }
    var cornerRadius by remember { mutableIntStateOf(initial.cornerRadius) }
    var blurRadius by remember { mutableIntStateOf(initial.blurRadius) }
    var refraction by remember { mutableIntStateOf(initial.refraction) }
    var dispersion by remember { mutableStateOf(initial.dispersion) }
    var bgAlpha by remember { mutableIntStateOf(initial.bgAlpha) }
    var textColor by remember { mutableStateOf(initial.textColor) }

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
                        title = "启用主界面右上角菜单毛玻璃",
                        summary = "将右上角加号弹出的菜单改为与底栏一致的毛玻璃圆角样式",
                        onCheckedChange = {
                            enabled = it
                            sp.edit().putBoolean(HomeTopMenuSettings.KEY_ENABLE, it).apply()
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
                                sp.edit().putBoolean(HomeTopMenuSettings.KEY_GLASS, it).apply()
                            }
                        )
                        if (glassEnabled) {
                            InsetDivider()
                            GlassSliderRow(
                                label = "模糊强度 ${blurRadius}dp",
                                value = blurRadius,
                                valueRange = HomeTopMenuSettings.MIN_BLUR_RADIUS..HomeTopMenuSettings.MAX_BLUR_RADIUS,
                                keyPoints = listOf(0f, 8f, 16f, 24f, 32f, 40f),
                                onValueChange = {
                                    blurRadius = HomeTopMenuSettings.normalizeBlurRadius(it)
                                },
                                onValueChangeFinished = {
                                    sp.edit().putInt(HomeTopMenuSettings.KEY_BLUR_RADIUS, blurRadius).apply()
                                }
                            )
                            InsetDivider()
                            GlassSliderRow(
                                label = "边缘折射 ${refraction}dp",
                                value = refraction,
                                valueRange = HomeTopMenuSettings.MIN_REFRACTION..HomeTopMenuSettings.MAX_REFRACTION,
                                keyPoints = listOf(0f, 9f, 18f, 27f, 36f),
                                onValueChange = {
                                    refraction = HomeTopMenuSettings.normalizeRefraction(it)
                                },
                                onValueChangeFinished = {
                                    sp.edit().putInt(HomeTopMenuSettings.KEY_REFRACTION, refraction).apply()
                                }
                            )
                            InsetDivider()
                            GlassSliderRow(
                                label = "表面不透明度 ${bgAlpha}%",
                                value = bgAlpha,
                                valueRange = HomeTopMenuSettings.MIN_BG_ALPHA..HomeTopMenuSettings.MAX_BG_ALPHA,
                                keyPoints = listOf(0f, 25f, 50f, 75f, 100f),
                                onValueChange = {
                                    bgAlpha = HomeTopMenuSettings.normalizeBgAlpha(it)
                                },
                                onValueChangeFinished = {
                                    sp.edit().putInt(HomeTopMenuSettings.KEY_BG_ALPHA, bgAlpha).apply()
                                }
                            )
                            InsetDivider()
                            SwitchRow(
                                checked = dispersion,
                                title = "边缘色散",
                                summary = "给玻璃边缘加上细微彩边，会略微增加耗电",
                                onCheckedChange = {
                                    dispersion = it
                                    sp.edit().putBoolean(HomeTopMenuSettings.KEY_DISPERSION, it).apply()
                                }
                            )
                        } else {
                            InsetDivider()
                            GlassSliderRow(
                                label = "背景不透明度 ${bgAlpha}%",
                                value = bgAlpha,
                                valueRange = HomeTopMenuSettings.MIN_BG_ALPHA..HomeTopMenuSettings.MAX_BG_ALPHA,
                                keyPoints = listOf(0f, 25f, 50f, 75f, 100f),
                                onValueChange = {
                                    bgAlpha = HomeTopMenuSettings.normalizeBgAlpha(it)
                                },
                                onValueChangeFinished = {
                                    sp.edit().putInt(HomeTopMenuSettings.KEY_BG_ALPHA, bgAlpha).apply()
                                }
                            )
                        }
                    }
                }
                item { SmallTitle(text = "尺寸与文字") }
                item {
                    SettingsCard {
                        GlassSliderRow(
                            label = "圆角 ${cornerRadius}dp",
                            value = cornerRadius,
                            valueRange = HomeTopMenuSettings.MIN_CORNER_RADIUS..HomeTopMenuSettings.MAX_CORNER_RADIUS,
                            keyPoints = listOf(8f, 14f, 20f, 26f, 32f),
                            onValueChange = {
                                cornerRadius = HomeTopMenuSettings.normalizeCornerRadius(it)
                            },
                            onValueChangeFinished = {
                                sp.edit().putInt(HomeTopMenuSettings.KEY_CORNER_RADIUS, cornerRadius).apply()
                            }
                        )
                        InsetDivider()
                        ColorPickerRow(
                            title = "字体颜色",
                            summary = "留空自动适配深浅色，图标同步着色",
                            value = textColor,
                            allowGradient = false,
                            onReset = {
                                textColor = HomeTopMenuSettings.DEFAULT_TEXT_COLOR
                                sp.edit().putString(
                                    HomeTopMenuSettings.KEY_TEXT_COLOR,
                                    HomeTopMenuSettings.DEFAULT_TEXT_COLOR
                                ).apply()
                            }
                        ) { input ->
                            val limited = input.take(9)
                            textColor = limited
                            val cleaned = HomeTopMenuSettings.cleanColor(limited)
                            if (limited.isBlank() || cleaned.isNotEmpty()) {
                                sp.edit().putString(HomeTopMenuSettings.KEY_TEXT_COLOR, cleaned).apply()
                            }
                        }
                        InsetDivider()
                        ActionRow(
                            title = "恢复默认样式",
                            summary = "还原玻璃效果、圆角与字体颜色",
                            onClick = {
                                HomeTopMenuSettings.resetStyle(sp)
                                glassEnabled = HomeTopMenuSettings.DEFAULT_GLASS
                                cornerRadius = HomeTopMenuSettings.DEFAULT_CORNER_RADIUS
                                blurRadius = HomeTopMenuSettings.DEFAULT_BLUR_RADIUS
                                refraction = HomeTopMenuSettings.DEFAULT_REFRACTION
                                dispersion = HomeTopMenuSettings.DEFAULT_DISPERSION
                                bgAlpha = HomeTopMenuSettings.DEFAULT_BG_ALPHA
                                textColor = HomeTopMenuSettings.DEFAULT_TEXT_COLOR
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun HomeListCardMiuixPage(
    context: Context,
    provider: FeatureSettingsProvider,
    onBack: () -> Unit
) {
    val sp = remember { HomeListCardSettings.preferences(context) }
    val initial = remember { HomeListCardSettings.read(sp) }
    val glassSupported = remember { Build.VERSION.SDK_INT >= 33 }

    var enabled by remember { mutableStateOf(initial.enabled) }
    var glassEnabled by remember { mutableStateOf(initial.glassEnabled) }
    var cornerRadius by remember { mutableIntStateOf(initial.cornerRadius) }
    var blurRadius by remember { mutableIntStateOf(initial.blurRadius) }
    var refraction by remember { mutableIntStateOf(initial.refraction) }
    var dispersion by remember { mutableStateOf(initial.dispersion) }
    var bgAlpha by remember { mutableIntStateOf(initial.bgAlpha) }
    var textColor by remember { mutableStateOf(initial.textColor) }
    var sideMargin by remember { mutableIntStateOf(initial.sideMargin) }
    var verticalGap by remember { mutableIntStateOf(initial.verticalGap) }
    var menuEnabled by remember { mutableStateOf(initial.menuEnabled) }
    var menuGlassEnabled by remember { mutableStateOf(initial.menuGlassEnabled) }
    var menuCornerRadius by remember { mutableIntStateOf(initial.menuCornerRadius) }
    var menuBlurRadius by remember { mutableIntStateOf(initial.menuBlurRadius) }
    var menuRefraction by remember { mutableIntStateOf(initial.menuRefraction) }
    var menuDispersion by remember { mutableStateOf(initial.menuDispersion) }
    var menuBgAlpha by remember { mutableIntStateOf(initial.menuBgAlpha) }
    var menuTextColor by remember { mutableStateOf(initial.menuTextColor) }
    var profileEnabled by remember { mutableStateOf(initial.profileEnabled) }
    var profileGlassEnabled by remember { mutableStateOf(initial.profileGlassEnabled) }
    var profileBlurRadius by remember { mutableIntStateOf(initial.profileBlurRadius) }
    var profileCornerRadius by remember { mutableIntStateOf(initial.profileCornerRadius) }
    var profileSideMargin by remember { mutableIntStateOf(initial.profileSideMargin) }
    var profileVerticalPadding by remember { mutableIntStateOf(initial.profileVerticalPadding) }
    var profileBgAlpha by remember { mutableIntStateOf(initial.profileBgAlpha) }
    var contactProfileEnabled by remember { mutableStateOf(initial.contactProfileEnabled) }
    var contactProfileGlassEnabled by remember { mutableStateOf(initial.contactProfileGlassEnabled) }
    var contactProfileBlurRadius by remember { mutableIntStateOf(initial.contactProfileBlurRadius) }
    var contactProfileCornerRadius by remember { mutableIntStateOf(initial.contactProfileCornerRadius) }
    var contactProfileSideMargin by remember { mutableIntStateOf(initial.contactProfileSideMargin) }
    var contactProfileVerticalPadding by remember { mutableIntStateOf(initial.contactProfileVerticalPadding) }
    var contactProfileBgAlpha by remember { mutableIntStateOf(initial.contactProfileBgAlpha) }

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
                        title = "启用主界面列表栏毛玻璃",
                        summary = "微信、通讯录、发现、我四个列表页每条改为毛玻璃圆角卡片",
                        onCheckedChange = {
                            enabled = it
                            sp.edit().putBoolean(HomeListCardSettings.KEY_ENABLE, it).apply()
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
                                sp.edit().putBoolean(HomeListCardSettings.KEY_GLASS, it).apply()
                            }
                        )
                        if (glassEnabled) {
                            InsetDivider()
                            GlassSliderRow(
                                label = "模糊强度 ${blurRadius}dp",
                                value = blurRadius,
                                valueRange = HomeListCardSettings.MIN_BLUR_RADIUS..HomeListCardSettings.MAX_BLUR_RADIUS,
                                keyPoints = listOf(0f, 8f, 16f, 24f, 32f, 40f),
                                onValueChange = {
                                    blurRadius = HomeListCardSettings.normalizeBlurRadius(it)
                                },
                                onValueChangeFinished = {
                                    sp.edit().putInt(HomeListCardSettings.KEY_BLUR_RADIUS, blurRadius).apply()
                                }
                            )
                            InsetDivider()
                            GlassSliderRow(
                                label = "边缘折射 ${refraction}dp",
                                value = refraction,
                                valueRange = HomeListCardSettings.MIN_REFRACTION..HomeListCardSettings.MAX_REFRACTION,
                                keyPoints = listOf(0f, 9f, 18f, 27f, 36f),
                                onValueChange = {
                                    refraction = HomeListCardSettings.normalizeRefraction(it)
                                },
                                onValueChangeFinished = {
                                    sp.edit().putInt(HomeListCardSettings.KEY_REFRACTION, refraction).apply()
                                }
                            )
                            InsetDivider()
                            GlassSliderRow(
                                label = "表面不透明度 ${bgAlpha}%",
                                value = bgAlpha,
                                valueRange = HomeListCardSettings.MIN_BG_ALPHA..HomeListCardSettings.MAX_BG_ALPHA,
                                keyPoints = listOf(0f, 25f, 50f, 75f, 100f),
                                onValueChange = {
                                    bgAlpha = HomeListCardSettings.normalizeBgAlpha(it)
                                },
                                onValueChangeFinished = {
                                    sp.edit().putInt(HomeListCardSettings.KEY_BG_ALPHA, bgAlpha).apply()
                                }
                            )
                            InsetDivider()
                            SwitchRow(
                                checked = dispersion,
                                title = "边缘色散",
                                summary = "给玻璃边缘加上细微彩边",
                                onCheckedChange = {
                                    dispersion = it
                                    sp.edit().putBoolean(HomeListCardSettings.KEY_DISPERSION, it).apply()
                                }
                            )
                        } else {
                            InsetDivider()
                            GlassSliderRow(
                                label = "背景不透明度 ${bgAlpha}%",
                                value = bgAlpha,
                                valueRange = HomeListCardSettings.MIN_BG_ALPHA..HomeListCardSettings.MAX_BG_ALPHA,
                                keyPoints = listOf(0f, 25f, 50f, 75f, 100f),
                                onValueChange = {
                                    bgAlpha = HomeListCardSettings.normalizeBgAlpha(it)
                                },
                                onValueChangeFinished = {
                                    sp.edit().putInt(HomeListCardSettings.KEY_BG_ALPHA, bgAlpha).apply()
                                }
                            )
                        }
                    }
                }

                item { SmallTitle(text = "尺寸、文字与间距") }
                item {
                    SettingsCard {
                        GlassSliderRow(
                            label = "圆角 ${cornerRadius}dp",
                            value = cornerRadius,
                            valueRange = HomeListCardSettings.MIN_CORNER_RADIUS..HomeListCardSettings.MAX_CORNER_RADIUS,
                            keyPoints = listOf(6f, 18f, 30f, 45f, 60f),
                            onValueChange = {
                                cornerRadius = HomeListCardSettings.normalizeCornerRadius(it)
                            },
                            onValueChangeFinished = {
                                sp.edit().putInt(HomeListCardSettings.KEY_CORNER_RADIUS, cornerRadius).apply()
                            }
                        )
                        InsetDivider()
                        ColorPickerRow(
                            title = "字体颜色",
                            summary = "留空保持微信原色，支持自定义列表文字颜色",
                            value = textColor,
                            allowGradient = false,
                            onReset = {
                                textColor = HomeListCardSettings.DEFAULT_TEXT_COLOR
                                sp.edit().putString(
                                    HomeListCardSettings.KEY_TEXT_COLOR,
                                    HomeListCardSettings.DEFAULT_TEXT_COLOR
                                ).apply()
                            }
                        ) { input ->
                            val limited = input.take(9)
                            textColor = limited
                            val cleaned = HomeListCardSettings.cleanColor(limited)
                            if (limited.isBlank() || cleaned.isNotEmpty()) {
                                sp.edit().putString(HomeListCardSettings.KEY_TEXT_COLOR, cleaned).apply()
                            }
                        }
                        InsetDivider()
                        GlassSliderRow(
                            label = "左右边距 ${sideMargin}dp",
                            value = sideMargin,
                            valueRange = HomeListCardSettings.MIN_SIDE_MARGIN..HomeListCardSettings.MAX_SIDE_MARGIN,
                            keyPoints = listOf(0f, 6f, 12f, 18f, 24f),
                            onValueChange = {
                                sideMargin = HomeListCardSettings.normalizeSideMargin(it)
                            },
                            onValueChangeFinished = {
                                sp.edit().putInt(HomeListCardSettings.KEY_SIDE_MARGIN, sideMargin).apply()
                            }
                        )
                        InsetDivider()
                        GlassSliderRow(
                            label = "上下间距 ${verticalGap}dp",
                            value = verticalGap,
                            valueRange = HomeListCardSettings.MIN_VERTICAL_GAP..HomeListCardSettings.MAX_VERTICAL_GAP,
                            keyPoints = listOf(0f, 5f, 10f, 15f, 20f),
                            onValueChange = {
                                verticalGap = HomeListCardSettings.normalizeVerticalGap(it)
                            },
                            onValueChangeFinished = {
                                sp.edit().putInt(HomeListCardSettings.KEY_VERTICAL_GAP, verticalGap).apply()
                            }
                        )
                        InsetDivider()
                        ActionRow(
                            title = "恢复默认样式",
                            summary = "还原玻璃效果、圆角、字色与间距",
                            onClick = {
                                HomeListCardSettings.resetStyle(sp)
                                glassEnabled = HomeListCardSettings.DEFAULT_GLASS
                                cornerRadius = HomeListCardSettings.DEFAULT_CORNER_RADIUS
                                blurRadius = HomeListCardSettings.DEFAULT_BLUR_RADIUS
                                refraction = HomeListCardSettings.DEFAULT_REFRACTION
                                dispersion = HomeListCardSettings.DEFAULT_DISPERSION
                                bgAlpha = HomeListCardSettings.DEFAULT_BG_ALPHA
                                textColor = HomeListCardSettings.DEFAULT_TEXT_COLOR
                                sideMargin = HomeListCardSettings.DEFAULT_SIDE_MARGIN
                                verticalGap = HomeListCardSettings.DEFAULT_VERTICAL_GAP
                            }
                        )
                    }
                }
            }

            item { SmallTitle(text = "我的资料") }
            item {
                SettingsCard {
                    SwitchRow(
                        checked = profileEnabled,
                        title = "我的资料液态",
                        summary = "将「我」页面个人资料区改为液态毛玻璃圆角卡片，状态栏同步沉浸",
                        onCheckedChange = {
                            profileEnabled = it
                            sp.edit().putBoolean(HomeListCardSettings.KEY_PROFILE_ENABLE, it).apply()
                        }
                    )
                    if (profileEnabled) {
                        InsetDivider()
                        SwitchRow(
                            checked = profileGlassEnabled,
                            title = "液态玻璃",
                            summary = if (glassSupported) {
                                "开启背景模糊效果，关闭后改用半透明底色"
                            } else {
                                "当前系统不支持实时模糊，将使用半透明底色"
                            },
                            onCheckedChange = {
                                profileGlassEnabled = it
                                sp.edit().putBoolean(HomeListCardSettings.KEY_PROFILE_GLASS, it).apply()
                            }
                        )
                        if (profileGlassEnabled) {
                            InsetDivider()
                            GlassSliderRow(
                                label = "模糊强度 ${profileBlurRadius}dp",
                                value = profileBlurRadius,
                                valueRange = HomeListCardSettings.MIN_BLUR_RADIUS..HomeListCardSettings.MAX_BLUR_RADIUS,
                                keyPoints = listOf(0f, 8f, 16f, 24f, 32f, 40f),
                                onValueChange = {
                                    profileBlurRadius = HomeListCardSettings.normalizeBlurRadius(it)
                                },
                                onValueChangeFinished = {
                                    sp.edit().putInt(
                                        HomeListCardSettings.KEY_PROFILE_BLUR_RADIUS,
                                        profileBlurRadius
                                    ).apply()
                                }
                            )
                        }
                        InsetDivider()
                        GlassSliderRow(
                            label = "背景不透明度 ${profileBgAlpha}%",
                            value = profileBgAlpha,
                            valueRange = HomeListCardSettings.MIN_BG_ALPHA..HomeListCardSettings.MAX_BG_ALPHA,
                            keyPoints = listOf(0f, 25f, 50f, 75f, 100f),
                            onValueChange = {
                                profileBgAlpha = HomeListCardSettings.normalizeBgAlpha(it)
                            },
                            onValueChangeFinished = {
                                sp.edit().putInt(
                                    HomeListCardSettings.KEY_PROFILE_BG_ALPHA,
                                    profileBgAlpha
                                ).apply()
                            }
                        )
                        InsetDivider()
                        GlassSliderRow(
                            label = "圆角大小 ${profileCornerRadius}dp",
                            value = profileCornerRadius,
                            valueRange = HomeListCardSettings.MIN_CORNER_RADIUS..HomeListCardSettings.MAX_CORNER_RADIUS,
                            keyPoints = listOf(6f, 18f, 30f, 45f, 60f),
                            onValueChange = {
                                profileCornerRadius = HomeListCardSettings.normalizeCornerRadius(it)
                            },
                            onValueChangeFinished = {
                                sp.edit().putInt(
                                    HomeListCardSettings.KEY_PROFILE_CORNER_RADIUS,
                                    profileCornerRadius
                                ).apply()
                            }
                        )
                        InsetDivider()
                        GlassSliderRow(
                            label = "左右间距 ${profileSideMargin}dp",
                            value = profileSideMargin,
                            valueRange = HomeListCardSettings.MIN_PROFILE_SIDE_MARGIN..HomeListCardSettings.MAX_PROFILE_SIDE_MARGIN,
                            keyPoints = listOf(0f, 8f, 16f, 24f, 32f),
                            onValueChange = {
                                profileSideMargin = HomeListCardSettings.normalizeProfileSideMargin(it)
                            },
                            onValueChangeFinished = {
                                sp.edit().putInt(
                                    HomeListCardSettings.KEY_PROFILE_SIDE_MARGIN,
                                    profileSideMargin
                                ).apply()
                            }
                        )
                        InsetDivider()
                        GlassSliderRow(
                            label = "上下内边距 ${profileVerticalPadding}dp",
                            value = profileVerticalPadding,
                            valueRange = HomeListCardSettings.MIN_PROFILE_VERTICAL_PADDING..HomeListCardSettings.MAX_PROFILE_VERTICAL_PADDING,
                            keyPoints = listOf(0f, 8f, 16f, 24f, 32f),
                            onValueChange = {
                                profileVerticalPadding = HomeListCardSettings.normalizeProfileVerticalPadding(it)
                            },
                            onValueChangeFinished = {
                                sp.edit().putInt(
                                    HomeListCardSettings.KEY_PROFILE_VERTICAL_PADDING,
                                    profileVerticalPadding
                                ).apply()
                            }
                        )
                        InsetDivider()
                        ActionRow(
                            title = "恢复我的资料默认样式",
                            summary = "还原模糊、圆角、背景不透明度与间距",
                            onClick = {
                                HomeListCardSettings.resetProfileStyle(sp)
                                profileGlassEnabled = HomeListCardSettings.DEFAULT_PROFILE_GLASS
                                profileBlurRadius = HomeListCardSettings.DEFAULT_PROFILE_BLUR_RADIUS
                                profileCornerRadius = HomeListCardSettings.DEFAULT_PROFILE_CORNER_RADIUS
                                profileSideMargin = HomeListCardSettings.DEFAULT_PROFILE_SIDE_MARGIN
                                profileVerticalPadding = HomeListCardSettings.DEFAULT_PROFILE_VERTICAL_PADDING
                                profileBgAlpha = HomeListCardSettings.DEFAULT_PROFILE_BG_ALPHA
                            }
                        )
                    }
                }
            }

            item { SmallTitle(text = "个人资料") }
            item {
                SettingsCard {
                    SwitchRow(
                        checked = contactProfileEnabled,
                        title = "个人资料液态",
                        summary = "将好友与自己个人资料卡界面改为液态毛玻璃圆角样式，状态栏同步沉浸",
                        onCheckedChange = {
                            contactProfileEnabled = it
                            sp.edit().putBoolean(HomeListCardSettings.KEY_CONTACT_PROFILE_ENABLE, it).apply()
                        }
                    )
                    if (contactProfileEnabled) {
                        InsetDivider()
                        SwitchRow(
                            checked = contactProfileGlassEnabled,
                            title = "液态玻璃",
                            summary = if (glassSupported) {
                                "开启背景模糊效果，关闭后改用半透明底色"
                            } else {
                                "当前系统不支持实时模糊，将使用半透明底色"
                            },
                            onCheckedChange = {
                                contactProfileGlassEnabled = it
                                sp.edit().putBoolean(HomeListCardSettings.KEY_CONTACT_PROFILE_GLASS, it).apply()
                            }
                        )
                        if (contactProfileGlassEnabled) {
                            InsetDivider()
                            GlassSliderRow(
                                label = "模糊强度 ${contactProfileBlurRadius}dp",
                                value = contactProfileBlurRadius,
                                valueRange = HomeListCardSettings.MIN_BLUR_RADIUS..HomeListCardSettings.MAX_BLUR_RADIUS,
                                keyPoints = listOf(0f, 8f, 16f, 24f, 32f, 40f),
                                onValueChange = {
                                    contactProfileBlurRadius = HomeListCardSettings.normalizeBlurRadius(it)
                                },
                                onValueChangeFinished = {
                                    sp.edit().putInt(
                                        HomeListCardSettings.KEY_CONTACT_PROFILE_BLUR_RADIUS,
                                        contactProfileBlurRadius
                                    ).apply()
                                }
                            )
                        }
                        InsetDivider()
                        GlassSliderRow(
                            label = "背景不透明度 ${contactProfileBgAlpha}%",
                            value = contactProfileBgAlpha,
                            valueRange = HomeListCardSettings.MIN_BG_ALPHA..HomeListCardSettings.MAX_BG_ALPHA,
                            keyPoints = listOf(0f, 25f, 50f, 75f, 100f),
                            onValueChange = {
                                contactProfileBgAlpha = HomeListCardSettings.normalizeBgAlpha(it)
                            },
                            onValueChangeFinished = {
                                sp.edit().putInt(
                                    HomeListCardSettings.KEY_CONTACT_PROFILE_BG_ALPHA,
                                    contactProfileBgAlpha
                                ).apply()
                            }
                        )
                        InsetDivider()
                        GlassSliderRow(
                            label = "圆角大小 ${contactProfileCornerRadius}dp",
                            value = contactProfileCornerRadius,
                            valueRange = HomeListCardSettings.MIN_CORNER_RADIUS..HomeListCardSettings.MAX_CORNER_RADIUS,
                            keyPoints = listOf(6f, 18f, 30f, 45f, 60f),
                            onValueChange = {
                                contactProfileCornerRadius = HomeListCardSettings.normalizeCornerRadius(it)
                            },
                            onValueChangeFinished = {
                                sp.edit().putInt(
                                    HomeListCardSettings.KEY_CONTACT_PROFILE_CORNER_RADIUS,
                                    contactProfileCornerRadius
                                ).apply()
                            }
                        )
                        InsetDivider()
                        GlassSliderRow(
                            label = "左右间距 ${contactProfileSideMargin}dp",
                            value = contactProfileSideMargin,
                            valueRange = HomeListCardSettings.MIN_PROFILE_SIDE_MARGIN..HomeListCardSettings.MAX_PROFILE_SIDE_MARGIN,
                            keyPoints = listOf(0f, 8f, 16f, 24f, 32f),
                            onValueChange = {
                                contactProfileSideMargin = HomeListCardSettings.normalizeProfileSideMargin(it)
                            },
                            onValueChangeFinished = {
                                sp.edit().putInt(
                                    HomeListCardSettings.KEY_CONTACT_PROFILE_SIDE_MARGIN,
                                    contactProfileSideMargin
                                ).apply()
                            }
                        )
                        InsetDivider()
                        GlassSliderRow(
                            label = "上下内边距 ${contactProfileVerticalPadding}dp",
                            value = contactProfileVerticalPadding,
                            valueRange = HomeListCardSettings.MIN_PROFILE_VERTICAL_PADDING..HomeListCardSettings.MAX_PROFILE_VERTICAL_PADDING,
                            keyPoints = listOf(0f, 8f, 16f, 24f, 32f),
                            onValueChange = {
                                contactProfileVerticalPadding =
                                    HomeListCardSettings.normalizeProfileVerticalPadding(it)
                            },
                            onValueChangeFinished = {
                                sp.edit().putInt(
                                    HomeListCardSettings.KEY_CONTACT_PROFILE_VERTICAL_PADDING,
                                    contactProfileVerticalPadding
                                ).apply()
                            }
                        )
                        InsetDivider()
                        ActionRow(
                            title = "恢复个人资料默认样式",
                            summary = "还原模糊、圆角、背景不透明度与间距",
                            onClick = {
                                HomeListCardSettings.resetContactProfileStyle(sp)
                                contactProfileGlassEnabled = HomeListCardSettings.DEFAULT_CONTACT_PROFILE_GLASS
                                contactProfileBlurRadius = HomeListCardSettings.DEFAULT_CONTACT_PROFILE_BLUR_RADIUS
                                contactProfileCornerRadius = HomeListCardSettings.DEFAULT_CONTACT_PROFILE_CORNER_RADIUS
                                contactProfileSideMargin = HomeListCardSettings.DEFAULT_CONTACT_PROFILE_SIDE_MARGIN
                                contactProfileVerticalPadding =
                                    HomeListCardSettings.DEFAULT_CONTACT_PROFILE_VERTICAL_PADDING
                                contactProfileBgAlpha = HomeListCardSettings.DEFAULT_CONTACT_PROFILE_BG_ALPHA
                            }
                        )
                    }
                }
            }

            item { SmallTitle(text = "长按菜单") }
            item {
                SettingsCard {
                    SwitchRow(
                        checked = menuEnabled,
                        title = "列表长按菜单毛玻璃",
                        summary = "将主界面长按聊天/联系人弹出的菜单改为毛玻璃圆角样式",
                        onCheckedChange = {
                            menuEnabled = it
                            sp.edit().putBoolean(HomeListCardSettings.KEY_MENU_ENABLE, it).apply()
                        }
                    )
                    if (menuEnabled) {
                        InsetDivider()
                        SwitchRow(
                            checked = menuGlassEnabled,
                            title = "液态玻璃",
                            summary = if (glassSupported) {
                                "开启背景模糊和折射，关闭后改用半透明底色"
                            } else {
                                "当前系统不支持实时模糊，将使用半透明底色"
                            },
                            onCheckedChange = {
                                menuGlassEnabled = it
                                sp.edit().putBoolean(HomeListCardSettings.KEY_MENU_GLASS, it).apply()
                            }
                        )
                        if (menuGlassEnabled) {
                            InsetDivider()
                            GlassSliderRow(
                                label = "模糊强度 ${menuBlurRadius}dp",
                                value = menuBlurRadius,
                                valueRange = HomeListCardSettings.MIN_BLUR_RADIUS..HomeListCardSettings.MAX_BLUR_RADIUS,
                                keyPoints = listOf(0f, 8f, 16f, 24f, 32f, 40f),
                                onValueChange = {
                                    menuBlurRadius = HomeListCardSettings.normalizeBlurRadius(it)
                                },
                                onValueChangeFinished = {
                                    sp.edit().putInt(HomeListCardSettings.KEY_MENU_BLUR_RADIUS, menuBlurRadius).apply()
                                }
                            )
                            InsetDivider()
                            GlassSliderRow(
                                label = "边缘折射 ${menuRefraction}dp",
                                value = menuRefraction,
                                valueRange = HomeListCardSettings.MIN_REFRACTION..HomeListCardSettings.MAX_REFRACTION,
                                keyPoints = listOf(0f, 9f, 18f, 27f, 36f),
                                onValueChange = {
                                    menuRefraction = HomeListCardSettings.normalizeRefraction(it)
                                },
                                onValueChangeFinished = {
                                    sp.edit().putInt(HomeListCardSettings.KEY_MENU_REFRACTION, menuRefraction).apply()
                                }
                            )
                            InsetDivider()
                            GlassSliderRow(
                                label = "表面不透明度 ${menuBgAlpha}%",
                                value = menuBgAlpha,
                                valueRange = HomeListCardSettings.MIN_BG_ALPHA..HomeListCardSettings.MAX_BG_ALPHA,
                                keyPoints = listOf(0f, 25f, 50f, 75f, 100f),
                                onValueChange = {
                                    menuBgAlpha = HomeListCardSettings.normalizeBgAlpha(it)
                                },
                                onValueChangeFinished = {
                                    sp.edit().putInt(HomeListCardSettings.KEY_MENU_BG_ALPHA, menuBgAlpha).apply()
                                }
                            )
                            InsetDivider()
                            SwitchRow(
                                checked = menuDispersion,
                                title = "边缘色散",
                                summary = "给玻璃边缘加上细微彩边，会略微增加耗电",
                                onCheckedChange = {
                                    menuDispersion = it
                                    sp.edit().putBoolean(HomeListCardSettings.KEY_MENU_DISPERSION, it).apply()
                                }
                            )
                        } else {
                            InsetDivider()
                            GlassSliderRow(
                                label = "背景不透明度 ${menuBgAlpha}%",
                                value = menuBgAlpha,
                                valueRange = HomeListCardSettings.MIN_BG_ALPHA..HomeListCardSettings.MAX_BG_ALPHA,
                                keyPoints = listOf(0f, 25f, 50f, 75f, 100f),
                                onValueChange = {
                                    menuBgAlpha = HomeListCardSettings.normalizeBgAlpha(it)
                                },
                                onValueChangeFinished = {
                                    sp.edit().putInt(HomeListCardSettings.KEY_MENU_BG_ALPHA, menuBgAlpha).apply()
                                }
                            )
                        }
                        InsetDivider()
                        GlassSliderRow(
                            label = "菜单圆角 ${menuCornerRadius}dp",
                            value = menuCornerRadius,
                            valueRange = HomeListCardSettings.MIN_MENU_CORNER_RADIUS..HomeListCardSettings.MAX_MENU_CORNER_RADIUS,
                            keyPoints = listOf(8f, 14f, 20f, 26f, 32f),
                            onValueChange = {
                                menuCornerRadius = HomeListCardSettings.normalizeMenuCornerRadius(it)
                            },
                            onValueChangeFinished = {
                                sp.edit().putInt(HomeListCardSettings.KEY_MENU_CORNER_RADIUS, menuCornerRadius).apply()
                            }
                        )
                        InsetDivider()
                        ColorPickerRow(
                            title = "字体颜色",
                            summary = "留空自动适配深浅色，支持自定义菜单文字颜色",
                            value = menuTextColor,
                            allowGradient = false,
                            onReset = {
                                menuTextColor = HomeListCardSettings.DEFAULT_MENU_TEXT_COLOR
                                sp.edit().putString(
                                    HomeListCardSettings.KEY_MENU_TEXT_COLOR,
                                    HomeListCardSettings.DEFAULT_MENU_TEXT_COLOR
                                ).apply()
                            }
                        ) { input ->
                            val limited = input.take(9)
                            menuTextColor = limited
                            val cleaned = HomeListCardSettings.cleanColor(limited)
                            if (limited.isBlank() || cleaned.isNotEmpty()) {
                                sp.edit().putString(HomeListCardSettings.KEY_MENU_TEXT_COLOR, cleaned).apply()
                            }
                        }
                        InsetDivider()
                        ActionRow(
                            title = "恢复长按菜单默认样式",
                            summary = "还原菜单玻璃效果、圆角与字体颜色",
                            onClick = {
                                HomeListCardSettings.resetMenuStyle(sp)
                                menuGlassEnabled = HomeListCardSettings.DEFAULT_MENU_GLASS
                                menuCornerRadius = HomeListCardSettings.DEFAULT_MENU_CORNER_RADIUS
                                menuBlurRadius = HomeListCardSettings.DEFAULT_MENU_BLUR_RADIUS
                                menuRefraction = HomeListCardSettings.DEFAULT_MENU_REFRACTION
                                menuDispersion = HomeListCardSettings.DEFAULT_MENU_DISPERSION
                                menuBgAlpha = HomeListCardSettings.DEFAULT_MENU_BG_ALPHA
                                menuTextColor = HomeListCardSettings.DEFAULT_MENU_TEXT_COLOR
                            }
                        )
                    }
                }
            }
        }
    }
}

@Composable
internal fun GlassSliderRow(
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
            onValueChange = { onValueChange(it.roundToInt()) },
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
