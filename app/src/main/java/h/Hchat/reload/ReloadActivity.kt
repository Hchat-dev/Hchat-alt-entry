package h.Hchat.reload

import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.Messenger
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import h.Hchat.BuildConfig
import h.Hchat.preferences.ReloadPolicy
import h.Hchat.ui.miuix.ActionRow
import h.Hchat.ui.miuix.HchatMiuixTheme
import h.Hchat.ui.miuix.InfoRow
import h.Hchat.ui.miuix.InsetDivider
import h.Hchat.ui.miuix.SettingsCard
import h.Hchat.ui.miuix.SwitchRow
import h.Hchat.utils.HLog
import io.github.libxposed.service.HookedTarget
import io.github.libxposed.service.HotReloadResult
import io.github.libxposed.service.XposedService
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import top.yukonga.miuix.kmp.basic.SmallTitle
import top.yukonga.miuix.kmp.basic.Text
import top.yukonga.miuix.kmp.theme.MiuixTheme
import kotlin.coroutines.resume

private const val WECHAT_PACKAGE = "com.tencent.mm"

class ReloadActivity : ComponentActivity() {
    private var refresh by mutableStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val services = (application as ReloadApplication).services
        setContentView(ComposeView(this).apply {
            setContent {
                HchatMiuixTheme(context) {
                    val connected by services.collectAsState()
                    Column(
                        Modifier.fillMaxSize().background(MiuixTheme.colorScheme.background)
                            .systemBarsPadding().verticalScroll(rememberScrollState()).padding(vertical = 18.dp)
                    ) {
                        Text("API 102 控制台", Modifier.padding(horizontal = 24.dp), fontSize = 26.sp)
                        if (connected.isEmpty()) {
                            SmallTitle("正在等待框架连接，请确认 Hchat 已启用且框架支持 API 102。")
                        }
                        for (service in connected) key(service) { FrameworkPanel(service, refresh) }
                    }
                }
            }
        })
    }

    override fun onResume() {
        super.onResume()
        refresh++
    }
}

private data class Snapshot(
    val name: String,
    val capabilities: String,
    val remote: Boolean,
    val remoteFilesCount: Int,
    val scope: List<String>,
    val main: Boolean,
    val appBrand: Boolean,
    val sampling: Boolean,
    val targets: List<HookedTarget>
)

private fun XposedService.snapshot(): Snapshot {
    check(apiVersion >= XposedService.API_102) { "框架服务版本低于 102" }
    val props = frameworkProperties
    val hasRemote = (props and XposedService.PROP_CAP_REMOTE) != 0L
    val hasSystem = (props and XposedService.PROP_CAP_SYSTEM) != 0L
    val hasProtection = (props and XposedService.PROP_RT_API_PROTECTION) != 0L
    val caps = buildList {
        if (hasRemote) add("远程配置/文件")
        if (hasProtection) add("API保护")
        if (hasSystem) add("SystemServer")
    }.ifEmpty { listOf("基础能力") }.joinToString(" · ")
    val preferences = if (hasRemote) runCatching { getRemotePreferences(ReloadPolicy.GROUP) }.getOrNull() else null
    val remoteFilesCount = if (hasRemote) runCatching { listRemoteFiles().size }.getOrDefault(0) else 0
    val currentScope = runCatching { scope.sorted() }.getOrDefault(emptyList())
    return Snapshot(
        name = "$frameworkName $frameworkVersion ($frameworkVersionCode) · API $apiVersion",
        capabilities = caps,
        remote = preferences != null,
        remoteFilesCount = remoteFilesCount,
        scope = currentScope,
        main = preferences?.getBoolean(ReloadPolicy.MAIN, true) ?: true,
        appBrand = preferences?.getBoolean(ReloadPolicy.APP_BRAND, true) ?: true,
        sampling = preferences?.getBoolean(ReloadPolicy.SAMPLING, false) ?: false,
        targets = runningTargets.filter { target ->
            val process = target.processName
            process.startsWith(WECHAT_PACKAGE) && (':' !in process || process.substringAfter(':').startsWith("appbrand"))
        }.sortedBy { it.processName }
    )
}

private suspend fun XposedService.requestWeChatScope(): String {
    val result = withTimeoutOrNull(30_000) {
        suspendCancellableCoroutine<String> { continuation ->
            requestScope(listOf(WECHAT_PACKAGE), object : XposedService.OnScopeEventListener {
                override fun onScopeRequestApproved(approved: List<String>) {
                    if (continuation.isActive) {
                        continuation.resume("作用域已批准：${approved.joinToString(", ")}")
                    }
                }

                override fun onScopeRequestFailed(message: String) {
                    if (continuation.isActive) {
                        continuation.resume("作用域申请未通过：$message")
                    }
                }
            })
        }
    }
    return result ?: "等待作用域审批超时，请手动在框架管理器中勾选微信"
}

