package h.Hchat.ui.miuix.liquid

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.ColorFilter
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.RuntimeShader
import android.graphics.Shader
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.AbsListView
import android.widget.ImageView
import java.lang.ref.WeakReference
import java.util.WeakHashMap
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

internal data class LiquidGlassCardStyle(
    val glassEnabled: Boolean = true,
    val cornerRadiusDp: Int,
    val blurRadiusDp: Int,
    val bgAlpha: Int,
    val refractionDp: Int = 14,
    val dispersion: Boolean = false,
    val isDark: Boolean,
    val insetLeftDp: Int = 0,
    val insetTopDp: Int = 0,
    val insetRightDp: Int = 0,
    val insetBottomDp: Int = 0,
    val shadowEnabled: Boolean = true,
    val uniformWhiteBorder: Boolean = true
)

/**
 * High-performance Liquid Glass rounded capsule Drawable matched 1:1 to
 * [FloatingChatFooterGlassContent] / [ChatLiquidGlassSurface]:
 *
 * - Lazily resolves the underlying wallpaper container (`ChattingContent` / `DecorView`)
 *   at draw time so ViewHolders bound before attachment always capture the real wallpaper.
 * - Supports live [styleProvider] so slider changes take effect immediately without rebinding.
 * - Uses 3-pass separable Gaussian blur at 0.25x scale + correct BitmapShader matrix +
 *   API 33+ AGSL SDF lens refraction & chromatic dispersion.
 */
