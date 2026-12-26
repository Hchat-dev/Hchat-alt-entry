package h.Hchat.hooks.items.homesidebar

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.LruCache
import java.io.File
import java.util.UUID

/**
 * 侧滑栏图片卡：选择、复制进模块私有目录、解码、清理。
 *
 * 布局里只存路径，文件落在 filesDir/hchat_home_sidebar/images/ 下的 uuid.img；
 * 卸载/清缓存后文件没了，卡片会退化成「图片加载失败，点击替换」。
 */
object SidebarImageStore {

    const val REQ_PICK = 0x1A2B

    private const val MAX_BYTES = 50L * 1024 * 1024
    private const val MAX_PIXELS = 50_000_000L
    private const val MAX_SIDE = 2048

    /** 只缓存最近几张卡的解码结果（按条目数，单个位图已采样到长边 ≤2048） */
    private val cache = LruCache<String, Bitmap>(6)

    /** 正在等系统选择器回传的卡片 id */
    @Volatile
    var pendingCardId: String? = null
        private set

    val isPending: Boolean get() = pendingCardId != null

    /** 取走当前等待回传的卡片 id（取完清空） */
    fun consumePending(): String? {
        val id = pendingCardId
        pendingCardId = null
        return id
    }

    fun launch(act: Activity, cardId: String): Boolean {
        pendingCardId = cardId
        val intents = ArrayList<Intent>()
        if (Build.VERSION.SDK_INT >= 33) {
            intents.add(Intent(MediaStore.ACTION_PICK_IMAGES).apply { type = "image/*" })
        }
        intents.add(Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
        })
        intents.add(Intent(Intent.ACTION_GET_CONTENT).apply { type = "image/*" })
        for (i in intents) {
            val ok = runCatching { act.startActivityForResult(i, REQ_PICK) }.isSuccess
            if (ok) return true
        }
        pendingCardId = null
        return false
    }

    /** onActivityResult 回传：把图片拷进私有目录，返回新路径 */
    fun handleResult(ctx: Context, data: Intent?): String? = runCatching {
        val uri = data?.data ?: return null
        importImage(ctx, uri)
    }.onFailure { SidebarLog.w("sidebar-image: 导入失败 ${it.message}") }.getOrNull()

    private fun importImage(ctx: Context, uri: Uri): String? {
        val resolver = ctx.contentResolver
        val dir = File(ctx.filesDir, "hchat_home_sidebar/images").apply { mkdirs() }
        val target = File(dir, UUID.randomUUID().toString() + ".img")
        val bytes = resolver.openInputStream(uri)?.use { it.readBytes() } ?: return null
        if (bytes.size > MAX_BYTES) throw IllegalStateException("图片过大")
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        val w = opts.outWidth
        val h = opts.outHeight
        if (w <= 0 || h <= 0) return null
        if (w.toLong() * h > MAX_PIXELS) throw IllegalStateException("像素过大")
        if (maxOf(w, h).toDouble() / minOf(w, h) > 100) throw IllegalStateException("宽高比过于极端")
        target.writeBytes(bytes)
        SidebarLog.i("sidebar-image: 导入 ${target.name} ${target.length() / 1024}KB ${w}x$h")
        return target.absolutePath
    }

    /** 按卡片尺寸采样解码（长边 <=2048），带 LruCache */
    fun decode(path: String, reqW: Int, reqH: Int): Bitmap? {
        if (path.isBlank()) return null
        val key = "$path@${reqW}x$reqH"
        cache.get(key)?.let { return it }
        if (!File(path).exists()) return null
        return runCatching {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(path, bounds)
            var sample = 1
            while (bounds.outWidth / sample > MAX_SIDE || bounds.outHeight / sample > MAX_SIDE) sample *= 2
            val bmp = BitmapFactory.decodeFile(path, BitmapFactory.Options().apply { inSampleSize = sample })
                ?: return null
            cache.put(key, bmp)
            bmp
        }.getOrNull()
    }

    fun sizeOf(path: String): Pair<Int, Int>? {
        if (!File(path).exists()) return null
        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(path, opts)
        return if (opts.outWidth > 0) opts.outWidth to opts.outHeight else null
    }

    /** 清掉布局里已没人引用的图片文件 */
    fun cleanup(ctx: Context, referenced: Collection<String>) {
        runCatching {
            val dir = File(ctx.filesDir, "hchat_home_sidebar/images")
            val keep = referenced.filter { it.isNotBlank() }.map { File(it).name }.toSet()
            dir.listFiles()?.forEach { f ->
                if (f.name !in keep && f.delete()) SidebarLog.i("sidebar-image: 清理 ${f.name}")
            }
        }
    }
}
