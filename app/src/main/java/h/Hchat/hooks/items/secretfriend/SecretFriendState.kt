package h.Hchat.hooks.items.secretfriend

import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * 密友（隐身名单）状态。
 *
 * 设计的三个要点（照 WCX 的哲学，但按 ImmX 的约束重写）：
 *
 *  1. **名单唯一来源是文件** `filesDir/Hchat/secret_friends.json`。
 *     不用 SharedPreferences：`Prefs` 没有 StringSet；而且 `:push` 进程自己缓存 SP 实例，
 *     主进程 `apply()` 之后 push 进程读到旧值，会出现「关了开关通知还在吞」这种极难查的 bug。
 *     文件带 mtime 缓存，每条通知读一次 stat 就够（几百字节，成本可忽略）。
 *
 *  2. **所有判断只走 [isHiddenNow]**。临时显示（`#show` / 设置页按钮）是纯内存态，
 *     到点自动恢复；push 进程读不到这个内存态，所以临时显示期间通知仍被抑制——这是已知取舍。
 *
 *  3. **失败 = 不隐藏**。文件不存在 / 解析失败 / 上下文未就绪，一律返回空集合，
 *     绝不让「读不到名单」变成「谁都看不见」。
 */
object SecretFriendState {

    private const val TAG = "sf"
    private const val FILE_NAME = "secret_friends.json"
    private const val SCHEMA_VERSION = 1

    /** 面开关的英文名（存进 `sf_s_<name>`） */
    object Surface {
        const val CONVERSATIONS = "conversations"
        const val CONTACTS = "contacts"
        const val SEARCH = "search"
        const val UNREAD = "unread"
        const val NEW_FRIENDS = "new_friends"
        const val MOMENTS = "moments"
        const val MOMENTS_INLINE = "moments_inline"
        const val NOTIFY = "notify"
        const val BLOCK_CHAT = "block_chat"
        const val BLOCK_PROFILE = "block_profile"
        const val CALL = "call"

        /** 设置页顺序 + 中文名 + 默认值（与 [defaultOn] 必须成对一致） */
        val all: List<Triple<String, String, Boolean>> = listOf(
            Triple(CONVERSATIONS, "主页会话隐藏", true),
            Triple(CONTACTS, "通讯录隐藏", true),
            Triple(SEARCH, "搜索结果隐藏", true),
            Triple(UNREAD, "未读角标隐藏", true),
            Triple(NEW_FRIENDS, "新的朋友隐藏", true),
            Triple(MOMENTS, "朋友圈信息流隐藏", true),
            Triple(MOMENTS_INLINE, "朋友圈赞评隐藏", true),
            Triple(NOTIFY, "消息通知隐藏", true),
            Triple(BLOCK_CHAT, "禁止进入聊天", false),
            Triple(BLOCK_PROFILE, "禁止查看资料", false),
            Triple(CALL, "拦截语音/视频通话", true),
        )

        /** 总闸关闭时一律 false */
        fun on(name: String): Boolean = SecretFriendState.surfaceOn(name)

        fun titleOf(name: String): String = all.firstOrNull { it.first == name }?.second ?: name

        fun defaultOf(name: String): Boolean = all.firstOrNull { it.first == name }?.third ?: true
    }

    // ───────────────────── 名单（文件） ─────────────────────

    private val lock = Any()
    private var cache: Set<String> = emptySet()
    private var cacheMtime = Long.MIN_VALUE
    private var cacheLoaded = false

    fun file(): File? {
        val ctx = SecretFriendRuntime.context() ?: return null
        return File(File(ctx.filesDir, "Hchat"), FILE_NAME)
    }

    /** 当前名单（只读、不可变快照）。任何异常都退化成空集合。 */
    fun hidden(): Set<String> = runCatching {
        val f = file()
        if (f == null) return emptySet()
        val mtime = if (f.exists()) f.lastModified() else 0L
        synchronized(lock) {
            if (cacheLoaded && mtime == cacheMtime) return cache
            val parsed = if (f.exists()) parse(f.readText(Charsets.UTF_8)) else emptySet()
            cache = parsed
            cacheMtime = mtime
            cacheLoaded = true
            parsed
        }
    }.onFailure { SecretFriendLog.w("$TAG: 读名单失败 ${it.message}") }.getOrDefault(emptySet())