internal class LiquidGlassCardDrawable(
    private val hostViewRef: WeakReference<View>,
    initialBackdropSourceRef: WeakReference<View>?,
    initialStyle: LiquidGlassCardStyle,
    private val density: Float,
    private val customPadding: Rect? = null,
    private val styleProvider: (() -> LiquidGlassCardStyle)? = null
) : Drawable() {

    private var backdropSourceRef: WeakReference<View>? = initialBackdropSourceRef
    private var lastStyle: LiquidGlassCardStyle = initialStyle

    private val cardRect = RectF()
    private val tempRect = RectF()
    private val hostLoc = IntArray(2)
    private val sourceLoc = IntArray(2)
    private val checkHostLoc = IntArray(2)
    private val checkSourceLoc = IntArray(2)
    private val visibleRect = Rect()
    private val shaderMatrix = Matrix()

    private var hasVisualBackdrop = false
    private var lastDrawnRelX = Int.MIN_VALUE
    private var lastDrawnRelY = Int.MIN_VALUE
    private var lastInvalidatedRelX = Int.MIN_VALUE
    private var lastInvalidatedRelY = Int.MIN_VALUE

    internal fun updateStyle(style: LiquidGlassCardStyle) {
        if (lastStyle != style) {
            lastStyle = style
            invalidateSelf()
        }
    }

    private val bitmapPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).apply {
        val sat = ColorMatrix().apply { setSaturation(1.38f) }
        colorFilter = ColorMatrixColorFilter(sat)
    }
    private val lensPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val innerHaloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val dispersionPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (1.5f * density).coerceAtLeast(1.4f)
    }
    private val rimPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (0.7f * density).coerceAtLeast(1f)
    }
    private val bloomStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = (0.7f * density).coerceAtLeast(1f)
    }
    private val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
    }
    private var cachedShadowBlurPx = Float.NaN
    private var cachedShadowDark: Boolean? = null

    private var cachedLeft = Float.NaN
    private var cachedTop = Float.NaN
    private var cachedRight = Float.NaN
    private var cachedBottom = Float.NaN
    private var cachedStyleHash = 0
    private var cachedBitmapRef: WeakReference<Bitmap>? = null
    private var cachedBitmapShader: BitmapShader? = null

    override fun draw(canvas: Canvas) {
        val b = bounds
        if (b.width() <= 0 || b.height() <= 0) return

        val style = styleProvider?.invoke() ?: lastStyle
        lastStyle = style

        val inL = style.insetLeftDp * density
        val inT = style.insetTopDp * density
        val inR = style.insetRightDp * density
        val inB = style.insetBottomDp * density

        val left = b.left + inL
        val top = b.top + inT
        val right = b.right - inR
        val bottom = b.bottom - inB
        if (right <= left + 2f || bottom <= top + 2f) return

        cardRect.set(left, top, right, bottom)
        val maxRadius = min(cardRect.width(), cardRect.height()) * 0.5f
        val radius = (style.cornerRadiusDp * density).coerceIn(0f, maxRadius)

        ensureShaders(style, left, top, right, bottom)

        // 1. Omnidirectional (360°) Gaussian soft outer drop shadow matching FloatingChatFooter's
        // Compose dropShadow(radius = 8.dp, alpha = 0.09f light / 0.30f dark).
        if (style.shadowEnabled) {
            val availSpread = min(min(inL, inR), min(inT, inB))
            if (availSpread >= 1.5f * density) {
                drawOmnidirectionalOuterShadow(canvas, style, cardRect, radius, availSpread)
            }
        }

        // 2. Rounded glass interior (all passes draw natively as round-rects; no expensive clipPath).
        if (style.glassEnabled) {
            drawBackdropWithOptionalLens(canvas, style, cardRect, radius, inL, inT)
        } else {
            hasVisualBackdrop = false
        }

        // Crystal-clear 2-stop translucent glass surface (exact FloatingChatFooter formula).
        canvas.drawRoundRect(cardRect, radius, radius, fillPaint)

        // Refraction-driven inner white lens halo (only when glassEnabled && refraction > 0).
        if (style.glassEnabled && style.refractionDp > 0) {
            val haloInset = innerHaloPaint.strokeWidth * 0.5f + 0.45f * density
            tempRect.set(
                cardRect.left + haloInset,
                cardRect.top + haloInset,
                cardRect.right - haloInset,
                cardRect.bottom - haloInset
            )
            val haloRadius = (radius - haloInset).coerceAtLeast(0f)
            canvas.drawRoundRect(tempRect, haloRadius, haloRadius, innerHaloPaint)

            if (style.dispersion) {
                val dispInset = dispersionPaint.strokeWidth * 0.65f + 0.6f * density
                tempRect.set(
                    cardRect.left + dispInset,
                    cardRect.top + dispInset,
                    cardRect.right - dispInset,
                    cardRect.bottom - dispInset
                )
                val dispRadius = (radius - dispInset).coerceAtLeast(0f)
                canvas.drawRoundRect(tempRect, dispRadius, dispRadius, dispersionPaint)
            }
        }

        // 3. Outer 0.7dp structural rim + (when glassEnabled) 1.05dp crisp pure-white BloomStroke specular ring.
        val halfRim = rimPaint.strokeWidth * 0.5f
        tempRect.set(
            cardRect.left + halfRim,
            cardRect.top + halfRim,
            cardRect.right - halfRim,
            cardRect.bottom - halfRim
        )
        val rimRadius = (radius - halfRim).coerceAtLeast(0f)
        canvas.drawRoundRect(tempRect, rimRadius, rimRadius, rimPaint)

        if (style.glassEnabled && !style.uniformWhiteBorder) {
            val halfBloom = bloomStrokePaint.strokeWidth * 0.5f
            tempRect.set(
                cardRect.left + halfBloom,
                cardRect.top + halfBloom,
                cardRect.right - halfBloom,
                cardRect.bottom - halfBloom
            )
            val bloomRadius = (radius - halfBloom).coerceAtLeast(0f)
            canvas.drawRoundRect(tempRect, bloomRadius, bloomRadius, bloomStrokePaint)
        }
    }

    private fun resolveBackdropSourceLazily(hostView: View): View? {
        val cached = backdropSourceRef?.get()
        if (cached != null && cached.isAttachedToWindow && cached.width > 0 && cached.height > 0) {
            return cached
        }
        var cur: Any? = hostView.parent
        var depth = 0
        var fallbackDecor: View? = null
        while (cur is View && depth < 24) {
            val name = cur.javaClass.name
            if (name.endsWith("ChattingContent") || name.endsWith("ChattingScrollLayout")) {
                backdropSourceRef = WeakReference(cur)
                return cur
            }
            if (cur.background != null && cur.background !is ColorDrawable &&
                cur.width >= hostView.resources.displayMetrics.widthPixels * 0.8f
            ) {
                backdropSourceRef = WeakReference(cur)
                return cur
            }
            fallbackDecor = cur
            cur = cur.parent
            depth++
        }
        val resolved = fallbackDecor ?: hostView.rootView
        if (resolved != null && resolved !== hostView) {
            backdropSourceRef = WeakReference(resolved)
        }
        return resolved
    }

    private fun drawBackdropWithOptionalLens(
        canvas: Canvas,
        style: LiquidGlassCardStyle,
        rect: RectF,
        radius: Float,
        inL: Float,
        inT: Float
    ) {
        val hostView = hostViewRef.get() ?: return
        if (!hostView.isAttachedToWindow) return
        val sourceView = resolveBackdropSourceLazily(hostView) ?: run {
            hasVisualBackdrop = false
            return
        }
        if (!sourceView.isAttachedToWindow) {
            hasVisualBackdrop = false
            return
        }

        val blurredSnap = SharedBackdropBlurCache.getBlurredSnapshot(
            sourceView = sourceView,
            blurRadiusDp = style.blurRadiusDp,
            isDark = style.isDark,
            density = density
        )
        if (blurredSnap == null) {
            // Pure solid background without wallpaper image: skip backdrop sampling, AGSL shader,
            // and scroll-invalidation tracking so Android keeps hardware RenderNode caching intact.
            hasVisualBackdrop = false
            return
        }
        hasVisualBackdrop = true
        LiquidGlassScrollTracker.track(hostView, this)

        hostView.getLocationInWindow(hostLoc)
        sourceView.getLocationInWindow(sourceLoc)
        val relX = hostLoc[0] - sourceLoc[0]
        val relY = hostLoc[1] - sourceLoc[1]
        lastDrawnRelX = relX
        lastDrawnRelY = relY
        lastInvalidatedRelX = relX
        lastInvalidatedRelY = relY

        val relLeft = relX + inL
        val relTop = relY + inT
        val scaleX = blurredSnap.bitmap.width.toFloat() / blurredSnap.sourceWidth.toFloat()
        val scaleY = blurredSnap.bitmap.height.toFloat() / blurredSnap.sourceHeight.toFloat()

        // Correct Bitmap -> Canvas mapping: scale bitmap up to sourceView pixels, then align
        // sourceView's (relLeft, relTop) to canvas's (rect.left, rect.top).
        val bmpShader = obtainBitmapShader(blurredSnap.bitmap)
        shaderMatrix.reset()
        shaderMatrix.setScale(1f / scaleX, 1f / scaleY)
        shaderMatrix.postTranslate(rect.left - relLeft, rect.top - relTop)
        bmpShader.setLocalMatrix(shaderMatrix)

        // Real AGSL SDF lens refraction + chromatic dispersion on API 33+.
        if (Build.VERSION.SDK_INT >= 33 && style.refractionDp > 0) {
            val runtimeShader = obtainLensRuntimeShader()
            if (runtimeShader != null) {
                val refractionPx = style.refractionDp * density
                val maxRim = (min(rect.width(), rect.height()) * 0.45f).coerceAtLeast(1f)
                val rimHeight = refractionPx.coerceAtMost(maxRim)
                val rimAmount = (refractionPx * 0.85f).coerceAtMost(maxRim)

                runtimeShader.setInputShader("backdrop", bmpShader)
                runtimeShader.setFloatUniform("uRect", rect.left, rect.top, rect.right, rect.bottom)
                runtimeShader.setFloatUniform("uRadius", radius)
                runtimeShader.setFloatUniform("uRimHeight", rimHeight)
                runtimeShader.setFloatUniform("uRimAmount", rimAmount)
                runtimeShader.setFloatUniform("uDispersion", if (style.dispersion) 0.25f else 0f)

                lensPaint.shader = runtimeShader
                canvas.drawRoundRect(rect, radius, radius, lensPaint)
                return
            }
        }

        // Sub-pixel smooth hardware-filtered sampling via BitmapShader (no 4px stepping or edge stretch).
        bitmapPaint.shader = bmpShader
        canvas.drawRoundRect(rect, radius, radius, bitmapPaint)
    }

    internal fun invalidateIfMoved(hostView: View): Boolean {
        if (!lastStyle.glassEnabled || !hasVisualBackdrop) return false
        if (!hostView.isAttachedToWindow || !hostView.isShown) return false
        if (hostView.width <= 0 || hostView.height <= 0) return false
        if (!hostView.getGlobalVisibleRect(visibleRect)) return false
        val sourceView = resolveBackdropSourceLazily(hostView) ?: return false
        if (!sourceView.isAttachedToWindow) return false

        hostView.getLocationInWindow(checkHostLoc)
        sourceView.getLocationInWindow(checkSourceLoc)
        val relX = checkHostLoc[0] - checkSourceLoc[0]
        val relY = checkHostLoc[1] - checkSourceLoc[1]

        if ((relX != lastDrawnRelX || relY != lastDrawnRelY) &&
            (relX != lastInvalidatedRelX || relY != lastInvalidatedRelY)
        ) {
            lastInvalidatedRelX = relX
            lastInvalidatedRelY = relY
            hostView.invalidate()
            return true
        }
        return false
    }

    private fun obtainBitmapShader(bitmap: Bitmap): BitmapShader {
        val existing = cachedBitmapShader
        if (existing != null && cachedBitmapRef?.get() === bitmap) {
            return existing
        }
        val created = BitmapShader(bitmap, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
        cachedBitmapRef = WeakReference(bitmap)
        cachedBitmapShader = created
        return created
    }

    private fun drawOmnidirectionalOuterShadow(
        canvas: Canvas,
        style: LiquidGlassCardStyle,
        rect: RectF,
        radius: Float,
        availSpreadPx: Float
    ) {
        // Match Compose chatLiquidGlassDropShadow(shadowRadius = 8.dp, alpha = 0.09f light / 0.30f dark)
        // using hardware-accelerated Skia BlurMaskFilter.Blur.OUTER (single GPU draw call, zero interior tint).
        val targetBlurPx = (8.0f * density).coerceAtMost((availSpreadPx * 1.15f).coerceAtLeast(1.5f * density))
        if (cachedShadowBlurPx != targetBlurPx || cachedShadowDark != style.isDark) {
            cachedShadowBlurPx = targetBlurPx
            cachedShadowDark = style.isDark
            shadowPaint.color = AndroidColor.argb(
                if (style.isDark) (0.30f * 255f).roundToInt() else (0.09f * 255f).roundToInt(),
                0,
                0,
                0
            )
            shadowPaint.maskFilter = BlurMaskFilter(targetBlurPx.coerceAtLeast(1f), BlurMaskFilter.Blur.OUTER)
        }
        canvas.drawRoundRect(rect, radius, radius, shadowPaint)
    }

    private fun ensureShaders(
        style: LiquidGlassCardStyle,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float
    ) {
        val styleHash = style.hashCode()
        if (cachedLeft == left && cachedTop == top && cachedRight == right &&
            cachedBottom == bottom && cachedStyleHash == styleHash
        ) {
            return
        }
        cachedLeft = left
        cachedTop = top
        cachedRight = right
        cachedBottom = bottom
        cachedStyleHash = styleHash

        val tintAlpha = (style.bgAlpha / 100f).coerceIn(0f, 1f)
        val topAlpha = if (style.isDark) {
            (tintAlpha * 0.92f).coerceIn(0.05f, 0.90f)
        } else {
            (tintAlpha * 0.88f).coerceIn(0.05f, 0.90f)
        }
        val bottomAlpha = if (style.isDark) {
            (tintAlpha * 0.62f).coerceIn(0.04f, 0.86f)
        } else {
            (tintAlpha * 0.50f).coerceIn(0.04f, 0.86f)
        }
        val effectiveTopAlpha = if (style.glassEnabled) topAlpha else topAlpha.coerceAtLeast(0.18f)
        val effectiveBottomAlpha = if (style.glassEnabled) bottomAlpha else bottomAlpha.coerceAtLeast(0.14f)

        val topColor = if (style.isDark) {
            AndroidColor.argb((effectiveTopAlpha * 255).roundToInt(), 44, 44, 46)
        } else {
            AndroidColor.argb((effectiveTopAlpha * 255).roundToInt(), 255, 255, 255)
        }
        val bottomColor = if (style.isDark) {
            AndroidColor.argb((effectiveBottomAlpha * 255).roundToInt(), 28, 28, 30)
        } else {
            AndroidColor.argb((effectiveBottomAlpha * 255).roundToInt(), 240, 242, 247)
        }
        fillPaint.shader = LinearGradient(
            0f, top, 0f, bottom,
            topColor, bottomColor,
            Shader.TileMode.CLAMP
        )

        val refrRatio = (style.refractionDp / 36f).coerceIn(0f, 1f)
        innerHaloPaint.strokeWidth = ((0.70f + refrRatio * 0.45f) * density).coerceAtLeast(0.9f)
        val haloScale = 0.55f + refrRatio * 0.45f
        val haloColors = if (style.isDark) {
            intArrayOf(
                AndroidColor.argb((36 * haloScale).roundToInt().coerceIn(0, 255), 255, 255, 255),
                AndroidColor.argb((10 * haloScale).roundToInt().coerceIn(0, 255), 255, 255, 255),
                AndroidColor.argb((8 * haloScale).roundToInt().coerceIn(0, 255), 255, 255, 255),
                AndroidColor.argb((22 * haloScale).roundToInt().coerceIn(0, 255), 255, 255, 255)
            )
        } else {
            intArrayOf(
                AndroidColor.argb((54 * haloScale).roundToInt().coerceIn(0, 255), 255, 255, 255),
                AndroidColor.argb((18 * haloScale).roundToInt().coerceIn(0, 255), 255, 255, 255),
                AndroidColor.argb((12 * haloScale).roundToInt().coerceIn(0, 255), 255, 255, 255),
                AndroidColor.argb((34 * haloScale).roundToInt().coerceIn(0, 255), 255, 255, 255)
            )
        }
        innerHaloPaint.shader = LinearGradient(
            left, top, right, bottom,
            haloColors,
            floatArrayOf(0f, 0.34f, 0.68f, 1f),
            Shader.TileMode.CLAMP
        )

        val dispAlpha = if (style.isDark) 78 else 92
        dispersionPaint.shader = LinearGradient(
            left, top, right, bottom,
            intArrayOf(
                AndroidColor.argb(dispAlpha, 110, 212, 255),
                AndroidColor.argb(0, 255, 255, 255),
                AndroidColor.argb(0, 255, 255, 255),
                AndroidColor.argb(dispAlpha, 255, 138, 214)
            ),
            floatArrayOf(0f, 0.30f, 0.70f, 1f),
            Shader.TileMode.CLAMP
        )

        if (style.uniformWhiteBorder) {
            rimPaint.strokeWidth = (0.85f * density).coerceAtLeast(1.1f)
            rimPaint.shader = null
            rimPaint.color = if (style.isDark) {
                AndroidColor.argb(96, 255, 255, 255)
            } else {
                AndroidColor.argb(242, 255, 255, 255)
            }
        } else {
            rimPaint.strokeWidth = (0.7f * density).coerceAtLeast(1f)
            val rimColors = if (style.isDark) {
                intArrayOf(
                    AndroidColor.argb((0.36f * 255).roundToInt(), 255, 255, 255),
                    AndroidColor.argb((0.14f * 255).roundToInt(), 255, 255, 255),
                    AndroidColor.argb((0.08f * 255).roundToInt(), 255, 255, 255)
                )
            } else {
                intArrayOf(
                    AndroidColor.argb((0.90f * 255).roundToInt(), 255, 255, 255),
                    AndroidColor.argb((0.32f * 255).roundToInt(), 255, 255, 255),
                    AndroidColor.argb((0.13f * 255).roundToInt(), 0, 0, 0)
                )
            }
            rimPaint.shader = LinearGradient(
                0f, top, 0f, bottom,
                rimColors,
                floatArrayOf(0f, 0.5f, 1f),
                Shader.TileMode.CLAMP
            )
        }

        val bloomColors = if (style.isDark) {
            intArrayOf(
                AndroidColor.argb(105, 255, 255, 255),
                AndroidColor.argb(38, 255, 255, 255),
                AndroidColor.argb(26, 255, 255, 255),
                AndroidColor.argb(72, 255, 255, 255)
            )
        } else {
            intArrayOf(
                AndroidColor.argb(175, 255, 255, 255),
                AndroidColor.argb(95, 255, 255, 255),
                AndroidColor.argb(72, 255, 255, 255),
                AndroidColor.argb(138, 255, 255, 255)
            )
        }
        bloomStrokePaint.shader = LinearGradient(
            left, top, right, bottom,
            bloomColors,
            floatArrayOf(0f, 0.35f, 0.65f, 1f),
            Shader.TileMode.CLAMP
        )
    }

    override fun getPadding(padding: Rect): Boolean {
        if (customPadding != null) {
            padding.set(customPadding)
            return true
        }
        return super.getPadding(padding)
    }

    override fun setAlpha(alpha: Int) {
        bitmapPaint.alpha = alpha
        lensPaint.alpha = alpha
        fillPaint.alpha = alpha
        innerHaloPaint.alpha = alpha
        dispersionPaint.alpha = alpha
        rimPaint.alpha = alpha
        bloomStrokePaint.alpha = alpha
        invalidateSelf()
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        fillPaint.colorFilter = colorFilter
        invalidateSelf()
    }

    @Deprecated("Deprecated in Java")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT

    companion object {
        private const val LENS_AGSL = """
            uniform shader backdrop;
            uniform float4 uRect;
            uniform float uRadius;
            uniform float uRimHeight;
            uniform float uRimAmount;
            uniform float uDispersion;

            float sdRoundBox(float2 p, float2 b, float r) {
                float2 q = abs(p) - b + r;
                return length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - r;
            }

            half4 main(float2 coord) {
                float2 center = 0.5 * (uRect.xy + uRect.zw);
                float2 halfSize = max(0.5 * (uRect.zw - uRect.xy), float2(1.0));
                float2 p = coord - center;
                float d = sdRoundBox(p, halfSize, uRadius);
                float edgeDist = clamp(-d / max(uRimHeight, 1.0), 0.0, 1.0);
                float bend = (1.0 - edgeDist) * (1.0 - edgeDist);

                float eps = 1.5;
                float dx = sdRoundBox(p + float2(eps, 0.0), halfSize, uRadius) -
                           sdRoundBox(p - float2(eps, 0.0), halfSize, uRadius);
                float dy = sdRoundBox(p + float2(0.0, eps), halfSize, uRadius) -
                           sdRoundBox(p - float2(0.0, eps), halfSize, uRadius);
                float2 grad = float2(dx, dy);
                float gl = length(grad);
                float2 normal = gl > 0.0001 ? grad / gl : float2(0.0);

                float2 offset = -normal * (bend * uRimAmount);
                float2 baseCoord = coord + offset;

                half4 c = backdrop.eval(baseCoord);
                if (uDispersion > 0.001) {
                    float2 dispShift = offset * uDispersion;
                    half r = backdrop.eval(baseCoord + dispShift).r;
                    half b = backdrop.eval(baseCoord - dispShift).b;
                    c = half4(r, c.g, b, c.a);
                }

                half luma = dot(c.rgb, half3(0.2126, 0.7152, 0.0722));
                half3 satRgb = clamp(mix(half3(luma), c.rgb, half(1.38)), half3(0.0), half3(1.0));
                return half4(satRgb, half(1.0));
            }
        """

        private val threadLocalShader = ThreadLocal<RuntimeShader>()

        private fun obtainLensRuntimeShader(): RuntimeShader? {
            if (Build.VERSION.SDK_INT < 33) return null
            threadLocalShader.get()?.let { return it }
            return runCatching {
                RuntimeShader(LENS_AGSL).also { threadLocalShader.set(it) }
            }.getOrNull()
        }
    }
}

