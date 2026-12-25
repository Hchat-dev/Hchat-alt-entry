package h.Hchat.ui.miuix

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.unit.dp
import h.Hchat.BuildConfig
import h.Hchat.dexkit.DexMethodCache
import h.Hchat.hooks.core.HookInfo
import h.Hchat.hooks.core.HookMonitor
import h.Hchat.hooks.core.HookRegistry
import h.Hchat.hooks.core.MainHotReload
import h.Hchat.hooks.core.RuntimeStats
import h.Hchat.reload.ReloadFeedback
import h.Hchat.utils.HLog
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import top.yukonga.miuix.kmp.basic.MiuixScrollBehavior
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import java.text.DateFormat
import java.util.Date
import java.util.Locale

private data class Diagnostics(
    val history: List<String>,
    val hooks: List<HookInfo>,
    val replacements: Int,
    val failures: List<String>,
    val startup: List<RuntimeStats.Startup>,
    val caches: String,
    val duration: Long
) {
    val grouped = hooks.groupBy { it.owner }
    val labels = startup.associate { it.id to it.label } + ("shared" to "共享入口")
    val sampled = hooks.filter { it.samples > 0 || it.errors > 0 }.sortedByDescending { it.totalNanos }
}

private fun diagnostics(context: Context): Diagnostics {
    val formatter = DateFormat.getDateTimeInstance()
    val history = ReloadFeedback.history(context).map { (timestamp, report) ->
        "${formatter.format(Date(timestamp))}\n$report"
    }
    val registry = HookRegistry.get()
    return Diagnostics(
        history, registry.hooks(), registry.replacements(), registry.failures(),
        RuntimeStats.snapshot().sortedByDescending { it.initNanos + it.installNanos },
        DexMethodCache.statsSummary(), RuntimeStats.durationNanos
    )
}

private fun Long.millis() = String.format(Locale.ROOT, "%.2f ms", this / 1_000_000.0)

@Composable
private fun DiagnosticText(value: String) {
    Text(value, Modifier.padding(horizontal = 16.dp, vertical = 12.dp), color = MiuixTheme.colorScheme.onSurface)
}

