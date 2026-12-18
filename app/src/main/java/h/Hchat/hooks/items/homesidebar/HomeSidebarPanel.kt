package h.Hchat.hooks.items.homesidebar

import android.animation.ValueAnimator
import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.DecelerateInterpolator
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import h.Hchat.hooks.items.homesidebar.SidebarData
import h.Hchat.ui.SettingsUI
import h.Hchat.hooks.items.homesidebar.SidebarGold
import h.Hchat.hooks.items.homesidebar.SidebarImageStore
import h.Hchat.hooks.items.homesidebar.SidebarStore
import java.text.DecimalFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 主页侧滑栏（对标 IMM v22）。
 *
 * 结构：左侧 84% 抽屉 + 遮罩；内容是可编排的卡片列表（[SidebarStore] 持久化）：
 * 文字签名 / 日期时间 / 天气 / 钱包 / 实时黄金 / 图片 / 纵向动作 / 一言。
 *
 * 普通模式长按任意卡片进入编辑模式：卡片加描边、下方出现操作栏（上移 / 下移 / 设置 / 删除），
 * 底部「＋ 添加卡片」进添加页（8 种卡片 + 右侧加号）。保存才落盘，取消丢弃。
 */
class HomeSidebarPanel(private val act: Activity) : FrameLayout(act) {

    companion object {
        private const val TAG = "home-sidebar"

        private const val PAGE_CARDS = 0
        private const val PAGE_ADD_CARD = 1

        private val BG_LIGHT = 0xFFF2F6FF.toInt()
        private val CARD_LIGHT = 0xFFE9F0FF.toInt()
        private val CARD_STRONG = 0xFFD8E4FF.toInt()
        private val TEXT_LIGHT = 0xFF10224A.toInt()
        private val SUB_LIGHT = 0xFF6B7A96.toInt()
        private val BG_DARK = 0xFF12151C.toInt()
        private val CARD_DARK = 0xFF1B2029.toInt()
        private val CARD_STRONG_DARK = 0xFF232A38.toInt()
        private val TEXT_DARK = 0xFFE8EDF7.toInt()
        private val SUB_DARK = 0xFF9BA6BC.toInt()

        private val ACCENT = 0xFF3B5FEB.toInt()
        private val GREEN = 0xFF22B573.toInt()
        private val UPD = 0xFFD93B3B.toInt()
        private val DOWN = 0xFF2E9E5B.toInt()
        private val GOLD = 0xFF9A7B1F.toInt()

        private const val WEATHER_TTL = 15 * 60 * 1000L
        private const val QUOTE_TTL = 10 * 60 * 1000L

        private var weatherCache: SidebarData.Weather? = null
        private var weatherAt = 0L
        private var quoteCache: SidebarData.Quote? = null
        private var quoteAt = 0L
        private var balanceFen: Long? = null
        private var balanceTried = false
        private var balanceMasked = false
        private var balanceMaskInit = false
    }

    private val dark: Boolean get() = resources.configuration.let {
        (it.uiMode and android.content.res.Configuration.UI_MODE_NIGHT_MASK) ==
            android.content.res.Configuration.UI_MODE_NIGHT_YES
    }

    private val bgColor: Int get() = if (dark) BG_DARK else BG_LIGHT
    private val cardColor: Int get() = if (dark) CARD_DARK else CARD_LIGHT
    private val cardStrong: Int get() = if (dark) CARD_STRONG_DARK else CARD_STRONG
    private val textColor: Int get() = if (dark) TEXT_DARK else TEXT_LIGHT
    private val subColor: Int get() = if (dark) SUB_DARK else SUB_LIGHT

    private val dim: View
    private val sheet: LinearLayout
    private val scroll: ScrollView
    private val content: LinearLayout
    private val headerSlot: LinearLayout

    private var committed: MutableList<SidebarStore.Card> = SidebarStore.load()
    private var draft: MutableList<SidebarStore.Card> = SidebarStore.copyOf(committed)
    private var editMode = false
    private var page = PAGE_CARDS
    private var scrollScroll = 0
    private val dtViews = HashMap<String, Pair<TextView, TextView>>()
    private val editItems = ArrayList<Pair<SidebarStore.Card, View>>()

    private var anim: ValueAnimator? = null

    var isOpen = false
        private set

    init {
        visibility = View.GONE
        layoutParams = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT)

        dim = View(act).apply {
            setBackgroundColor(Color.BLACK)
            alpha = 0f
            isClickable = true
            setOnClickListener { hide() }
        }
        addView(dim, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        sheet = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedPanel()
            elevation = dp(18f).toFloat()
            setOnTouchListener(object : OnTouchListener {
                private var downX = 0f
                private var closing = false
                override fun onTouch(v: View, e: MotionEvent): Boolean {
                    when (e.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            downX = e.rawX
                            closing = false
                        }
                        MotionEvent.ACTION_MOVE -> if (!closing && e.rawX - downX < -dp(56f)) {
                            closing = true
                            hide()
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> closing = false
                    }
                    return false
                }
            })
        }

        val width = (resources.displayMetrics.widthPixels * 0.84f).toInt()
        addView(sheet, LayoutParams(width, LayoutParams.MATCH_PARENT, Gravity.START))

