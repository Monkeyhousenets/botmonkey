package com.monkeyhouse.claudebubble.intro

import android.annotation.SuppressLint
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.appcompat.widget.AppCompatButton
import androidx.core.content.ContextCompat
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.PathParser
import androidx.core.view.ViewCompat
import com.monkeyhouse.claudebubble.R

/*
 * The pieces the intro's pages are made of, with the sizes and colors of the approved demo (1 CSS px = 1 dp,
 * text in sp so Android's font size setting works).
 */

internal const val INK = 0xFF0C0F12.toInt()
internal const val SOFT = 0xFF38424B.toInt()
internal const val DIM = 0xFF4A545C.toInt()
internal const val LINE = 0xFFE4E0D8.toInt()
internal const val EDGE = 0xFF69737B.toInt()
internal const val ORANGE = 0xFFD97757.toInt()
internal const val WHITE = 0xFFFFFFFF.toInt()

internal fun Context.dp(v: Number) = (v.toFloat() * resources.displayMetrics.density).toInt()
internal fun Context.semibold(): Typeface = runCatching { ResourcesCompat.getFont(this, R.font.inter_semibold) }.getOrNull() ?: Typeface.DEFAULT_BOLD
internal fun Context.regular(): Typeface = runCatching { ResourcesCompat.getFont(this, R.font.inter_regular) }.getOrNull() ?: Typeface.DEFAULT
// From the configuration, which follows a turn of the phone everywhere, also in the picture tests.
internal val Context.sideways get() = resources.configuration.run { screenWidthDp > screenHeightDp }

internal fun box(color: Int, radius: Float, edge: Int = 0, edgeWidth: Int = 0, dash: Float = 0f) = GradientDrawable().apply {
    setColor(color); cornerRadius = radius
    if (edgeWidth > 0) setStroke(edgeWidth, edge, dash, dash)
}

internal fun label(c: Context, text: CharSequence, size: Float, color: Int = INK, bold: Boolean = false) = TextView(c).apply {
    this.text = text
    typeface = if (bold) c.semibold() else c.regular()
    setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
    setTextColor(color)
}

internal fun lp(w: Int = -1, h: Int = -2, top: Int = 0, weight: Float = 0f) = LinearLayout.LayoutParams(w, h, weight).apply { topMargin = top }

/** The intro's buttons. All are at least 48 dp tall and grow with the text. */
@SuppressLint("ViewConstructor")
internal class Btn(c: Context, text: String, kind: Kind, onTap: () -> Unit) : AppCompatButton(c) {
    enum class Kind { MAIN, LINK, ORANGE, OUTLINE }

    init {
        this.text = text
        tag = kind
        isAllCaps = false; stateListAnimator = null; letterSpacing = 0f; includeFontPadding = false
        typeface = c.semibold()
        setTextSize(TypedValue.COMPLEX_UNIT_SP, if (kind == Kind.MAIN) 17f else 16f)
        minWidth = 0; minimumWidth = 0
        minHeight = c.dp(if (kind == Kind.MAIN) 56 else 48); minimumHeight = minHeight
        gravity = Gravity.CENTER
        setPadding(c.dp(12), c.dp(8), c.dp(12), c.dp(8))
        when (kind) {
            Kind.MAIN -> look(INK, WHITE, 28)
            Kind.ORANGE -> look(ORANGE_BG, INK, 24)
            Kind.OUTLINE -> look(WHITE, INK, 24, 2)
            Kind.LINK -> look(0, SOFT, 24)
        }
        setOnClickListener { onTap() }
    }

    private fun look(color: Int, words: Int, radius: Int, edge: Int = 0) {
        val r = context.dp(radius).toFloat()
        val face = box(WHITE, r, INK, context.dp(edge)).apply {
            this.color = ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()), intArrayOf(0xFFC9CED2.toInt(), color))
        }
        background = RippleDrawable(ColorStateList.valueOf(if (color == INK) 0x33FFFFFF else 0x220C0F12), face, box(WHITE, r))
        setTextColor(ColorStateList(arrayOf(intArrayOf(-android.R.attr.state_enabled), intArrayOf()), intArrayOf(0xFF4C555D.toInt(), words)))
    }

    private companion object { const val ORANGE_BG = com.monkeyhouse.claudebubble.intro.ORANGE }
}

/** One page: the bar with the step, a scrolling middle, and the buttons, which always stay on the screen. */
@SuppressLint("ViewConstructor")
internal class Page(c: Context, step: Step?) : LinearLayout(c) {
    val body = LinearLayout(c).apply { orientation = VERTICAL }
    /** Where the next title, text or view goes: the page itself, or a column in it. */
    var into: LinearLayout = body
    private val foot = LinearLayout(c).apply { orientation = if (c.sideways) HORIZONTAL else VERTICAL; gravity = Gravity.CENTER_VERTICAL }
    val scroll = ScrollView(c).apply { isFillViewport = true; isVerticalScrollBarEnabled = false; addView(body, FrameLayout.LayoutParams(-1, -2)) }

