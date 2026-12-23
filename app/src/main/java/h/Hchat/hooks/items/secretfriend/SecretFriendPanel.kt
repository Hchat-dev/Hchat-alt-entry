package h.Hchat.hooks.items.secretfriend

import android.app.Activity
import android.app.Dialog
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.Toast
import h.Hchat.hooks.api.core.WeChatApis
import h.Hchat.hooks.items.secretfriend.SecretFriendState
import h.Hchat.hooks.items.secretfriend.SecretFriendSql

/**
 * 密友名单编辑面板（纯代码 UI，不引第三方库、不读微信资源）。
 *
 * 为什么自己写多选控件：整个 ImmX 没有现成的联系人多选器，也没有 CheckBox 用例。
 * 这里用 `ListView + BaseAdapter` 而不是 ScrollView 堆行——通讯录动辄几百人，
 * 堆行会在低端机上卡；ListView 只渲染可见行，且能自带过滤。
 *
 * 数据源只查一次 rcontact（不逐条查），备注优先：conRemark > nickname > username。
 * 这条查询必须走 [SecretFriendSql.bypassing]：否则 SQL 改写会把名单里的人从候选列表里筛掉，
 * 用户就永远没法把他们移出名单了。
 */
object SecretFriendPanel {

    private const val TAG = "sf-ui"

    private data class Row(val id: String, val name: String, val sub: String)

    fun show(act: Activity, onChange: () -> Unit = {}) {
        val cl = act.classLoader
        val dlg = Dialog(act)
        val dm = act.resources.displayMetrics

        val card = LinearLayout(act).apply {
            orientation = LinearLayout.VERTICAL
            background = act.roundBg(Theme.surface(act), 22f)
        }

        // ── 头部 ──
        val header = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(act.dp(20f), act.dp(16f), act.dp(10f), act.dp(4f))
        }
        header.addView(
            act.tv("密友名单", 17f, Theme.text(act), true),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        val countTv = act.tv("", 12f, Theme.textSub(act))
        header.addView(
            countTv,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { marginEnd = act.dp(10f) },
        )
        header.addView(
            act.tv("✕", 15f, Theme.textSub(act)).apply {
                gravity = Gravity.CENTER
                setPadding(act.dp(10f), act.dp(6f), act.dp(10f), act.dp(6f))
                contentDescription = "关闭密友名单"
                setOnClickListener { dlg.dismiss() }
            },
        )
        card.addView(header)

        card.addView(
            act.tv(
                "勾选即在整个微信里隐身（会话、通讯录、搜索、角标、通知）；取消勾选立即恢复。聊天记录一条不删。",
                11f, Theme.textSub(act),
            ).apply {
                setPadding(act.dp(20f), 0, act.dp(20f), act.dp(8f))
                setLineSpacing(0f, 1.2f)
            },
        )

        // ── 搜索 ──
        val search = EditText(act).apply {
            hint = "搜索昵称 / 备注 / wxid"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setTextColor(Theme.text(act))
            setHintTextColor(Theme.textSub(act))
            setSingleLine(true)
            setPadding(act.dp(14f), act.dp(9f), act.dp(14f), act.dp(9f))
            background = act.roundBg(Theme.surfaceAlt(act), 12f)
            contentDescription = "搜索联系人"
        }
        card.addView(
            search,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply {
                marginStart = act.dp(18f)
                marginEnd = act.dp(18f)
                topMargin = act.dp(2f)
            },
        )

        val status = act.tv("读取联系人…", 11.5f, Theme.textSub(act)).apply {
            setPadding(act.dp(20f), act.dp(8f), act.dp(20f), act.dp(2f))
        }
        card.addView(status)

        // ── 列表 ──
        val list = ListView(act).apply {
            divider = null
            dividerHeight = 0
            isFastScrollEnabled = true
            clipToPadding = false
        }
        card.addView(
            list,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, (dm.heightPixels * 0.50f).toInt(),
            ),
        )

        // ── 状态 ──
        val selected: MutableSet<String> = SecretFriendState.hidden().toMutableSet()
        var all: List<Row> = emptyList()
        var shown: List<Row> = emptyList()

        fun updateCount() {
            countTv.text = "已隐身 ${selected.size} 人"
            countTv.contentDescription = "当前已隐身 ${selected.size} 人"
        }

        fun persist() {
            SecretFriendState.setHidden(selected)
            updateCount()
            SecretFriendRuntime.refreshHome(cl)
        }

