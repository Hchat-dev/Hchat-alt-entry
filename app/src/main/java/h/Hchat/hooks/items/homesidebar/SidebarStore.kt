package h.Hchat.hooks.items.homesidebar

import org.json.JSONArray
import org.json.JSONObject

/**
 * 侧滑栏卡片模型与布局持久化（对标 IMM v22 的 SidebarStore）。
 *
 * 约定：
 *  - 卡片 id 由 [newId] 生成，增删排序都按 id 定位，不用下标；
 *  - 编辑模式只改 draft，点「保存」才写回 committed / prefs；
 *  - 老布局缺字段时全部走默认值，解析失败整体回落到默认布局，不崩。
 */
object SidebarStore {

    const val TYPE_DATETIME = "datetime"
    const val TYPE_WEATHER = "weather"
    const val TYPE_WALLET = "wallet"
    const val TYPE_GOLD = "gold"
    const val TYPE_IMAGE = "image"
    const val TYPE_TEXT = "text"
    const val TYPE_HITOKOTO = "hitokoto"
    const val TYPE_ACTIONS = "actions"

    /** 添加卡片页的固定顺序（和 IMM 一致） */
    val ADD_ORDER = listOf(
        TYPE_DATETIME to "日期与时间",
        TYPE_WEATHER to "天气",
        TYPE_WALLET to "钱包",
        TYPE_GOLD to "实时黄金",
        TYPE_IMAGE to "图片",
        TYPE_TEXT to "文字签名",
        TYPE_HITOKOTO to "一言",
        TYPE_ACTIONS to "纵向动作",
    )

    fun titleOf(type: String): String = ADD_ORDER.firstOrNull { it.first == type }?.second ?: type

    /** 动作卡可选的 9 种动作 */
    val ACTION_KINDS = listOf(
        "ADD_FRIEND" to "添加朋友",
        "MOMENTS" to "朋友圈",
        "CHANNELS" to "视频号",
        "SCAN" to "扫一扫",
        "WALLET" to "收付款",
        "FAVORITES" to "收藏",
        "MARK_ALL_READ" to "清空未读",
        "WECHAT_SETTINGS" to "微信设置",
        "MODULE_SETTINGS" to "模块设置",
    )

    fun actionLabel(kind: String): String = ACTION_KINDS.firstOrNull { it.first == kind }?.second ?: kind

    val DEFAULT_ACTIONS = listOf("ADD_FRIEND", "MOMENTS", "CHANNELS", "MARK_ALL_READ", "MODULE_SETTINGS")

    const val SCALE_CROP = "CROP"
    const val SCALE_FIT = "FIT"
    const val SCALE_FILL = "FILL"
    const val SCALE_AUTO = "AUTO"

    class Card(
        var type: String,
        var id: String,
        // 天气
        var city: String = "北京",
        var cityNum: String = "101010100",
        /** true = 跟随当前位置（IMM v22 默认行为），false = 用户手动选的城市 */
        var cityAuto: Boolean = true,
        // 钱包
        var hideBalance: Boolean = false,
        // 日期
        var showLunar: Boolean = false,
        // 一言
        var showSource: Boolean = true,
        var showAuthor: Boolean = true,
        // 黄金
        var goldSymbol: String = SidebarGold.SYM_AUTD,
        var goldAuto: Boolean = true,
        // 图片
        var imagePath: String = "",
        var imageHeightDp: Int = 240,
        var imageMode: String = SCALE_CROP,
        // 文字
        var text: String = "",
        // 动作
        var actions: MutableList<String> = ArrayList(),
    ) {
        fun clone(): Card = Card(
            type, id, city, cityNum, cityAuto, hideBalance, showLunar, showSource, showAuthor,
            goldSymbol, goldAuto, imagePath, imageHeightDp, imageMode, text,
            ArrayList(actions),
        )
    }

    private const val PREF_LAYOUT = "sidebar_layout"

    fun newId(prefix: String): String = prefix + "_" + java.lang.Long.toHexString(System.nanoTime())

    fun newCard(type: String): Card {
        val c = Card(type = type, id = newId(prefixOf(type)))
        if (type == TYPE_ACTIONS) c.actions = ArrayList(DEFAULT_ACTIONS)
        return c
    }

    private fun prefixOf(type: String): String = when (type) {
        TYPE_DATETIME -> "dt"
        TYPE_WEATHER -> "weather"
        TYPE_WALLET -> "wallet"
        TYPE_GOLD -> "gold"
        TYPE_IMAGE -> "image"
        TYPE_TEXT -> "text"
        TYPE_HITOKOTO -> "hitokoto"
        TYPE_ACTIONS -> "actions"
        else -> "card"
    }