    init {
        orientation = VERTICAL
        // Lines stay readable on a wide screen.
        val side = maxOf(c.dp(22), (c.dp(resources.configuration.screenWidthDp) - c.dp(if (c.sideways) 680 else 600)) / 2)
        setPadding(side, c.dp(14), side, c.dp(if (c.sideways) 8 else 20))
        if (step != null) addView(StepBar(c, step.of5), lp(h = c.dp(5), top = c.dp(2)))
        addView(scroll, lp(h = 0, top = c.dp(if (step == null) 0 else 16), weight = 1f))
        addView(foot, lp(top = c.dp(8)))
    }

    fun title(text: String) = add(label(context, text, 30f, bold = true).apply {
        setLineSpacing(0f, 1.05f); letterSpacing = -0.013f
        ViewCompat.setAccessibilityHeading(this, true)
    }, 4)
    fun text(text: String) = add(label(context, text, 17f, SOFT).apply { setLineSpacing(0f, 1.15f) }, 8)
    fun <V : View> add(v: V, top: Int = 0, height: Int = -2): V { into.addView(v, lp(h = height, top = context.dp(top))); return v }

    /** A button under the page. Sideways they share one row, the main one last. */
    fun button(text: String, kind: Btn.Kind, enabled: Boolean = true, onTap: () -> Unit) = Btn(context, text, kind, onTap).apply {
        isEnabled = enabled
        put(this, main = kind == Btn.Kind.MAIN)
    }

    /** How far down to scroll so the orange button, the next thing to do, is on the screen (0 = it already is). */
    fun toNextButton(): Int {
        val button = body.findViewWithTag<View>(Btn.Kind.ORANGE) ?: return 0
        // Beside a taller button (big text), the whole row counts.
        val b = (button.parent as? LinearLayout)?.takeIf { it.orientation == HORIZONTAL } ?: button
        val r = Rect(0, 0, b.width, b.height)
        body.offsetDescendantRectToMyCoords(b, r)
        return maxOf(0, r.bottom + context.dp(14) - scroll.height)
    }

    /** Two quieter buttons side by side. */
    fun pair(a: Pair<String, () -> Unit>, b: Pair<String, () -> Unit>) {
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        for ((t, f) in listOf(a, b)) row.addView(Btn(context, t, Btn.Kind.LINK, f), lp(0, weight = 1f))
        put(row, main = false)
    }

    private fun put(v: View, main: Boolean) {
        if (!context.sideways) foot.addView(v, lp()) else foot.addView(v, if (main) foot.childCount else 0, lp(0, weight = 1f))
    }
}

/** "Step 2 of 5": five short bars, the done ones dark. */
@SuppressLint("ViewConstructor")
internal class StepBar(c: Context, private val n: Int) : View(c) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    init { contentDescription = "Step $n of 5" }
    override fun onDraw(canvas: Canvas) {
        val gap = context.dp(6).toFloat(); val w = (width - 4 * gap) / 5
        for (i in 0 until 5) {
            paint.color = if (i < n) INK else 0xFFCDD3D8.toInt()
            canvas.drawRoundRect(i * (w + gap), 0f, i * (w + gap) + w, height.toFloat(), height / 2f, height / 2f, paint)
        }
    }
}

internal fun card(c: Context, vararg rows: View) = LinearLayout(c).apply {
    orientation = LinearLayout.VERTICAL
    setBackgroundResource(R.drawable.card)
    setPadding(c.dp(16), c.dp(6), c.dp(16), c.dp(6))
    rows.forEachIndexed { i, r ->
        if (i > 0) addView(View(c).apply { setBackgroundColor(LINE) }, lp(h = maxOf(1, c.dp(1))))
        addView(r, lp())
    }
}

/** The light box a page says its state in. TalkBack reads it when it changes. */
internal fun note(c: Context, text: CharSequence, live: Boolean = false) = label(c, text, 14.5f, 0xFF333333.toInt()).apply {
    background = box(0xFFF6F4F0.toInt(), c.dp(12).toFloat())
    setPadding(c.dp(13), c.dp(10), c.dp(13), c.dp(10))
    setLineSpacing(0f, 1.12f)
    if (live) accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
}

/** The round mark before a row: a number, nothing, or a check mark on black when it is done. */
internal fun mark(c: Context, done: Boolean, n: Int?) = TextView(c).apply {
    text = if (done) "✓" else n?.toString() ?: ""
    typeface = c.semibold(); gravity = Gravity.CENTER; includeFontPadding = false
    setTextSize(TypedValue.COMPLEX_UNIT_DIP, 16f)
    setTextColor(if (done) WHITE else INK)
    background = box(if (done) INK else 0, c.dp(14).toFloat(), if (done) INK else EDGE, c.dp(2))
    contentDescription = if (done) "Done" else n?.let { "Step $it" }
    if (contentDescription == null) importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
}

