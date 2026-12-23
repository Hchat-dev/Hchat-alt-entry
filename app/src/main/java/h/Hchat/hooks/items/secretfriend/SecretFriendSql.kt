package h.Hchat.hooks.items.secretfriend

import android.database.Cursor
import h.Hchat.hooks.core.FeatureContext
import h.Hchat.hooks.items.secretfriend.SecretFriendState
import de.robv.android.xposed.XC_MethodHook
import java.lang.reflect.Method
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * 密友的 L1：SQL 查询期改写。
 *
 * 为什么在 SQL 层做（照 WCX 的结论）：
 *  微信的会话/通讯录/搜索列表几乎全部从 SQLite 读，而且读请求大多收敛到同一个 wrapper
 *  `(String sql, String[] args) -> Cursor` 上。在那里注入 `username NOT IN (...)`，
 *  上层无论怎么拼 UI 都查不出这个人——而且不改数据、不删会话、随时可逆。
 *
 * 两条通道都要装：
 *  A. storage wrapper（`og5.k0` 一类，覆盖 rconversation / rcontact / fmessage_conversation）；
 *  B. `SQLiteDatabase#rawQuery / rawQueryWithFactory`（覆盖 FTS 全局搜索等直连查询）。
 *
 * 三条铁律（踩过的坑，不能省）：
 *  1. 空名单先返回：`NOT IN ()` 是 SQLite 语法错误，会把整个搜索/列表搞挂；
 *  2. 单行 getter 不能注入（`username = ?`、`where rowid=`、`encrypttalker=`）：
 *     注进去之后微信自己查不到人，消息入库/会话定位会连锁坏掉；
 *  3. 只在 `order by / group by / limit` 之前插，且绝不碰以裸 OR 结尾的 WHERE
 *     （`AND` 优先级高于 `OR`，会绑到最后一个操作数）。
 */
object SecretFriendSql {

    private const val TAG = "sf-sql"

    private val rewritten = AtomicInteger(0)
    private val probeSeen = ConcurrentHashMap.newKeySet<String>()

    /** 名单面板自己查 rcontact 时要绕开改写，否则「密友」会从名单里消失，永远删不掉 */
    private val bypass = ThreadLocal<Boolean>()

    fun <T> bypassing(block: () -> T): T {
        val old = bypass.get()
        bypass.set(true)
        return try {
            block()
        } finally {
            bypass.set(old)
        }
    }

    private class Rule(
        val name: String,
        val surface: String,
        val matches: (lower: String) -> Boolean,
        val condition: (hidden: Set<String>) -> String,
    )

    private const val GROUP_COUNT_PREFIX =
        "select count(username) from rcontact where type & 1 !=0 and type & 32 =0 and type & 8 =0 and verifyflag & 8 = 0"
    private const val CONTACT_COUNT_BARE_OR_TAIL = "or username = 'weixin'"

    private val unreadPredicate = Regex("unreadcount\\s*>\\s*0", RegexOption.IGNORE_CASE)