@Composable
internal fun ReloadDiagnosticsPage(context: Context, onBack: () -> Unit) {
    val scroll = MiuixScrollBehavior()
    var requested by remember { mutableStateOf(MainHotReload.requested(context)) }
    var sampling by remember { mutableStateOf(HookMonitor.sampling) }
    var refresh by remember { mutableIntStateOf(0) }
    var snapshot by remember { mutableStateOf<Diagnostics?>(null) }
    var showStartup by remember { mutableStateOf(false) }
    var showHistory by remember { mutableStateOf(false) }
    var showHooks by remember { mutableStateOf(false) }
    var showSamples by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(refresh) {
        snapshot = withContext(Dispatchers.IO) { diagnostics(context) }
    }
    PageScaffold(
        title = "热重载", largeTitle = "热重载", scrollBehavior = scroll,
        bottomBar = { BottomActionBar("刷新统计", { refresh++ }, "返回", onBack) }
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().nestedScroll(scroll.nestedScrollConnection),
            contentPadding = PaddingValues(top = padding.calculateTopPadding() + 8.dp, bottom = padding.calculateBottomPadding() + 84.dp)
        ) {
            item { SmallTitle(text = "完整模式 · API 102") }
            item {
                SettingsCard {
                    SwitchRow(
                        checked = requested,
                        title = "下次启动启用主进程热重载",
                        summary = "仅下一次启动进入调试模式。设置入口和脚本会暂停，再重启一次恢复完整模式。"
                    ) { checked ->
                        if (checked && !MainHotReload.canStart(context)) {
                            Toast.makeText(context, "请先同意协议并关闭平板模式和屏蔽热更新", Toast.LENGTH_LONG).show()
                        } else if (MainHotReload.request(context, checked)) {
                            requested = checked
                        } else {
                            Toast.makeText(context, "保存热重载设置失败", Toast.LENGTH_SHORT).show()
                        }
                    }
                    InsetDivider()
                    ActionRow("热重载管理", "打开模块端，查看进程版本、调整权限或请求切换。完整模式不能直接切换。") {
                        runCatching {
                            context.startActivity(Intent().apply {
                                setClassName(BuildConfig.APPLICATION_ID, "h.Hchat.reload.ReloadActivity")
                                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            })
                        }.onFailure {
                            HLog.e("[Hchat:Reload] 打开模块管理页失败", it)
                            Toast.makeText(context, "无法打开管理页，请确认已安装新版 Hchat", Toast.LENGTH_SHORT).show()
                        }
                    }
                    InsetDivider()
                    DiagnosticText("调试模式只加载已开启的功能。\n直接安装：去除朋友圈广告、解除状态词长度限制、跳过小程序视频广告。\n需要缓存：全局小程序开屏、虚拟定位、禁止拍一拍、拦截正在输入上报、移除通话媒体限制、模拟相机扫码。")
                }
            }
            val data = snapshot ?: return@LazyColumn
            item { SmallTitle(text = "重载记录 · 主进程和小程序各保留最近五条") }
            item {
                SettingsCard {
                    DiagnosticText(data.history.firstOrNull() ?: "暂无记录。覆盖安装新版后，可在这里查看各项恢复结果。")
                    if (data.history.size > 1) {
                        InsetDivider()
                        ActionRow(if (showHistory) "收起记录" else "展开全部记录", "共 ${data.history.size} 条") { showHistory = !showHistory }
                    }
                }
            }
            if (showHistory) items(data.history.drop(1)) { record -> SettingsCard { DiagnosticText(record) } }
            item { SmallTitle(text = "本次微信启动") }
            item {
                SettingsCard {
                    ActionRow("功能初始化 · ${data.duration.millis()}", "共 ${data.startup.size} 项，按同步耗时排序。点击展开或收起。") {
                        showStartup = !showStartup
                    }
                    InsetDivider()
                    DiagnosticText("方法缓存 · ${data.caches}")
                }
            }
            if (showStartup) items(data.startup) { entry ->
                SettingsCard {
                    DiagnosticText(buildString {
                        append("${entry.label} · ${entry.state}\n初始化 ${entry.initNanos.millis()} · 同步安装 ${entry.installNanos.millis()}")
                        if (entry.attempts > 0) append("\n后台安装 ${entry.attempts} 次 · 累计 ${entry.asyncNanos.millis()}")
                    })
                }
            }
            item { SmallTitle(text = "Hook 诊断 · ${data.hooks.size} 个已注册") }
            item {
                SettingsCard {
                    SwitchRow(sampling, "本进程性能采样", "默认关闭，每个 Hook 每 64 次调用抽样一次，不统计原方法执行时间，不记录消息、SQL 或参数。") {
                        sampling = it
                        HookMonitor.sampling = it
                        refresh++
                    }
                    InsetDivider()
                    ActionRow("采样和异常 · ${data.sampled.size} 项", "按累计采样耗时排序，操作目标页面后点刷新。") { showSamples = !showSamples }
                    InsetDivider()
                    ActionRow("按功能查看 · ${data.grouped.size} 组", "同槽位重复替换 ${data.replacements} 次。展开查看方法和优先级。") { showHooks = !showHooks }
                    if (data.failures.isNotEmpty()) {
                        InsetDivider()
                        DiagnosticText("最近的注册失败（重试成功也保留）\n" + data.failures.joinToString("\n"))
                    }
                }
            }
            if (showSamples) items(data.sampled) { hook ->
                SettingsCard {
                    DiagnosticText(buildString {
                        append("${data.labels[hook.owner] ?: hook.owner} · ${hook.name}")
                        if (hook.samples > 0) append("\n${hook.samples} 个样本 · 平均 ${(hook.totalNanos / hook.samples).millis()} · 峰值 ${hook.peakNanos.millis()}")
                        if (hook.errors > 0) append("\n记录到 ${hook.errors} 次回调异常")
                        if (hook.cooling) append(" · 暂停中")
                    })
                }
            }
            if (showHooks) items(data.grouped.keys.sortedByDescending { data.grouped[it]?.size }) { owner ->
                val hooks = data.grouped.getValue(owner)
                SettingsCard {
                    InfoRow(data.labels[owner] ?: owner, "${hooks.size} 个") { expanded = if (owner == expanded) null else owner }
                    if (expanded == owner) DiagnosticText(hooks.joinToString("\n") { "${it.name} · 优先级 ${it.priority}" })
                }
            }
        }
    }
}