    fun defaultLayout(): MutableList<Card> {
        val list = ArrayList<Card>()
        list.add(newCard(TYPE_TEXT).apply { text = "" })
        list.add(newCard(TYPE_DATETIME).apply { showLunar = true })
        list.add(newCard(TYPE_WEATHER))
        list.add(newCard(TYPE_WALLET))
        list.add(newCard(TYPE_GOLD))
        list.add(newCard(TYPE_ACTIONS))
        list.add(newCard(TYPE_HITOKOTO))
        return list
    }

    fun copyOf(list: List<Card>): MutableList<Card> = ArrayList(list.map { it.clone() })

    fun load(): MutableList<Card> {
        val raw = SidebarPrefs.getString(PREF_LAYOUT, null)
        if (raw.isNullOrBlank()) return defaultLayout().also { save(it) }
        return runCatching {
            val root = JSONObject(raw)
            val arr = root.optJSONArray("cards") ?: return@runCatching defaultLayout()
            val out = ArrayList<Card>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val type = o.optString("type")
                if (ADD_ORDER.none { it.first == type }) continue
                val c = newCard(type)
                c.id = o.optString("id").ifBlank { c.id }
                c.city = o.optString("city").ifBlank { c.city }
                c.cityNum = o.optString("cityNum").ifBlank { c.cityNum }
                c.cityAuto = o.optBoolean("cityAuto", c.cityAuto)
                c.hideBalance = o.optBoolean("hideBalance", c.hideBalance)
                c.showLunar = o.optBoolean("showLunar", c.showLunar)
                c.showSource = o.optBoolean("showSource", c.showSource)
                c.showAuthor = o.optBoolean("showAuthor", c.showAuthor)
                c.goldSymbol = SidebarGold.validSymbol(o.optString("goldSymbol")).ifBlank { c.goldSymbol }
                c.goldAuto = o.optBoolean("goldAuto", c.goldAuto)
                c.imagePath = o.optString("imagePath")
                c.imageHeightDp = clampHeight(o.optInt("imageHeightDp", c.imageHeightDp))
                c.imageMode = o.optString("imageMode").takeIf { it in scaleModes() } ?: SCALE_CROP
                c.text = o.optString("text")
                val acts = o.optJSONArray("actions")
                if (acts != null) {
                    val a = ArrayList<String>()
                    for (j in 0 until acts.length()) {
                        val k = acts.optString(j)
                        if (ACTION_KINDS.any { it.first == k } && !a.contains(k)) a.add(k)
                    }
                    c.actions = a
                }
                out.add(c)
            }
            if (out.isEmpty()) defaultLayout() else out
        }.getOrElse { defaultLayout() }
    }

    fun save(list: List<Card>) {
        val root = JSONObject()
        root.put("version", 1)
        val arr = JSONArray()
        for (c in list) {
            val o = JSONObject()
            o.put("type", c.type)
            o.put("id", c.id)
            when (c.type) {
                TYPE_WEATHER -> {
                    o.put("city", c.city)
                    o.put("cityNum", c.cityNum)
                    o.put("cityAuto", c.cityAuto)
                }
                TYPE_WALLET -> o.put("hideBalance", c.hideBalance)
                TYPE_DATETIME -> o.put("showLunar", c.showLunar)
                TYPE_HITOKOTO -> {
                    o.put("showSource", c.showSource)
                    o.put("showAuthor", c.showAuthor)
                }
                TYPE_GOLD -> {
                    o.put("goldSymbol", c.goldSymbol)
                    o.put("goldAuto", c.goldAuto)
                }
                TYPE_IMAGE -> {
                    o.put("imagePath", c.imagePath)
                    o.put("imageHeightDp", c.imageHeightDp)
                    o.put("imageMode", c.imageMode)
                }
                TYPE_TEXT -> o.put("text", c.text)
                TYPE_ACTIONS -> {
                    val a = JSONArray()
                    c.actions.forEach { a.put(it) }
                    o.put("actions", a)
                }
            }
            arr.put(o)
        }
        root.put("cards", arr)
        SidebarPrefs.putString(PREF_LAYOUT, root.toString())
    }

    private fun scaleModes() = listOf(SCALE_CROP, SCALE_FIT, SCALE_FILL, SCALE_AUTO)

    fun clampHeight(dp: Int): Int = (dp.coerceIn(80, 800) / 8) * 8
}