    private val rules: List<Rule> = listOf(
        Rule(
            "conversation-list", SecretFriendState.Surface.CONVERSATIONS,
            { l ->
                l.contains("select") && l.contains("from rconversation") &&
                    l.contains("conversationtime") && l.contains("unreadcount") && l.contains("digestuser") &&
                    !l.contains("username = ?") && !l.contains("username=?") &&
                    !l.contains("username = '") && !l.contains("username='") &&
                    !l.contains("username not in")
            },
        ) { "rconversation.username NOT IN (${it.toSqlList()})" },

        Rule(
            "conversation-search", SecretFriendState.Surface.SEARCH,
            { l ->
                l.contains("select") && l.contains("from rconversation") &&
                    l.contains(" like ") && l.contains(" where ") &&
                    !l.contains(" join ") && !l.contains("parentref") &&
                    !l.contains("from rconversation c") &&
                    !l.contains("username = ?") && !l.contains("username=?") &&
                    !l.contains("username='") && !l.contains("username = '") &&
                    !l.contains("username not in")
            },
        ) { "rconversation.username NOT IN (${it.toSqlList()})" },

        Rule(
            "contact-list", SecretFriendState.Surface.CONTACTS,
            { l ->
                // 8.0.79 通讯录列表实测形状：select rcontact.username from rcontact where ... order by showHead, ...
                // （pyInitial/quanPin 只出现在 ORDER BY 里，不保证一定有 select 列，所以按 showhead/order by 认）
                l.contains("select") && l.contains("from rcontact") &&
                    l.contains(" order by ") &&
                    !l.contains("where rowid=") && !l.contains("encryptusername=") &&
                    !l.contains("username = ?") && !l.contains("username=?") &&
                    !l.contains("username = '") && !l.contains("username='")
            },
        ) { "rcontact.username NOT IN (${it.toSqlList()})" },

        Rule(
            "new-friends", SecretFriendState.Surface.NEW_FRIENDS,
            { l ->
                l.contains("select") && l.contains("from fmessage_conversation") &&
                    !l.contains("encrypttalker=") && !l.contains("talker not in")
            },
        ) { "talker NOT IN (${it.toSqlList()})" },

        Rule(
            "unread-count", SecretFriendState.Surface.UNREAD,
            { l ->
                l.contains("select") && l.contains("rconversation") &&
                    unreadPredicate.containsMatchIn(l) && !l.contains("username not in")
            },
        ) { "rconversation.username NOT IN (${it.toSqlList()})" },

        Rule(
            "moments-comments", SecretFriendState.Surface.MOMENTS_INLINE,
            { l -> l.contains("from snscomment") && !l.contains("talker not in") },
        ) { "talker NOT IN (${it.toSqlList()})" },

        Rule(
            "group-count", SecretFriendState.Surface.CONTACTS,
            { l -> l.startsWith(GROUP_COUNT_PREFIX) && !l.contains(CONTACT_COUNT_BARE_OR_TAIL) },
        ) { "rcontact.username NOT IN (${it.toSqlList()})" },

        Rule(
            "exdevice-rank", SecretFriendState.Surface.CONTACTS,
            { l -> l.startsWith("select *, rowid from harddevicerankinfo") && l.contains("order by score") },
        ) { "username NOT IN (${it.toSqlList()})" },
    )

    // ───────────────────── 安装 ─────────────────────

    /** 返回给人看的 detail；一条通道都没挂上时抛异常（由 Feature 记 FAIL） */
    fun install(context: FeatureContext, cl: ClassLoader): String {
        val parts = mutableListOf<String>()
        val wrapper = runCatching { hookWrapper(context, cl) }.getOrElse {
            SecretFriendLog.w("$TAG: wrapper 通道失败 ${it.message}")
            "wrapper 0（${it.javaClass.simpleName}）"
        }
        parts += wrapper
        parts += hookRawQuery(cl)
        val total = wrapperCount + rawCount
        if (total == 0) throw IllegalStateException("SQL 入口一个都没挂上：${parts.joinToString("；")}")
        return parts.joinToString("；") + "；命中 $total 处"
    }

    private var wrapperCount = 0
    private var rawCount = 0

    private val hookedWrapperClasses = java.util.Collections.synchronizedSet(HashSet<Class<*>>())
    private val hookedMethods = java.util.Collections.synchronizedSet(HashSet<Method>())

    private fun hookWrapper(context: FeatureContext, cl: ClassLoader): String {
        var classes = 0
        runCatching {
            val finder = context.dexFinder()
            var wrapperClass = finder.sqliteDbWrapperClass
            if (wrapperClass == null) {
                runCatching { finder.resolveDatabaseApi() }
                wrapperClass = finder.sqliteDbWrapperClass
            }
            if (wrapperClass != null) {
                SecretFriendLog.i("$TAG: wrapper 类=${wrapperClass.name}")
                if (hookWrapperClass(wrapperClass) > 0) classes++
            } else {
                SecretFriendLog.i("$TAG: wrapper 类尚未就绪")
            }
        }.onFailure { SecretFriendLog.w("$TAG: 取 wrapper 失败 ${it.message}") }

        wrapperCount = classes
        SecretFriendLog.i("$TAG: wrapper 查询入口挂了 $classes 个类")
        return if (classes == 0) "wrapper 0（DB 未就绪）" else "wrapper $classes 类"
    }

