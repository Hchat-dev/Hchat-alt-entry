package h.Hchat.hooks.items.homesidebar

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Shader
import android.util.LruCache
import h.Hchat.hooks.api.core.WeChatApis
import h.Hchat.utils.KavaReflector
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 主页侧滑栏的数据层：资料、天气、一言、钱包、动作。
 *
 * 所有联网/读库都在后台线程调用（阻塞实现），面板只负责把结果贴到界面上。
 * 任何一步失败都返回 null，界面按“没有这块数据”处理，不编造假值。
 */
object SidebarData {

    const val PREF_CITY_NUM = "sidebar_city_num"
    const val PREF_CITY_NAME = "sidebar_city_name"
    const val PREF_QUOTE = "sidebar_quote_text"
    const val PREF_QUOTE_FROM = "sidebar_quote_from"
    const val PREF_MOTTO = "sidebar_motto"

    private const val DEFAULT_CITY_NAME = "北京"
    private const val DEFAULT_CITY_NUM = "101010100"

    private const val WEATHER_ENDPOINT = "https://weatherapi.market.xiaomi.com/wtr-v3/weather/all"
    private const val WEATHER_SIGN = "zUFJoAR2ZVrDy1vF3D07"
    private const val WEATHER_APP_KEY = "weather20151024"

    /** 12 个预设城市（cityNum 是小米天气的城市码） */
    val CITIES = listOf(
        "北京" to "101010100",
        "上海" to "101020100",
        "天津" to "101030100",
        "广州" to "101280101",
        "深圳" to "101280601",
        "杭州" to "101210101",
        "成都" to "101270101",
        "武汉" to "101200101",
        "西安" to "101110101",
        "南京" to "101190101",
        "重庆" to "101040100",
        "厦门" to "101230201",
    )

    // ───────────────────── 资料 ─────────────────────

    data class Profile(val wxid: String, val nickname: String, val avatarPath: String)

    /**
     * 微信号 / 昵称 / 头像都直接从微信自己的 prefs 读（`com.tencent.mm_preferences`）。
     * 键名是 8.0.79 实测：login_weixin_username / last_login_nick_name / last_avatar_path。
     */
    fun profile(ctx: Context): Profile {
        val sp = runCatching {
            ctx.getSharedPreferences("com.tencent.mm_preferences", Context.MODE_PRIVATE)
        }.getOrNull()
        val wxid = sp?.getString("login_weixin_username", "").orEmpty()
        val name = sp?.getString("last_login_nick_name", "").orEmpty()
        val avatar = sp?.getString("last_avatar_path", "").orEmpty()
        return Profile(wxid, name, avatar)
    }

    private val avatarCache = LruCache<String, Bitmap>(4)

    fun avatar(path: String): Bitmap? {
        if (path.isBlank()) return null
        avatarCache.get(path)?.let { return it }
        return runCatching {
            val f = File(path)
            if (!f.exists()) return null
            val opts = BitmapFactory.Options().apply { inSampleSize = 2 }
            val bmp = BitmapFactory.decodeFile(path, opts) ?: return null
            avatarCache.put(path, bmp)
            bmp
        }.getOrNull()
    }