/** A row: its mark, a bold title and a line under it. */
internal fun row(c: Context, mark: View, title: String, line: CharSequence?, topAligned: Boolean = false, extra: View? = null) = LinearLayout(c).apply {
    gravity = if (topAligned) Gravity.TOP else Gravity.CENTER_VERTICAL
    minimumHeight = c.dp(66)
    setPadding(0, c.dp(13), 0, c.dp(13))
    addView(mark, LinearLayout.LayoutParams(c.dp(28), c.dp(28)))
    val col = LinearLayout(c).apply { orientation = LinearLayout.VERTICAL }
    col.addView(label(c, title, 17f, bold = true))
    if (line != null) col.addView(label(c, line, 14.5f, DIM), lp(top = c.dp(1)))
    if (extra != null) col.addView(extra, lp(top = c.dp(6)))
    addView(col, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = c.dp(13) })
}

/** The orange disc with the monkey, without a mode badge (the launcher icon's own art). */
@SuppressLint("ViewConstructor")
internal class MonkeyDisc(c: Context) : View(c) {
    private val face: Drawable = requireNotNull(ContextCompat.getDrawable(c, R.drawable.ic_launcher_foreground))
    private val orange = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ORANGE }
    private val round = Path()
    override fun onDraw(canvas: Canvas) {
        val r = minOf(width, height) / 2f
        canvas.drawCircle(width / 2f, height / 2f, r, orange)
        // A launcher shows the middle 72 of the art's 108 units.
        val out = r / 2f
        round.reset(); round.addCircle(width / 2f, height / 2f, r, Path.Direction.CW)
        canvas.save(); canvas.clipPath(round)
        face.setBounds((width / 2f - r - out).toInt(), (height / 2f - r - out).toInt(), (width / 2f + r + out).toInt(), (height / 2f + r + out).toInt())
        face.draw(canvas)
        canvas.restore()
    }
}

/** A drawing of a fixed size in dp that shrinks to fit a narrow screen. */
@SuppressLint("ViewConstructor")
internal class Drawing(c: Context, private val wDp: Int, private val hDp: Int, build: FrameLayout.() -> Unit) : ViewGroup(c) {
    private val inner = FrameLayout(c).apply { clipChildren = false; build() }
    init { clipChildren = false; addView(inner); importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
    private fun k(w: Int) = minOf(1f, w.toFloat() / context.dp(wDp))
    override fun onMeasure(w: Int, h: Int) {
        val width = MeasureSpec.getSize(w)
        inner.measure(MeasureSpec.makeMeasureSpec(context.dp(wDp), MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(context.dp(hDp), MeasureSpec.EXACTLY))
        setMeasuredDimension(width, (context.dp(hDp) * k(width)).toInt())
    }
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val k = k(r - l)
        inner.pivotX = 0f; inner.pivotY = 0f; inner.scaleX = k; inner.scaleY = k
        val x = ((r - l - inner.measuredWidth * k) / 2).toInt()
        inner.layout(x, 0, x + inner.measuredWidth, inner.measuredHeight)
    }
}

internal fun FrameLayout.at(v: View, x: Int, y: Int, w: Int, h: Int = -2) =
    addView(v, FrameLayout.LayoutParams(if (w < 0) w else context.dp(w), if (h < 0) h else context.dp(h)).apply { leftMargin = context.dp(x); topMargin = context.dp(y) })

/** What Claude says, in a dark bubble (part of a drawing, so its size is in dp). */
internal fun sayBubble(c: Context, text: String, size: Float = 15f) = label(c, text, size, WHITE).apply {
    setTextSize(TypedValue.COMPLEX_UNIT_DIP, size)
    background = box(0xFF16191C.toInt(), c.dp(14).toFloat())
    setPadding(c.dp(13), c.dp(8), c.dp(13), c.dp(8))
}

/** The hand-drawn blue loop around "Lemonade" on the first page. */
@SuppressLint("ViewConstructor")
internal class BlueLoop(c: Context) : View(c) {
    private val path = PathParser.createPathFromPathData("M160 122c-50 -10 -98 2 -98 20s60 26 102 16s32 -34 -14 -38")
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; color = 0xFF2B7BD6.toInt(); strokeWidth = 5f; strokeCap = Paint.Cap.ROUND }
    override fun onDraw(canvas: Canvas) {
        val d = resources.displayMetrics.density
        canvas.save(); canvas.scale(d, d); canvas.drawPath(path, paint); canvas.restore()
    }
}
