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
import h.Hchat.hooks.core.FrameworkInfo
import h.Hchat.hooks.core.HookInfo
import h.Hchat.hooks.core.HookMonitor
import h.Hchat.hooks.core.HookRegistry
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
    val framework: FrameworkInfo?,
    val history: List<String>,
    val hooks: List<HookInfo>,
    val replacements: Int,
    val deoptimized: Int,
    val failures: List<String>,
    val startup: List<RuntimeStats.Startup>,
    val caches: String,
    val duration: Long
) {
    val grouped = hooks.groupBy { it.owner }
    val nativeCount = hooks.count { it.nativeHook }
    val labels = startup.associate { it.id to it.label } + ("shared" to "共享入口") + ("entry" to "模块入口")
    val sampled = hooks.filter { it.samples > 0 || it.errors > 0 }.sortedByDescending { it.totalNanos }
}

private fun diagnostics(context: Context): Diagnostics {
    val formatter = DateFormat.getDateTimeInstance()
    val history = ReloadFeedback.history(context).map { (timestamp, report) ->
        "${formatter.format(Date(timestamp))}\n$report"
    }
    val registry = HookRegistry.get()
    return Diagnostics(
        registry.frameworkInfo(), history, registry.hooks(), registry.replacements(), registry.deoptimized(),
        registry.failures(), RuntimeStats.snapshot().sortedByDescending { it.initNanos + it.installNanos },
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
            val fw = snapshot?.framework
            val fwTitle = if (fw != null) {
                "${fw.name} ${fw.version} · API ${fw.apiVersion}"
            } else {
                "完整模式 · API 102"
            }
            item { SmallTitle(text = fwTitle) }
            item {
                SettingsCard {
                    if (fw != null) {
                        val caps = buildList {
                            if (fw.supportsRemote) add("远程配置/文件")
                            if (fw.hasApiProtection) add("API保护")
                            if (fw.supportsSystem) add("SystemServer")
                        }.ifEmpty { listOf("基础能力") }.joinToString(" · ")
                        InfoRow("框架能力", caps)
                        InsetDivider()
                    }
                    InfoRow("主进程热重载", if (HookRegistry.get().allowsHotReload()) "已默认开启（全量模式，覆盖安装自动生效）" else "当前进程未就绪")
                    InsetDivider()
                    ActionRow("API 102 控制台", "打开模块端，查看作用域/能力、调整远程开关或一键重载进程。") {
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
            item { SmallTitle(text = "Hook 诊断 · 原生 ${data.nativeCount}/${data.hooks.size}${if (data.deoptimized > 0) " · 去优化 ${data.deoptimized}" else ""}") }
            item {
                SettingsCard {
                    SwitchRow(sampling, "本进程性能采样", "默认关闭，也可在模块控制台全局开启；每个 Hook 每 64 次调用抽样一次。") {
                        sampling = it
                        HookMonitor.sampling = it
                        refresh++
                    }
                    InsetDivider()
                    ActionRow("采样和异常 · ${data.sampled.size} 项", "按累计采样耗时排序，操作目标页面后点刷新。") { showSamples = !showSamples }
                    InsetDivider()
                    ActionRow("按功能查看 · ${data.grouped.size} 组", "原生 Chain ${data.nativeCount} · 同槽位替换 ${data.replacements} 次。展开查看方法。") { showHooks = !showHooks }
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
                    if (expanded == owner) DiagnosticText(hooks.joinToString("\n") { "${it.name} · ${if (it.nativeHook) "原生" else "兼容"} · 优先级 ${it.priority}" })
                }
            }
        }
    }
}
