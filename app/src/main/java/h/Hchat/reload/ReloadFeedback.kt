package h.Hchat.reload

import android.content.Context
import android.os.Bundle
import android.os.Message
import android.os.Messenger
import android.os.Process
import h.Hchat.utils.HLog
import java.io.File
import java.io.RandomAccessFile
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.locks.LockSupport

object ReloadFeedback {
    const val REPLY = "hchat.reload.reply.v1"
    const val RESULT = "hchat.reload.result.v1"
    private const val HISTORY_LOCK = ".hchat-reload-history.lock"

    @JvmStatic
    @Suppress("DEPRECATION")
    fun send(extras: Bundle?, summary: String) {
        runCatching {
            val reply = extras?.getParcelable<Messenger>(REPLY) ?: return
            val message = Message.obtain()
            message.arg1 = Process.myPid()
            message.data = Bundle().apply { putString(RESULT, summary) }
            reply.send(message)
        }.onFailure { HLog.e("[Hchat:Reload] 无法回传结果", it) }
    }

    private fun file(context: Context, main: Boolean, index: Int): File {
        val name = if (main) ".hchat-last-main-reload" else ".hchat-last-mini-reload"
        return File(context.dataDir, if (index == 0) name else "$name.$index")
    }

    @JvmStatic
    fun save(context: Context, main: Boolean, summary: String) {
        runCatching {
            withHistoryLock(context) {
                val temp = File.createTempFile(".hchat-reload", ".tmp", context.dataDir)
                try {
                    temp.writeText(summary)
                    for (index in 4 downTo 1) {
                        val previous = file(context, main, index - 1)
                        if (previous.isFile) move(previous, file(context, main, index))
                    }
                    move(temp, file(context, main, 0))
                } finally {
                    temp.delete()
                }
            }
        }.onFailure { HLog.e("[Hchat:Reload] 无法保存重载摘要", it) }
    }

    internal fun history(context: Context): List<Pair<Long, String>> = withHistoryLock(context) {
        listOf(true, false).flatMap { main ->
            val label = if (main) "主进程" else "小程序"
            (0..4).mapNotNull { index ->
                runCatching {
                    val record = file(context, main, index)
                    if (!record.isFile || record.length() !in 1..8192) return@mapNotNull null
                    record.lastModified() to "$label · ${record.readText()}"
                }.getOrNull()
            }
        }
    }.sortedByDescending { it.first }

    private inline fun <T> withHistoryLock(context: Context, action: () -> T): T {
        val lockFile = File(context.dataDir, HISTORY_LOCK)
        RandomAccessFile(lockFile, "rw").use { lockAccess ->
            val channel = lockAccess.channel
            while (true) {
                val lock: FileLock? = try {
                    channel.tryLock()
                } catch (_: OverlappingFileLockException) {
                    null
                }
                if (lock != null) return lock.use { action() }
                if (Thread.currentThread().isInterrupted) {
                    throw InterruptedException("等待重载历史记录锁时线程已中断")
                }
                LockSupport.parkNanos(10_000_000L)
            }
        }
        error("重载历史记录锁已关闭")
    }

    private fun move(source: File, target: File) {
        try {
            Files.move(
                source.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