/**
 * Tracks all attached views backed by [LiquidGlassCardDrawable] per window root and invalidates
 * only those whose window-relative position moved (e.g. during RecyclerView / ListView scrolling
 * or IME animations), preventing hardware RenderNode caching from dragging stale backdrop blur
 * tiles along with moving bubbles or list rows.
 */
private object LiquidGlassScrollTracker {
    private val trackers = WeakHashMap<View, WindowScrollTracker>()

    fun track(hostView: View, drawable: LiquidGlassCardDrawable) {
        if (!hostView.isAttachedToWindow) return
        val root = hostView.rootView ?: return
        val tracker = trackers[root] ?: WindowScrollTracker(root).also { trackers[root] = it }
        tracker.register(hostView, drawable)
    }

    private class WindowScrollTracker(rootView: View) {
        private val rootRef = WeakReference(rootView)
        private val tracked = WeakHashMap<View, WeakReference<LiquidGlassCardDrawable>>()
        private var attached = false

        private val preDrawListener = ViewTreeObserver.OnPreDrawListener {
            syncMovedViews()
            true
        }

        private val attachStateListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) {
                detach()
            }
        }

        fun register(hostView: View, drawable: LiquidGlassCardDrawable) {
            if (attached && tracked[hostView]?.get() === drawable) return
            tracked[hostView] = WeakReference(drawable)
            if (!attached) {
                attach()
            }
        }

        private fun attach() {
            val root = rootRef.get() ?: return
            if (!root.isAttachedToWindow) return
            val vto = root.viewTreeObserver
            if (!vto.isAlive) return
            vto.addOnPreDrawListener(preDrawListener)
            root.addOnAttachStateChangeListener(attachStateListener)
            attached = true
        }

        private fun detach() {
            if (!attached) return
            attached = false
            val root = rootRef.get()
            if (root != null) {
                val vto = root.viewTreeObserver
                if (vto.isAlive) {
                    vto.removeOnPreDrawListener(preDrawListener)
                }
                root.removeOnAttachStateChangeListener(attachStateListener)
            }
        }

        private fun syncMovedViews() {
            if (!attached) return
            val root = rootRef.get()
            if (root == null || !root.isAttachedToWindow) {
                tracked.clear()
                detach()
                return
            }
            if (tracked.isEmpty()) {
                detach()
                return
            }
            val iterator = tracked.entries.iterator()
            while (iterator.hasNext()) {
                val entry = iterator.next()
                val view = entry.key
                val drawable = entry.value.get()
                if (drawable == null || view.background !== drawable) {
                    iterator.remove()
                    continue
                }
                drawable.invalidateIfMoved(view)
            }
            if (tracked.isEmpty()) {
                detach()
            }
        }
    }
}