        val adapter = object : BaseAdapter() {
            override fun getCount() = shown.size

            override fun getItem(position: Int) = shown[position]

            override fun getItemId(position: Int) = position.toLong()

            override fun getView(position: Int, convertView: View?, parent: ViewGroup?): View {
                val row = shown[position]
                val view = (convertView as? LinearLayout) ?: LinearLayout(act).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(act.dp(18f), act.dp(9f), act.dp(16f), act.dp(9f))
                    minimumHeight = act.dp(56f)
                }
                view.removeAllViews()

                val box = CheckBox(act).apply {
                    isChecked = row.id in selected
                    contentDescription = if (isChecked) "取消隐藏 ${row.name}" else "隐藏 ${row.name}"
                    buttonTintList = ColorStateList(
                        arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf()),
                        intArrayOf(Theme.accent, Theme.skip),
                    )
                    setOnCheckedChangeListener { _, on ->
                        if (on) selected += row.id else selected -= row.id
                        contentDescription = if (on) "取消隐藏 ${row.name}" else "隐藏 ${row.name}"
                        persist()
                    }
                }
                view.addView(
                    box,
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                    ),
                )

                val col = LinearLayout(act).apply { orientation = LinearLayout.VERTICAL }
                col.addView(act.tv(row.name, 14.5f, Theme.text(act)))
                col.addView(
                    act.tv(row.sub, 10.5f, Theme.textSub(act)).apply {
                        setPadding(0, act.dp(1f), 0, 0)
                        maxLines = 1
                    },
                )
                view.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))

                // 整行点击 = 翻转勾选（ListView 复用，所以点击的是当前行绑定的 box）
                view.setOnClickListener { box.isChecked = !box.isChecked }
                return view
            }
        }
        list.adapter = adapter

        fun applyFilter() {
            val q = search.text?.toString()?.trim().orEmpty().lowercase()
            shown = if (q.isEmpty()) {
                all
            } else {
                all.filter {
                    it.name.lowercase().contains(q) || it.sub.lowercase().contains(q) ||
                        it.id.lowercase().contains(q)
                }
            }
            adapter.notifyDataSetChanged()
            status.text = when {
                all.isEmpty() -> "没有读到联系人（宿主数据库未就绪？）"
                shown.isEmpty() -> "没有匹配「${search.text}」的联系人"
                else -> "共 ${all.size} 人 · 名单 ${selected.size} 人"
            }
        }

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = applyFilter()
        })

        // ── 底部 ──
        val footer = LinearLayout(act).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(act.dp(16f), act.dp(10f), act.dp(16f), act.dp(16f))
        }
        footer.addView(
            act.ghostButton("全部恢复显示") {
                selected.clear()
                persist()
                adapter.notifyDataSetChanged()
                status.text = "共 ${all.size} 人 · 名单 0 人"
                Toast.makeText(act, "名单已清空，全部恢复显示", Toast.LENGTH_SHORT).show()
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
        )
        footer.addView(
            act.primaryButton("完成") { dlg.dismiss() },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = act.dp(8f)
            },
        )
        card.addView(footer)

        updateCount()

        Thread {
            val loaded = runCatching { loadCandidates(cl) }.getOrElse {
                SecretFriendLog.e("$TAG: 读联系人失败", it)
                emptyList()
            }
            act.runOnUiThread {
                all = loaded
                applyFilter()
            }
        }.start()

        dlg.setContentView(card)
        dlg.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            w.setDimAmount(0.42f)
            w.setGravity(Gravity.BOTTOM)
            // 微信里带缩放入场动画的 Dialog 会让输入通道错位，直接关掉
            w.setWindowAnimations(0)
        }
        dlg.setCanceledOnTouchOutside(true)
        dlg.setOnDismissListener { onChange() }
        dlg.show()
        dlg.window?.setLayout(
            (dm.widthPixels * 0.94f).toInt(),
            ViewGroup.LayoutParams.WRAP_CONTENT,
        )
    }

    /** 一次 SQL 拿全：好友 + 群聊；备注优先 */
    private fun loadCandidates(cl: ClassLoader): List<Row> {
        val sql = "SELECT username, nickname, conRemark FROM rcontact " +
            "WHERE (type & 1 != 0) OR username LIKE '%@chatroom' ORDER BY pyinitial ASC"
        val database = WeChatApis.database() ?: return emptyList()
        val cur = SecretFriendSql.bypassing { database.rawQuery(sql, null) } ?: return emptyList()
        val out = LinkedHashMap<String, Row>()
        cur.use { c ->
            val iId = c.getColumnIndex("username")
            val iNick = c.getColumnIndex("nickname")
            val iRemark = c.getColumnIndex("conRemark")
            if (iId < 0) return emptyList()
            while (c.moveToNext()) {
                val id = c.getString(iId)?.trim().orEmpty()
                if (id.isEmpty()) continue
                val nick = if (iNick >= 0) c.getString(iNick).orEmpty() else ""
                val remark = if (iRemark >= 0) c.getString(iRemark).orEmpty() else ""
                val name = remark.ifBlank { nick }.ifBlank { id }
                val sub = buildString {
                    if (remark.isNotBlank() && nick.isNotBlank() && nick != remark) {
                        append(nick).append(" · ")
                    }
                    append(id)
                }
                out[id] = Row(id, name, sub)
            }
        }
        // 名单里有、但 rcontact 里已经没有的 id（被删好友/退群）也要能看见并移除
        for (id in SecretFriendState.hidden()) {
            if (out.containsKey(id)) continue
            out[id] = Row(id, id, "不在通讯录（仅在密友名单里）")
        }
        return out.values.toList()
    }

    /** 给设置页用的一行摘要 */
    fun summary(): String {
        val n = SecretFriendState.hidden().size
        return when {
            n == 0 -> "管理密友名单（当前 0 人）"
            SecretFriendState.isTemporarilyShown() ->
                "管理密友名单（当前 $n 人，临时显示剩余 ${SecretFriendState.shownRemainingMinutes()} 分钟）"
            else -> "管理密友名单（当前 $n 人）"
        }
    }
}
