package h.Hchat.hooks.items.homesidebar

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * 实时黄金行情（对标 IMM v22 的 SidebarGold）。
 *
 * 数据源：新浪财经 hq.sinajs.cn（GB18030，必须带 Referer: finance.sina.com.cn）。
 * 字段按新浪 hq 通用布局：0 最新价、4 最高、5 最低、6 时间、7 昨收、8 今开（外盘无今开）。
 * 涨跌按 A 股习惯红涨绿跌，颜色在 UI 层处理。
 */
object SidebarGold {

    const val SYM_AUTD = "AUTD"
    const val SYM_AU9999 = "AU9999"
    const val SYM_XAU = "XAU"
    const val SYM_GC = "GC"
    const val SYM_XAU_CNY = "XAU_CNY"

    data class Symbol(val id: String, val name: String, val unit: String)

    val SYMBOLS = listOf(
        Symbol(SYM_AUTD, "黄金T+D", "元/克"),
        Symbol(SYM_AU9999, "沪金99", "元/克"),
        Symbol(SYM_XAU, "伦敦金", "美元/盎司"),
        Symbol(SYM_GC, "纽约黄金", "美元/盎司"),
        Symbol(SYM_XAU_CNY, "国际金价", "元/克"),
    )

    fun validSymbol(sym: String?): String = if (sym != null && SYMBOLS.any { it.id == sym }) sym else ""

    fun nameOf(sym: String): String = SYMBOLS.firstOrNull { it.id == sym }?.name ?: "黄金T+D"
    fun unitOf(sym: String): String = SYMBOLS.firstOrNull { it.id == sym }?.unit ?: "元/克"

    class Quote {
        var symbol: String = SYM_AUTD
        var name: String = "黄金T+D"
        var unit: String = "元/克"
        var price: Double = 0.0
        var open: Double = 0.0
        var high: Double = 0.0
        var low: Double = 0.0
        var prevClose: Double = 0.0
        var time: String = ""
        var source: String = "新浪财经"
        var fetchedAt: Long = 0L
        var hasOpen: Boolean = true
        var ok: Boolean = false
        var error: String = ""

        val change: Double get() = price - prevClose
        val changePct: Double get() = if (prevClose > 0) change / prevClose * 100.0 else 0.0
    }

    private val PREF_CACHE = "sidebar_gold_cache"

    private val loading = HashSet<String>()

    fun cached(sym: String): Quote? {
        val raw = SidebarPrefs.getString(PREF_CACHE, null) ?: return null
        return runCatching {
            val root = JSONObject(raw)
            val o = root.optJSONObject(sym) ?: return@runCatching null
            Quote().apply {
                symbol = sym
                name = nameOf(sym)
                unit = unitOf(sym)
                price = o.optDouble("price", 0.0)
                open = o.optDouble("open", 0.0)
                high = o.optDouble("high", 0.0)
                low = o.optDouble("low", 0.0)
                prevClose = o.optDouble("prev", 0.0)
                time = o.optString("time")
                source = o.optString("source", "新浪财经")
                fetchedAt = o.optLong("at", 0L)
                hasOpen = o.optBoolean("hasOpen", true)
                ok = price > 0
            }
        }.getOrNull()
    }

    private fun saveCache(q: Quote) {
        runCatching {
            val root = SidebarPrefs.getString(PREF_CACHE, null)?.let { JSONObject(it) } ?: JSONObject()
            root.put(q.symbol, JSONObject().apply {
                put("price", q.price)
                put("open", q.open)
                put("high", q.high)
                put("low", q.low)
                put("prev", q.prevClose)
                put("time", q.time)
                put("source", q.source)
                put("at", q.fetchedAt)
                put("hasOpen", q.hasOpen)
            })
            SidebarPrefs.putString(PREF_CACHE, root.toString())
        }
    }

    /** 阻塞抓一条行情；内部做并发去重（同一品种同时只发一个请求） */
    fun refresh(sym: String): Quote? {
        val id = validSymbol(sym).ifBlank { SYM_AUTD }
        synchronized(loading) {
            if (loading.contains(id)) return cached(id)
            loading.add(id)
        }
        try {
            val q = if (id == SYM_XAU_CNY) fetchXauCny() else fetchSina(id)
            if (q != null && q.ok) saveCache(q)
            return q
        } catch (t: Throwable) {
            SidebarLog.w("sidebar-gold: $id 失败 ${t.javaClass.simpleName}: ${t.message}")
            return cached(id)?.also { it.error = "刷新失败，显示上次行情" }
        } finally {
            synchronized(loading) { loading.remove(id) }
        }
    }