    /** 在 wrapper 类上挂所有 `(String[, String[], int]) -> Cursor` 方法；同一个类只挂一次 */
    private fun hookWrapperClass(cls: Class<*>): Int {
        if (!hookedWrapperClasses.add(cls)) return 0
        var n = 0
        var matched = 0
        for (m in cls.methods) {
            val ps = m.parameterTypes
            if (!Cursor::class.java.isAssignableFrom(m.returnType)) continue
            val sqlQuery = ps.size == 2 && ps[0] == String::class.java && ps[1] == Array<String>::class.java
            // WCX 的咽喉点是 `g(String sql, String[] args, int)`；HostDb 用的是 2 参 `B/t`。两种都要挂。
            val sqlQueryWithFlag = ps.size == 3 && ps[0] == String::class.java &&
                ps[1] == Array<String>::class.java &&
                (ps[2] == Int::class.javaPrimitiveType || ps[2] == Integer::class.java)
            if (!sqlQuery && !sqlQueryWithFlag) continue
            // 子类与基类可能暴露同一个 Method；同一个方法只挂一次，免得一条 SQL 被改写两遍
            if (!hookedMethods.add(m)) continue
            matched++
            if (SecretFriendHooks.hook(m, queryHook)) n++
        }
        SecretFriendLog.i("$TAG: wrapper 类 ${cls.name} 匹配 $matched 个查询入口，挂上 $n 个")
        return n
    }

    private fun hookRawQuery(cl: ClassLoader): String {
        var n = 0
        val missing = mutableListOf<String>()
        for (cn in listOf(
            "com.tencent.wcdb.compat.SQLiteDatabase",
            "com.tencent.wcdb.database.SQLiteDatabase",
            "android.database.sqlite.SQLiteDatabase",
        )) {
            val cls = SecretFriendHooks.loadClass(cl, cn)
            if (cls == null) {
                missing += cn
                continue
            }
            var hit = 0
            for (m in cls.declaredMethods) {
                if (m.name != "rawQuery" && m.name != "rawQueryWithFactory") continue
                if (m.parameterTypes.none { it == String::class.java }) continue
                if (SecretFriendHooks.hook(m, queryHook)) hit++
            }
            if (hit == 0) missing += "$cn(方法)" else n += hit
        }
        rawCount = n
        SecretFriendLog.i("$TAG: rawQuery 挂 $n 个入口${if (missing.isEmpty()) "" else "，缺 ${missing.joinToString("、")}"}")
        return "rawQuery $n" + if (missing.isEmpty()) "" else "（缺 ${missing.size}）"
    }

    // ───────────────────── hook 体 ─────────────────────

    private val queryHook = object : XC_MethodHook() {
        override fun beforeHookedMethod(param: MethodHookParam) {
            try {
                if (bypass.get() == true) return
                for (i in param.args.indices) {
                    val sql = param.args[i] as? String ?: continue
                    if (!looksLikeSql(sql)) continue
                    probe(sql)
                    val out = rewriteFts(sql) ?: rewriteMomentsFeed(sql) ?: rewriteWrapper(sql) ?: continue
                    if (out != sql) param.args[i] = out
                }
            } catch (t: Throwable) {
                // 改写失败必须退化成「不隐藏」，绝不能把异常抛回微信的查询路径
                SecretFriendLog.e("$TAG: SQL 改写异常（已忽略）", t)
            }
        }
    }

    private fun looksLikeSql(s: String): Boolean {
        if (s.length < 16) return false
        val h = s.trimStart()
        if (h.length < 6) return false
        return h.startsWith("select", true) || h.startsWith("with", true)
    }

