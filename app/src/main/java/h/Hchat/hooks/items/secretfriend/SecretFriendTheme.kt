package h.Hchat.hooks.items.secretfriend

import android.content.Context
import android.content.res.Configuration
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.widget.TextView

/** 密友名单弹层的纯代码 UI 主题。 */
internal object Theme {
    private const val DEFAULT_ACCENT = 0xFF2F6BFF.toInt()
    private const val DEFAULT_OK = 0xFF22B573.toInt()
    private const val DEFAULT_FAIL = 0xFFE5484D.toInt()
    private const val DEFAULT_SKIP = 0xFFB0B4BB.toInt()

    val accent: Int get() = DEFAULT_ACCENT
    val ok: Int get() = DEFAULT_OK
    val fail: Int get() = DEFAULT_FAIL
    val skip: Int get() = DEFAULT_SKIP

    fun isDark(ctx: Context): Boolean =
        (ctx.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
            Configuration.UI_MODE_NIGHT_YES

    fun surface(ctx: Context) = if (isDark(ctx)) 0xFF1E1F22.toInt() else 0xFFFFFFFF.toInt()
    fun surfaceAlt(ctx: Context) = if (isDark(ctx)) 0xFF2A2B2F.toInt() else 0xFFF5F6F8.toInt()
    fun text(ctx: Context) = if (isDark(ctx)) 0xFFE6E6E6.toInt() else 0xFF1A1A1A.toInt()
    fun textSub(ctx: Context) = if (isDark(ctx)) 0xFF9A9EA6.toInt() else 0xFF8A8F99.toInt()
}

internal fun Context.dp(v: Float): Int =
    TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, resources.displayMetrics).toInt()

internal fun Context.tv(
    text: CharSequence,
    sizeSp: Float,
    color: Int,
    bold: Boolean = false,
): TextView = TextView(this).apply {
    this.text = text
    setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
    setTextColor(color)
    if (bold) setTypeface(Typeface.DEFAULT_BOLD)
    includeFontPadding = false
}

internal fun Context.roundBg(
    color: Int,
    radiusDp: Float,
    strokeColor: Int? = null,
    strokeDp: Float = 0f,
): GradientDrawable = GradientDrawable().apply {
    setColor(color)
    cornerRadius = dp(radiusDp).toFloat()
    if (strokeColor != null) setStroke(dp(strokeDp).toFloat().toInt(), strokeColor)
}

internal fun Context.primaryButton(label: String, onClick: () -> Unit): TextView =
    tv(label, 14f, 0xFFFFFFFF.toInt(), true).apply {
        gravity = Gravity.CENTER
        setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
        background = roundBg(0xFF2F6BFF.toInt(), 12f)
        setOnClickListener { onClick() }
    }

internal fun Context.ghostButton(label: String, onClick: () -> Unit): TextView =
    tv(label, 14f, Theme.text(this), false).apply {
        gravity = Gravity.CENTER
        setPadding(dp(14f), dp(11f), dp(14f), dp(11f))
        background = roundBg(Theme.surfaceAlt(this@ghostButton), 12f)
        setOnClickListener { onClick() }
    }
