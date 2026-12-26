package com.monkeyhouse.claudebubble.markup

import android.annotation.SuppressLint
import android.content.Context
import android.animation.ValueAnimator
import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.VibratorManager
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.PathInterpolator
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.PathParser
import com.monkeyhouse.claudebubble.ClaudeBubble
import com.monkeyhouse.claudebubble.R
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * The full-screen markup editor: the screenshot, the marks, and everything floating on top of it
 * (✕, the slim bar, the hold ring, the pick card, the toast, the pen sheet), all drawn here.
 *
 * Every size, color, radius, shadow and spacing is copied from the demo's CSS (the design demo)
 * with 1 CSS px = 1 dp; percentages are of the screen, as they were of the demo's screen. The logic
 * lives in [Editor] (Markup.kt); this view only draws it and routes touches, in the demo's stacking
 * order: canvas, ✕, hold ring, bar, card (z 3), toast (z 4), sheet (z 5).
 *
 * Crop and listening glow (the design demo, 0.5.0): the shot opens full screen and shrinks to a
 * box 16 dp from the nearest edge; an orange glow pulses around the crop while listening (a thin white
 * line when not); white L corners crop it; the bar is a dark floating pill and the ✕ sits above the
 * mic at bottom right. Marks are fractions of the shot, so the [Editor] works in the box's pixels.
 *
 * Zoom (docs/zoom/index.html, 0.6.14): two fingers zoom in up to 6x and slide the picture; the corners
 * stay where they are and the picture fills the screen past them, dimmed. One finger or the S Pen still
 * draws, picks and crops, and lines keep their size on the screen. "Whole shot" puts it all back.
 */
class MarkupView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {

    private val d = resources.displayMetrics.density
    private fun dp(v: Number) = v.toFloat() * d

    private val handler = Handler(Looper.getMainLooper())
    private val ui = object : EditorUi {
        override fun changed() = invalidate()
        override fun say(text: String) = showToast(text)
        override fun vibrate(ms: Int) = buzz(ms)
        override fun ring(p: Pt, durationMs: Long) { ringAt = p; ringStart = SystemClock.uptimeMillis(); ringDur = durationMs; invalidate() }
        override fun ringOff() { if (ringProgressForShots == null) { ringAt = null; invalidate() } }
    }
    /** Screenshots only: no hold timers at all (layoutlib runs posted timers whenever it likes). */
    var timersOffForShots = false
    val editor = Editor(object : Clock {
        override fun post(delayMs: Long, r: () -> Unit): Any =
            Runnable { r() }.also { if (!timersOffForShots) handler.postDelayed(it, delayMs) }
        override fun cancel(token: Any?) { (token as? Runnable)?.let { handler.removeCallbacks(it) } }
    }, ui).apply { dp = d.toDouble() }

    /** The screenshot being marked up, stretched to the box (like the demo's 100% 100%). */
    var shot: Bitmap? = null
        set(v) { field = v; invalidate() }
    var onDiscard: () -> Unit = {}
    /** After every redraw: the voice layer hides its words box while the pen sheet sits at the top. */
    var onDrawn: () -> Unit = {}
    var onSend: () -> Unit = {}
    /** The mic is listening: the glow pulses around the crop. Off: a thin white line. */
    var listening = false
        set(v) { field = v; invalidate() }
    /** The voice layer's controls (words box, mic) as [left, top, right, bottom] in this view's pixels. */
    var overlayRects: () -> Map<String, RectF> = { emptyMap() }
    /** The set of controls hidden under a stroke changed (the voice layer fades its own). */
    var onHiddenChanged: (Set<String>) -> Unit = {}
    /** For screenshots: pin the glow's pulse (0 = faint, 1 = peak) instead of the clock. */
    var glowForShots: Float? = null

    /** Crop spec 5: controls under a stroke fade out and come back 0.7 s after the lift. */
    val hider = HideUnder(object : Clock {
        override fun post(delayMs: Long, r: () -> Unit): Any =
            Runnable { r() }.also { if (!timersOffForShots) handler.postDelayed(it, delayMs) }
        override fun cancel(token: Any?) { (token as? Runnable)?.let { handler.removeCallbacks(it) } }
    }) { invalidate(); onHiddenChanged(hidden()) }
    /** Hidden controls: under a stroke now, or for screenshots. */
    fun hidden(): Set<String> = hider.hidden + hiddenForShots
    var hiddenForShots: Set<String> = emptySet()
        set(v) { field = v; invalidate(); onHiddenChanged(hidden()) }

    // The opening: full screen -> the inset box over .28 s, cubic-bezier(.2,.8,.2,1), after .12 s.
    private var openT = 0f
    private var openAnim: ValueAnimator? = null

    // Fonts: Inter, as in the demo (600 for labels, 500 for − and +, 400 for the eraser hint).
    private val semibold: Typeface = font(R.font.inter_semibold)
    private val medium: Typeface = font(R.font.inter_medium)
    private val regular: Typeface = font(R.font.inter_regular)
    private fun font(id: Int) = runCatching { ResourcesCompat.getFont(context, id) }.getOrNull() ?: Typeface.DEFAULT

    // Hold ring, toast, pen raise: state for the small animations.
    private var ringAt: Pt? = null
    private var ringStart = 0L
    private var ringDur = 300L
    /** For screenshots of the editor: pin the ring's growth (0..1) instead of the clock. */
    var ringProgressForShots: Float? = null
    private var toastText = ""
    private var toastShownAt = 0L
    private var toastUntil = 0L
    private val penRaise = HashMap<String, Float>()  // 0 = down (translateY 14), 1 = standing up

