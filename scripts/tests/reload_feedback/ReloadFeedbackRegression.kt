import android.content.Context
import android.os.Bundle
import android.os.Messenger
import android.os.Process
import h.Hchat.reload.ReloadFeedback
import java.io.File
import java.nio.file.Files
import java.util.concurrent.TimeUnit

fun main(args: Array<String>) {
    if (args.firstOrNull() == "writer") {
        val context = Context(File(args[1]))
        val worker = args[2]
        repeat(args[3].toInt()) { sequence ->
            ReloadFeedback.save(context, false, "writer-$worker-$sequence")
        }
        return
    }

    val directory = Files.createTempDirectory("hchat-reload-feedback-").toFile()
    val context = Context(directory)
    val replies = mutableListOf<android.os.Message>()
    val messenger = Messenger(replies::add)
    ReloadFeedback.send(Bundle().apply { putParcelable(ReloadFeedback.REPLY, messenger) }, "ready")
    check(replies.single().arg1 == Process.myPid())
    check(replies.single().data.getString(ReloadFeedback.RESULT) == "ready")

    ReloadFeedback.save(context, true, "main-entry")
    ReloadFeedback.save(context, false, "mini-entry")
    val workers = 8
    val writesPerWorker = 30
    val processes = (0 until workers).map { worker ->
        val output = File(directory, "worker-$worker.log")
        ProcessBuilder(
            File(System.getProperty("java.home"), "bin/java").absolutePath,
            "-cp", System.getProperty("java.class.path"),
            "ReloadFeedbackRegressionKt", "writer", directory.absolutePath,
            worker.toString(), writesPerWorker.toString()
        ).redirectOutput(output).redirectErrorStream(true).start() to output
    }
    processes.forEach { (process, output) ->
        check(process.waitFor(60, TimeUnit.SECONDS)) { "writer process timed out: $output" }
        check(process.exitValue() == 0) { output.readText() }
        check(output.readText().isBlank()) { "writer reported a save failure: $output" }
    }

    val records = ReloadFeedback.history(context)
    val mainRecords = records.filter { it.second.startsWith("主进程 ·") }
    val miniRecords = records.filter { it.second.startsWith("小程序 ·") }
    check(mainRecords.size == 1 && mainRecords.single().second.endsWith("main-entry"))
    check(miniRecords.size == 5) { "expected five mini-program records, found ${miniRecords.size}" }
    val pattern = Regex("小程序 · writer-[0-7]-[0-9]+")
    check(miniRecords.all { pattern.matches(it.second) }) { miniRecords.toString() }
    check(miniRecords.map { it.second }.toSet().size == miniRecords.size)
    check(File(directory, ".hchat-reload-history.lock").isFile)
    check(directory.listFiles().orEmpty().none { it.name.startsWith(".hchat-reload") && it.extension == "tmp" })
    println("PASS: feedback reply and 240 concurrent writes across 8 processes preserve five distinct records")
}
