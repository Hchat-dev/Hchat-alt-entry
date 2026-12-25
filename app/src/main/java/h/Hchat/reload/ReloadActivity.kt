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
                        Text("热重载管理", Modifier.padding(horizontal = 24.dp), fontSize = 26.sp)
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
    val remote: Boolean,
    val main: Boolean,
    val appBrand: Boolean,
    val targets: List<HookedTarget>
)

private fun XposedService.snapshot(): Snapshot {
    check(apiVersion >= XposedService.API_102) { "框架服务版本低于 102" }
    val preferences = if (frameworkProperties and XposedService.PROP_CAP_REMOTE != 0L) {
        getRemotePreferences(ReloadPolicy.GROUP)
    } else null
    return Snapshot(
        "$frameworkName $frameworkVersion · API $apiVersion", preferences != null,
        preferences?.getBoolean(ReloadPolicy.MAIN, true) ?: true,
        preferences?.getBoolean(ReloadPolicy.APP_BRAND, true) ?: true,
        runningTargets.filter { target ->
            val process = target.processName
            process.startsWith("com.tencent.mm") && (':' !in process || process.substringAfter(':').startsWith("appbrand"))
        }
            .sortedBy { it.processName }
    )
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
            hotReloadModule(target, extras) { _, result -> continuation.resume(result) }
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
        "设置已保存"
    }
    LaunchedEffect(refresh) { run { "" } }
    SmallTitle(current?.name ?: "框架服务")
    SettingsCard {
        ActionRow("刷新进程列表", if (busy) "正在处理…" else status.ifEmpty { "仅显示微信主进程及小程序进程" }) {
            run { "" }
        }
        val snapshot = current ?: return@SettingsCard
        InsetDivider()
        if (snapshot.remote) {
            SwitchRow(snapshot.main, "允许主进程调试", "仍需在微信内预约下一次启动，完整模式需重启", !busy) {
                save(ReloadPolicy.MAIN, it)
            }
            InsetDivider()
            SwitchRow(snapshot.appBrand, "允许小程序热重载", "只允许已初始化且可安全退出的进程", !busy) {
                save(ReloadPolicy.APP_BRAND, it)
            }
        } else InfoRow("远程设置", "当前框架不支持，沿用本地规则")
    }
    val snapshot = current ?: return
    if (lastReport.isNotEmpty()) {
        SmallTitle("最近一次手动请求")
        SettingsCard {
            Text(lastReport, Modifier.padding(16.dp), color = MiuixTheme.colorScheme.onSurface, fontSize = 14.sp)
        }
    }
    SmallTitle("已加载 Hchat 的进程 · ${snapshot.targets.size}")
    SettingsCard {
        if (snapshot.targets.isEmpty()) InfoRow("暂无进程", "启动微信后刷新")
        snapshot.targets.forEachIndexed { index, target ->
            if (index > 0) InsetDivider()
            val main = ':' !in target.processName
            val allowed = if (main) snapshot.main else snapshot.appBrand
            val name = if (target.processName == "com.tencent.mm") "微信主进程" else target.processName
            val title = "$name · PID ${target.pid}"
            val state = when (target.state) {
                HookedTarget.State.UP_TO_DATE -> "已是最新"
                HookedTarget.State.RELOADING -> "重载中"
                HookedTarget.State.STALE -> "仍在使用旧版本"
                HookedTarget.State.FAILED -> "上次重载未完成"
            }
            val label = "版本 ${target.loadedVersionCode} · $state"
            if (allowed && !busy && (target.state == HookedTarget.State.STALE || target.state == HookedTarget.State.FAILED)) {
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