internal data class BlurredBackdropSnapshot(
    val bitmap: Bitmap,
    val sourceWidth: Int,
    val sourceHeight: Int
)

/**
 * Caches a single 0.25x blurred wallpaper/background bitmap per container view.
 * Renders the actual wallpaper View via `View.draw(canvas)` to preserve WeChat's
 * CENTER_CROP image matrix and exact screen alignment, then applies 3-pass separable
 * Gaussian blur matching `blurRadiusDp`.
 */
internal object SharedBackdropBlurCache {
    private const val SAMPLE_SCALE = 0.25f
    private const val WALLPAPER_PROBE_TTL_MS = 1800L

    private class CacheEntry(
        var key: Int,
        var snapshot: BlurredBackdropSnapshot?
    )

    private class WallpaperProbeEntry(
        var checkedAtMs: Long,
        var childCount: Int,
        var width: Int,
        var height: Int,
        var wallpaperRef: WeakReference<View>?
    )

    private val cache = WeakHashMap<View, CacheEntry>()
    private val wallpaperProbeCache = WeakHashMap<View, WallpaperProbeEntry>()
    private val tmpSourceLoc = IntArray(2)
    private val tmpWallLoc = IntArray(2)

    fun getBlurredSnapshot(
        sourceView: View,
        blurRadiusDp: Int,
        isDark: Boolean,
        density: Float
    ): BlurredBackdropSnapshot? {
        val w = sourceView.width
        val h = sourceView.height
        if (w <= 0 || h <= 0) return null

        val wallpaperView = resolveWallpaperViewCached(sourceView, w, h) ?: return null
        val contentToken = when {
            wallpaperView is ImageView && wallpaperView.drawable != null ->
                System.identityHashCode(wallpaperView.drawable)
            wallpaperView.background != null ->
                System.identityHashCode(wallpaperView.background)
            else -> System.identityHashCode(wallpaperView)
        }
        var key = w
        key = 31 * key + h
        key = 31 * key + blurRadiusDp
        key = 31 * key + if (isDark) 1 else 0
        key = 31 * key + System.identityHashCode(wallpaperView)
        key = 31 * key + contentToken

        val existing = cache[sourceView]
        if (existing != null && existing.key == key) {
            return existing.snapshot
        }

        val snapshot = runCatching {
            val bw = (w * SAMPLE_SCALE).roundToInt().coerceIn(32, 420)
            val bh = (h * SAMPLE_SCALE).roundToInt().coerceIn(32, 760)
            val scaleX = bw.toFloat() / w.toFloat()
            val scaleY = bh.toFloat() / h.toFloat()
            val bmp = Bitmap.createBitmap(bw, bh, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bmp)
            canvas.drawColor(if (isDark) AndroidColor.rgb(17, 17, 17) else AndroidColor.rgb(237, 237, 237))

            sourceView.getLocationInWindow(tmpSourceLoc)
            wallpaperView.getLocationInWindow(tmpWallLoc)
            val offsetX = (tmpWallLoc[0] - tmpSourceLoc[0]).toFloat()
            val offsetY = (tmpWallLoc[1] - tmpSourceLoc[1]).toFloat()

            val saveCount = canvas.save()
            canvas.scale(scaleX, scaleY)
            canvas.translate(offsetX, offsetY)
            if (wallpaperView === sourceView) {
                val bg = sourceView.background
                if (bg != null) {
                    val prev = Rect(bg.bounds)
                    bg.setBounds(0, 0, w, h)
                    bg.draw(canvas)
                    bg.bounds = prev
                }
            } else {
                wallpaperView.draw(canvas)
            }
            canvas.restoreToCount(saveCount)

            val blurPx = (blurRadiusDp * density * SAMPLE_SCALE * 0.85f).roundToInt().coerceIn(0, 48)
            if (blurPx >= 1) {
                fastGaussianBlurInPlace(bmp, blurPx)
            }
            BlurredBackdropSnapshot(bmp, w, h)
        }.getOrNull()

        cache[sourceView] = CacheEntry(key, snapshot)
        return snapshot
    }

