package com.monkeyhouse.claudebubble.photo

import android.content.Context
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import android.view.View
import androidx.core.content.res.ResourcesCompat
import com.monkeyhouse.claudebubble.R

/**
 * The **Close** drag target that shows while the bubble (or the camera window) is dragged. From the demo
 * (the design demo, `.tg`): a 52 dp dark circle #16191cdd with a 3 dp dashed white edge, a white ✕,
 * and the label under it (11 sp semibold, white with a dark shadow). Under the finger it grows 1.25x and
 * its edge goes solid: the change is in shape, not color (color-blind safe).
 *
 * Since 0.5.5 it is the only target; the double tap and the app's mode chips switch modes.
 *
 * The view is a full-width strip covering the bottom [STRIP] of the screen; it never takes touches.
 */
class TargetsView(context: Context, var screenH: Int) : View(context) {

    companion object {
        /** The strip's share of the screen height (from 80% down). */
        const val STRIP = 0.20f
        const val CLOSE = "Close"
    }

    private var hotClose = false

    private val d = resources.displayMetrics.density
    private val semibold: Typeface = runCatching { ResourcesCompat.getFont(context, R.font.inter_semibold) }.getOrNull() ?: Typeface.DEFAULT_BOLD
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val edge = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFFFFFFFF.toInt() }
    private val icon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE; color = 0xFFFFFFFF.toInt(); strokeJoin = Paint.Join.ROUND; strokeCap = Paint.Cap.ROUND
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER; color = 0xFFFFFFFF.toInt(); typeface = semibold
        textSize = 11 * resources.displayMetrics.scaledDensity
        // A little stronger than the demo's 0 1px 3px so the labels read over white apps.
        setShadowLayer(4 * d, 0f, 1 * d, 0xFF000000.toInt())
    }

    /** The label line's height: Inter's normal line height at 11 sp. */
    private fun labelH() = label.fontMetrics.let { it.descent - it.ascent }

    /** The Close circle's centre in SCREEN pixels. */
    fun center(screenW: Int): Pair<Float, Float> = PhotoLayout.closeCenter(screenW.toFloat(), screenH.toFloat(), d, labelH())

    fun setHot(close: Boolean) {
        if (close != hotClose) { hotClose = close; invalidate() }
    }

    override fun onDraw(canvas: Canvas) {
        val top = screenH * (1 - STRIP)
        val c = center(width)
        item(canvas, c.first, c.second - top, hotClose, CLOSE)
    }

    private fun item(canvas: Canvas, cx: Float, cy: Float, hot: Boolean, text: String) {
        val r0 = PhotoLayout.TARGET_DP / 2 * d
        val r = r0 * if (hot) 1.25f else 1f
        fill.color = if (hot) 0xFF16191C.toInt() else 0xDD16191C.toInt()
        canvas.drawCircle(cx, cy, r, fill)
        // The 3 dp border sits inside the 52 dp box, as CSS draws it.
        edge.strokeWidth = 3 * d * if (hot) 1.25f else 1f
        edge.pathEffect = if (hot) null else DashPathEffect(floatArrayOf(9 * d, 6 * d), 0f)
        canvas.drawCircle(cx, cy, r - edge.strokeWidth / 2, edge)
        // The 24 dp icon, drawn from the demo's 24-unit symbols.
        val u = (24 * d * if (hot) 1.25f else 1f) / 24f
        canvas.save()
        canvas.translate(cx - 12 * u, cy - 12 * u)
        canvas.scale(u, u)
        icon.strokeWidth = 2.4f
        canvas.drawLine(6f, 6f, 18f, 18f, icon); canvas.drawLine(18f, 6f, 6f, 18f, icon)
        canvas.restore()
        // The label under the circle (the unscaled circle: the label doesn't move when it grows).
        canvas.drawText(text, cx, cy + r0 + PhotoLayout.TARGET_LABEL_GAP_DP * d - label.fontMetrics.ascent, label)
    }
}

/** The demo's #cam symbol in 24 units: a camera body and its lens. */
internal fun drawCamera(canvas: Canvas, p: Paint) {
    val body = Path().apply {
        moveTo(4f, 8f); lineTo(7f, 8f); lineTo(9f, 5.5f); lineTo(15f, 5.5f); lineTo(17f, 8f); lineTo(20f, 8f)
        lineTo(20f, 19f); lineTo(4f, 19f); close()
    }
    canvas.drawPath(body, p)
    canvas.drawCircle(12f, 13f, 3.4f, p)
}
