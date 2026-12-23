package h.Hchat.hooks.items.secretfriend

/** 纯 SQL 注入逻辑，独立于 Xposed Hook，便于单元测试。 */
internal object SecretFriendSqlPolicy {
    fun injectCondition(sql: String, condition: String): String? {
        val semi = sql.trimEnd().endsWith(";")
        val body = if (semi) sql.trimEnd().removeSuffix(";") else sql
        val insertionPoint = listOf(" order by ", " group by ", " limit ")
            .map { body.indexOf(it, ignoreCase = true) }
            .filter { it >= 0 }
            .minOrNull() ?: body.length
        val head = body.substring(0, insertionPoint)
        val tail = body.substring(insertionPoint)
        if (Regex("\\bor\\s+[\\w.]*\\s*=\\s*'[^']*'\\s*$", RegexOption.IGNORE_CASE).containsMatchIn(head)) {
            return null
        }
        val connector = if (head.contains(" where ", ignoreCase = true)) " AND " else " WHERE "
        return head + connector + condition + tail + if (semi) ";" else ""
    }
}