    fun setHidden(ids: Set<String>) {
        val clean = ids.filter { it.isNotBlank() }.toSet()
        val f = file()
        if (f == null) {
            SecretFriendLog.w("$TAG: 写名单跳过，宿主上下文未就绪")
            return
        }
        runCatching {
            f.parentFile?.mkdirs()
            val obj = JSONObject()
                .put("v", SCHEMA_VERSION)
                .put("updatedAt", System.currentTimeMillis())
                .put("ids", JSONArray().apply { clean.sorted().forEach { put(it) } })
            val tmp = File(f.parentFile, "$FILE_NAME.tmp")
            tmp.writeText(obj.toString(), Charsets.UTF_8)
            if (!tmp.renameTo(f)) {
                // rename 在少数文件系统上会失败，退化成直接覆盖（最坏是短暂半截文件 → 解析失败=不隐藏）
                f.writeText(obj.toString(), Charsets.UTF_8)
                tmp.delete()
            }
            synchronized(lock) {
                cache = clean
                cacheMtime = f.lastModified()
                cacheLoaded = true
            }
            SecretFriendLog.i("$TAG: 名单已写入 ${clean.size} 人")
        }.onFailure { SecretFriendLog.e("$TAG: 写名单失败", it) }
    }

    fun add(id: String) {
        if (id.isBlank()) return
        setHidden(hidden() + id)
    }

    fun remove(id: String) {
        if (id.isBlank()) return
        setHidden(hidden() - id)
    }

    fun clear() = setHidden(emptySet())

    private fun parse(raw: String): Set<String> {
        if (raw.isBlank()) return emptySet()
        val obj = JSONObject(raw)
        if (obj.optInt("v", 0) != SCHEMA_VERSION) return emptySet()
        val arr = obj.optJSONArray("ids") ?: return emptySet()
        val out = LinkedHashSet<String>(arr.length())
        for (i in 0 until arr.length()) {
            val id = arr.optString(i, "").trim()
            if (id.isNotEmpty()) out += id
        }
        return out
    }

    // ───────────────────── 总闸 / 面开关 ─────────────────────

    fun masterOn(): Boolean = SecretFriendPrefs.getBool(SecretFriendKeys.MASTER, false)

    fun surfaceOn(name: String): Boolean =
        masterOn() && SecretFriendPrefs.getBool(SecretFriendKeys.sfSurface(name), Surface.defaultOf(name))

    /** 只在设置页写：面开关不受总闸影响，关总闸不丢各个面的选择 */
    fun setSurface(name: String, on: Boolean) {
        SecretFriendPrefs.putBool(SecretFriendKeys.sfSurface(name), on)
    }

    // ───────────────────── 临时显示（纯内存） ─────────────────────

    @Volatile
    var showUntil: Long = 0L
        private set

    fun isTemporarilyShown(): Boolean = System.currentTimeMillis() < showUntil

    fun showFor(minutes: Int) {
        val m = minutes.coerceIn(1, 24 * 60)
        showUntil = System.currentTimeMillis() + m * 60_000L
        SecretFriendLog.i("$TAG: 临时显示 $m 分钟")
    }

    fun hideNow() {
        if (showUntil != 0L) SecretFriendLog.i("$TAG: 立即恢复隐藏")
        showUntil = 0L
    }

    fun shownRemainingMinutes(): Int {
        val left = showUntil - System.currentTimeMillis()
        if (left <= 0) return 0
        return ((left + 59_999L) / 60_000L).toInt()
    }

    /**
     * 唯一判断入口：这个 id 现在要不要隐身。
     * 所有 hook 都只调它——以后加「切后台恢复」「定时计划」只改这里。
     */
    fun isHiddenNow(id: String?): Boolean {
        if (id.isNullOrBlank()) return false
        if (isTemporarilyShown()) return false
        return id in hidden()
    }

    /** 当前是否「有名单 + 总闸开 + 不在临时显示」——hook 里的快速闸门 */
    fun active(): Boolean = masterOn() && !isTemporarilyShown() && hidden().isNotEmpty()
}