        headerSlot = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18f), statusBarHeight() + dp(12f), dp(16f), dp(6f))
        }
        sheet.addView(headerSlot, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        scroll = ScrollView(act).apply {
            isFillViewport = true
            overScrollMode = View.OVER_SCROLL_NEVER
            clipToPadding = true
        }
        content = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(14f), dp(2f), dp(14f), dp(30f))
        }
        scroll.addView(content, ViewGroup.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        sheet.addView(scroll, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 0, 1f))

        buildPage()
    }

    private val ticker = object : Runnable {
        override fun run() {
            if (!isOpen || page != PAGE_CARDS) return
            refreshTimeCards()
            postDelayed(this, 30_000L)
        }
    }

    // ───────────────────── 展开 / 收起 ─────────────────────

    fun show() {
        if (isOpen) return
        isOpen = true
        visibility = View.VISIBLE
        runCatching {
            if (!editMode) {
                committed = SidebarStore.load()
                draft = SidebarStore.copyOf(committed)
            }
            buildPage()
            animateTo(true)
        }.onFailure {
            SidebarLog.i("$TAG: 打开面板失败 ${it.javaClass.simpleName}: ${it.message}")
            it.printStackTrace()
        }
        removeCallbacks(ticker)
        postDelayed(ticker, 30_000L)
    }

    fun hide() {
        if (!isOpen) return
        isOpen = false
        removeCallbacks(ticker)
        if (editMode) cancelEdit(silent = true)
        animateTo(false) { visibility = View.GONE }
    }

    private fun animateTo(open: Boolean, end: (() -> Unit)? = null) {
        anim?.cancel()
        val w = sheet.width.toFloat().takeIf { it > 0 }
            ?: (resources.displayMetrics.widthPixels * 0.84f)
        val from = if (open) -w else sheet.translationX
        val to = if (open) 0f else -w
        dim.visibility = View.VISIBLE
        if (open) sheet.translationX = -w
        val a = ValueAnimator.ofFloat(from, to).apply {
            duration = if (open) 260L else 200L
            interpolator = DecelerateInterpolator(1.4f)
            addUpdateListener {
                val x = it.animatedValue as Float
                sheet.translationX = x
                dim.alpha = (0.30f * (x + w) / w).coerceIn(0f, 0.30f)
            }
            addListener(object : android.animation.AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: android.animation.Animator) {
                    if (!open) {
                        dim.visibility = View.INVISIBLE
                        end?.invoke()
                    }
                }
            })
        }
        a.start()
        anim = a
    }

    // ───────────────────── 页面骨架 ─────────────────────

    private fun buildPage() {
        // 重建前记住当前位置，避免改设置/拖拽后整页跳回顶部
        scrollScroll = scroll.scrollY
        buildHeader()
        content.removeAllViews()
        dtViews.clear()
        editItems.clear()
        if (page == PAGE_ADD_CARD) {
            buildAddPage()
            return
        }
        if (editMode) content.addView(hint("编辑模式 · 按住「⋮⋮ 长按拖动」换顺序，右上角保存", dp(6f)))
        val list = if (editMode) draft else committed
        for (card in list) content.addView(cardItem(card))
        if (editMode) content.addView(addCardEntry())
        if (!editMode && list.isEmpty()) {
            content.addView(hint("布局里还没有卡片", dp(30f)))
            content.addView(addCardEntry().apply {
                setOnClickListener {
                    editMode = true
                    draft = SidebarStore.copyOf(committed)
                    page = PAGE_ADD_CARD
                    buildPage()
                }
            })
        }
        val target = scrollScroll
        scroll.post { scroll.scrollTo(0, target) }
    }

    private fun buildHeader() {
        headerSlot.removeAllViews()
        val p = runCatching { SidebarData.profile(act) }.getOrNull()
        val avatarWrap = FrameLayout(act).apply {
            layoutParams = LinearLayout.LayoutParams(dp(44f), dp(44f))
        }
        val iv = ImageView(act).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        val fb = act.tv((p?.nickname?.take(1)).orEmpty().ifBlank { "微" }, 16f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            background = act.roundBg(ACCENT, 22f)
        }
        val bmp = p?.avatarPath?.takeIf { it.isNotBlank() }?.let { SidebarData.avatar(it) }
        avatarWrap.addView(iv, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        if (bmp != null) {
            iv.setImageBitmap(SidebarData.circle(bmp, dp(44f)))
        } else {
            iv.visibility = View.GONE
            avatarWrap.addView(
                fb, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
            )
        }
        headerSlot.addView(avatarWrap)

        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(12f), 0, 0, 0)
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        col.addView(act.tv(p?.nickname?.ifBlank { "微信" } ?: "微信", 19f, textColor, true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val online = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(3f), 0, 0)
        }
        online.addView(View(act).apply {
            background = act.roundBg(GREEN, 4f)
            layoutParams = LinearLayout.LayoutParams(dp(8f), dp(8f))
        })
        online.addView(act.tv("在线", 12f, subColor).apply { setPadding(dp(6f), 0, dp(3f), 0) })
        online.addView(act.tv("›", 13f, subColor))
        col.addView(online)
        headerSlot.addView(col)

        if (editMode) {
            headerSlot.addView(pill("取消", false) { cancelEdit() })
            headerSlot.addView(pill("保存", true) { saveEdit() })
        } else {
            headerSlot.addView(act.tv("⋯", 20f, ACCENT, true).apply {
                gravity = Gravity.CENTER
                background = act.roundBg(0x1A3B5FEB, 18f)
                layoutParams = LinearLayout.LayoutParams(dp(36f), dp(36f))
                setOnClickListener { SettingsUI.show(act) }
            })
        }
    }

    private fun pill(label: String, filled: Boolean, onClick: () -> Unit): TextView =
        act.tv(label, 13f, if (filled) Color.WHITE else ACCENT, filled).apply {
            gravity = Gravity.CENTER
            background = if (filled) act.roundBg(ACCENT, 16f)
            else GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = dp(16f).toFloat()
                setStroke(dp(1f), 0x663B5FEB)
            }
            setPadding(dp(14f), dp(7f), dp(14f), dp(7f))
            layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
                .apply { marginStart = dp(8f) }
            setOnClickListener { onClick() }
        }

    private fun hint(text: String, top: Int): TextView =
        act.tv(text, 11f, subColor).apply {
            gravity = Gravity.CENTER
            setPadding(0, top, 0, dp(2f))
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }

    /** 卡片外壳：普通模式挂长按进编辑；编辑模式加描边 + 底部操作栏（长按拖动 / 编辑 / 删除） */
    private fun cardItem(card: SidebarStore.Card): View {
        val body = buildCardBody(card)
        if (!editMode) {
            // 用 LinearLayout 包一层，卡片自己的 topMargin 才不会被父容器吃掉
            val wrap = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
            }
            wrap.addView(body)
            attachLongPress(wrap)
            return wrap
        }
        val col = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(12f) }
        }
        val frame = FrameLayout(act).apply {
            background = GradientDrawable().apply {
                setColor(cardColor)
                cornerRadius = dp(24f).toFloat()
                setStroke(dp(2f), 0x8C3B5FEB.toInt())
            }
            setPadding(dp(2f).toInt(), dp(2f).toInt(), dp(2f).toInt(), dp(2f).toInt())
        }
        // 编辑态也沿用卡片自己的 LP（图片卡的自定义高度、各卡间距都在里面），
        // 只把外部 topMargin 清掉，避免描边框里多出一截空白
        (body.layoutParams as? LinearLayout.LayoutParams)?.let { it.topMargin = 0 }
        frame.addView(body)
        col.addView(frame)
        col.addView(editFooter(card, col))
        editItems.add(card to col)
        return col
    }

    private fun editFooter(card: SidebarStore.Card, col: View): View {
        val row = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(4f), dp(6f), dp(4f), 0)
        }
        val handle = act.tv("⋮⋮  长按拖动", 11.5f, subColor).apply {
            setPadding(dp(6f), dp(6f), dp(6f), dp(6f))
            layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
        }
        attachDrag(handle, card, col)
        row.addView(handle)

        fun chip(label: String, color: Int, bg: Int, onClick: () -> Unit): TextView =
            act.tv(label, 11.5f, color).apply {
                gravity = Gravity.CENTER
                background = GradientDrawable().apply {
                    setColor(bg)
                    cornerRadius = dp(13f).toFloat()
                }
                setPadding(dp(10f), dp(6f), dp(10f), dp(6f))
                layoutParams = LinearLayout.LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT)
                    .apply { marginEnd = dp(5f) }
                setOnClickListener { onClick() }
            }

        when (card.type) {
            SidebarStore.TYPE_IMAGE -> {
                row.addView(chip("▣  换图", ACCENT, 0x1A3B5FEB) { pickImage(card) })
                row.addView(chip("⚙  设置", subColor, 0x14000000) { imageSettings(card) })
            }
            SidebarStore.TYPE_ACTIONS ->
                row.addView(chip("✎  管理动作", ACCENT, 0x1A3B5FEB) { actionsSettings(card) })
            else ->
                row.addView(chip("✎  编辑", ACCENT, 0x1A3B5FEB) { showCardSettings(card) })
        }
        row.addView(chip("✕  删除", 0xFFD93B3B.toInt(), 0x1AD93B3B) { removeCard(card) })
        return row
    }

    // ───────────────────── 拖拽排序 ─────────────────────

    /** 拖动把手：按住 260ms 起拖，松手按落点插入，实现长按拖动排序 */
    private fun attachDrag(handle: View, card: SidebarStore.Card, col: View) {
        var dragging = false
        var downRawY = 0f
        var startTop = 0f
        val startDrag = Runnable {
            dragging = true
            startTop = col.top.toFloat()
            col.elevation = dp(14f).toFloat()
            col.scaleX = 1.02f
            col.scaleY = 1.02f
            col.alpha = 0.98f
            runCatching { performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) }
        }
        handle.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downRawY = e.rawY
                    // 按住把手期间不让 ScrollView 抢走手势，否则长按还没触发就被 CANCEL
                    col.parent?.requestDisallowInterceptTouchEvent(true)
                    v.postDelayed(startDrag, 260L)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    if (dragging) {
                        val dy = e.rawY - downRawY
                        val max = (scroll.height - col.top).coerceAtLeast(0)
                        col.translationY = dy.coerceIn(-startTop, max.toFloat())
                    }
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    v.removeCallbacks(startDrag)
                    if (dragging) {
                        dragging = false
                        dropDrag(card, col)
                    }
                    col.parent?.requestDisallowInterceptTouchEvent(false)
                    true
                }
                else -> false
            }
        }
    }

    private fun dropDrag(card: SidebarStore.Card, col: View) {
        val center = col.top + col.translationY + col.height / 2f
        var target = 0
        for ((other, view) in editItems) {
            if (other.id == card.id) continue
            val otherCenter = view.top + view.height / 2f
            if (otherCenter < center) target++
        }
        val from = draft.indexOfFirst { it.id == card.id }
        if (from >= 0) draft.removeAt(from)
        draft.add(target.coerceIn(0, draft.size), card)
        buildPage()
    }

    private fun addCardEntry(): View =
        act.tv("＋ 添加卡片", 14f, ACCENT, true).apply {
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = dp(20f).toFloat()
                setStroke(dp(1f), 0x663B5FEB)
            }
            setPadding(0, dp(14f), 0, dp(14f))
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(16f) }
            setOnClickListener { page = PAGE_ADD_CARD; buildPage() }
        }

    // ───────────────────── 添加卡片页 ─────────────────────

    private fun buildAddPage() {
        val back = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(6f), dp(4f), dp(6f), dp(12f))
            setOnClickListener { page = PAGE_CARDS; buildPage() }
        }
        back.addView(act.tv("←", 18f, textColor).apply {
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(dp(32f), dp(32f))
        })
        back.addView(act.tv("添加卡片", 20f, textColor, true).apply { setPadding(dp(8f), 0, 0, 0) })
        content.addView(back)

        for ((type, label) in SidebarStore.ADD_ORDER) {
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(8f), dp(12f), dp(8f), dp(12f))
                setOnClickListener { addCard(type) }
            }
            row.addView(iconPlain(iconForType(type)))
            row.addView(act.tv(label, 16f, textColor, true).apply {
                setPadding(dp(14f), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(act.tv("＋", 19f, subColor))
            content.addView(row)
        }
        content.addView(hint("点一项加入布局；图片卡片会立即拉起系统选择器", dp(18f)))
    }

    private fun addCard(type: String) {
        if (!editMode) {
            scrollScroll = scroll.scrollY
            editMode = true
            draft = SidebarStore.copyOf(committed)
        }
        val c = SidebarStore.newCard(type)
        draft.add(c)
        page = PAGE_CARDS
        buildPage()
        if (type == SidebarStore.TYPE_IMAGE) pickImage(c)
    }

    private fun moveCard(index: Int, delta: Int) {
        val to = index + delta
        if (index !in draft.indices || to !in draft.indices) return
        val c = draft.removeAt(index)
        draft.add(to, c)
        buildPage()
    }

    private fun removeCard(card: SidebarStore.Card) {
        draft.removeAll { it.id == card.id }
        buildPage()
    }

    // ───────────────────── 编辑模式进出 ─────────────────────

    private fun enterEdit() {
        if (editMode) return
        scrollScroll = scroll.scrollY
        editMode = true
        draft = SidebarStore.copyOf(committed)
        page = PAGE_CARDS
        buildPage()
        runCatching { performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS) }
    }

    private fun saveEdit() {
        committed = SidebarStore.copyOf(draft)
        SidebarStore.save(committed)
        SidebarImageStore.cleanup(act, committed.map { it.imagePath })
        editMode = false
        page = PAGE_CARDS
        buildPage()
        Toast.makeText(act, "布局已保存", Toast.LENGTH_SHORT).show()
    }

    private fun cancelEdit(silent: Boolean = false) {
        editMode = false
        draft = SidebarStore.copyOf(committed)
        page = PAGE_CARDS
        SidebarImageStore.cleanup(act, committed.map { it.imagePath })
        if (!silent) buildPage()
    }

    private fun attachLongPress(v: View) {
        v.setOnLongClickListener { enterEdit(); true }
        if (v is ViewGroup) {
            for (i in 0 until v.childCount) attachLongPress(v.getChildAt(i))
        }
    }

    // ───────────────────── 卡片：文字签名 ─────────────────────

    private fun buildText(card: SidebarStore.Card): View {
        val tv = act.tv(card.text.ifBlank { "写点什么，留给自己一句话" }, 15f, textColor, true).apply {
            gravity = Gravity.CENTER
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(14f))
            addView(tv, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(48f)))
        }
        return cardSurface(cardColor, 22f) {
            it.addView(box)
            if (!editMode) it.setOnClickListener { editText(card) }
        }
    }

    private fun editText(card: SidebarStore.Card) {
        val dlg = Dialog(act)
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(16f), dp(18f), dp(10f))
            background = act.roundBg(Theme.surface(act), 18f)
        }
        root.addView(act.tv("文字签名", 16f, Theme.text(act), true))
        val input = EditText(act).apply {
            setText(card.text)
            hint = "写点什么…"
            textSize = 14f
            setTextColor(Theme.text(act))
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            maxLines = 2
            setPadding(dp(4f), dp(12f), dp(4f), dp(12f))
        }
        root.addView(input, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(72f)))
        root.addView(act.tv("卡片固定两行高度，超出会省略", 11f, Theme.textSub(act)))
        val btns = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.END
            setPadding(0, dp(10f), 0, dp(6f))
        }
        btns.addView(act.ghostButton("取消") { dlg.dismiss() }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(84f), LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(8f) }
        })
        btns.addView(act.primaryButton("保存") {
            card.text = input.text.toString()
            runCatching {
                (act.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                    .hideSoftInputFromWindow(input.windowToken, 0)
            }
            dlg.dismiss()
            buildPage()
        }.apply { layoutParams = LinearLayout.LayoutParams(dp(84f), LayoutParams.WRAP_CONTENT) })
        root.addView(btns)
        dlg.setContentView(root)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dlg.window?.setLayout(dp(300f), LayoutParams.WRAP_CONTENT)
        dlg.show()
        input.post { input.requestFocus() }
    }

    // ───────────────────── 卡片：日期时间 ─────────────────────

    private fun buildDateTime(card: SidebarStore.Card): View {
        val time = act.tv(SidebarData.timeText(), 34f, textColor, true)
        val date = act.tv(dateLine(card), 12f, subColor).apply { setPadding(dp(10f), 0, 0, dp(5f)) }
        val row = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
        }
        row.addView(time)
        row.addView(date)
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(16f), dp(18f), dp(16f))
            addView(row)
            addView(act.tv(SidebarData.greeting(), 15f, textColor).apply {
                setPadding(0, dp(10f), 0, 0)
                maxLines = 2
            })
        }
        dtViews[card.id] = time to date
        return cardSurface(cardColor, 22f) { it.addView(box) }
    }

    private fun dateLine(card: SidebarStore.Card): String {
        val cal = java.util.Calendar.getInstance()
        val week = arrayOf("周日", "周一", "周二", "周三", "周四", "周五", "周六")
        val base = SimpleDateFormat("M月d日", Locale.getDefault()).format(cal.time) +
            " " + week[cal.get(java.util.Calendar.DAY_OF_WEEK) - 1]
        if (!card.showLunar) return base
        val lunar = SidebarData.lunarToday()
        return if (lunar.isBlank()) base else "$base · $lunar"
    }

    private fun refreshTimeCards() {
        val list = if (editMode) draft else committed
        for ((id, pair) in dtViews) {
            val card = list.firstOrNull { it.id == id } ?: continue
            pair.first.text = SidebarData.timeText()
            pair.second.text = dateLine(card)
        }
    }

    // ───────────────────── 卡片：天气 ─────────────────────

    private fun buildWeather(card: SidebarStore.Card): View {
        // 自动定位模式：先用上次定位到的城市，避免每次开面板都去定位
        val autoLoc = if (card.cityAuto) SidebarData.autoLoc() else null
        if (autoLoc != null) card.city = autoLoc.first
        var cityLabel: TextView? = null
        var upd: TextView? = null
        var temp: TextView? = null
        var feels: TextView? = null
        var icon: TextView? = null
        var cond: TextView? = null
        var highLow: TextView? = null
        var hum: TextView? = null
        var wind: TextView? = null

        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(12f))
        }
        val top = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        cityLabel = act.tv("⌖ ${card.city}", 14f, textColor, true).apply {
            setOnClickListener { if (!editMode) pickCity(card) }
        }
        top.addView(cityLabel, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        upd = act.tv("", 10.5f, subColor)
        top.addView(upd)
        box.addView(top)

        val mid = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(8f), 0, 0)
        }
        val left = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        temp = act.tv("—", 36f, textColor, true)
        left.addView(temp)
        feels = act.tv("", 11.5f, subColor).apply { setPadding(0, dp(2f), 0, 0) }
        left.addView(feels)
        mid.addView(left, LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))

        val right = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            minimumWidth = dp(74f)
        }
        icon = act.tv("", 28f, textColor).apply { gravity = Gravity.CENTER_HORIZONTAL }
        right.addView(icon)
        cond = act.tv("", 11.5f, textColor).apply { gravity = Gravity.CENTER_HORIZONTAL }
        right.addView(cond)
        mid.addView(right)
        box.addView(mid)

        box.addView(View(act).apply {
            setBackgroundColor(0x1A3B5FEB)
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 1).apply {
                topMargin = dp(12f)
                bottomMargin = dp(10f)
            }
        })

        val metrics = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun metric(title: String): Pair<LinearLayout, TextView> {
            val col = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            }
            val v = act.tv("—", 12.5f, textColor, true)
            col.addView(v)
            col.addView(act.tv(title, 10.5f, subColor).apply { setPadding(0, dp(2f), 0, 0) })
            return col to v
        }
        val (c1, v1) = metric("最高 / 最低")
        highLow = v1
        val (c2, v2) = metric("湿度")
        hum = v2
        val (c3, v3) = metric("风速")
        wind = v3
        metrics.addView(c1)
        metrics.addView(vertLine())
        metrics.addView(c2)
        metrics.addView(vertLine())
        metrics.addView(c3)
        box.addView(metrics)

        val cardView = cardSurface(cardStrong, 24f) { it.addView(box) }

        fun applyW(w: SidebarData.Weather) {
            cityLabel?.text = "⌖ ${w.city}"
            temp?.text = "${w.temp}°"
            feels?.text = if (w.feels.isNotBlank()) "体感 ${w.feels}°" else ""
            icon?.text = w.icon
            cond?.text = w.condition
            highLow?.text = if (w.high.isNotBlank()) "${w.high}° / ${w.low}°" else "—"
            hum?.text = if (w.humidity.isNotBlank()) "${w.humidity}%" else "—"
            wind?.text = if (w.wind.isNotBlank()) "${w.wind} km/h" else "—"
            upd?.text = "更新于 " + SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(w.fetchedAt))
        }

        // 自动定位模式且还没有定位结果：先定位（后台，最多 12s），拿到城市再重建
        if (card.cityAuto && autoLoc == null) {
            upd?.text = "定位中…"
            Thread {
                val d = SidebarData.detectCity(act)
                act.runOnUiThread {
                    if (d.ok) {
                        SidebarData.saveAutoLoc(d.city, d.lat, d.lon)
                        card.city = d.city
                        weatherAt = 0L
                        buildPage()
                    } else {
                        upd?.text = ""
                        feels?.text = d.message
                    }
                }
            }.apply { isDaemon = true }.start()
            return cardView
        }

        val cached = weatherCache
        if (cached != null && cached.city == card.city) {
            applyW(cached)
            if (System.currentTimeMillis() - weatherAt < WEATHER_TTL) return cardView
        }
        upd?.text = "更新中…"
        Thread {
            val w = if (autoLoc != null) {
                SidebarData.fetchWeatherAt(autoLoc.first, autoLoc.second, autoLoc.third)
            } else {
                SidebarData.fetchWeather(card.city, card.cityNum)
            }
            act.runOnUiThread {
                if (w != null) {
                    weatherCache = w
                    weatherAt = System.currentTimeMillis()
                    applyW(w)
                } else {
                    upd?.text = "天气暂不可用"
                }
            }
        }.apply { isDaemon = true }.start()
        return cardView
    }

    private fun vertLine(): View = View(act).apply {
        setBackgroundColor(0x1A3B5FEB)
        layoutParams = LinearLayout.LayoutParams(1, dp(26f)).apply {
            marginStart = dp(8f)
            marginEnd = dp(8f)
        }
    }

    private fun pickCity(card: SidebarStore.Card) {
        val dlg = Dialog(act)
        val list = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = act.roundBg(bgColor, 20f)
            setPadding(dp(8f), dp(14f), dp(8f), dp(10f))
        }
        list.addView(act.tv("天气城市", 16f, textColor, true).apply { setPadding(dp(14f), 0, dp(14f), dp(8f)) })
        // 自动定位：和 IMM v22 一样按当前位置出天气
        list.addView(act.tv((if (card.cityAuto) "✓ " else "○ ") + "自动定位（当前位置）", 14.5f, ACCENT).apply {
            setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
            setOnClickListener {
                dlg.dismiss()
                card.cityAuto = true
                Thread {
                    val d = SidebarData.detectCity(act)
                    act.runOnUiThread {
                        if (d.ok) {
                            SidebarData.saveAutoLoc(d.city, d.lat, d.lon)
                            card.city = d.city
                            weatherAt = 0L
                            Toast.makeText(act, "已定位到${d.city}", Toast.LENGTH_SHORT).show()
                        } else {
                            Toast.makeText(act, d.message, Toast.LENGTH_LONG).show()
                        }
                        buildPage()
                    }
                }.apply { isDaemon = true }.start()
            }
        })
        val scrollView = ScrollView(act)
        val inner = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        for ((name, num) in SidebarData.CITIES) {
            inner.addView(act.tv(if (name == card.city) "✓ $name" else name, 14.5f, textColor).apply {
                setPadding(dp(14f), dp(12f), dp(14f), dp(12f))
                setOnClickListener {
                    card.city = name
                    card.cityNum = num
                    card.cityAuto = false
                    SidebarData.saveWeatherCity(name, num)
                    weatherAt = 0L
                    dlg.dismiss()
                    buildPage()
                }
            })
        }
        scrollView.addView(inner)
        list.addView(scrollView, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(320f)))
        dlg.setContentView(list)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dlg.window?.setLayout(dp(260f), LayoutParams.WRAP_CONTENT)
        dlg.show()
    }

    // ───────────────────── 卡片：钱包 ─────────────────────

    private fun buildWallet(card: SidebarStore.Card): View {
        val balance = walletBalance()
        if (!balanceMaskInit) {
            balanceMaskInit = true
            balanceMasked = card.hideBalance
        }
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(14f))
        }
        val hint = act.tv("余额读取不到，点下方按钮直接收付款", 11f, subColor)
        val label = act.tv("当前余额", 13.5f, textColor, true).apply {
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        val amount = act.tv(balanceText(balance), 30f, textColor, true).apply {
            setPadding(0, dp(4f), 0, dp(2f))
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        }
        fun sync() {
            amount.text = balanceText(balance)
            hint.visibility = if (!balanceMasked && balance == null) View.VISIBLE else View.GONE
        }
        // 卡片被 attachLongPress 递归挂了长按，子 View 会吃掉 DOWN 事件，所以点击必须挂在子 View 上
        if (!editMode) {
            val toggle = View.OnClickListener {
                balanceMasked = !balanceMasked
                sync()
                SidebarLog.i("$TAG: 余额${if (balanceMasked) "已隐藏" else "已显示"}")
            }
            amount.setOnClickListener(toggle)
            label.setOnClickListener(toggle)
            amount.contentDescription = "余额，点按显示或隐藏"
        }
        val head = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            addView(label)
            addView(amount)
        }
        box.addView(head)
        box.addView(hint)
        sync()

        val btns = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(12f), 0, 0)
        }
        btns.addView(actionButton("扫一扫", false) {
            if (!editMode) openLater(SidebarData.UI_SCAN, "扫一扫")
        }, LinearLayout.LayoutParams(0, dp(40f), 1f).apply { marginEnd = dp(8f) })
        btns.addView(actionButton("付款码", true) {
            if (!editMode) openLater(SidebarData.UI_WALLET, "收付款")
        }, LinearLayout.LayoutParams(0, dp(40f), 1f))
        box.addView(btns)

        return cardSurface(cardStrong, 24f) { it.addView(box) }
    }

    private fun balanceText(fen: Long?): String = when {
        balanceMasked -> "******"
        fen != null -> "¥ " + fmtFen(fen)
        else -> "¥ --"
    }

    private fun walletBalance(): Long? {
        if (!balanceTried) {
            balanceTried = true
            balanceFen = runCatching { SidebarData.walletBalanceFen(act.classLoader) }.getOrNull()
            SidebarLog.i("$TAG: 余额(fen)=${balanceFen ?: "取不到"}")
        }
        return balanceFen
    }

    private fun fmtFen(fen: Long): String =
        DecimalFormat("#,##0.00").format(java.math.BigDecimal(fen).movePointLeft(2))

    private fun actionButton(label: String, filled: Boolean, onClick: () -> Unit): TextView =
        act.tv(label, 13.5f, if (filled) Color.WHITE else ACCENT, filled).apply {
            gravity = Gravity.CENTER
            background = if (filled) act.roundBg(ACCENT, 20f)
            else GradientDrawable().apply {
                setColor(Color.TRANSPARENT)
                cornerRadius = dp(20f).toFloat()
                setStroke(dp(1f), 0x663B5FEB)
            }
            setOnClickListener { onClick() }
        }

    // ───────────────────── 卡片：实时黄金 ─────────────────────

    private fun buildGold(card: SidebarStore.Card): View {
        val cached = SidebarGold.cached(card.goldSymbol)
        var priceText: TextView? = null
        var unitText: TextView? = null
        var chip: TextView? = null
        var stats: TextView? = null
        var footer: TextView? = null
        var status: TextView? = null

        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(15f), dp(18f), dp(13f))
        }
        val top = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        top.addView(act.tv("◈", 15f, GOLD))
        top.addView(act.tv(" " + SidebarGold.nameOf(card.goldSymbol), 14f, textColor, true))
        top.addView(LinearLayout(act).apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(1f), 1f)
        })
        status = act.tv("● 缓存", 10f, subColor).apply { setPadding(0, 0, dp(6f), 0) }
        top.addView(status)
        top.addView(act.tv("刷新", 11f, subColor).apply {
            setPadding(dp(8f), dp(4f), dp(8f), dp(4f))
            background = GradientDrawable().apply {
                setColor(0x143B5FEB)
                cornerRadius = dp(10f).toFloat()
            }
            setOnClickListener {
                if (editMode) return@setOnClickListener
                status?.text = "● 同步中"
                loadGold(card, priceText, unitText, chip, stats, footer, status)
            }
        })
        box.addView(top)

        val priceRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(0, dp(8f), 0, 0)
        }
        priceText = act.tv(
            if (cached != null && cached.ok) fmtPrice(cached.price) else "—",
            priceSizeFor(cached?.price), GOLD, true,
        )
        priceRow.addView(priceText)
        unitText = act.tv(" " + SidebarGold.unitOf(card.goldSymbol), 11f, subColor).apply {
            setPadding(dp(2f), 0, 0, dp(6f))
        }
        priceRow.addView(unitText)
        box.addView(priceRow)

        chip = act.tv(if (cached != null && cached.ok) changeText(cached) else "正在获取实时金价…", 12f, subColor, true)
            .apply {
                setPadding(dp(8f), dp(3f), dp(8f), dp(3f))
                background = GradientDrawable().apply {
                    cornerRadius = dp(11f).toFloat()
                    setColor(0x14FFFFFF)
                }
                if (cached != null && cached.ok) applyChange(this, cached)
            }
        val changeRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6f), 0, 0)
        }
        changeRow.addView(chip)
        changeRow.addView(act.tv("  较昨收", 10f, subColor))
        box.addView(changeRow)

        stats = act.tv(if (cached != null && cached.ok) statsText(cached) else "", 11f, subColor)
            .apply { setPadding(0, dp(8f), 0, 0) }
        box.addView(stats)
        footer = act.tv(if (cached != null && cached.ok) footerText(cached) else "", 10f, subColor)
            .apply { setPadding(0, dp(8f), 0, 0) }
        box.addView(footer)

        val view = cardSurface(goldTop(), 24f, goldBottom()) {
            it.addView(box)
            if (!editMode) it.setOnClickListener { loadGold(card, priceText, unitText, chip, stats, footer, status) }
        }
        loadGold(card, priceText, unitText, chip, stats, footer, status)
        return view
    }

    private fun loadGold(
        card: SidebarStore.Card,
        price: TextView?,
        unit: TextView?,
        chip: TextView?,
        stats: TextView?,
        footer: TextView?,
        status: TextView?,
    ) {
        status?.text = "● 同步中"
        Thread {
            val q = SidebarGold.refresh(card.goldSymbol)
            act.runOnUiThread {
                if (q != null && q.ok) {
                    price?.text = fmtPrice(q.price)
                    price?.setTextSize(TypedValue.COMPLEX_UNIT_SP, priceSizeFor(q.price))
                    unit?.text = " " + q.unit
                    chip?.let { applyChange(it, q) }
                    stats?.text = statsText(q)
                    footer?.text = footerText(q)
                    status?.text = "● 实时"
                } else {
                    status?.text = "● 离线"
                    footer?.text = q?.error?.takeIf { it.isNotBlank() } ?: "暂无行情，点按刷新"
                }
            }
        }.apply { isDaemon = true }.start()
    }

    private fun applyChange(tv: TextView, q: SidebarGold.Quote) {
        val up = q.change >= 0
        tv.text = changeText(q)
        tv.setTextColor(if (up) UPD else DOWN)
        (tv.background as? GradientDrawable)?.setColor(if (up) 0x14D93B3B else 0x142E9E5B)
    }

    private fun changeText(q: SidebarGold.Quote): String {
        val sign = if (q.change >= 0) "+" else ""
        return "$sign${fmtPrice(q.change)} $sign${fmtPrice(q.changePct)}%"
    }

    private fun statsText(q: SidebarGold.Quote): String {
        val openLabel = if (q.hasOpen) "今开" else "昨收"
        val openValue = if (q.hasOpen) q.open else q.prevClose
        return "最高 ${fmtPrice(q.high)}   最低 ${fmtPrice(q.low)}   $openLabel ${fmtPrice(openValue)}"
    }

    private fun footerText(q: SidebarGold.Quote): String {
        val t = if (q.time.isNotBlank()) q.time
        else SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(q.fetchedAt))
        return "${q.source} · $t"
    }

    private fun priceSizeFor(price: Double?): Float {
        val s = price?.let { fmtPrice(it) } ?: return 38f
        return when {
            s.length >= 9 -> 28f
            s.length >= 8 -> 32f
            s.length >= 7 -> 34f
            else -> 38f
        }
    }

    private fun fmtPrice(v: Double): String = runCatching {
        DecimalFormat(if (Math.abs(v) >= 1000) "#,##0.00" else "0.00").format(v)
    }.getOrDefault("0.00")

    private fun goldTop(): Int = if (dark) 0xFF2A2417.toInt() else 0xFFFBF2DA.toInt()
    private fun goldBottom(): Int = if (dark) 0xFF1D2130.toInt() else 0xFFEDF0FF.toInt()

    // ───────────────────── 卡片：图片 ─────────────────────

    private fun buildImage(card: SidebarStore.Card): View {
        val heightPx = dp(card.imageHeightDp.toFloat())
        val container = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(cardColor)
                cornerRadius = dp(24f).toFloat()
            }
            clipToOutline = true
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, heightPx).apply {
                topMargin = dp(12f)
            }
        }
        val stage = FrameLayout(act)
        container.addView(stage, LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))

        // 「完整显示 / 适应比例」需要整张图，解码上限放宽一点，避免放大后糊
        val decodeHeight = if (card.imageMode == SidebarStore.SCALE_CROP) heightPx else dp(560f)
        val bmp = if (card.imagePath.isNotBlank())
            SidebarImageStore.decode(card.imagePath, dp(320f), decodeHeight) else null
        if (bmp != null) {
            stage.addView(ImageView(act).apply {
                setImageBitmap(bmp)
                scaleType = when (card.imageMode) {
                    SidebarStore.SCALE_FIT, SidebarStore.SCALE_AUTO -> ImageView.ScaleType.FIT_CENTER
                    SidebarStore.SCALE_FILL -> ImageView.ScaleType.FIT_XY
                    else -> ImageView.ScaleType.CENTER_CROP
                }
            }, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        } else {
            val empty = LinearLayout(act).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
            }
            empty.addView(act.tv("＋", 26f, ACCENT).apply { gravity = Gravity.CENTER_HORIZONTAL })
            empty.addView(act.tv(
                if (card.imagePath.isBlank()) "点击选择图片" else "图片加载失败，点击替换",
                13f, subColor,
            ).apply {
                gravity = Gravity.CENTER_HORIZONTAL
                setPadding(0, dp(6f), 0, 0)
            })
            stage.addView(empty, FrameLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }

        // 「适应比例」按图片自身宽高比决定卡片高度（不是固定高度里做适配）
        if (bmp != null && card.imageMode == SidebarStore.SCALE_AUTO) {
            stage.post {
                val wpx = stage.width
                if (wpx > 0 && bmp.width > 0) {
                    val target = (wpx * bmp.height.toFloat() / bmp.width).toInt()
                    (container.layoutParams as? LinearLayout.LayoutParams)?.height =
                        target.coerceIn(dp(80f), dp(800f))
                    container.requestLayout()
                }
            }
        }

        if (editMode) {
            // 右上角悬浮工具条：缩放模式 / 清除图片
            val tools = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            tools.addView(roundTool("⛶") {
                showImageModePopup(it, card, container)
            })
            tools.addView(roundTool("✕") {
                card.imagePath = ""
                buildPage()
            }.apply { (layoutParams as LinearLayout.LayoutParams).marginStart = dp(8f) })
            stage.addView(tools, FrameLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT, Gravity.TOP or Gravity.END,
            ).apply {
                topMargin = dp(10f)
                marginEnd = dp(10f)
            })

            // 底部居中高度把手
            val grip = act.tv("≡", 15f, subColor).apply {
                gravity = Gravity.CENTER
                background = act.roundBg(0xF2FFFFFF.toInt(), 16f)
                elevation = dp(3f).toFloat()
                setPadding(dp(20f), dp(5f), dp(20f), dp(5f))
            }
            attachResize(grip, card, container)
            stage.addView(grip, FrameLayout.LayoutParams(
                LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT,
                Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL,
            ).apply { bottomMargin = dp(10f) })
        } else {
            container.setOnClickListener { pickImage(card) }
        }
        return container
    }

    /** 图片卡右上角的小圆按钮 */
    private fun roundTool(symbol: String, onClick: (View) -> Unit): TextView =
        act.tv(symbol, 14f, 0xFF3B3F46.toInt()).apply {
            gravity = Gravity.CENTER
            background = act.roundBg(0xF2FFFFFF.toInt(), 17f)
            elevation = dp(3f).toFloat()
            layoutParams = LinearLayout.LayoutParams(dp(34f), dp(34f))
            setOnClickListener { onClick(it) }
        }

    /** 拖底部把手改图片卡高度 */
    private fun attachResize(grip: View, card: SidebarStore.Card, container: View) {
        var startRawY = 0f
        var startPx = 0
        grip.setOnTouchListener { v, e ->
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    startRawY = e.rawY
                    startPx = container.layoutParams.height
                    // 拉高度期间别让 ScrollView 抢手势
                    container.parent?.requestDisallowInterceptTouchEvent(true)
                    true
                }
                MotionEvent.ACTION_MOVE -> {
                    val h = (startPx + (e.rawY - startRawY)).toInt()
                        .coerceIn(dp(80f), dp(800f))
                    container.layoutParams.height = h
                    container.requestLayout()
                    true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val hPx = container.layoutParams.height
                    // 手动拉过高度就按固定高度显示，别被「适应比例」算回去
                    if (card.imageMode == SidebarStore.SCALE_AUTO) card.imageMode = SidebarStore.SCALE_FILL
                    card.imageHeightDp = SidebarStore.clampHeight(
                        (hPx / resources.displayMetrics.density).toInt(),
                    )
                    container.parent?.requestDisallowInterceptTouchEvent(false)
                    buildPage()
                    true
                }
                else -> false
            }
        }
    }

    /** 缩放模式弹出菜单（贴在卡片右侧，和 IMM 一致） */
    private fun showImageModePopup(anchor: View, card: SidebarStore.Card, container: View) {
        val rows = listOf(
            SidebarStore.SCALE_CROP to "裁剪填充",
            SidebarStore.SCALE_FIT to "完整显示",
            SidebarStore.SCALE_FILL to "拉伸填充",
            SidebarStore.SCALE_AUTO to "适应比例",
        )
        val panel = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = act.roundBg(Theme.surface(act), 18f)
            elevation = dp(8f).toFloat()
            setPadding(dp(16f), dp(8f), dp(10f), dp(8f))
        }
        rows.forEach { (mode, label) ->
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(11f), 0, dp(11f))
            }
            row.addView(act.tv(label, 14f, Theme.text(act), true).apply {
                layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            })
            row.addView(act.tv(if (card.imageMode == mode) "◉" else "○", 15f,
                if (card.imageMode == mode) Theme.ok else Theme.textSub(act))
                .apply { setPadding(dp(10f), 0, 0, 0) })
            panel.addView(row)
        }
        val pw = android.widget.PopupWindow(
            panel,
            dp(150f),
            LayoutParams.WRAP_CONTENT,
            true,
        ).apply {
            setBackgroundDrawable(ColorDrawable(0x00000000))
            isOutsideTouchable = true
        }
        // 菜单挂在按钮左侧，避免被面板右边缘裁掉
        runCatching { pw.showAsDropDown(anchor, -dp(160f), -dp(10f)) }
            .onFailure { SidebarLog.i("$TAG: 模式菜单弹出失败 ${it.javaClass.simpleName}: ${it.message}") }
        for (i in rows.indices) {
            val (mode, _) = rows[i]
            panel.getChildAt(i).setOnClickListener {
                card.imageMode = mode
                pw.dismiss()
                buildPage()
            }
        }
    }

    private fun pickImage(card: SidebarStore.Card) {
        if (!SidebarImageStore.launch(act, card.id)) {
            Toast.makeText(act, "没有可用的图片选择器", Toast.LENGTH_SHORT).show()
        }
    }

    /** 系统选择器回传（features/HomeSidebar 的 onActivityResult 钩子调用） */
    fun onImagePicked(cardId: String, path: String) {
        val c = draft.firstOrNull { it.id == cardId } ?: committed.firstOrNull { it.id == cardId }
        if (c == null) {
            SidebarLog.w("$TAG: 图片回传找不到卡片 $cardId")
            return
        }
        c.imagePath = path
        if (!editMode) {
            committed.firstOrNull { it.id == cardId }?.imagePath = path
            SidebarStore.save(committed)
        }
        buildPage()
    }

    // ───────────────────── 卡片：纵向动作 ─────────────────────

    private fun buildActions(card: SidebarStore.Card): View {
        val box = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
        val actions = if (card.actions.isEmpty()) SidebarStore.DEFAULT_ACTIONS else card.actions
        actions.forEachIndexed { index, kind ->
            if (index > 0) box.addView(View(act).apply {
                setBackgroundColor(0x143B5FEB)
                layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 1).apply { marginStart = dp(52f) }
            })
            val label = SidebarStore.actionLabel(kind)

            // 整行是唯一点击靶子：宽 MATCH_PARENT、高 ≥56dp，按下有 ripple，
            // 行内所有子 View 都把点击转给这一行，避免「只有点到某个字才生效」。
            val row = LinearLayout(act).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(14f), dp(10f), dp(12f), dp(10f))
                minimumHeight = dp(56f)
                isClickable = !editMode
                isFocusable = !editMode
                contentDescription = label
                background = if (editMode) null else actionRowRipple()
                if (!editMode) setOnClickListener { fireAction(kind) }
            }

            val chip = iconChip(iconForAction(kind))
            val name = act.tv(label, 14.5f, textColor, true).apply {
                setPadding(dp(12f), 0, 0, 0)
                layoutParams = LinearLayout.LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f)
            }
            row.addView(chip)
            row.addView(name)

            if (editMode) {
                row.addView(act.tv("✕  移除", 11.5f, 0xFFD93B3B.toInt()).apply {
                    gravity = Gravity.CENTER
                    background = act.roundBg(0x1AD93B3B, 13f)
                    setPadding(dp(10f), dp(5f), dp(10f), dp(5f))
                    setOnClickListener {
                        card.actions.remove(kind)
                        buildPage()
                    }
                })
            } else {
                val chevron = act.tv("›", 15f, subColor)
                row.addView(chevron)
                // 任何子区域（图标/文字/箭头/空白）都算点这一行
                for (v in listOf<View>(chip, name, chevron)) {
                    v.isDuplicateParentStateEnabled = true
                    v.setOnClickListener { row.performClick() }
                }
            }

            box.addView(
                row,
                LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT),
            )
        }
        if (editMode) {
            box.addView(View(act).apply {
                setBackgroundColor(0x143B5FEB)
                layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, 1).apply { marginStart = dp(52f) }
            })
            box.addView(act.tv("＋  添加动作", 14.5f, ACCENT, true).apply {
                setPadding(dp(14f), dp(12f), dp(12f), dp(12f))
                setOnClickListener { addActionDialog(card) }
            })
        }
        return cardSurface(cardColor, 22f) { it.addView(box) }
    }

    /** 编辑态里给动作卡补一条动作 */
    private fun addActionDialog(card: SidebarStore.Card) {
        val dlg = Dialog(act)
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = act.roundBg(Theme.surface(act), 20f)
            setPadding(dp(18f), dp(16f), dp(18f), dp(12f))
        }
        root.addView(act.tv("添加动作", 16f, Theme.text(act), true))
        val rest = SidebarStore.ACTION_KINDS.filter { !card.actions.contains(it.first) }
        if (rest.isEmpty()) {
            root.addView(act.tv("9 种动作都已经在卡片里了", 13f, Theme.textSub(act)) as android.view.View)
        } else {
            for ((kind, label) in rest) {
                root.addView(act.tv("＋  $label", 14.5f, Theme.text(act)).apply {
                    setPadding(0, dp(11f), 0, dp(11f))
                    setOnClickListener {
                        card.actions.add(kind)
                        dlg.dismiss()
                        buildPage()
                    }
                })
            }
        }
        dlg.setContentView(root)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dlg.window?.setLayout(dp(280f), LayoutParams.WRAP_CONTENT)
        dlg.show()
    }

    private fun fireAction(kind: String) {
        SidebarLog.i("$TAG: 点击动作 $kind")
        when (kind) {
            "ADD_FRIEND" -> openLater(SidebarData.UI_ADD_FRIEND, "添加朋友")
            "MOMENTS" -> openLater(SidebarData.UI_SNS, "朋友圈")
            "CHANNELS" -> openLater(SidebarData.UI_FINDER, "视频号")
            "SCAN" -> openLater(SidebarData.UI_SCAN, "扫一扫")
            "WALLET" -> openLater(SidebarData.UI_WALLET, "收付款")
            "FAVORITES" -> openLater(SidebarData.UI_FAVORITES, "收藏")
            "WECHAT_SETTINGS" -> openLater(SidebarData.UI_WECHAT_SETTINGS, "微信设置")
            "MARK_ALL_READ" -> {
                val n = runCatching { SidebarData.clearUnread(act.classLoader) }.getOrDefault(0)
                Toast.makeText(act, if (n > 0) "已清空 $n 个会话的未读" else "没有未读会话", Toast.LENGTH_SHORT).show()
            }
            "MODULE_SETTINGS" -> SettingsUI.show(act)
        }
    }

    private fun openLater(cls: String, label: String) {
        hide()
        act.window?.decorView?.postDelayed({
            if (!SidebarData.open(act, cls)) {
                Toast.makeText(act, "打不开$label（微信版本可能变了）", Toast.LENGTH_SHORT).show()
            }
        }, 190L)
    }

    // ───────────────────── 卡片：一言 ─────────────────────

    private fun buildHitokoto(card: SidebarStore.Card): View {
        var body: TextView? = null
        var from: TextView? = null
        val box = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18f), dp(14f), dp(18f), dp(14f))
        }
        box.addView(act.tv("❝ 一言", 13f, ACCENT, true))
        body = act.tv("点一下换一句", 15f, textColor, true).apply {
            setPadding(0, dp(10f), 0, 0)
            maxLines = 4
            ellipsize = TextUtils.TruncateAt.END
        }
        box.addView(body)
        from = act.tv("", 11f, subColor).apply {
            gravity = Gravity.END
            setPadding(0, dp(8f), 0, 0)
        }
        box.addView(from)

        fun applyQ(q: SidebarData.Quote) {
            body?.text = q.text
            val text = if (!card.showAuthor && !card.showSource) "" else if (q.from.isBlank()) "" else "—— ${q.from}"
            from?.text = text
            from?.visibility = if (text.isBlank()) View.GONE else View.VISIBLE
        }

        val cached = quoteCache ?: SidebarData.cachedQuote()?.also { quoteCache = it }
        if (cached != null) applyQ(cached)
        if (cached == null || System.currentTimeMillis() - quoteAt > QUOTE_TTL) {
            Thread {
                val q = SidebarData.fetchQuote()
                act.runOnUiThread {
                    if (q != null) {
                        quoteCache = q
                        quoteAt = System.currentTimeMillis()
                        SidebarData.saveQuote(q)
                        applyQ(q)
                    }
                }
            }.apply { isDaemon = true }.start()
        }
        return cardSurface(cardColor, 22f) {
            it.addView(box)
            if (!editMode) it.setOnClickListener {
                Thread {
                    val q = SidebarData.fetchQuote()
                    act.runOnUiThread { if (q != null) applyQ(q) }
                }.apply { isDaemon = true }.start()
            }
        }
    }

    // ───────────────────── 卡片设置 ─────────────────────

    private fun showCardSettings(card: SidebarStore.Card) {
        when (card.type) {
            SidebarStore.TYPE_TEXT -> editText(card)
            SidebarStore.TYPE_DATETIME -> toggleDialog(
                "日期与时间",
                listOf(SettingRow("显示农历", card.showLunar) { card.showLunar = it }),
            )
            SidebarStore.TYPE_WALLET -> toggleDialog(
                "钱包",
                listOf(SettingRow("默认隐藏余额", card.hideBalance) {
                    card.hideBalance = it
                    balanceMasked = it
                    balanceMaskInit = true
                }),
            )
            SidebarStore.TYPE_WEATHER -> pickCity(card)
            SidebarStore.TYPE_GOLD -> goldSettings(card)
            SidebarStore.TYPE_HITOKOTO -> toggleDialog(
                "一言",
                listOf(
                    SettingRow("显示来源", card.showSource) { card.showSource = it },
                    SettingRow("显示作者", card.showAuthor) { card.showAuthor = it },
                ),
                extraLabel = "换一条",
                extraAction = {
                    Thread {
                        val q = SidebarData.fetchQuote()
                        act.runOnUiThread {
                            if (q != null) {
                                quoteCache = q
                                quoteAt = System.currentTimeMillis()
                                SidebarData.saveQuote(q)
                                buildPage()
                            }
                        }
                    }.apply { isDaemon = true }.start()
                },
            )
            SidebarStore.TYPE_IMAGE -> imageSettings(card)
            SidebarStore.TYPE_ACTIONS -> actionsSettings(card)
        }
    }

    private class SettingRow(val label: String, var value: Boolean, val set: (Boolean) -> Unit)

    private fun toggleDialog(
        title: String,
        rows: List<SettingRow>,
        extraLabel: String? = null,
        extraAction: (() -> Unit)? = null,
    ) {
        val dlg = Dialog(act)
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = act.roundBg(Theme.surface(act), 20f)
            setPadding(dp(18f), dp(16f), dp(18f), dp(12f))
        }
        root.addView(act.tv(title, 16f, Theme.text(act), true))
        for (row in rows) {
            root.addView(act.tv((if (row.value) "✓ " else "○ ") + row.label, 14.5f, Theme.text(act)).apply {
                setPadding(0, dp(13f), 0, dp(13f))
                setOnClickListener {
                    row.value = !row.value
                    row.set(row.value)
                    text = (if (row.value) "✓ " else "○ ") + row.label
                }
            })
        }
        if (extraAction != null) {
            root.addView(act.tv(extraLabel ?: "确定", 14.5f, ACCENT, true).apply {
                setPadding(0, dp(10f), 0, dp(6f))
                setOnClickListener {
                    dlg.dismiss()
                    extraAction()
                }
            })
        }
        root.addView(act.primaryButton("完成") {
            dlg.dismiss()
            buildPage()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(42f)).apply { topMargin = dp(8f) }
        })
        dlg.setContentView(root)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dlg.window?.setLayout(dp(300f), LayoutParams.WRAP_CONTENT)
        dlg.show()
    }

    private fun goldSettings(card: SidebarStore.Card) {
        val dlg = Dialog(act)
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = act.roundBg(Theme.surface(act), 20f)
            setPadding(dp(18f), dp(16f), dp(18f), dp(12f))
        }
        root.addView(act.tv("实时黄金 · 品种", 16f, Theme.text(act), true))
        for (s in SidebarGold.SYMBOLS) {
            root.addView(act.tv((if (s.id == card.goldSymbol) "✓ " else "○ ") + s.name + "（" + s.unit + "）", 14f, Theme.text(act)).apply {
                setPadding(0, dp(10f), 0, dp(10f))
                setOnClickListener {
                    card.goldSymbol = s.id
                    dlg.dismiss()
                    buildPage()
                }
            })
        }
        root.addView(act.tv("立即刷新", 14f, ACCENT, true).apply {
            setPadding(0, dp(12f), 0, dp(6f))
            setOnClickListener {
                dlg.dismiss()
                buildPage()
            }
        })
        dlg.setContentView(root)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dlg.window?.setLayout(dp(300f), LayoutParams.WRAP_CONTENT)
        dlg.show()
    }

    private fun imageSettings(card: SidebarStore.Card) {
        val dlg = Dialog(act)
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = act.roundBg(Theme.surface(act), 20f)
            setPadding(dp(18f), dp(16f), dp(18f), dp(12f))
        }
        val size = SidebarImageStore.sizeOf(card.imagePath)
        root.addView(act.tv("图片", 16f, Theme.text(act), true))
        root.addView(act.tv(if (size != null) "已选择 ${size.first} × ${size.second}" else "尚未选择图片", 12f, Theme.textSub(act)))
        root.addView(act.tv("选择 / 更换图片", 14f, ACCENT, true).apply {
            setPadding(0, dp(12f), 0, dp(6f))
            setOnClickListener {
                dlg.dismiss()
                pickImage(card)
            }
        })
        root.addView(act.tv("高度 ${card.imageHeightDp}dp", 14f, Theme.text(act)).apply {
            setPadding(0, dp(10f), 0, dp(4f))
        })
        val heightRow = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(4f), 0, dp(4f))
        }
        heightRow.addView(act.tv("－", 16f, ACCENT).apply {
            gravity = Gravity.CENTER
            background = act.roundBg(0x143B5FEB, 14f)
            layoutParams = LinearLayout.LayoutParams(dp(40f), dp(32f)).apply { marginEnd = dp(8f) }
            setOnClickListener {
                card.imageHeightDp = SidebarStore.clampHeight(card.imageHeightDp - 24)
                dlg.dismiss()
                buildPage()
            }
        })
        heightRow.addView(act.tv("＋", 16f, ACCENT).apply {
            gravity = Gravity.CENTER
            background = act.roundBg(0x143B5FEB, 14f)
            layoutParams = LinearLayout.LayoutParams(dp(40f), dp(32f))
            setOnClickListener {
                card.imageHeightDp = SidebarStore.clampHeight(card.imageHeightDp + 24)
                dlg.dismiss()
                buildPage()
            }
        })
        root.addView(heightRow)

        listOf(
            SidebarStore.SCALE_CROP to "裁剪填充",
            SidebarStore.SCALE_FIT to "完整显示",
            SidebarStore.SCALE_FILL to "拉伸填充",
            SidebarStore.SCALE_AUTO to "适应比例",
        ).forEach { (mode, label) ->
            root.addView(act.tv((if (card.imageMode == mode) "✓ " else "○ ") + label, 13.5f, Theme.text(act)).apply {
                setPadding(0, dp(8f), 0, dp(8f))
                setOnClickListener {
                    card.imageMode = mode
                    dlg.dismiss()
                    buildPage()
                }
            })
        }
        root.addView(act.tv("移除图片", 13.5f, 0xFFBA1A1A.toInt()).apply {
            setPadding(0, dp(12f), 0, dp(4f))
            setOnClickListener {
                card.imagePath = ""
                dlg.dismiss()
                buildPage()
            }
        })
        dlg.setContentView(root)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dlg.window?.setLayout(dp(300f), LayoutParams.WRAP_CONTENT)
        dlg.show()
    }

    private fun actionsSettings(card: SidebarStore.Card) {
        val dlg = Dialog(act)
        val root = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = act.roundBg(Theme.surface(act), 20f)
            setPadding(dp(18f), dp(16f), dp(18f), dp(14f))
        }
        root.addView(act.tv("纵向动作", 16f, Theme.text(act), true))
        for ((kind, label) in SidebarStore.ACTION_KINDS) {
            root.addView(act.tv((if (card.actions.contains(kind)) "✓ " else "○ ") + label, 14f, Theme.text(act)).apply {
                setPadding(0, dp(9f), 0, dp(9f))
                setOnClickListener {
                    if (card.actions.contains(kind)) card.actions.remove(kind) else card.actions.add(kind)
                    text = (if (card.actions.contains(kind)) "✓ " else "○ ") + label
                }
            })
        }
        root.addView(act.primaryButton("完成") {
            dlg.dismiss()
            buildPage()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, dp(42f)).apply { topMargin = dp(10f) }
        })
        dlg.setContentView(root)
        dlg.window?.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
        dlg.window?.setLayout(dp(300f), LayoutParams.WRAP_CONTENT)
        dlg.show()
    }

    // ───────────────────── 视觉积木 ─────────────────────

    private fun buildCardBody(card: SidebarStore.Card): View = when (card.type) {
        SidebarStore.TYPE_TEXT -> buildText(card)
        SidebarStore.TYPE_DATETIME -> buildDateTime(card)
        SidebarStore.TYPE_WEATHER -> buildWeather(card)
        SidebarStore.TYPE_WALLET -> buildWallet(card)
        SidebarStore.TYPE_GOLD -> buildGold(card)
        SidebarStore.TYPE_IMAGE -> buildImage(card)
        SidebarStore.TYPE_ACTIONS -> buildActions(card)
        else -> buildHitokoto(card)
    }

    private fun cardSurface(
        bg: Int,
        radius: Float,
        bgEnd: Int? = null,
        fill: (LinearLayout) -> Unit,
    ): LinearLayout {
        val outer = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = if (bgEnd != null) {
                GradientDrawable(GradientDrawable.Orientation.TL_BR, intArrayOf(bg, bgEnd)).apply {
                    cornerRadius = dp(radius).toFloat()
                }
            } else act.roundBg(bg, radius)
            layoutParams = LinearLayout.LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(12f)
            }
        }
        fill(outer)
        return outer
    }

    private fun iconChip(symbol: String): TextView = act.tv(symbol, 14f, ACCENT).apply {
        gravity = Gravity.CENTER
        background = act.roundBg(0x1A3B5FEB, 15f)
        layoutParams = LinearLayout.LayoutParams(dp(30f), dp(30f))
    }

    /** 行动项整行的按压反馈：圆角遮罩 + 主色半透明 ripple */
    private fun actionRowRipple(): RippleDrawable {
        val mask = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14f).toFloat()
            setColor(Color.WHITE)
        }
        return RippleDrawable(ColorStateList.valueOf(0x243B5FEB), null, mask)
    }

    /** 添加卡片页用的纯线描图标（不带底色块，贴 IMM 参考图） */
    private fun iconPlain(symbol: String): TextView = act.tv(symbol, 19f, ACCENT).apply {
        gravity = Gravity.CENTER
        layoutParams = LinearLayout.LayoutParams(dp(32f), dp(32f))
    }

    private fun iconForType(type: String): String = when (type) {
        SidebarStore.TYPE_DATETIME -> "◷"
        SidebarStore.TYPE_WEATHER -> "☀\uFE0E"
        SidebarStore.TYPE_WALLET -> "▭"
        SidebarStore.TYPE_GOLD -> "◈"
        SidebarStore.TYPE_IMAGE -> "▩"
        SidebarStore.TYPE_TEXT -> "❞"
        SidebarStore.TYPE_HITOKOTO -> "❝"
        else -> "≡"
    }

    private fun iconForAction(kind: String): String = when (kind) {
        "ADD_FRIEND" -> "＋"
        "MOMENTS" -> "◎"
        "CHANNELS" -> "▷"
        "SCAN" -> "⊡"
        "WALLET" -> "▭"
        "FAVORITES" -> "★"
        "MARK_ALL_READ" -> "✓"
        "WECHAT_SETTINGS", "MODULE_SETTINGS" -> "⚙\uFE0E"
        else -> "•"
    }

    private fun roundedPanel(): GradientDrawable {
        val r = dp(28f).toFloat()
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            setColor(bgColor)
            cornerRadii = floatArrayOf(0f, 0f, r, r, r, r, 0f, 0f)
        }
    }

    private fun statusBarHeight(): Int = runCatching {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        if (id > 0) resources.getDimensionPixelSize(id) else dp(24f)
    }.getOrDefault(dp(24f))

    private fun dp(v: Float): Int =
        TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()
}