    /** 圆形裁切（面板头像是圆形的） */
    fun circle(src: Bitmap, size: Int): Bitmap {
        val out = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val c = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = BitmapShader(
                Bitmap.createScaledBitmap(src, size, size, true),
                Shader.TileMode.CLAMP, Shader.TileMode.CLAMP,
            )
        }
        val r = size / 2f
        c.drawCircle(r, r, r, paint)
        return out
    }

    // ───────────────────── 天气 ─────────────────────

    data class Weather(
        val city: String,
        val temp: String,
        val feels: String,
        val high: String,
        val low: String,
        val humidity: String,
        val wind: String,
        val code: Int,
        val pubTime: String,
        val fetchedAt: Long,
    ) {
        /** 小米天气 code → 中文 */
        val condition: String get() = conditionOf(code)
        val icon: String get() = iconOf(code)
    }

    fun weatherCityName(): String = SidebarPrefs.getString(PREF_CITY_NAME, DEFAULT_CITY_NAME) ?: DEFAULT_CITY_NAME
    fun weatherCityNum(): String = SidebarPrefs.getString(PREF_CITY_NUM, DEFAULT_CITY_NUM) ?: DEFAULT_CITY_NUM

    fun saveWeatherCity(name: String, num: String) {
        SidebarPrefs.putString(PREF_CITY_NAME, name)
        SidebarPrefs.putString(PREF_CITY_NUM, num)
    }

    // ───────────────────── 自动定位（按当前位置出天气） ─────────────────────

    const val PREF_AUTO_LOC = "sidebar_auto_loc"

    data class Detect(
        val ok: Boolean,
        val message: String,
        val city: String = "",
        val lat: Double = 0.0,
        val lon: Double = 0.0,
    )

    /** 上次定位结果："城市名|纬度|经度" */
    fun autoLoc(): Triple<String, Double, Double>? {
        val raw = SidebarPrefs.getString(PREF_AUTO_LOC, null)?.takeIf { it.isNotBlank() } ?: return null
        val parts = raw.split("|")
        if (parts.size != 3) return null
        val lat = parts[1].toDoubleOrNull() ?: return null
        val lon = parts[2].toDoubleOrNull() ?: return null
        return Triple(parts[0].ifBlank { "当前位置" }, lat, lon)
    }

    fun saveAutoLoc(name: String, lat: Double, lon: Double) {
        SidebarPrefs.putString(PREF_AUTO_LOC, "$name|$lat|$lon")
    }

    /**
     * 定位当前位置（阻塞实现，12s 超时，必须放后台线程）。
     *
     * 小米天气接口直接吃经纬度（locationKey 留空），所以这里只需要
     * ACCESS_COARSE_LOCATION → LocationManager → Geocoder 取个城市名给界面显示。
     */
    fun detectCity(ctx: Context): Detect = runCatching {
        if (ctx.checkSelfPermission(android.Manifest.permission.ACCESS_COARSE_LOCATION)
            != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            return Detect(false, "需要定位权限，请在系统设置里给微信开启定位")
        }
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? android.location.LocationManager
            ?: return Detect(false, "当前微信无法访问系统定位服务，请手动选择城市")
        var provider: String? = null
        if (lm.isProviderEnabled(android.location.LocationManager.NETWORK_PROVIDER)) {
            provider = android.location.LocationManager.NETWORK_PROVIDER
        } else if (lm.isProviderEnabled(android.location.LocationManager.GPS_PROVIDER)) {
            provider = android.location.LocationManager.GPS_PROVIDER
        }
        if (provider == null) return Detect(false, "请先开启系统定位服务")

        var loc = runCatching { lm.getLastKnownLocation(provider) }.getOrNull()
        if (loc == null) {
            for (p in listOf(
                android.location.LocationManager.NETWORK_PROVIDER,
                android.location.LocationManager.GPS_PROVIDER,
            )) {
                loc = runCatching { lm.getLastKnownLocation(p) }.getOrNull()
                if (loc != null) break
            }
        }
        if (loc == null) loc = requestOnce(lm, provider)
        if (loc == null) return Detect(false, "定位超时，请重试或手动选择城市")

        val name = runCatching {
            if (!android.location.Geocoder.isPresent()) return@runCatching "当前位置"
            val addr = android.location.Geocoder(ctx, Locale.CHINA)
                .getFromLocation(loc.latitude, loc.longitude, 1)?.firstOrNull()
            addr?.locality?.takeIf { it.isNotBlank() }
                ?: addr?.subAdminArea?.takeIf { it.isNotBlank() }
                ?: addr?.adminArea?.takeIf { it.isNotBlank() }
                ?: "当前位置"
        }.getOrDefault("当前位置")
            .replace("市", "")
            .replace("特别行政区", "")

        SidebarLog.i("sidebar: 定位到 $name (${loc.latitude}, ${loc.longitude})")
        Detect(true, "", name, loc.latitude, loc.longitude)
    }.getOrElse { t ->
        SidebarLog.w("sidebar: 定位失败 ${t.javaClass.simpleName}: ${t.message}")
        Detect(false, "定位失败，请重试或手动选择城市")
    }

    private fun requestOnce(
        lm: android.location.LocationManager,
        provider: String,
    ): android.location.Location? = runCatching {
        val out = arrayOfNulls<android.location.Location>(1)
        val latch = java.util.concurrent.CountDownLatch(1)
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val signal = android.os.CancellationSignal()
            lm.getCurrentLocation(provider, signal, java.util.concurrent.Executor { it.run() }) {
                out[0] = it
                latch.countDown()
            }
        } else {
            @Suppress("DEPRECATION")
            lm.requestSingleUpdate(provider, object : android.location.LocationListener {
                override fun onLocationChanged(location: android.location.Location) {
                    out[0] = location
                    latch.countDown()
                }
                override fun onProviderEnabled(provider: String) {}
                override fun onProviderDisabled(provider: String) {}
                @Deprecated("Deprecated in Java")
                override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
            }, android.os.Looper.getMainLooper())
        }
        latch.await(12, java.util.concurrent.TimeUnit.SECONDS)
        out[0]
    }.getOrNull()

    /** 按经纬度取天气（城市名只用于展示） */
    fun fetchWeatherAt(cityName: String, lat: Double, lon: Double): Weather? = runCatching {
        val url = "$WEATHER_ENDPOINT?latitude=$lat&longitude=$lon&locationKey=" +
            "&sign=$WEATHER_SIGN&isGlobal=false&locale=zh_cn&days=5&appKey=$WEATHER_APP_KEY"
        parseWeather(cityName, httpGet(url, mapOf("User-Agent" to "WeChat")))
    }.onFailure { SidebarLog.w("sidebar: 定位天气失败 ${it.javaClass.simpleName}: ${it.message}") }.getOrNull()

    /** 阻塞请求小米天气；失败返回 null */
    /** 阻塞请求小米天气（按城市码）；失败返回 null */
    fun fetchWeather(cityName: String, cityNum: String): Weather? = runCatching {
        val url = "$WEATHER_ENDPOINT?latitude=0&longitude=0&locationKey=weathercn:$cityNum" +
            "&sign=$WEATHER_SIGN&isGlobal=false&locale=zh_cn&days=5&appKey=$WEATHER_APP_KEY"
        parseWeather(cityName, httpGet(url, mapOf("User-Agent" to "WeChat")))
    }.onFailure { SidebarLog.w("sidebar: 天气失败 ${it.javaClass.simpleName}: ${it.message}") }.getOrNull()

    private fun parseWeather(cityName: String, body: String): Weather? {
        val root = JSONObject(body)
        val cur = root.optJSONObject("current") ?: return null
        val daily = root.optJSONObject("forecastDaily")
            ?.optJSONObject("temperature")
            ?.optJSONArray("value")
            ?.optJSONObject(0)
        return Weather(
            city = cityName,
            temp = cur.optJSONObject("temperature")?.optString("value").orEmpty().ifBlank { return null },
            feels = cur.optJSONObject("feelsLike")?.optString("value").orEmpty(),
            high = daily?.optString("from").orEmpty(),
            low = daily?.optString("to").orEmpty(),
            humidity = cur.optJSONObject("humidity")?.optString("value").orEmpty(),
            wind = cur.optJSONObject("wind")?.optJSONObject("speed")?.optString("value").orEmpty(),
            code = cur.optString("weather").toIntOrNull() ?: 0,
            pubTime = cur.optString("pubTime").orEmpty(),
            fetchedAt = System.currentTimeMillis(),
        )
    }

    private fun conditionOf(code: Int): String = when (code) {
        0 -> "晴"
        1 -> "多云"
        2 -> "阴"
        3, 21 -> "阵雨"
        4, 5 -> "雷阵雨"
        6 -> "雨夹雪"
        7 -> "小雨"
        8, 22 -> "中雨"
        9, 23 -> "大雨"
        10, 24 -> "暴雨"
        11, 25 -> "大暴雨"
        12 -> "特大暴雨"
        13, 26 -> "阵雪"
        14 -> "小雪"
        15, 27 -> "中雪"
        16, 28 -> "大雪"
        17 -> "暴雪"
        18, 32, 38 -> "雾"
        19 -> "冻雨"
        20 -> "沙尘暴"
        29 -> "浮尘"
        30 -> "扬沙"
        31 -> "强沙尘暴"
        33, 39 -> "强浓雾"
        34, 53 -> "霾"
        35 -> "中度霾"
        36 -> "重度霾"
        37 -> "严重霾"
        else -> "—"
    }

    private fun iconOf(code: Int): String = when (code) {
        0 -> "☀\uFE0E"
        1, 2 -> "☁\uFE0E"
        3, 7, 8, 9, 10, 11, 12, 21, 22, 23, 24, 25 -> "☂\uFE0E"
        4, 5 -> "⚡\uFE0E"
        6, 13, 14, 15, 16, 17, 26, 27, 28 -> "❄\uFE0E"
        18, 19, 32, 33, 34, 35, 36, 37, 38, 39, 53 -> "≋"
        20, 29, 30, 31 -> "〰"
        else -> "○"
    }

    // ───────────────────── 一言 ─────────────────────

    data class Quote(val text: String, val from: String)

    fun fetchQuote(): Quote? = runCatching {
        val body = httpGet("https://v1.hitokoto.cn/?encode=json&charset=utf-8", emptyMap())
        val o = JSONObject(body)
        val text = o.optString("hitokoto").trim()
        if (text.isEmpty()) return null
        val who = o.optString("from_who").trim().takeIf { it != "null" }.orEmpty()
        val src = o.optString("from").trim().takeIf { it != "null" }.orEmpty()
        val from = when {
            who.isNotEmpty() && src.isNotEmpty() -> "$who「$src」"
            who.isNotEmpty() -> who
            src.isNotEmpty() -> src
            else -> ""
        }
        Quote(text, from)
    }.onFailure { SidebarLog.w("sidebar: 一言失败 ${it.javaClass.simpleName}: ${it.message}") }.getOrNull()

    fun cachedQuote(): Quote? {
        val text = SidebarPrefs.getString(PREF_QUOTE, null).orEmpty()
        if (text.isBlank()) return null
        return Quote(text, SidebarPrefs.getString(PREF_QUOTE_FROM, "").orEmpty())
    }

    fun saveQuote(q: Quote) {
        SidebarPrefs.putString(PREF_QUOTE, q.text)
        SidebarPrefs.putString(PREF_QUOTE_FROM, q.from)
    }

    // ───────────────────── 钱包 ─────────────────────

    /**
     * 微信零钱余额，单位「分」（拿不到返回 null）。
     *
     * 走 IMM v22 的链路，8190 版实测有效，不用去猜 String getter：
     *  1. 钱包缓存类 `com.tencent.mm.wallet_core.model.m1`；
     *  2. 支付插件类 `com.tencent.mm.plugin.wxpay.g`，取它实现的接口；
     *  3. `ni5.n0.c(Class)` 拿到该接口的服务实例；
     *  4. 在服务上找「无参、返回 m1」的方法，拿到缓存对象；
     *  5. 在 m1 的 declaredMethods 里找 `i(枚举, Object) : Object`，
     *     第一参枚举里取名为 `USERINFO_NEW_BALANCE_LONG_SYNC` 的常量；
     *  6. `invoke(cache, key, null)` 返回 Long 即余额（分）。
     */
    fun walletBalanceFen(cl: ClassLoader): Long? = runCatching {
        // 81：缓存类 `wallet_core.model.j1`（方法集与 79 的 m1 完全一致：i(v3,Object)Object 读余额）
        val cacheCls = (loadClass(cl, "com.tencent.mm.wallet_core.model.j1")
            ?: loadClass(cl, "com.tencent.mm.wallet_core.model.m1"))
            ?: return null
        val payPlugin = loadClass(cl, "com.tencent.mm.plugin.wxpay.g")
            ?: return null
        val iface = payPlugin.interfaces.firstOrNull()
            ?: payPlugin.superclass?.interfaces?.firstOrNull()
            ?: run {
                SidebarLog.i("sidebar: 钱包没有支付接口")
                return null
            }
        val serviceMgr = SUB_CORE_LOCATOR.firstNotNullOfOrNull { loadClass(cl, it) }
            ?: return null
        var service: Any? = null
        for (m in serviceMgr.declaredMethods) {
            if (m.name != "c") continue
            val ps = m.parameterTypes
            if (ps.size != 1 || ps[0] != Class::class.java) continue
            m.isAccessible = true
            service = runCatching { m.invoke(null, iface) }.getOrNull()
            if (service != null) break
        }
        if (service == null) {
            SidebarLog.i("sidebar: 钱包服务为 null")
            return null
        }
        var cache: Any? = null
        for (m in service.javaClass.methods) {
            if (m.parameterCount == 0 && cacheCls.isAssignableFrom(m.returnType)) {
                cache = runCatching { m.invoke(service) }.getOrNull()
                if (cache != null) break
            }
        }
        if (cache == null) {
            SidebarLog.i("sidebar: 钱包缓存为 null")
            return null
        }
        val read = cacheCls.declaredMethods.firstOrNull {
            it.name == "i" && it.parameterCount == 2 && it.returnType == Any::class.java
        } ?: run {
            SidebarLog.i("sidebar: 找不到 m1.i(枚举,Object)")
            return null
        }
        read.isAccessible = true
        val keyCls = read.parameterTypes[0]
        val key = if (keyCls.isEnum) {
            keyCls.enumConstants?.firstOrNull {
                it is Enum<*> && it.name == "USERINFO_NEW_BALANCE_LONG_SYNC"
            }
        } else null
        if (key == null) {
            SidebarLog.i("sidebar: 没有 USERINFO_NEW_BALANCE_LONG_SYNC")
            return null
        }
        val v = read.invoke(cache, key, null)
        if (v is Long) {
            SidebarLog.i("sidebar: 余额 $v 分")
            v
        } else {
            SidebarLog.i("sidebar: 余额返回 ${v?.javaClass?.name}=$v")
            null
        }
    }.onFailure { SidebarLog.w("sidebar: 钱包失败 ${it.javaClass.simpleName}: ${it.message}") }.getOrNull()

    // ───────────────────── 清空未读 ─────────────────────

    /** 把 rconversation 里所有未读清零并通知微信刷新；返回处理条数 */
    fun clearUnread(cl: ClassLoader): Int = runCatching {
        val database = WeChatApis.database() ?: return 0
        val talkers = ArrayList<String>()
        database.rawQuery(
            "SELECT username FROM rconversation WHERE unReadCount > 0",
            null
        )?.use { c ->
            while (c.moveToNext()) c.getString(0)?.let { talkers.add(it) }
        }
        if (talkers.isEmpty()) return 0
        var changed = 0
        for (t in talkers) {
            val cv = ContentValues().apply {
                put("unReadCount", 0)
                put("unReadMuteCount", 0)
            }
            if (database.update("rconversation", cv, "username=?", arrayOf(t)) > 0) changed++
        }
        SidebarLog.i("sidebar: 清空未读 $changed/${talkers.size}")
        changed
    }.onFailure { SidebarLog.w("sidebar: 清空未读失败 ${it.message}") }.getOrDefault(0)

    // ───────────────────── 打开微信页面 ─────────────────────

    /**
     * 用类名直接打开微信自己的界面。
     *
     * 这些类名都逐个对着 base.apk 的 AndroidManifest 核过（8.0.79 共 1524 个 Activity 都在 base 清单里）：
     * 扫一扫 BaseScanUI、朋友圈 ImproveSnsTimelineUI、添加朋友 FTSAddFriendUI、
     * 视频号 FinderHomeUI、收付款 WalletOfflineCoinPurseUI。
     * 注意：朋友圈不是 SnsTimeLineUI（那个类存在但没写进清单，直启会 ActivityNotFound）。
     */
    fun open(ctx: Context, className: String): Boolean = runCatching {
        val intent = Intent().setClassName(ctx.packageName, className)
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        ctx.startActivity(intent)
        true
    }.onFailure { SidebarLog.w("sidebar: 打开 $className 失败 ${it.message}") }.getOrDefault(false)

    const val UI_SCAN = "com.tencent.mm.plugin.scanner.ui.BaseScanUI"
    const val UI_SNS = "com.tencent.mm.plugin.sns.ui.improve.ImproveSnsTimelineUI"
    const val UI_ADD_FRIEND = "com.tencent.mm.plugin.fts.ui.FTSAddFriendUI"
    const val UI_FINDER = "com.tencent.mm.plugin.finder.ui.FinderHomeUI"
    const val UI_WALLET = "com.tencent.mm.plugin.offline.ui.WalletOfflineCoinPurseUI"
    const val UI_FAVORITES = "com.tencent.mm.plugin.fav.ui.FavoriteIndexUI"
    const val UI_WECHAT_SETTINGS = "com.tencent.mm.plugin.setting.ui.setting_new.MainSettingsUI"

    // ───────────────────── 工具 ─────────────────────

    private val SUB_CORE_LOCATOR = arrayOf("dn5.n0", "ni5.n0")

    private fun loadClass(cl: ClassLoader, name: String): Class<*>? =
        KavaReflector.loadClass(name, cl)

    private fun httpGet(url: String, headers: Map<String, String>): String {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 6000
            readTimeout = 6000
            requestMethod = "GET"
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        try {
            if (conn.responseCode !in 200..299) throw IllegalStateException("HTTP ${conn.responseCode}")
            return conn.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
        } finally {
            runCatching { conn.disconnect() }
        }
    }

    fun timeText(): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date())

    fun dateText(): String {
        val cal = java.util.Calendar.getInstance()
        val week = arrayOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")
        val base = SimpleDateFormat("M月d日", Locale.getDefault()).format(cal.time)
        val lunar = lunarText(cal)
        return "$base ${week[cal.get(java.util.Calendar.DAY_OF_WEEK) - 1]}" +
            if (lunar.isNotBlank()) " · $lunar" else ""
    }

    /** 农历（android.icu.ChineseCalendar，API24+） */
    fun lunarToday(): String = lunarText(java.util.Calendar.getInstance())

    private fun lunarText(cal: java.util.Calendar): String = runCatching {
        val cc = android.icu.util.ChineseCalendar()
        cc.timeInMillis = cal.timeInMillis
        val monthIdx = cc.get(android.icu.util.ChineseCalendar.MONTH) // 0 = 正月
        val day = cc.get(android.icu.util.ChineseCalendar.DAY_OF_MONTH)
        val months = arrayOf("正月", "二月", "三月", "四月", "五月", "六月",
            "七月", "八月", "九月", "十月", "冬月", "腊月")
        val tens = arrayOf("初", "十", "廿", "三")
        val days = arrayOf("十", "一", "二", "三", "四", "五", "六", "七", "八", "九")
        val d = when {
            day == 10 -> "初十"
            day == 20 -> "二十"
            day == 30 -> "三十"
            else -> tens[day / 10] + days[day % 10]
        }
        months[monthIdx.coerceIn(0, 11)] + d
    }.getOrDefault("")

    fun greeting(): String {
        val h = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
        return when (h) {
            in 5..10 -> "早上好，今天也要保持好心情。"
            in 11..13 -> "中午好，记得按时吃饭。"
            in 14..17 -> "下午好，喝杯水休息一下。"
            in 18..22 -> "晚上好，辛苦一天了。"
            else -> "夜深了，早点休息。"
        }
    }
}
