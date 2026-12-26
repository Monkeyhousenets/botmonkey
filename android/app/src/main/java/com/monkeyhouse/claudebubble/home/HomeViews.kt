package com.monkeyhouse.claudebubble.home

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.util.AttributeSet
import android.util.TypedValue
import android.view.View
import androidx.core.content.res.ResourcesCompat
import com.monkeyhouse.claudebubble.R

// The colors of the design demo.
private const val ORANGE = 0xFFD97757.toInt()
private const val INK = 0xFF111111.toInt()
private const val TEXT = 0xFF333333.toInt()
private const val MUTED = 0xFF6B6B6B.toInt()
private const val BAR_BG = 0xFFEFECE6.toInt()
private const val STRIPE = 0xFFDDD5C9.toInt()
private const val DASH = 0xFF8A7F70.toInt()

private fun View.dp(v: Float) = v * resources.displayMetrics.density
private fun View.sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

/** The pause's diagonal stripes: the demo's repeating-linear-gradient(135deg, #fff 0 [half], #ddd5c9 [half] [2 * half]). */
private fun stripes(period: Float): Shader {
    val d = period / Math.sqrt(2.0).toFloat()
    return LinearGradient(0f, 0f, d, d, intArrayOf(-1, -1, STRIPE, STRIPE), floatArrayOf(0f, .5f, .5f, 1f), Shader.TileMode.REPEAT)
}

/** [p] set to a rectangle with only its left corners rounded (the pause segment's border-radius: 8px 0 0 8px), or only its right ones. */
private fun Path.rounded(r: RectF, rad: Float, left: Boolean = true) = apply {
    reset()
    addRoundRect(r, if (left) floatArrayOf(rad, rad, 0f, 0f, 0f, 0f, rad, rad) else floatArrayOf(0f, 0f, rad, rad, rad, rad, 0f, 0f), Path.Direction.CW)
}

/**
 * One gesture icon of the Bubble card, the demo's 32-unit SVGs (I.tap, I.hold, I.dbl, I.drag, I.cam)
 * drawn at the view's size (26 dp in the list). Canvas, not a vector drawable, for the dashed ring and line.
 */
class GestureIconView @JvmOverloads constructor(c: Context, a: AttributeSet? = null) : View(c, a) {
    var icon = HomeLayout.Icon.TAP
        set(v) { field = v; invalidate() }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ORANGE }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = INK; strokeWidth = 2.2f }
    private val path = Path()
    private val ringDash = DashPathEffect(floatArrayOf(4f, 3f), 0f)
    private val lineDash = DashPathEffect(floatArrayOf(3f, 3f), 0f)

    override fun onDraw(c: Canvas) {
        val s = minOf(width, height) / 32f
        c.save()
        c.translate((width - 32 * s) / 2, (height - 32 * s) / 2)
        c.scale(s, s)
        line.pathEffect = null
        line.strokeCap = Paint.Cap.BUTT
        when (icon) {
            HomeLayout.Icon.TAP -> {
                c.drawCircle(16f, 16f, 6f, fill); c.drawCircle(16f, 16f, 11f, line)
            }
            HomeLayout.Icon.HOLD -> {
                c.drawCircle(16f, 16f, 6f, fill)
                c.drawLine(16f, 2f, 16f, 5f, line)
                line.pathEffect = ringDash
                path.reset(); path.addCircle(16f, 16f, 12f, Path.Direction.CW); c.drawPath(path, line)
            }
            HomeLayout.Icon.DOUBLE_TAP -> {
                c.drawCircle(11f, 16f, 5f, fill); c.drawCircle(22f, 16f, 5f, fill)
                c.drawCircle(11f, 16f, 8.5f, line); c.drawCircle(22f, 16f, 8.5f, line)
            }
            HomeLayout.Icon.DRAG -> {
                line.strokeCap = Paint.Cap.ROUND
                c.drawCircle(9f, 9f, 5f, fill)
                c.drawLine(21f, 21f, 28f, 28f, line); c.drawLine(28f, 21f, 21f, 28f, line)
                line.pathEffect = lineDash
                path.reset(); path.moveTo(13f, 13f); path.lineTo(20f, 20f); c.drawPath(path, line)
            }
            HomeLayout.Icon.CAMERA -> {
                line.strokeCap = Paint.Cap.ROUND
                c.drawRoundRect(5f, 9f, 21f, 23f, 2f, 2f, line)
                path.reset()
                path.moveTo(24f, 6f); path.lineTo(28f, 6f); path.lineTo(28f, 10f)
                path.moveTo(28f, 6f); path.lineTo(22f, 12f)
                path.moveTo(25f, 18f); path.lineTo(22f, 23f); path.lineTo(26f, 23f); path.lineTo(23f, 28f)
                c.drawPath(path, line)
            }
        }
        c.restore()
    }
}

/**
 * The Speech card's bar with its axis: 0 to the slowest wait, the striped dashed pause, the orange rest of
 * the average, the black slowest marker at the right end with its label above, and the axis labels under it.
 * Numbers from the demo's .bar / .seg / .slow / .axis (1 CSS px = 1 dp).
 */
class SpeechBarView @JvmOverloads constructor(c: Context, a: AttributeSet? = null) : View(c, a) {
    var bar: HomeLayout.Bar? = null
        set(v) { field = v; contentDescription = v?.let { "Pause ${it.pauseLabel} s, writing ${it.writeLabel} s, ${it.slowestLabel}" }; invalidate() }