private suspend fun XposedService.reload(target: HookedTarget): String {
    val feedback = CompletableDeferred<String>()
    val reply = Messenger(Handler(Looper.getMainLooper()) { message ->
        if (message.arg1 == target.pid) {
            message.data.getString(ReloadFeedback.RESULT)?.take(1024)?.let { feedback.complete(it) }
        }
        true
    })
    val extras = Bundle().apply { putParcelable(ReloadFeedback.REPLY, reply) }
    val result = withTimeoutOrNull(15_000) {
        suspendCancellableCoroutine<HotReloadResult> { continuation ->
            hotReloadModule(target, extras) { _, result ->
                if (continuation.isActive) continuation.resume(result)
            }
        }
    } ?: return "等待结果超时，请刷新进程列表"
    val detail = if (result.status() == HotReloadResult.Status.SUCCEEDED || result.status() == HotReloadResult.Status.FAILED) {
        withTimeoutOrNull(1200) { feedback.await() }
    } else null
    return when (result.status()) {
        HotReloadResult.Status.SUCCEEDED -> "框架已切换 · " + (detail ?: "未收到恢复报告，请查看微信内的热重载记录或框架日志")
        HotReloadResult.Status.FAILED -> detail ?: result.message()?.let { "切换失败：$it" } ?: "旧版本拒绝切换，请检查模式或等待进程空闲"
        HotReloadResult.Status.UNSUPPORTED -> "此进程不支持热重载，请重启微信"
        HotReloadResult.Status.IN_PROGRESS -> "该进程正在重载，请稍后刷新"
        HotReloadResult.Status.PROCESS_DIED -> "该进程已退出"
    }
}

@Composable
private fun FrameworkPanel(service: XposedService, refresh: Int) {
    val scope = rememberCoroutineScope()
    var current by remember { mutableStateOf<Snapshot?>(null) }
    var status by remember { mutableStateOf("") }
    var lastReport by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    fun run(action: suspend () -> String) {
        if (busy) return
        busy = true
        scope.launch {
            try {
                status = withContext(Dispatchers.IO) { action() }
                current = withContext(Dispatchers.IO) { service.snapshot() }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                HLog.e("[Hchat:Reload] 框架服务调用失败", error)
                status = "操作失败：" + (error.message ?: error.javaClass.simpleName)
            } finally {
                busy = false
            }
        }
    }
    fun save(key: String, enabled: Boolean) = run {
        check(service.getRemotePreferences(ReloadPolicy.GROUP).edit().putBoolean(key, enabled).commit()) {
            "保存远程设置失败，请重新连接框架"
        }
        "远程设置已同步"
    }
    LaunchedEffect(refresh) { run { "" } }
    SmallTitle(current?.name ?: "框架服务")
    SettingsCard {
        ActionRow("刷新框架与进程状态", if (busy) "正在处理…" else status.ifEmpty { "当前模块版本 ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})" }) {
            run { "" }
        }
        val snapshot = current ?: return@SettingsCard
        InsetDivider()
        InfoRow("框架特性", "${snapshot.capabilities}${if (snapshot.remote) " · 远程文件 ${snapshot.remoteFilesCount}" else ""}")
        InsetDivider()
        val hasWeChatScope = snapshot.scope.any { it == WECHAT_PACKAGE || it.startsWith("$WECHAT_PACKAGE.") }
        if (hasWeChatScope) {
            InfoRow("模块作用域", snapshot.scope.joinToString(", "))
        } else {
            ActionRow("申请启用微信作用域", "当前未勾选 $WECHAT_PACKAGE，点击向框架发起作用域授权") {
                run { service.requestWeChatScope() }
            }
        }
        InsetDivider()
        if (snapshot.remote) {
            SwitchRow(snapshot.sampling, "全局开启 Hook 性能采样", "每 64 次抽样一次，默认关闭", !busy) {
                save(ReloadPolicy.SAMPLING, it)
            }
        } else InfoRow("远程设置", "当前框架不支持 PROP_CAP_REMOTE")
    }
    val snapshot = current ?: return
    if (lastReport.isNotEmpty()) {
        SmallTitle("最近一次手动请求")
        SettingsCard {
            Text(lastReport, Modifier.padding(16.dp), color = MiuixTheme.colorScheme.onSurface, fontSize = 14.sp)
        }
    }
    val reloadable = snapshot.targets.filter { target ->
        target.state == HookedTarget.State.STALE || target.state == HookedTarget.State.FAILED
    }
    SmallTitle("已加载 Hchat 的进程 · ${snapshot.targets.size}")
    SettingsCard {
        if (reloadable.isNotEmpty() && !busy) {
            ActionRow("一键重载全部待更新进程 (${reloadable.size})", "按顺序触发 API 102 热重载并汇总恢复报告") {
                run {
                    val reports = reloadable.map { target ->
                        val title = "${if (target.processName == WECHAT_PACKAGE) "微信主进程" else target.processName} · PID ${target.pid}"
                        "$title\n${service.reload(target)}"
                    }
                    withContext(Dispatchers.Main) { lastReport = reports.joinToString("\n\n") }
                    "已完成 ${reloadable.size} 个进程的重载请求"
                }
            }
            InsetDivider()
        }
        if (snapshot.targets.isEmpty()) InfoRow("暂无进程", "启动微信后刷新")
        snapshot.targets.forEachIndexed { index, target ->
            if (index > 0) InsetDivider()
            val name = if (target.processName == WECHAT_PACKAGE) "微信主进程" else target.processName
            val title = "$name · PID ${target.pid}"
            val state = when (target.state) {
                HookedTarget.State.UP_TO_DATE -> "已是最新"
                HookedTarget.State.RELOADING -> "重载中"
                HookedTarget.State.STALE -> "仍在使用旧版本"
                HookedTarget.State.FAILED -> "上次重载未完成"
            }
            val label = "版本 ${target.loadedVersionCode} / ${BuildConfig.VERSION_CODE} · $state"
            if (!busy && (target.state == HookedTarget.State.STALE || target.state == HookedTarget.State.FAILED)) {
                ActionRow(title, "$label · 点击请求重载") {
                    run {
                        val result = service.reload(target)
                        withContext(Dispatchers.Main) { lastReport = "$title\n$result" }
                        "请求已结束，详见手动请求记录"
                    }
                }
            } else InfoRow(title, label)
        }
    }
}
