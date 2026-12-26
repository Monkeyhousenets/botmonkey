package com.monkeyhouse.claudebubble.markup

import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import androidx.core.graphics.PathParser

/**
 * The three pens in the sheet, drawn as vectors.
 *
 * The demo used crops of Samsung's own Screen write pen art (120 x 262 px, shown at 34 x 74). We
 * don't ship those. These look-alikes were measured from the crops, row by row, so the outline,
 * the band, the cone and above all the TIP sit in the same place (the live scribble comes out of
 * the tip: pen at 50.4% across / 3.4% down, highlighter at 56.7% / 4.2%, as in the demo).
 * The pencil and the highlighter are drawn in the crops' 120 x 262 units; the eraser is the demo's
 * own 34 x 74 SVG.
 */
object PenArt {
    /** Where the live scribble starts, as a fraction of the 34 x 74 box (the demo's numbers). */
    fun tip(ty: String): Pair<Float, Float> = when (ty) {
        "pen" -> 0.504f to 0.034f
        "highlighter" -> 0.567f to 0.042f
        else -> 0.5f to 0.03f
    }

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    fun draw(canvas: Canvas, ty: String, box: RectF) {
        canvas.save()
        canvas.translate(box.left, box.top)
        when (ty) {
            "pen" -> { canvas.scale(box.width() / 120f, box.height() / 262f); pencil(canvas) }
            "highlighter" -> { canvas.scale(box.width() / 120f, box.height() / 262f); highlighter(canvas) }
            else -> { canvas.scale(box.width() / 34f, box.height() / 74f); eraser(canvas) }
        }
        canvas.restore()
    }

    /** A white barrel, lit from the right, with soft gray edges, as in the crops. */
    private fun barrelShader(x0: Float, x1: Float) = LinearGradient(
        x0, 0f, x1, 0f,
        intArrayOf(0xFFDDE1E5.toInt(), 0xFFFAFBFC.toInt(), 0xFFFFFFFF.toInt(), 0xFFFFFFFF.toInt(), 0xFFE6E9EC.toInt()),
        floatArrayOf(0f, 0.22f, 0.45f, 0.78f, 1f), Shader.TileMode.CLAMP,
    )

    private fun pencil(c: Canvas) {
        // Barrel: x 17..103, shoulders rounding in to the cut wood at y ~140.
        val body = Path().apply {
            moveTo(17f, 262f); lineTo(17f, 162f)
            cubicTo(17f, 150f, 22f, 141f, 28f, 139f)
            lineTo(92f, 139f)
            cubicTo(98f, 141f, 103f, 150f, 103f, 162f)
            lineTo(103f, 262f); close()
        }
        fill.shader = barrelShader(17f, 103f); c.drawPath(body, fill); fill.shader = null
        // Color band, y 165..216.
        fill.shader = LinearGradient(17f, 0f, 103f, 0f, intArrayOf(0xFF1D44E0.toInt(), 0xFF2453FF.toInt(), 0xFF2453FF.toInt(), 0xFF1F49E8.toInt()),
            floatArrayOf(0f, 0.3f, 0.75f, 1f), Shader.TileMode.CLAMP)
        c.drawRect(17f, 165f, 103f, 216f, fill); fill.shader = null
        // Sharpened wood: 44..76 at the lead, out to 24..96, with the scalloped cut against the barrel.
        val wood = Path().apply {
            moveTo(44f, 56f); lineTo(76f, 56f); lineTo(96f, 134f)
            quadTo(84f, 146f, 72f, 135f); quadTo(60f, 146f, 48f, 135f); quadTo(36f, 146f, 24f, 134f)
            close()
        }
        fill.shader = LinearGradient(24f, 0f, 96f, 0f, intArrayOf(0xFFD9C6B1.toInt(), 0xFFE8D7C6.toInt(), 0xFFE5D4C1.toInt(), 0xFFDCCAB6.toInt()),
            floatArrayOf(0f, 0.35f, 0.7f, 1f), Shader.TileMode.CLAMP)
        c.drawPath(wood, fill); fill.shader = null
        // Lead: the colored point, tip at (60.5, 8.9) = 50.4% / 3.4% of the box.
        val lead = Path().apply {
            moveTo(58f, 7f); quadTo(60.5f, 5.5f, 63f, 7f)
            lineTo(76f, 56f); quadTo(60f, 59f, 44f, 56f); close()
        }
        fill.shader = LinearGradient(0f, 6f, 0f, 56f, intArrayOf(0xFF263BA5.toInt(), 0xFF294CFA.toInt(), 0xFF2049EC.toInt()),
            floatArrayOf(0f, 0.25f, 1f), Shader.TileMode.CLAMP)
        c.drawPath(lead, fill); fill.shader = null
    }

    private fun highlighter(c: Canvas) {
        // Barrel below the band.
        fill.shader = barrelShader(16f, 103f); c.drawRect(16f, 214f, 103f, 262f, fill); fill.shader = null
        // Yellow band, y 160..217.
        fill.color = 0xFFE9E488.toInt(); c.drawRect(16f, 158f, 103f, 217f, fill)
        // Dark cap: a cone from the collar (41..81 at y 62) out to the barrel (17..103 at y 158).
        val cone = Path().apply { moveTo(41f, 62f); lineTo(81f, 62f); lineTo(103f, 158f); lineTo(16f, 158f); close() }
        fill.shader = LinearGradient(16f, 0f, 103f, 0f, intArrayOf(0xFF555557.toInt(), 0xFF5E5E60.toInt(), 0xFF6A6A6C.toInt()),
            null, Shader.TileMode.CLAMP)
        c.drawPath(cone, fill); fill.shader = null
        // Collar, y 40..62.
        fill.color = 0xFF515354.toInt(); c.drawRect(41f, 40f, 81f, 63f, fill)
        // Chisel tip: cut on a slant from the top right down to the left, tip at (68, 11).
        val chisel = Path().apply {
            moveTo(67f, 9f); lineTo(75f, 8f); lineTo(77f, 11f); lineTo(77f, 40f); lineTo(40f, 40f); lineTo(40f, 30f); close()
        }
        fill.shader = LinearGradient(0f, 8f, 0f, 40f, intArrayOf(0xFFFEFEE7.toInt(), 0xFFF4EF9A.toInt(), 0xFFF6EE8A.toInt(), 0xFFDBD891.toInt()),
            floatArrayOf(0f, 0.25f, 0.8f, 1f), Shader.TileMode.CLAMP)
        c.drawPath(chisel, fill); fill.shader = null
    }

    private val eraserTop = PathParser.createPathFromPathData("M8 26V12a5 5 0 0 1 5 -5h8a5 5 0 0 1 5 5v14z")

    /** The demo's own eraser SVG (34 x 74). */
    private fun eraser(c: Canvas) {
        val body = RectF(8f, 26f, 26f, 74f)
        fill.color = 0xFFF1F3F5.toInt(); c.drawRoundRect(body, 3f, 3f, fill)
        line.color = 0xFFD5DADE.toInt(); line.strokeWidth = 1f; c.drawRoundRect(body, 3f, 3f, line)
        fill.color = 0xFF9AA3AB.toInt(); c.drawRect(8f, 26f, 26f, 35f, fill)
        fill.color = 0xFFF4A6A0.toInt(); c.drawPath(eraserTop, fill)
    }
}