    private val semibold = ResourcesCompat.getFont(c, R.font.inter_semibold)
    private val regular = ResourcesCompat.getFont(c, R.font.inter_regular)
    private val bg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = BAR_BG }
    private val orange = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ORANGE }
    private val stripe = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = stripes(dp(10f)) }
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = DASH; strokeWidth = dp(1.5f)
        pathEffect = DashPathEffect(floatArrayOf(dp(4.5f), dp(3f)), 0f)
    }
    private val marker = Paint().apply { color = INK }
    private val segText = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = semibold; textSize = sp(11.5f); textAlign = Paint.Align.CENTER }
    private val slowText = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = regular; textSize = sp(11.5f); color = INK; textAlign = Paint.Align.RIGHT }
    private val axisText = Paint(Paint.ANTI_ALIAS_FLAG).apply { typeface = regular; textSize = sp(11f); color = MUTED }

    private val path = Path()
    private val rect = RectF()

    private val top get() = dp(24f)
    private val barH get() = dp(30f)
    private val markW get() = dp(2.5f)

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val fm = axisText.fontMetrics
        val h = top + barH + dp(6f) + (fm.descent - fm.ascent)
        setMeasuredDimension(MeasureSpec.getSize(wSpec), Math.ceil(h.toDouble()).toInt())
    }

    override fun onDraw(c: Canvas) {
        val b = bar ?: return
        val w = width - markW            // the marker's line sits just past the end, as the demo's border-left at left:100%
        val y0 = top; val y1 = top + barH; val r = dp(8f)
        c.drawRoundRect(0f, y0, w, y1, r, r, bg)

        val px = b.pauseFrac * w
        val wx = px + b.writeFrac * w
        if (b.writeFrac > 0f) {
            if (wx >= w - 0.5f) { rect.set(px, y0, wx, y1); c.drawPath(path.rounded(rect, r, left = false), orange) }
            else c.drawRect(px, y0, wx, y1, orange)
        }
        if (px > 0f) {
            rect.set(0f, y0, px, y1); c.drawPath(path.rounded(rect, r), stripe)
            val i = dash.strokeWidth / 2
            rect.set(i, y0 + i, px - i, y1 - i); c.drawPath(path.rounded(rect, r - i), dash)
        }
        val mid = (y0 + y1) / 2 - (segText.descent() + segText.ascent()) / 2
        fun label(s: String, l: Float, rr: Float, color: Int) {
            if (rr - l < segText.measureText(s) + dp(4f)) return     // too narrow: the key and axis still say it
            segText.color = color; c.drawText(s, (l + rr) / 2, mid, segText)
        }
        label(b.pauseLabel, 0f, px, TEXT)
        label(b.writeLabel, px, wx, -1)

        c.drawRect(w, y0 - dp(4f), w + markW, y1 + dp(4f), marker)
        c.drawText(b.slowestLabel, w - dp(4f), -slowText.ascent(), slowText)

        val base = y1 + dp(6f) - axisText.ascent()
        b.ticks.forEach { t ->
            axisText.textAlign = when {
                t.frac <= 0f -> Paint.Align.LEFT
                t.frac >= 1f -> Paint.Align.RIGHT
                else -> Paint.Align.CENTER
            }
            c.drawText(t.label, t.frac * w, base, axisText)
        }
    }
}

/** A key swatch under the bar (the demo's .sq): the pause's stripes, the orange writing, or the slowest line. */
class KeySwatchView @JvmOverloads constructor(c: Context, a: AttributeSet? = null) : View(c, a) {
    enum class Kind { PAUSE, WRITE, SLOWEST }
    var kind = Kind.PAUSE
        set(v) { field = v; requestLayout(); invalidate() }

    private val stripe = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = stripes(dp(6f)) }
    private val dash = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = DASH; strokeWidth = dp(1f)
        pathEffect = DashPathEffect(floatArrayOf(dp(3f), dp(2f)), 0f)
    }
    private val orange = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ORANGE }
    private val ink = Paint().apply { color = INK }

    override fun onMeasure(wSpec: Int, hSpec: Int) =
        setMeasuredDimension(dp(if (kind == Kind.SLOWEST) 4f else 14f).toInt(), dp(12f).toInt())

    override fun onDraw(c: Canvas) {
        val r = dp(3f)
        when (kind) {
            Kind.PAUSE -> {
                c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, stripe)
                val i = dash.strokeWidth / 2
                c.drawRoundRect(i, i, width - i, height - i, r - i, r - i, dash)
            }
            Kind.WRITE -> c.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), r, r, orange)
            Kind.SLOWEST -> c.drawRect(0f, 0f, dp(2.5f), height.toFloat(), ink)
        }
    }
}

/**
 * The Speech engine picker's mark (0.6.0): an empty ring, or a filled dark disc with a white check mark
 * on the picked engine. The shape carries the choice, not a hue.
 */
class EngineCheckView @JvmOverloads constructor(c: Context, a: AttributeSet? = null) : View(c, a) {
    var checked = false
        set(v) { field = v; invalidate() }

    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = MUTED }
    private val disc = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = INK }
    private val tick = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = -1; strokeCap = Paint.Cap.ROUND; strokeJoin = Paint.Join.ROUND
    }
    private val path = Path()

    override fun onDraw(c: Canvas) {
        val r = minOf(width, height) / 2f
        val cx = width / 2f; val cy = height / 2f
        if (!checked) {
            ring.strokeWidth = dp(2f)
            c.drawCircle(cx, cy, r - dp(1f), ring)
            return
        }
        c.drawCircle(cx, cy, r, disc)
        tick.strokeWidth = dp(2.4f)
        path.reset()
        path.moveTo(cx - r * 0.45f, cy + r * 0.02f)
        path.lineTo(cx - r * 0.12f, cy + r * 0.34f)
        path.lineTo(cx + r * 0.48f, cy - r * 0.30f)
        c.drawPath(path, tick)
    }
}