    fun clear() {
        cache.clear()
        wallpaperProbeCache.clear()
    }

    private fun resolveWallpaperViewCached(sourceView: View, w: Int, h: Int): View? {
        val now = SystemClock.uptimeMillis()
        val childCount = (sourceView as? ViewGroup)?.childCount ?: 0
        val entry = wallpaperProbeCache[sourceView]
        if (entry != null &&
            entry.childCount == childCount &&
            entry.width == w &&
            entry.height == h &&
            (now - entry.checkedAtMs) < WALLPAPER_PROBE_TTL_MS
        ) {
            val cached = entry.wallpaperRef?.get()
            if (cached == null) {
                return null
            }
            if (cached.isAttachedToWindow && cached.visibility == View.VISIBLE) {
                return cached
            }
        }
        val found = findWallpaperView(sourceView)
        if (entry != null) {
            entry.checkedAtMs = now
            entry.childCount = childCount
            entry.width = w
            entry.height = h
            entry.wallpaperRef = found?.let(::WeakReference)
        } else {
            wallpaperProbeCache[sourceView] = WallpaperProbeEntry(
                checkedAtMs = now,
                childCount = childCount,
                width = w,
                height = h,
                wallpaperRef = found?.let(::WeakReference)
            )
        }
        return found
    }