    // ───────────────────── 改写器 ─────────────────────

    /** wrapper 通道：8 条规则，覆盖会话/搜索/通讯录/新的朋友/未读/赞评/群数/微信运动 */
    fun rewriteWrapper(sql: String): String? {
        if (!SecretFriendState.active()) return null
        val hidden = SecretFriendState.hidden()
        if (hidden.isEmpty()) return null
        val debug = SecretFriendPrefs.getBool(SecretFriendKeys.SF_DEBUG_SQL, false)
        val lower = sql.lowercase()
        val rule = rules.firstOrNull { it.matches(lower) && SecretFriendState.surfaceOn(it.surface) } ?: run {
            if (debug && lower.contains(" from rcontact") && lower.contains("order by")) {
                SecretFriendLog.w("$TAG: 通讯录形状未命中规则（${sql.take(240)}…）")
            }
            return null
        }
        val cond = rule.condition(hidden)
        val out = injectCondition(sql, cond) ?: run {
            if (debug) SecretFriendLog.w("$TAG: ${rule.name} 注入失败（${sql.take(240)}…）")
            return null
        }
        val n = rewritten.incrementAndGet()
        if (n <= 20 || debug) {
            SecretFriendLog.i("$TAG: ${rule.name} 隐藏 ${hidden.size} 人 → ${out.take(220)}…")
        }
        return out
    }

    /** FTS 通道：全局搜索命中密友的聊天记录/联系人时把它滤掉 */
    fun rewriteFts(sql: String): String? {
        if (!SecretFriendState.active()) return null
        if (!SecretFriendState.surfaceOn(SecretFriendState.Surface.SEARCH)) return null
        val hidden = SecretFriendState.hidden()
        if (hidden.isEmpty()) return null

        // 服务通知搜索：联系人列是 talker（aux_index 恒为 'notifymessage'，包一层没用）
        if (sql.contains("FTS5MetaServiceNotify", false)) {
            if (sql.contains("talker not in", true)) return null
            return wrapWithNotIn(sql, "talker", hidden)
        }

        // 共同群聊/群聊计数/成员建议的映射表：谓词必须进 ON 子句，追加到外层 WHERE 会引用不到列
        rewriteChatroomMembers(sql, hidden)?.let { return it }

        val lower = sql.lowercase()
        val auxIndexShape = Regex(
            "^select (fts5metacontact|fts5metatophits|fts5metakefucontact|fts5metafeature|fts5metaweapp|" +
                "fts5metafinderfollow|fts5metafavorite|fts5metachatroommember|fts5metaweshop|" +
                "fts5metaaihistory|fts5metaaihistorychat)\\.docid,",
        ).containsMatchIn(lower) ||
            lower.startsWith("select type, subtype, entity_id, aux_index,") ||
            lower.startsWith("select fts5metamessage.docid,") ||
            lower.startsWith("select aux_index from fts5indexchatroommember")

        if (auxIndexShape) {
            if (auxIndexPinned(sql)) return null
            return wrapWithNotIn(sql, "aux_index", hidden)
        }

        // 8.0.80 起表名走 String.format 模板，字段顺序也变了：按「select + fts5meta* 表 + aux_index 列」识别
        if (lower.startsWith("select") &&
            Regex("\\bfrom\\s+fts5meta[a-z0-9_]+").containsMatchIn(lower) &&
            lower.contains("aux_index") &&
            !lower.contains("fts5metaservicenotify") &&
            !lower.contains("fts5metasoshistory") &&
            !lower.contains("aux_index not in")
        ) {
            if (auxIndexPinned(sql)) return null
            return injectCondition(sql, "aux_index NOT IN (${hidden.toSqlList()})")
        }
        return null
    }

