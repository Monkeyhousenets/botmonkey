package com.monkeyhouse.claudebubble.intro

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import androidx.core.graphics.PathParser

/** The made-up page and the made-up photo that people practice on. All drawn here, so nothing real shows. */
internal object Picnic {
    val LIST = listOf("Blanket", "Sandwiches", "Lemonade", "Frisbee", "Sunscreen")

    /** The list page, with its title at ([left], [top]) in px. */
    fun drawPage(c: Context, canvas: Canvas, left: Float, top: Float, width: Float) {
        val d = c.resources.displayMetrics.density
        val text = Paint(Paint.ANTI_ALIAS_FLAG)
        val line = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFE4E7EA.toInt(); strokeWidth = d }
        val square = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = 2 * d; color = 0xFF7B858D.toInt() }
        canvas.drawColor(WHITE)
        val x = left + 24 * d; val right = left + width - 24 * d
        text.typeface = c.semibold(); text.textSize = 26 * d; text.color = INK
        canvas.drawText("Saturday picnic", x, top + 26 * d, text)
        text.typeface = c.regular(); text.textSize = 15 * d; text.color = 0xFF56606A.toInt()
        canvas.drawText("A made-up list to practice on", x, top + 54 * d, text)
        text.textSize = 18 * d; text.color = INK
        var y = top + 62 * d
        for (t in LIST) {
            canvas.drawRoundRect(x + d, y + 20 * d, x + 15 * d, y + 34 * d, 3 * d, 3 * d, square)
            canvas.drawText(t, x + 28 * d, y + 33.5f * d, text)
            y += 55 * d
            canvas.drawLine(x, y, right, y, line)
        }
    }

    // The demo's lemonade picture, in its own 150 x 200 units: fill, stroke, width, path.
    private class Shape(val path: String, val fill: Int = 0, val stroke: Int = 0, val width: Float = 0f)
    private const val GLASS = "M50 92h50l-6 72H56z"
    private val SCENE = listOf(
        Shape("M0 0h150v80H0z", 0xFFBFE0F2.toInt()),
        Shape("M0 68q40 -14 80 -4t70 -4v140H0z", 0xFF7FA65A.toInt()),
        Shape("M8 128l112 -14 30 60 -118 26z", WHITE),
        Shape("M30 126l24 70M62 122l25 68M94 118l26 64M16 148l118 -16M24 172l118 -18", stroke = 0xBF2B7BD6.toInt(), width = 7f),
        Shape("M46 164a30 6 0 1 0 60 0a30 6 0 1 0 -60 0", 0x33000000),
        Shape("M98 112q24 2 18 22t-20 16", stroke = 0xFF6B4A2C.toInt(), width = 5f),
        Shape(GLASS, 0x8CFFFFFF.toInt()),
        Shape("M52 110h46l-4 52H57z", 0xFFF6D94C.toInt()),
        Shape("M59 126a9 9 0 1 0 18 0a9 9 0 1 0 -18 0", 0xFFFFF3A6.toInt(), 0xFFDCAE1C.toInt(), 3f),
        Shape("M76 144a8 8 0 1 0 16 0a8 8 0 1 0 -16 0", 0xFFFFF3A6.toInt(), 0xFFDCAE1C.toInt(), 3f),
        Shape(GLASS, stroke = 0xFF4D565D.toInt(), width = 3f),
    )

    /** The photo, 3 wide and 4 tall. */
    fun photo(width: Int): Bitmap {
        val b = Bitmap.createBitmap(width, width * 4 / 3, Bitmap.Config.ARGB_8888)
        val c = Canvas(b); c.scale(width / 150f, width / 150f)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        for (s in SCENE) {
            val path = PathParser.createPathFromPathData(s.path)
            if (s.fill != 0) { p.style = Paint.Style.FILL; p.color = s.fill; c.drawPath(path, p) }
            if (s.stroke != 0) { p.style = Paint.Style.STROKE; p.strokeWidth = s.width; p.color = s.stroke; c.drawPath(path, p) }
        }
        return b
    }
}

/** The practice page itself, under everything else. */
@SuppressLint("ViewConstructor")
internal class PicnicPage(c: Context) : View(c) {
    var left0 = 0f
    var top0 = 0f
    init { contentDescription = "A made-up picnic list to practice on" }
    override fun onDraw(canvas: Canvas) = Picnic.drawPage(context, canvas, left0, top0, width - left0)
}