    /**
     * Locates the full-bleed wallpaper ImageView (or non-solid background view) inside [sourceView],
     * skipping scrolling message lists and Hchat overlay hosts.
     */
    private fun findWallpaperView(sourceView: View): View? {
        val minW = (sourceView.width * 0.65f).roundToInt()
        val minH = (sourceView.height * 0.55f).roundToInt()

        var bestImage: View? = null
        var bestBgView: View? = null

        fun walk(v: View, depth: Int) {
            if (bestImage != null || depth > 5) return
            if (v.visibility != View.VISIBLE || v.alpha <= 0.01f) return
            val tag = v.tag as? String
            if (tag != null && tag.startsWith("Hchat_")) return
            if (v !== sourceView && (v is AbsListView || isRecyclerView(v))) return

            if (v is ImageView && v.drawable != null && v.width >= minW && v.height >= minH) {
                bestImage = v
                return
            }
            val bg = v.background
            if (bestBgView == null && bg != null && bg !is ColorDrawable &&
                v.width >= minW && v.height >= minH
            ) {
                bestBgView = v
            }
            if (v is ViewGroup) {
                for (i in 0 until v.childCount) {
                    walk(v.getChildAt(i), depth + 1)
                    if (bestImage != null) return
                }
            }
        }

        walk(sourceView, 0)
        return bestImage ?: bestBgView
    }