    /** 朋友圈信息流：只认主信息流，个人主页（SnsInfo.userName=）不碰 */
    fun rewriteMomentsFeed(sql: String): String? {
        if (!SecretFriendState.active()) return null
        if (!SecretFriendState.surfaceOn(SecretFriendState.Surface.MOMENTS)) return null
        val hidden = SecretFriendState.hidden()
        if (hidden.isEmpty()) return null
        if (!sql.contains("from SnsInfo", false)) return null
        if (sql.contains("SnsInfo.userName=", false)) return null
        if (sql.contains("SnsInfo.userName not in", true)) return null
        if (!sql.trimStart().startsWith("select", true)) return null

        val filter = "SnsInfo.userName NOT IN (${hidden.toSqlList()})"
        val rawMarker = "(sourceType & 2 != 0 )"
        val enhancedMarker = "(1=1)"
        // 8.0.79 improve 时间线实测有三种形状，都要覆盖：
        //   ① 老形状 (sourceType & 2 != 0 ) ② EnhanceQuery 改写后的 (1=1)
        //   ③ 时间线缓存预载：select *,rowid from SnsInfo where (localFlag in (...)) order by rowid asc
        // ③ 之前漏掉，信息流一直能看到人；统一兜底用 injectCondition 追加到 WHERE/ORDER BY 之前。
        val out = when {
            sql.contains(rawMarker) -> sql.replaceFirst(rawMarker, rawMarker + " AND $filter ")
            sql.contains(enhancedMarker) -> sql.replaceFirst(enhancedMarker, enhancedMarker + " AND $filter ")
            else -> injectCondition(sql, filter) ?: return null
        }
        if (out == sql) return null
        if (SecretFriendPrefs.getBool(SecretFriendKeys.SF_DEBUG_SQL, false)) {
            SecretFriendLog.i("$TAG: moments-feed 隐藏 ${hidden.size} 人 → ${out.take(260)}…")
        }
        return out
    }

    private fun auxIndexPinned(sql: String): Boolean =
        Regex("aux_index\\s*=\\s*[?']", RegexOption.IGNORE_CASE).containsMatchIn(sql)

    private fun rewriteChatroomMembers(sql: String, hidden: Set<String>): String? {
        if (!sql.contains("FTS5ChatRoomMembers")) return null
        val list = hidden.toSqlList()
        val filter = "chatroom NOT IN ($list) AND member NOT IN ($list)"
        if (sql.contains("FTS5ChatRoomMembers ON (aux_index = chatroom)")) {
            return sql.replace(
                "FTS5ChatRoomMembers ON (aux_index = chatroom)",
                "FTS5ChatRoomMembers ON (aux_index = chatroom AND $filter)",
            )
        }
        if (sql.contains("FROM FTS5ChatRoomMembers, ") && !sql.contains(';')) {
            return injectCondition(sql, filter)
        }
        return null
    }

    private fun wrapWithNotIn(sql: String, column: String, hidden: Set<String>): String =
        "SELECT * FROM (${sql.trimEnd().removeSuffix(";")}) AS a WHERE $column NOT IN (${hidden.toSqlList()});"

    /**
     * 在 ORDER BY / GROUP BY / LIMIT 之前插入谓词。
     * 语句以 `;` 结尾时插在分号之前（否则条件会落在语句外面）。
     */
    fun injectCondition(sql: String, condition: String): String? =
        SecretFriendSqlPolicy.injectCondition(sql, condition)

    private fun Set<String>.toSqlList(): String = joinToString(",") { "'${it.replace("'", "''")}'" }

    // ───────────────────── 探针（默认关，改锚点前先开） ─────────────────────

    private fun probe(sql: String) {
        if (!SecretFriendPrefs.getBool(SecretFriendKeys.SF_DEBUG_SQL, false)) return
        val l = sql.lowercase()
        if (!(l.contains("rconversation") || l.contains("rcontact") || l.contains("fmessage_conversation") ||
                l.contains("snsinfo"))
        ) return
        val key = l.take(120)
        if (probeSeen.add(key) && probeSeen.size <= 300) {
            SecretFriendLog.i("sf-probe: ${sql.take(700)}")
        }
    }

    /** 自检用：已改写次数 */
    fun hitCount(): Int = rewritten.get()
}