    // Paints
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }
    private val text = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.LEFT }
    private val shotPaint = Paint(Paint.FILTER_BITMAP_FLAG)

    // The bar's icons (the demo's 24-unit SVG paths, drawn at 20 dp).
    private val icPen = listOf("M4 20l4-1 11-11-3-3L5 16z", "M14 6l3 3").map(PathParser::createPathFromPathData)
    private val icArrow = listOf("M5 19L19 5M10 5h9v9").map(PathParser::createPathFromPathData)
    private val icUndo = listOf("M9 7L4 12l5 5", "M4 12h11a5 5 0 0 1 0 10h-2").map(PathParser::createPathFromPathData)
    private val icRedo = listOf("M15 7l5 5-5 5", "M20 12H9a5 5 0 0 0 0 10h2").map(PathParser::createPathFromPathData)
    private val icSend = PathParser.createPathFromPathData("M3 11l18-8-8 18-2-8z")
    private val icTrash = PathParser.createPathFromPathData("M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13")
    private val icCheck = PathParser.createPathFromPathData("M3 8l3 3 7-7")

    init {
        // Shadows on shapes need a software-free path on old phones; API 28+ draws them in hardware.
        isFocusable = true
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        syncEditor()
        if (openAnim == null && oldw == 0) {
            if (timersOffForShots || !ValueAnimator.areAnimatorsEnabled()) { openT = 1f; syncEditor(); return }
            openAnim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 280; startDelay = 120
                interpolator = PathInterpolator(0.2f, 0.8f, 0.2f, 1f)
                addUpdateListener { openT = it.animatedValue as Float; syncEditor(); invalidate() }
                start()
            }
        }
    }

    private fun syncEditor() {
        val b = base(); editor.w = b.width().toDouble(); editor.h = b.height().toDouble()
        editor.onScreenY = { f -> (fy(f) / H).toDouble() }
    }

    /** What Send cuts out of the shot: exactly what is inside the corners. */
    fun sendBox(): Box = editor.crop
    val zoomedIn get() = editor.zoom.zoomed

    /** What Send already warned about: a second tap with nothing changed sends it. */
    private var warnedBox: Box? = null

    private fun sendTapped() {
        editor.unpick()
        val box = sendBox()
        val out = editor.marksOutside()
        if (out > 0 && box != warnedBox) {
            warnedBox = box
            showToast(leftOut(out), 3500)
        } else onSend()
    }

    /** Screenshots only: zoomed in [k] times around a point on the screen. */
    fun zoomForShots(x: Float, y: Float, k: Double) { syncEditor(); val p = onScreen(x, y); editor.pinch(p, p, k) }

    private val W get() = width.toFloat()
    private val H get() = height.toFloat()

    /** Screenshots only: a point on the screen as a point on the shot. */
    fun shotPointForShots(x: Float, y: Float): Pt { val b = box(); return Pt(((x - b.left) / b.width()).toDouble(), ((y - b.top) / b.height()).toDouble()) }

    /** Where the whole shot sits at 1x: the full screen while opening, then 16 dp in from the nearest edge. */
    private fun base(): RectF {
        val (x, y, w, h) = Crop.inset(W.toDouble(), H.toDouble(), dp(16).toDouble()).map { it.toFloat() }
        val t = openT
        return RectF(x * t, y * t, x * t + W + (w - W) * t, y * t + H + (h - H) * t)
    }
    /** Where the whole shot sits now: bigger than the screen while zoomed in. */
    private fun box() = placed(editor.zoom.toScreen(Box.WHOLE))
    /** A box in fractions of the shot's place at 1x, in this view's pixels. */
    private fun placed(f: Box) = base().let { RectF(fx(f.l, it), fy(f.t, it), fx(f.r, it), fy(f.b, it)) }
    /** A point of this view as fractions of the shot's place at 1x. */
    private fun onScreen(x: Float, y: Float): Pt { val b = base(); return Pt(((x - b.left) / b.width()).toDouble(), ((y - b.top) / b.height()).toDouble()) }
    private fun fx(x: Double, b: RectF = box()) = b.left + x.toFloat() * b.width()
    private fun fy(y: Double, b: RectF = box()) = b.top + y.toFloat() * b.height()
    /** The crop box on the screen: the zoom never moves it. */
    private fun cropRect() = placed(editor.frame)

    // =====================================================================================
    // Layout (all from the demo's CSS)
    // =====================================================================================

    /** Crop demo .x: 40 x 40, right 12, bottom 120 (above the mic). */
    private fun xRect() = RectF(W - dp(12 + 40), H - dp(120 + 40), W - dp(12), H - dp(120))

    /** Crop demo .bar: a floating pill 10 from left, right and bottom, 52 tall, padding 0 6. */
    private fun barRect() = RectF(dp(10), H - dp(10 + 52), W - dp(10), H - dp(10))

    /** .reset ("Whole shot"): top 12, centered, padding 6 12, 12 px text. Shows while cropped or zoomed in. */
    private fun wholeShotRect(): RectF? {
        if (!editor.cropped && !zoomedIn) return null
        text.typeface = regular; text.textSize = dp(12)
        val half = (text.measureText(WHOLE_SHOT) + dp(24)) / 2
        return RectF(W / 2 - half, dp(12), W / 2 + half, dp(12 + 26))
    }

    private fun sendWidth(): Float { text.typeface = semibold; text.textSize = dp(14); return dp(14 + 22 + 6 + 14) + text.measureText("Send") }

    /** The bar's five buttons, 42 tall, laid out with justify-content: space-around. */
    private fun barItems(): List<Pair<String, RectF>> {
        val r = barRect()
        val left = r.left + dp(6); val right = r.right - dp(6); val top = r.centerY() - dp(21)
        val widths = listOf(dp(42), dp(42), dp(42), dp(42), sendWidth())
        val gap = (right - left - widths.sum()) / 5
        var x = left + gap / 2
        return listOf("pen", "arrow", "undo", "redo", "send").mapIndexed { i, id ->
            val rr = RectF(x, top, x + widths[i], top + dp(42)); x += widths[i] + gap; id to rr
        }
    }

    /** The floating controls a stroke can pass under, in this view's pixels. */
    private fun controlRects(): Map<String, RectF> = overlayRects() + mapOf("bar" to barRect(), "x" to xRect())

    // The pick card (.chip): padding 4 6, gap 4, buttons 30 tall, placed above (or below) the mark.
    private fun chipParts(): Triple<RectF, RectF, RectF>? {
        val pk = editor.picked ?: return null
        if (editor.sheetOpen) return null
        text.typeface = semibold; text.textSize = dp(12)
        val stW = dp(6 + 16 + 6 + 10) + text.measureText("Style")
        val delW = dp(8 + 14 + 4 + 8) + text.measureText("Delete")
        val cw = dp(6) + stW + dp(4) + delW + dp(6); val ch = dp(38)
        val bb = Markup.bbox(pk); val bx = box()
        val x = fx((bb[0] + bb[2]) / 2, bx) - cw / 2
        var y = fy(bb[1], bx) - ch - dp(18)
        if (y < dp(50)) y = fy(bb[3], bx) + dp(18)
        if (y + ch > H - dp(70)) y = max(dp(50), fy(bb[1], bx) - ch - dp(18))
        // zoomed in, the mark itself can be off the screen; its card never is
        y = max(dp(50), min(H - dp(70) - ch, y))
        val left = max(dp(4), min(W - cw - dp(4), x))
        val chip = RectF(left, y, left + cw, y + ch)
        val st = RectF(left + dp(6), y + dp(4), left + dp(6) + stW, y + dp(34))
        val del = RectF(st.right + dp(4), y + dp(4), st.right + dp(4) + delW, y + dp(34))
        return Triple(chip, st, del)
    }

    // The pen sheet (.psheet): left/right 3%, bottom 11.5% (or top 9% for a low mark), padding 4 12 10.
    private class SheetLayout(
        val box: RectF, val grab: RectF, val head: RectF, val close: RectF, val pens: RectF,
        val penButtons: List<Pair<String, RectF>>, val minus: RectF, val track: RectF, val out: RectF,
        val plus: RectF, val colors: List<Pair<Int, RectF>>, val hintY: Float,
    )

    private fun sheetLayout(): SheetLayout? {
        val t = editor.sheetTarget ?: return null
        val eraser = Markup.ty(t) == "eraser"
        // grab 4+4+2, head 32, pens 100+1, size row 10+30+6, colors 28 (eraser: one 13 px line, 19.5), padding 4+10
        val h = dp(4 + 10 + 32 + 101 + 10 + 30 + 6 + 10) + if (eraser) dp(19.5) else dp(28)
        val l = 0.03f * W; val r = W - 0.03f * W
        val top = if (editor.sheetAtTop) 0.09f * H else H - 0.115f * H - h
        val box = RectF(l, top, r, top + h)
        val il = l + dp(12); val ir = r - dp(12)
        var y = top + dp(4)
        val grab = RectF((l + r) / 2 - dp(18), y + dp(4), (l + r) / 2 + dp(18), y + dp(8)); y += dp(10)
        val head = RectF(il, y, ir, y + dp(32))
        val close = RectF(ir - dp(32), y, ir, y + dp(32)); y += dp(32)
        val pens = RectF(l, y, r, y + dp(100)); y += dp(101)
        val ids = editor.sheetPens()
        val total = ids.size * dp(34) + (ids.size - 1) * dp(34)
        var px = (l + r) / 2 - total / 2
        val penButtons = ids.map { id ->
            val raise = penRaise[id] ?: if (Markup.ty(t) == id) 1f else 0f
            val top74 = pens.bottom - dp(74) + dp(14) * (1 - raise)
            (id to RectF(px, top74, px + dp(34), top74 + dp(74))).also { px += dp(68) }
        }
        y += dp(10)
        text.typeface = semibold; text.textSize = dp(14)
        val outW = max(dp(30), text.measureText(Markup.zOf(t.w).toString()) + dp(12))
        val minus = RectF(il, y, il + dp(30), y + dp(30))
        val plus = RectF(ir - dp(30), y, ir, y + dp(30))
        val out = RectF(plus.left - dp(8) - outW, y + dp(1.5), plus.left - dp(8), y + dp(28.5))
        // Chrome gives a range input a 2 px margin
        val track = RectF(minus.right + dp(8 + 2), y + dp(1), out.left - dp(8 + 2), y + dp(29))
        y += dp(36)
        // .cols button is 26 px plus a 1 px border on each side: `all:unset` makes it content-box, so 28 px
        val n = Markup.INKS.size
        val gap = (ir - il - n * dp(28)) / (n - 1)
        val colors = Markup.INKS.mapIndexed { i, (_, c) -> c to RectF(il + i * (dp(28) + gap), y, il + i * (dp(28) + gap) + dp(28), y + dp(28)) }
        return SheetLayout(box, grab, head, close, pens, penButtons, minus, track, out, plus, colors, y)
    }

    // =====================================================================================
    // Drawing
    // =====================================================================================

    override fun onDraw(canvas: Canvas) {
        // .scr #24282c around the shot; the shot; the marks; the dim outside the corners; the glow
        canvas.drawColor(0xFF24282C.toInt())
        val b = box(); val cr = cropRect()
        shot?.let { canvas.drawBitmap(it, null, b, shotPaint) } ?: run { fill.color = 0xFFFFFFFF.toInt(); canvas.drawRect(b, fill) }
        // marks outside the corners are dimmed with the picture there: Send leaves both out
        canvas.save(); canvas.clipRect(b); canvas.translate(b.left, b.top)
        for (o in editor.objs) drawMark(canvas, o, b.width(), b.height(), editor.w.toFloat(), d)
        canvas.restore()
        drawDim(canvas, cr)
        drawGlow(canvas, cr)
        editor.picked?.let { drawPickBox(canvas, it, b) }
        editor.eraserAt?.let { (p, r) -> dashedCircle(canvas, fx(p.x, b), fy(p.y, b), r.toFloat(), dp(2), dp(4), dp(3)) }
        drawCorners(canvas, cr)
        stepFades()
        drawX(canvas)
        drawRing(canvas, b)
        drawBar(canvas)
        drawWholeShot(canvas)
        drawChip(canvas)
        drawToast(canvas)
        drawSheet(canvas)
        onDrawn()
    }

    /** .dim: black at 67% over the whole screen outside the corners. */
    private fun drawDim(c: Canvas, cr: RectF) {
        if (!zoomedIn && !editor.cropped && editor.bounds == Box.WHOLE) return
        c.save(); c.clipOutRect(cr)
        fill.color = 0xAA000000.toInt(); c.drawRect(0f, 0f, W, H, fill)
        c.restore()
    }

    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val blurs = HashMap<Int, BlurMaskFilter>()
    private val pulse = PathInterpolator(0.42f, 0f, 0.58f, 1f)  // CSS ease-in-out, each half of the pulse

    /**
     * .ring: listening = box-shadow 0 0 8px 2px #D9775799 -> 0 0 26px 12px #D97757e6 and back every
     * 1.4 s, only outside the crop, fading out toward the screen edge (reduced motion: steady
     * 16px 6px #D97757b3). Not listening = a 2 px #ffffff99 line just outside the crop.
     */
    private fun drawGlow(c: Canvas, cr: RectF) {
        if (!listening) {
            stroke.color = 0x99FFFFFF.toInt(); stroke.strokeWidth = dp(2)
            val r = RectF(cr.left - dp(1), cr.top - dp(1), cr.right + dp(1), cr.bottom + dp(1))
            c.drawRoundRect(r, dp(5), dp(5), stroke)
            return
        }
        val still = !ValueAnimator.areAnimatorsEnabled()
        val e = glowForShots ?: if (still) -1f else {
            val ph = (SystemClock.uptimeMillis() % 1400) / 1400f
            pulse.getInterpolation(if (ph < 0.5f) ph * 2 else 2 - ph * 2)
        }
        val blur: Float; val spread: Float; val alpha: Int
        if (e < 0f) { blur = dp(16); spread = dp(6); alpha = 0xB3 }
        else { blur = dp(8 + 18 * e); spread = dp(2 + 10 * e); alpha = (0x99 + (0xE6 - 0x99) * e).roundToInt() }
        // CSS blurs with sigma = blur / 2; BlurMaskFilter's radius r gives sigma = 0.57735 r + 0.5
        val key = ((blur / 2 - 0.5f) / 0.57735f * 2).roundToInt().coerceAtLeast(1)
        glowPaint.maskFilter = blurs.getOrPut(key) { BlurMaskFilter(key / 2f, BlurMaskFilter.Blur.NORMAL) }
        glowPaint.color = 0xD97757 or (alpha shl 24)
        c.save(); c.clipOutRect(cr)
        val r = RectF(cr.left - spread, cr.top - spread, cr.right + spread, cr.bottom + spread)
        c.drawRoundRect(r, dp(4) + spread, dp(4) + spread, glowPaint)
        c.restore()
        if (glowForShots == null && !still) postInvalidateOnAnimation()
    }

    // .h: a 30 px L in a -15..15 box: M(-4sx, 14sy) V(-4sy) H(14sx); #16191c99 8 wide under white 5, round.
    private val cornerPath = Path().apply { moveTo(-4f, 14f); lineTo(-4f, -4f); lineTo(14f, -4f) }

    private fun drawCorners(c: Canvas, cr: RectF) {
        stroke.strokeCap = Paint.Cap.ROUND; stroke.strokeJoin = Paint.Join.ROUND
        for (i in 0..3) {
            val sx = if (i % 3 != 0) -1f else 1f; val sy = if (i < 2) 1f else -1f
            c.save(); c.translate(if (sx > 0) cr.left else cr.right, if (sy > 0) cr.top else cr.bottom)
            c.scale(sx * d, sy * d)
            stroke.color = 0x9916191C.toInt(); stroke.strokeWidth = 8f; c.drawPath(cornerPath, stroke)
            stroke.color = 0xFFFFFFFF.toInt(); stroke.strokeWidth = 5f; c.drawPath(cornerPath, stroke)
            c.restore()
        }
        stroke.strokeCap = Paint.Cap.BUTT; stroke.strokeJoin = Paint.Join.MITER
    }

    private fun drawWholeShot(c: Canvas) {
        val r = wholeShotRect() ?: return
        fill.color = 0xE616191C.toInt(); c.drawRoundRect(r, dp(13), dp(13), fill)
        centeredText(c, WHOLE_SHOT, r.centerX(), r.centerY(), regular, dp(12), 0xFFFFFFFF.toInt())
    }

    // Fades for the bar and the ✕: out in .12 s under a stroke, back in .25 s (the demo's transitions).
    private val fade = hashMapOf("bar" to 1f, "x" to 1f)
    private var fadeAt = 0L

    private fun stepFades() {
        val now = SystemClock.uptimeMillis()
        val dt = if (fadeAt == 0L) 1000f else (now - fadeAt).toFloat()
        fadeAt = now
        val hid = hidden()
        var moving = false
        for (id in fade.keys) {
            val want = if (id in hid) 0f else 1f
            val v = fade.getValue(id)
            if (timersOffForShots) { fade[id] = want; continue }
            val nv = if (want < v) max(want, v - dt / 120f) else min(want, v + dt / 250f)
            fade[id] = nv
            if (nv != want) moving = true
        }
        if (moving) postInvalidateOnAnimation() else fadeAt = 0L
    }

    private fun shadow(p: Paint, blur: Float, dy: Float, color: Int) = p.setShadowLayer(dp(blur) / 2, 0f, dp(dy), color)

    private fun drawPickBox(c: Canvas, o: Mark, b: RectF) {
        // dashed box 10 px out, white 4 under dark 2, dashes 7/5; white corner squares 10 px with a dark 2 px edge
        val bb = Markup.bbox(o); val pad = dp(10)
        val r = RectF(fx(bb[0], b) - pad, fy(bb[1], b) - pad, fx(bb[2], b) + pad, fy(bb[3], b) + pad)
        stroke.pathEffect = DashPathEffect(floatArrayOf(dp(7), dp(5)), 0f)
        stroke.color = 0xFFFFFFFF.toInt(); stroke.strokeWidth = dp(4); c.drawRect(r, stroke)
        stroke.color = 0xFF16191C.toInt(); stroke.strokeWidth = dp(2); c.drawRect(r, stroke)
        stroke.pathEffect = null
        for ((x, y) in listOf(r.left to r.top, r.right to r.top, r.left to r.bottom, r.right to r.bottom)) {
            val s = RectF(x - dp(5), y - dp(5), x + dp(5), y + dp(5))
            fill.color = 0xFFFFFFFF.toInt(); c.drawRect(s, fill)
            stroke.color = 0xFF16191C.toInt(); stroke.strokeWidth = dp(2); c.drawRect(s, stroke)
        }
    }

    private fun dashedCircle(c: Canvas, cx: Float, cy: Float, r: Float, width: Float, on: Float, off: Float) {
        stroke.color = 0xFF16191C.toInt(); stroke.strokeWidth = width
        stroke.pathEffect = DashPathEffect(floatArrayOf(on, off), 0f)
        c.drawCircle(cx, cy, r, stroke); stroke.pathEffect = null
    }

    /** Crop demo .x: #16191ccc circle, white ✕ at 18 px. */
    private fun drawX(c: Canvas) {
        val a = fade.getValue("x"); if (a <= 0f) return
        val r = xRect()
        c.saveLayerAlpha(r.left - dp(2), r.top - dp(2), r.right + dp(2), r.bottom + dp(2), (a * 255).roundToInt())
        fill.color = 0xCC16191C.toInt()
        c.drawCircle(r.centerX(), r.centerY(), r.width() / 2, fill)
        cross(c, r.centerX(), r.centerY(), dp(18), 0xFFFFFFFF.toInt())
        c.restore()
    }

    /**
     * The ✕ glyph, drawn: Inter has no ✕, so the font fallback would differ from phone to phone.
     * Sized from the demo render: 0.58 of the font size across, strokes 0.12 of it.
     */
    private fun cross(c: Canvas, cx: Float, cy: Float, font: Float, color: Int) {
        val sw = 0.12f * font; val e = 0.29f * font - sw * 0.354f
        stroke.color = color; stroke.strokeWidth = sw
        c.drawLine(cx - e, cy - e, cx + e, cy + e, stroke); c.drawLine(cx - e, cy + e, cx + e, cy - e, stroke)
    }

    private fun drawRing(c: Canvas, b: RectF) {
        val p = ringAt ?: return
        // .hold: 56 px circle, 3 px dashed #16191c border, grows from scale .3 / opacity .4 to 1 over the hold
        val t = ringProgressForShots ?: ((SystemClock.uptimeMillis() - ringStart).toFloat() / ringDur).coerceIn(0f, 1f)
        val s = 0.3f + 0.7f * t
        c.save(); c.translate(fx(p.x, b), fy(p.y, b)); c.scale(s, s)
        stroke.alpha = 255
        stroke.color = 0xFF16191C.toInt(); stroke.strokeWidth = dp(3)
        val period = (2 * Math.PI * dp(26.5)).toFloat() / 20  // Chrome spaces 20 dashes around this ring
        stroke.pathEffect = DashPathEffect(floatArrayOf(period * 0.6f, period * 0.4f), 0f)
        stroke.alpha = ((0.4f + 0.6f * t) * 255).roundToInt()
        c.drawCircle(0f, 0f, dp(26.5), stroke)
        stroke.pathEffect = null; stroke.alpha = 255
        c.restore()
        if (t < 1f && ringProgressForShots == null) postInvalidateOnAnimation()
    }

    /**
     * Crop demo .bar: #16191cf0 pill, radius 26, shadow 0 2 10 #0006; white 22 px icons in 42 px
     * circles (the picked tool on #ffffff26, disabled at .4); Send is a #2b7bd6 pill, 600 14 px.
     */
    private fun drawBar(c: Canvas) {
        val a = fade.getValue("bar"); if (a <= 0f) return
        val r = barRect()
        c.saveLayerAlpha(r.left - dp(12), r.top - dp(12), r.right + dp(12), r.bottom + dp(14), (a * 255).roundToInt())
        fill.color = 0xF016191C.toInt(); shadow(fill, 10f, 2f, 0x66000000)
        c.drawRoundRect(r, dp(26), dp(26), fill); fill.clearShadowLayer()
        for ((id, b) in barItems()) {
            when (id) {
                "send" -> {
                    fill.color = 0xFF2B7BD6.toInt(); c.drawRoundRect(b, dp(21), dp(21), fill)
                    text.typeface = semibold; text.textSize = dp(14)
                    val tw = text.measureText("Send")
                    val x0 = b.centerX() - (dp(22 + 6) + tw) / 2
                    icon(c, listOf(icSend), x0, b.centerY() - dp(11), 2.2f, 0xFFFFFFFF.toInt(), size = 22f, round = false)
                    text.color = 0xFFFFFFFF.toInt()
                    c.drawText("Send", x0 + dp(28), baseline(b.centerY()), text)
                }
                else -> {
                    val pressed = id == editor.tool
                    if (pressed) { fill.color = 0x26FFFFFF; c.drawCircle(b.centerX(), b.centerY(), dp(21), fill) }
                    val enabled = when (id) { "undo" -> editor.canUndo; "redo" -> editor.canRedo; else -> true }
                    val col = if (enabled) 0xFFFFFFFF.toInt() else 0x66FFFFFF  // disabled: opacity .4
                    val (paths, sw) = when (id) { "pen" -> icPen to 2f; "arrow" -> icArrow to 2.2f; "undo" -> icUndo to 2.2f; else -> icRedo to 2.2f }
                    icon(c, paths, b.centerX() - dp(11), b.centerY() - dp(11), sw, col, size = 22f)
                    if (id == "pen" || id == "arrow") {
                        // the tool's ink color in an 8 px dot under the icon (kept from the markup demo)
                        val cy = b.bottom - dp(1) - dp(4)
                        fill.color = editor.ink.getValue(id).color; c.drawCircle(b.centerX(), cy, dp(4), fill)
                        stroke.color = 0x88FFFFFF.toInt(); stroke.strokeWidth = dp(1); c.drawCircle(b.centerX(), cy, dp(3.5), stroke)
                    }
                }
            }
        }
        c.restore()
    }

    /** A 24-unit SVG icon drawn 20 px wide with its top-left at (x, y). */
    private fun icon(c: Canvas, paths: List<Path>, x: Float, y: Float, sw: Float, color: Int, size: Float = 20f, view: Float = 24f, round: Boolean = true) {
        c.save(); c.translate(x, y); val k = dp(size) / view; c.scale(k, k)
        stroke.color = color; stroke.strokeWidth = sw
        stroke.strokeCap = if (round) Paint.Cap.ROUND else Paint.Cap.BUTT; stroke.strokeJoin = Paint.Join.ROUND
        for (p in paths) c.drawPath(p, stroke)
        stroke.strokeCap = Paint.Cap.BUTT; stroke.strokeJoin = Paint.Join.MITER
        c.restore()
    }

    private fun drawChip(c: Canvas) {
        val (chip, st, del) = chipParts() ?: return
        val pk = editor.picked ?: return
        fill.color = 0xF216191C.toInt(); shadow(fill, 12f, 3f, 0x55000000)
        c.drawRoundRect(chip, dp(20), dp(20), fill); fill.clearShadowLayer()
        fill.color = 0x1FFFFFFF
        c.drawRoundRect(st, dp(15), dp(15), fill); c.drawRoundRect(del, dp(15), dp(15), fill)
        // Style: the mark's color in a 16 px dot with a 2 px white ring
        val dx = st.left + dp(6 + 8); val dy = st.centerY()
        fill.color = pk.color; c.drawCircle(dx, dy, dp(8), fill)
        stroke.color = 0xFFFFFFFF.toInt(); stroke.strokeWidth = dp(2); c.drawCircle(dx, dy, dp(7), stroke)
        text.typeface = semibold; text.textSize = dp(12); text.color = 0xFFFFFFFF.toInt()
        c.drawText("Style", st.left + dp(6 + 16 + 6), baseline(st.centerY()), text)
        icon(c, listOf(icTrash), del.left + dp(8), del.centerY() - dp(7), 2.4f, 0xFFFFFFFF.toInt(), size = 14f, round = false)
        c.drawText("Delete", del.left + dp(8 + 14 + 4), baseline(del.centerY()), text)
    }

    private fun drawToast(c: Canvas) {
        val now = SystemClock.uptimeMillis()
        // opacity fades in and out over .2 s; shown for 1.4 s
        val a = when {
            toastText.isEmpty() -> 0f
            now < toastUntil -> ((now - toastShownAt) / 200f).coerceIn(0f, 1f)
            else -> (1f - (now - toastUntil) / 200f).coerceIn(0f, 1f)
        }
        if (a <= 0f) return
        text.typeface = semibold; text.textSize = dp(13)
        val lines = toastText.split("\n")
        val tw = lines.maxOf { text.measureText(it) }
        val lh = dp(13 * 1.5f)
        val h = lh * lines.size + dp(16)
        val r = RectF(W / 2 - tw / 2 - dp(14), 0.44f * H, W / 2 + tw / 2 + dp(14), 0.44f * H + h)
        fill.color = 0xFF16191C.toInt(); fill.alpha = (a * 255).roundToInt()
        c.drawRoundRect(r, dp(18), dp(18), fill); fill.alpha = 255
        text.color = 0xFFFFFFFF.toInt(); text.alpha = (a * 255).roundToInt()
        lines.forEachIndexed { i, l -> c.drawText(l, r.left + dp(14), baseline(r.top + dp(8) + lh * (i + 0.5f)), text) }
        text.alpha = 255
        if (now < toastUntil + 200) postInvalidateOnAnimation()
    }

    private fun drawSheet(c: Canvas) {
        val s = sheetLayout() ?: return
        val t = editor.sheetTarget ?: return
        val ty = Markup.ty(t)
        fill.color = 0xFFFFFFFF.toInt(); shadow(fill, 24f, 6f, 0x55000000)
        c.drawRoundRect(s.box, dp(22), dp(22), fill); fill.clearShadowLayer()
        fill.color = 0x33000000; c.drawRoundRect(s.grab, dp(2), dp(2), fill)
        text.typeface = semibold; text.textSize = dp(13); text.color = 0xFF222222.toInt()
        c.drawText(editor.sheetLabel(), s.head.left, baseline(s.head.centerY()), text)
        fill.color = 0xFFEEF1F4.toInt(); c.drawCircle(s.close.centerX(), s.close.centerY(), dp(16), fill)
        cross(c, s.close.centerX(), s.close.centerY(), dp(15), 0xFF222222.toInt())
        // Pens row: #fbfbfb, 100 px, 1 px bottom line; the chosen pen stands 14 px higher.
        c.save(); c.clipRect(s.pens)
        fill.color = 0xFFFBFBFB.toInt(); c.drawRect(s.pens, fill)
        for ((id, b) in s.penButtons) PenArt.draw(c, id, b)
        drawPreview(c, s, t, ty)
        c.restore()
        fill.color = 0x11000000; c.drawRect(s.pens.left, s.pens.bottom, s.pens.right, s.pens.bottom + dp(1), fill)
        // Size: − slider number +
        centeredText(c, "−", s.minus.centerX(), s.minus.centerY(), medium, dp(22), 0xFF222222.toInt())
        centeredText(c, "+", s.plus.centerX(), s.plus.centerY(), medium, dp(22), 0xFF222222.toInt())
        drawSlider(c, s.track, Markup.zOf(t.w))
        fill.color = 0xFFEEF1F4.toInt(); c.drawRoundRect(s.out, dp(12), dp(12), fill)
        centeredText(c, Markup.zOf(t.w).toString(), s.out.centerX(), s.out.centerY(), semibold, dp(14), 0xFF222222.toInt())
        if (ty == "eraser") {
            text.typeface = regular; text.textSize = dp(13); text.color = 0xFF555555.toInt()
            val msg = "Swipe over a mark to erase the whole mark."
            c.drawText(msg, s.box.centerX() - text.measureText(msg) / 2, baseline(s.hintY + dp(9.75f)), text)
            return
        }
        for ((col, b) in s.colors) {
            fill.color = col; c.drawCircle(b.centerX(), b.centerY(), dp(14), fill)
            stroke.color = 0x33000000; stroke.strokeWidth = dp(1); c.drawCircle(b.centerX(), b.centerY(), dp(13.5), stroke)
            if (t.color == col) {
                val ck = if (col in Markup.LIGHT_INKS) 0xFF16191C.toInt() else 0xFFFFFFFF.toInt()
                icon(c, listOf(icCheck), b.centerX() - dp(8), b.centerY() - dp(8), 2.6f, ck, size = 16f, view = 16f, round = false)
            }
        }
    }

    /**
     * Chrome's range input with accent-color #2b7bd6, as measured in the demo render: an 8 px track
     * (#efefef with a thin gray edge), blue to the left of a 15 px blue thumb.
     */
    private fun drawSlider(c: Canvas, track: RectF, z: Int) {
        val r = dp(7.5f); val cy = track.centerY()
        val x = track.left + r + (track.width() - 2 * r) * (z - 1) / 99f
        val th = dp(8)
        val bar = RectF(track.left, cy - th / 2, track.right, cy + th / 2)
        fill.color = 0xFFEFEFEF.toInt(); c.drawRoundRect(bar, th / 2, th / 2, fill)
        stroke.color = 0xFFB8B8B8.toInt(); stroke.strokeWidth = dp(0.4f)
        c.drawRoundRect(bar, th / 2, th / 2, stroke)
        fill.color = 0xFF2B7BD6.toInt(); c.drawRoundRect(bar.left, bar.top, x, bar.bottom, th / 2, th / 2, fill)
        c.drawCircle(x, cy, r, fill)
    }

    /** The live scribble out of the chosen pen's tip, at its true size, color and look. */
    private fun drawPreview(c: Canvas, s: SheetLayout, t: Style, ty: String) {
        val b = s.penButtons.firstOrNull { it.first == ty }?.second ?: return
        val (tx, tyy) = PenArt.tip(ty)
        val x = b.left + b.width() * tx; val y = b.top + b.height() * tyy
        val lw = (t.w * editor.w * Markup.widthFactor(ty)).toFloat()
        if (ty == "eraser") {
            val r = (t.w * editor.w * 1.5).toFloat() + dp(6)
            val ry = y - s.pens.top
            dashedCircle(c, x + r + dp(6), s.pens.top + max(r + dp(2), ry - r), r, dp(2), dp(4), dp(3))
            return
        }
        // the demo's path: M x y c6 -14 20 -18 22 -8 s-8 12 2 12 18 -18 26 -16
        val p = Path().apply {
            moveTo(x, y)
            cubicTo(x + dp(6), y - dp(14), x + dp(20), y - dp(18), x + dp(22), y - dp(8))
            cubicTo(x + dp(24), y + dp(2), x + dp(14), y + dp(4), x + dp(24), y + dp(4))
            cubicTo(x + dp(34), y + dp(4), x + dp(42), y - dp(14), x + dp(50), y - dp(12))
        }
        stroke.color = t.color; stroke.strokeWidth = lw
        stroke.strokeCap = if (ty == "highlighter") Paint.Cap.SQUARE else Paint.Cap.ROUND
        stroke.strokeJoin = Paint.Join.ROUND
        if (ty == "highlighter") stroke.alpha = (0.45f * 255).roundToInt()
        if (t.color == Markup.WHITE) stroke.setShadowLayer(dp(1), 0f, 0f, 0x99000000.toInt())
        c.drawPath(p, stroke)
        stroke.clearShadowLayer(); stroke.alpha = 255; stroke.strokeCap = Paint.Cap.BUTT; stroke.strokeJoin = Paint.Join.MITER
    }

    private fun baseline(cy: Float): Float { val fm = text.fontMetrics; return cy - (fm.ascent + fm.descent) / 2 }

    private fun centeredText(c: Canvas, s: String, cx: Float, cy: Float, tf: Typeface, size: Float, color: Int) {
        text.typeface = tf; text.textSize = size; text.color = color
        c.drawText(s, cx - text.measureText(s) / 2, baseline(cy), text)
    }

    // =====================================================================================
    // Touches
    // =====================================================================================

    private enum class Target { NONE, CANVAS, SHEET_BUTTON, SHEET_SLIDER, SHEET_GRAB, SHEET_OTHER, CHIP, BAR, X, WHOLE_SHOT, PINCH }
    private var target = Target.NONE
    private var pressedId: String? = null
    private var grabY = 0f

    private fun pt(e: MotionEvent, i: Int = 0): Pt { val b = box(); return Pt(((e.getX(i) - b.left) / b.width()).toDouble(), ((e.getY(i) - b.top) / b.height()).toDouble()) }

    /** The finger or pen that's drawing. A palm that lands later never moves its line. */
    private var drawId = 0

    private fun canvasMove(e: MotionEvent) {
        val i = e.findPointerIndex(drawId)
        if (i < 0) return
        editor.move(pt(e, i))
        if (editor.stroking) {
            val r = controlRects().mapValues { (_, v) -> doubleArrayOf(v.left.toDouble(), v.top.toDouble(), v.right.toDouble(), v.bottom.toDouble()) }
            hider.stroke(e.getX(i).toDouble(), e.getY(i).toDouble(), r, dp(HideUnder.PAD_DP).toDouble())
        }
    }

    private fun canvasUp() { warnedBox = null; editor.up(); hider.lift() }

    @SuppressLint("ClickableViewAccessibility")  // the editor is one drawn surface; buttons are hit-tested here
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> down(e)
            MotionEvent.ACTION_POINTER_DOWN -> pointerDown(e)
            MotionEvent.ACTION_POINTER_UP -> when {
                target == Target.PINCH -> pinchFrom(e, e.actionIndex)
                // the pen lifted while a palm still rests: the stroke is done, and the palm draws nothing
                target == Target.CANVAS && e.getPointerId(e.actionIndex) == drawId -> { canvasUp(); target = Target.NONE }
            }
            MotionEvent.ACTION_MOVE -> when (target) {
                Target.CANVAS -> canvasMove(e)
                Target.PINCH -> pinchMove(e)
                Target.SHEET_SLIDER -> slide(e.x)
                else -> {}
            }
            MotionEvent.ACTION_UP -> { up(e); target = Target.NONE }
            MotionEvent.ACTION_CANCEL -> { if (target == Target.PINCH) pinchEnd(); if (target == Target.CANVAS) canvasUp(); target = Target.NONE }
        }
        return true
    }

    // Pinch: the point between two fingers and their distance, as of the last event.
    private var pinchX = 0f
    private var pinchY = 0f
    private var pinchSpan = 0f

    /**
     * A second finger on the shot starts a pinch. The S Pen never does: a hand resting on the screen
     * while he draws must not zoom. Fingers that started on a button don't either.
     */
    private fun pointerDown(e: MotionEvent) {
        if (target == Target.PINCH) { pinchFrom(e, -1); return }
        if (target != Target.CANVAS || openT < 1f || e.pointerCount < 2) return
        if ((0 until e.pointerCount).any { e.getToolType(it) == MotionEvent.TOOL_TYPE_STYLUS || e.getToolType(it) == MotionEvent.TOOL_TYPE_ERASER }) return
        // Fingers rarely land together: what the first one drew in that moment is taken back.
        editor.interrupt(keep = e.eventTime - e.downTime > PINCH_GRACE_MS)
        hider.lift()
        target = Target.PINCH
        pinchFrom(e, -1)
    }

    /**
     * The second finger made this a pinch of the words box: take back what the first one started here.
     * A finger that landed on the bar or the ✕ beside the box presses nothing: ✕ would lose the shot, and
     * Send would send it. False = the first finger is on a pen sheet or the "Whole shot" pill: no pinch.
     */
    fun givePinchAway(e: MotionEvent): Boolean {
        if (openT < 1f || target !in setOf(Target.CANVAS, Target.NONE, Target.BAR, Target.X, Target.CHIP)) return false
        if (target == Target.CANVAS) {
            editor.interrupt(keep = e.eventTime - e.downTime > PINCH_GRACE_MS)
            hider.lift()
        }
        target = Target.NONE; pressedId = null
        return true
    }

    /** Start measuring from where the fingers are now, leaving out the one lifting ([gone], or -1). */
    private fun pinchFrom(e: MotionEvent, gone: Int) {
        val on = (0 until e.pointerCount).filter { it != gone }.take(2)
        // One finger left: it neither draws nor slides, so lifting out of a pinch leaves no mark.
        if (on.size < 2) { pinchSpan = 0f; return }
        val (a, b) = on
        pinchX = (e.getX(a) + e.getX(b)) / 2; pinchY = (e.getY(a) + e.getY(b)) / 2
        pinchSpan = max(dp(20), hypot(e.getX(a) - e.getX(b), e.getY(a) - e.getY(b)))
    }

    private fun pinchMove(e: MotionEvent) {
        if (pinchSpan == 0f || e.pointerCount < 2) return
        val x = pinchX; val y = pinchY; val span = pinchSpan
        pinchFrom(e, -1)
        editor.pinch(onScreen(x, y), onScreen(pinchX, pinchY), (pinchSpan / span).toDouble())
    }

    private fun pinchEnd() = editor.pinchEnd()

    private fun down(e: MotionEvent) {
        val x = e.x; val y = e.y
        sheetLayout()?.let { s ->
            if (s.box.contains(x, y)) {
                when {
                    s.close.contains(x, y) -> { target = Target.SHEET_BUTTON; pressedId = "sx" }
                    s.minus.contains(x, y) -> { target = Target.SHEET_BUTTON; pressedId = "zm" }
                    s.plus.contains(x, y) -> { target = Target.SHEET_BUTTON; pressedId = "zp" }
                    s.track.contains(x, y) -> { target = Target.SHEET_SLIDER; slide(x) }
                    s.penButtons.any { it.second.contains(x, y) } -> {
                        target = Target.SHEET_BUTTON; pressedId = "p:" + s.penButtons.first { it.second.contains(x, y) }.first
                    }
                    Markup.ty(editor.sheetTarget!!) != "eraser" && s.colors.any { it.second.contains(x, y) } -> {
                        target = Target.SHEET_BUTTON; pressedId = "c:" + s.colors.first { it.second.contains(x, y) }.first
                    }
                    // drag the grab handle (or the title row) down to close
                    s.grab.top - dp(6) <= y && y <= s.head.bottom -> { target = Target.SHEET_GRAB; grabY = y }
                    else -> target = Target.SHEET_OTHER
                }
                return
            }
        }
        chipParts()?.let { (chip, st, del) ->
            if (chip.contains(x, y)) {
                target = Target.CHIP
                pressedId = when { st.contains(x, y) -> "cs"; del.contains(x, y) -> "cd"; else -> null }
                return
            }
        }
        val hid = hidden()
        if (wholeShotRect()?.contains(x, y) == true) { target = Target.WHOLE_SHOT; return }
        // A crop corner tucked under the bar or the ✕ is still grabbable where no button is.
        val onCorner = editor.cornerAt(pt(e)) >= 0
        if ("bar" !in hid && barRect().contains(x, y)) {
            val id = barItems().firstOrNull { it.second.contains(x, y) }?.first
            if (id != null || !onCorner) { target = Target.BAR; pressedId = id; return }
        }
        if ("x" !in hid && xRect().contains(x, y)) { target = Target.X; return }
        target = Target.CANVAS
        drawId = e.getPointerId(0)
        editor.down(pt(e), pen = e.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS)
    }

    private fun up(e: MotionEvent) {
        // anything he does after the "marks are outside" notice makes the next Send check again
        if (!(target == Target.BAR && pressedId == "send")) warnedBox = null
        val x = e.x; val y = e.y
        when (target) {
            Target.CANVAS -> canvasUp()
            Target.PINCH -> pinchEnd()
            Target.WHOLE_SHOT -> if (wholeShotRect()?.contains(x, y) == true) editor.wholeShot()
            Target.SHEET_GRAB -> if (y - grabY > dp(30)) editor.closeSheet()
            Target.SHEET_BUTTON -> {
                val s = sheetLayout() ?: return
                val id = pressedId ?: return
                val hit = when {
                    id == "sx" -> s.close.contains(x, y)
                    id == "zm" -> s.minus.contains(x, y)
                    id == "zp" -> s.plus.contains(x, y)
                    id.startsWith("p:") -> s.penButtons.any { it.first == id.drop(2) && it.second.contains(x, y) }
                    else -> s.colors.any { it.first.toString() == id.drop(2) && it.second.contains(x, y) }
                }
                if (!hit) return
                when {
                    id == "sx" -> editor.closeSheet()
                    id == "zm" -> editor.sizeStep(false)
                    id == "zp" -> editor.sizeStep(true)
                    id.startsWith("p:") -> { val before = Markup.ty(editor.sheetTarget!!); editor.pickPen(id.drop(2)); animatePens(before) }
                    else -> editor.pickColor(id.drop(2).toInt())
                }
            }
            Target.CHIP -> {
                val (_, st, del) = chipParts() ?: return
                when (pressedId) {
                    "cs" -> if (st.contains(x, y)) editor.chipStyle()
                    "cd" -> if (del.contains(x, y)) editor.chipDelete()
                }
            }
            Target.BAR -> {
                val id = pressedId ?: return
                if (barItems().firstOrNull { it.first == id }?.second?.contains(x, y) != true) return
                when (id) {
                    "pen", "arrow" -> editor.toolTap(id)
                    "undo" -> editor.undo()
                    "redo" -> editor.redo()
                    "send" -> sendTapped()
                }
                invalidate()
            }
            Target.X -> if (xRect().contains(x, y)) onDiscard()
            else -> {}
        }
    }

    private fun slide(x: Float) {
        val s = sheetLayout() ?: return
        val r = dp(7.5f)
        val f = ((x - s.track.left - r) / (s.track.width() - 2 * r)).coerceIn(0f, 1f)
        val z = (1 + f * 99).roundToInt()
        if (z != Markup.zOf(editor.sheetTarget!!.w)) editor.sizeSet(z)
    }

    /** The chosen pen stands up (translateY 14 -> 0) over .15 s, the old one sinks back. */
    private fun animatePens(before: String) {
        val after = editor.sheetTarget?.let { Markup.ty(it) } ?: return
        if (after == before) return
        val t0 = SystemClock.uptimeMillis()
        val tick = object : Runnable {
            override fun run() {
                val f = ((SystemClock.uptimeMillis() - t0) / 150f).coerceIn(0f, 1f)
                penRaise[before] = 1 - f; penRaise[after] = f
                invalidate()
                if (f < 1f) postOnAnimation(this) else penRaise.clear()
            }
        }
        tick.run()
    }

    // =====================================================================================

    private fun showToast(t: String, ms: Long = 1400) {
        toastText = t; toastShownAt = SystemClock.uptimeMillis(); toastUntil = toastShownAt + ms
        invalidate()
    }

    /** For screenshots of the editor: show a toast fully faded in. */
    fun toastForShots(t: String) { toastText = t; toastShownAt = -1000; toastUntil = Long.MAX_VALUE / 2; invalidate() }

    private fun buzz(ms: Int) {
        runCatching {
            val v = (context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
            v.vibrate(VibrationEffect.createOneShot(ms.toLong(), VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }

    /** Show the ring at p for a screenshot, grown to [progress] and pinned there. */
    fun ringForShots(p: Pt, progress: Float) { ringAt = p; ringProgressForShots = progress; invalidate() }

    override fun onDetachedFromWindow() { handler.removeCallbacksAndMessages(null); openAnim?.cancel(); super.onDetachedFromWindow() }

    companion object {
        const val WHOLE_SHOT = "Whole shot"
        fun leftOut(n: Int) = (if (n == 1) "1 mark is outside the corners." else "$n marks are outside the corners.") +
            "\nTap Send again to leave ${if (n == 1) "it" else "them"} out."
        /** A second finger within this long of the first is a pinch from the start. */
        const val PINCH_GRACE_MS = 400L

        /**
         * The picture Send uploads: [cut] of the full-size [src] with the marks on it, looking as it did
         * inside the corners. [unit] = the picture's pixels per CSS px at the zoom it is sent at, and [inkW]
         * = the picture's pixels for a line width of 1. A small zoomed-in part is drawn [scale] times bigger,
         * so the marks stay as crisp as they look on the screen.
         */
        fun sentPicture(src: Bitmap, objs: List<Mark>, cut: Rect, inkW: Float, unit: Float, scale: Float): Bitmap {
            val out = Bitmap.createBitmap((cut.width() * scale).roundToInt(), (cut.height() * scale).roundToInt(), Bitmap.Config.ARGB_8888)
            val c = Canvas(out)
            c.scale(scale, scale)
            c.translate(-cut.left.toFloat(), -cut.top.toFloat())
            c.drawBitmap(src, 0f, 0f, Paint(Paint.FILTER_BITMAP_FLAG))
            for (o in objs) drawMark(c, o, src.width.toFloat(), src.height.toFloat(), inkW, unit)
            return out
        }

        /** How much bigger a zoomed view is drawn: up to the size the upload keeps, never smaller. */
        fun sentScale(cut: Rect) = max(1f, ClaudeBubble.LONG_SIDE.toFloat() / max(cut.width(), cut.height()))

        private val markFill = Paint(Paint.ANTI_ALIAS_FLAG)

        /**
         * Draw one mark on a shot W x H pixels big (the demo's drawObj). Line widths are fractions of [inkW],
         * the shot's width at 1x, so zooming in never makes them thicker. [unit] = pixels per CSS px: the screen
         * density in the editor, or the screenshot's own scale when Send flattens the marks.
         */
        fun drawMark(c: Canvas, o: Mark, w: Float, h: Float, inkW: Float, unit: Float) {
            val ty = Markup.ty(o)
            val lw = (o.w * inkW * Markup.widthFactor(ty)).toFloat()
            val pts = Markup.poly(o)
            val path = Path()
            pts.forEachIndexed { i, p -> val x = p.x.toFloat() * w; val y = p.y.toFloat() * h; if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
            if (o.kind == "arrow") {
                val a = pts[0]; val b = pts[1]
                val hd = Markup.arrowHead(a.x * w, a.y * h, b.x * w, b.y * h, lw.toDouble(), unit.toDouble())
                path.moveTo(hd[0].toFloat(), hd[1].toFloat()); path.lineTo(b.x.toFloat() * w, b.y.toFloat() * h)
                path.lineTo(hd[2].toFloat(), hd[3].toFloat())
            }
            val p = markFill
            p.reset(); p.isAntiAlias = true; p.style = Paint.Style.STROKE
            p.color = o.color; p.strokeWidth = lw; p.strokeJoin = Paint.Join.ROUND; p.strokeCap = Paint.Cap.ROUND
            // White ink gets a faint dark halo so it shows on white screens (shadowBlur 3).
            if (o.color == Markup.WHITE) p.setShadowLayer(1.7f * unit / 2.625f, 0f, 0f, 0x88000000.toInt())
            if (ty == "highlighter") { p.alpha = (Markup.HIGHLIGHTER_ALPHA * 255).roundToInt(); p.strokeCap = Paint.Cap.SQUARE }
            c.drawPath(path, p)
        }
    }
}