    private fun sinaCode(sym: String): String = when (sym) {
        SYM_AU9999 -> "gds_AU9999"
        SYM_XAU -> "hf_XAU"
        SYM_GC -> "hf_GC"
        else -> "gds_AUTD"
    }

    private fun fetchSina(sym: String): Quote? {
        val body = httpGetGbk("https://hq.sinajs.cn/list=" + sinaCode(sym))
            ?: throw IllegalStateException("empty body")
        return parse(sym, body, "新浪财经")
    }

    private fun fetchTencent(sym: String): Quote? {
        val body = httpGetGbk("https://qt.gtimg.cn/q=" + sinaCode(sym))
            ?: return null
        return parse(sym, body, "腾讯财经")
    }

    /** 外盘报价按 USD/CNY 折成 元/克 */
    private fun fetchXauCny(): Quote? {
        val base = fetchSina(SYM_XAU) ?: return null
        val fx = usdCny()
        if (fx <= 0) throw IllegalStateException("no fx")
        return Quote().apply {
            symbol = SYM_XAU_CNY
            name = nameOf(SYM_XAU_CNY)
            unit = unitOf(SYM_XAU_CNY)
            price = base.price / 31.1034768 * fx
            open = base.open / 31.1034768 * fx
            high = base.high / 31.1034768 * fx
            low = base.low / 31.1034768 * fx
            prevClose = base.prevClose / 31.1034768 * fx
            time = base.time
            source = "新浪财经 · 汇率折算"
            fetchedAt = System.currentTimeMillis()
            hasOpen = base.hasOpen
            ok = price > 0
        }
    }

    private fun usdCny(): Double {
        val body = httpGetGbk("https://hq.sinajs.cn/list=fx_susdcny") ?: return 0.0
        val a = body.indexOf('"')
        val b = body.lastIndexOf('"')
        if (a < 0 || b <= a) return 0.0
        val f = body.substring(a + 1, b).split(",", limit = 0)
        // fx_susdcny: 0 时间, 1 买价, 2 卖价, 3 昨收 ...
        val candidate = f.getOrNull(1)?.toDoubleOrNull()
            ?: f.getOrNull(2)?.toDoubleOrNull()
            ?: return 0.0
        return candidate
    }

    private fun parse(sym: String, body: String, source: String): Quote? {
        val a = body.indexOf('"')
        val b = body.lastIndexOf('"')
        if (a < 0 || b <= a) return null
        val payload = body.substring(a + 1, b)
        if (payload.isBlank()) return null
        val f = payload.split(",")
        val intl = sym == SYM_XAU || sym == SYM_GC
        val price = num(f, 0)
        if (price <= 0) {
            // 外盘在国内接口偶发空值，回退腾讯
            if (intl) return runCatching { fetchTencent(sym) }.getOrNull()
            return null
        }
        return Quote().apply {
            symbol = sym
            name = nameOf(sym)
            unit = unitOf(sym)
            this.price = price
            high = num(f, 4)
            low = num(f, 5)
            time = f.getOrNull(6).orEmpty()
            prevClose = num(f, 7)
            hasOpen = !intl
            open = if (intl) 0.0 else num(f, 8)
            this.source = source
            fetchedAt = System.currentTimeMillis()
            ok = true
        }
    }

    private fun num(f: List<String>, index: Int): Double =
        f.getOrNull(index)?.trim()?.toDoubleOrNull() ?: 0.0

    private fun httpGetGbk(url: String): String? = runCatching {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 6000
            readTimeout = 6000
            setRequestProperty("Referer", "https://finance.sina.com.cn")
            setRequestProperty("User-Agent", "Mozilla/5.0")
        }
        try {
            if (conn.responseCode !in 200..299) return null
            String(conn.inputStream.readBytes(), charset("GB18030"))
        } finally {
            runCatching { conn.disconnect() }
        }
    }.getOrNull()
}