    private fun isRecyclerView(view: View): Boolean {
        var current: Class<*>? = view.javaClass
        while (current != null && current != ViewGroup::class.java && current != Any::class.java) {
            if (current.simpleName.endsWith("RecyclerView")) return true
            current = current.superclass
        }
        return false
    }

    /**
     * 3-pass separable O(W*H) sliding-window box blur closely approximating true Gaussian blur.
     */
    private fun fastGaussianBlurInPlace(bitmap: Bitmap, radius: Int) {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 2 || h < 2 || radius <= 0) return
        val r = radius.coerceAtMost(min(w, h) / 2 - 1).coerceAtLeast(1)
        val pixels = IntArray(w * h)
        val temp = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        repeat(3) {
            boxBlurHorizontal(pixels, temp, w, h, r)
            boxBlurVertical(temp, pixels, w, h, r)
        }
        bitmap.setPixels(pixels, 0, w, 0, 0, w, h)
    }

    private fun boxBlurHorizontal(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val window = r * 2 + 1
        for (y in 0 until h) {
            val rowOffset = y * w
            var rSum = 0
            var gSum = 0
            var bSum = 0
            for (i in -r..r) {
                val p = src[rowOffset + i.coerceIn(0, w - 1)]
                rSum += (p shr 16) and 0xFF
                gSum += (p shr 8) and 0xFF
                bSum += p and 0xFF
            }
            for (x in 0 until w) {
                dst[rowOffset + x] =
                    (0xFF shl 24) or ((rSum / window) shl 16) or ((gSum / window) shl 8) or (bSum / window)
                val outP = src[rowOffset + max(0, x - r)]
                val inP = src[rowOffset + min(w - 1, x + r + 1)]
                rSum += ((inP shr 16) and 0xFF) - ((outP shr 16) and 0xFF)
                gSum += ((inP shr 8) and 0xFF) - ((outP shr 8) and 0xFF)
                bSum += (inP and 0xFF) - (outP and 0xFF)
            }
        }
    }

    private fun boxBlurVertical(src: IntArray, dst: IntArray, w: Int, h: Int, r: Int) {
        val window = r * 2 + 1
        for (x in 0 until w) {
            var rSum = 0
            var gSum = 0
            var bSum = 0
            for (i in -r..r) {
                val p = src[i.coerceIn(0, h - 1) * w + x]
                rSum += (p shr 16) and 0xFF
                gSum += (p shr 8) and 0xFF
                bSum += p and 0xFF
            }
            for (y in 0 until h) {
                dst[y * w + x] =
                    (0xFF shl 24) or ((rSum / window) shl 16) or ((gSum / window) shl 8) or (bSum / window)
                val outP = src[max(0, y - r) * w + x]
                val inP = src[min(h - 1, y + r + 1) * w + x]
                rSum += ((inP shr 16) and 0xFF) - ((outP shr 16) and 0xFF)
                gSum += ((inP shr 8) and 0xFF) - ((outP shr 8) and 0xFF)
                bSum += (inP and 0xFF) - (outP and 0xFF)
            }
        }
    }
}
