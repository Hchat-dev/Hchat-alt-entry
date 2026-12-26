package h.Hchat.ui.miuix

import android.app.Activity
import android.content.Context
import android.widget.Toast
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import h.Hchat.hooks.items.secretfriend.SecretFriendKeys
import h.Hchat.hooks.items.secretfriend.SecretFriendPanel
import h.Hchat.hooks.items.secretfriend.SecretFriendPrefs
import h.Hchat.hooks.items.secretfriend.SecretFriendRuntime
import h.Hchat.hooks.items.secretfriend.SecretFriendState
import h.Hchat.ui.FeatureSettingsProvider
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle

@Composable
internal fun SecretFriendMiuixPage(
    context: Context,
    provider: FeatureSettingsProvider,
    onBack: () -> Unit
) {
    val sp = remember { SecretFriendPrefs.preferences(context) }
    val listState = rememberLazyListState()
    val scrollBehavior = MiuixScrollBehavior()
    val activity = LocalContext.current as? Activity
    var tick by remember { mutableIntStateOf(0) }

    val status = remember(tick) {
        when {
            !SecretFriendState.masterOn() -> "总闸关闭，所有面都不生效"
            SecretFriendState.hidden().isEmpty() -> "名单为空，先在下方管理名单"
            SecretFriendState.isTemporarilyShown() ->
                "临时显示中，剩余 ${SecretFriendState.shownRemainingMinutes()} 分钟"
            else -> "已隐身 ${SecretFriendState.hidden().size} 人"
        }
    }

    fun refresh() {
        tick++
        SecretFriendRuntime.refreshHome(activity?.classLoader)
    }

    PageScaffold(
        title = provider.title(),
        largeTitle = provider.title(),
        scrollBehavior = scrollBehavior,
        bottomBar = { BottomActionBar("返回", onBack) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().nestedScroll(scrollBehavior.nestedScrollConnection),
            state = listState,
            contentPadding = PaddingValues(
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 84.dp
            )
        ) {
            item { SmallTitle(text = "密友功能") }
            item {
                SettingsCard {
                    SwitchRow(
                        sp,
                        SecretFriendKeys.MASTER,
                        "密友功能总开关",
                        "关闭后所有面立即失效，名单保留；通知抑制需重启微信才彻底解除。",
                        false
                    )
                }
            }
            item {
                SettingsCard {
                    InfoRow("当前状态", status)
                }
            }
            item { SmallTitle(text = "显示范围") }
            items(SecretFriendState.Surface.all) { (name, title, default) ->
                SettingsCard {
                    SwitchRow(
                        sp,
                        SecretFriendKeys.sfSurface(name),
                        title,
                        surfaceHint(name),
                        default
                    )
                }
            }
            item { SmallTitle(text = "名单与快捷入口") }
            item {
                SettingsCard {
                    ActionRow("管理密友名单", SecretFriendPanel.summary()) {
                        if (activity == null) {
                            Toast.makeText(context, "当前页面无法打开名单", Toast.LENGTH_SHORT).show()
                        } else {
                            SecretFriendPanel.show(activity) { refresh() }
                        }
                    }
                }
            }
            item {
                SettingsCard {
                    ActionRow(
                        if (SecretFriendState.isTemporarilyShown()) "立即恢复隐藏"
                        else "临时全部显示 ${SecretFriendPrefs.getInt(SecretFriendKeys.SF_SHOW_MINUTES, 10)} 分钟",
                        if (SecretFriendState.isTemporarilyShown()) "三击标题或点击这里恢复隐藏"
                        else "到点自动恢复隐藏；期间会话、通讯录、搜索全部可见"
                    ) {
                        if (SecretFriendState.isTemporarilyShown()) {
                            SecretFriendState.hideNow()
                        } else {
                            val minutes = SecretFriendPrefs.getInt(SecretFriendKeys.SF_SHOW_MINUTES, 10)
                            SecretFriendState.showFor(minutes)
                        }
                        refresh()
                    }
                }
            }
            item {
                SettingsCard {
                    SwitchRow(
                        sp,
                        SecretFriendKeys.SF_TRIPLE_TAP,
                        "双击/长按标题切换显隐",
                        "在主页顶部标题“微信”上 500ms 内双击，或长按 2 秒，临时显示或恢复隐藏联系人。",
                        SecretFriendKeys.DEFAULT_TRIPLE_TAP
                    )
                }
            }
            item {
                SettingsCard {
                    SwitchRow(
                        sp,
                        SecretFriendKeys.SF_DEBUG_SQL,
                        "调试：打印 SQL 形状",
                        "排查“改了不生效”时打开，日志前缀 sf-probe；正常使用请关闭。",
                        false
                    )
                }
            }
        }
    }
}

private fun surfaceHint(name: String): String = when (name) {
    SecretFriendState.Surface.CONVERSATIONS -> "主页会话列表里不再出现（含下拉刷新）"
    SecretFriendState.Surface.CONTACTS -> "通讯录列表、@选择器、群聊计数"
    SecretFriendState.Surface.SEARCH -> "全局搜索搜不到会话/联系人/聊天记录"
    SecretFriendState.Surface.UNREAD -> "未读角标与「N 条未读」不计他"
    SecretFriendState.Surface.NEW_FRIENDS -> "新的朋友列表、头像条与红点"
    SecretFriendState.Surface.MOMENTS -> "朋友圈信息流里看不到他发的"
    SecretFriendState.Surface.MOMENTS_INLINE -> "朋友圈的赞/评列表里不出现他"
    SecretFriendState.Surface.NOTIFY -> "来消息不弹通知、不响铃（需重启微信后生效）"
    SecretFriendState.Surface.BLOCK_CHAT -> "点名单内会话直接退回（默认关）"
    SecretFriendState.Surface.BLOCK_PROFILE -> "点名单内资料页直接退回（默认关）"
    SecretFriendState.Surface.CALL -> "拦截名单内联系人的语音/视频通话请求"
    else -> ""
}
