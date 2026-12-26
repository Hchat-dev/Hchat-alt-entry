import android.content.Context
import h.Hchat.hooks.core.MainHotReload
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit

fun main(args: Array<String>) {
    val directory = File(args.single(), "reload-host")
    check(directory.mkdir())
    val host = Context(directory)
    val loader = host.javaClass.classLoader
    check(!MainHotReload.requested(host))
    check(!MainHotReload.consume(null) && !MainHotReload.consume(""))
    check(!MainHotReload.request(host, true))
    host.accepted = true
    for (conflict in listOf("tablet", "disable_hot_update")) {
        host.enabled.add(conflict)
        check(!MainHotReload.request(host, true) && !MainHotReload.requested(host))
        host.enabled.clear()
        check(MainHotReload.request(host, true))
        host.enabled.add(conflict)
        check(!MainHotReload.canStart(host))
        check(MainHotReload.request(host, false) && !MainHotReload.requested(host))
        host.enabled.clear()
    }
    check(MainHotReload.request(host, true) && MainHotReload.requested(host))
    val start = CountDownLatch(1)
    val claims = List(8) {
        FutureTask {
            check(start.await(5, TimeUnit.SECONDS))
            MainHotReload.consume(directory.absolutePath)
        }.also { Thread(it).start() }
    }
    start.countDown()
    check(claims.count { it.get(5, TimeUnit.SECONDS) } == 1)
    check(!MainHotReload.requested(host) && !MainHotReload.consume(directory.absolutePath))
    check(MainHotReload.install(host, loader) && host.attempts.isEmpty())

    host.enabled.addAll(listOf("status_text_limit", "disable_pat", "fake_location", "block_typing_report"))
    host.disabledKeys.add("disable_pat_enabled")
    host.cacheMiss = "fake_location"
    host.failure = "status_text_limit"
    check(!MainHotReload.install(host, loader))
    check(host.attempts.size == 3 && host.attempts.toSet() == host.enabled - "disable_pat")
    host.attempts.clear()
    host.failure = null
    host.cacheMiss = null
    host.disabledKeys.clear()
    host.enabled.addAll(listOf("remove_moments_ads", "skip_mini_program_video_ads", "auto_original_image", "skip_global_mini_program_splash_ads"))
    host.enabled.addAll(listOf("call_media_limit", "fake_scan_camera", "fake_voice_duration"))
    check(MainHotReload.install(host, loader))
    check(host.attempts.size == 11 && host.attempts.toSet() == host.enabled)
    check(!MainHotReload.requested(host))
    println("PASS: main reload conflicts, cancellation, one-shot claims, global switches and isolated failures")
}
