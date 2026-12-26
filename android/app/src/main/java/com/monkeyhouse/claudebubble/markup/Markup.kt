package com.monkeyhouse.claudebubble.markup

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/*
 * The markup editor's brain: the marks, undo/redo, picking, the hold timers and shape snapping.
 *
 * This is a line-for-line port of the approved web demo (the design demo, the binding spec).
 * Every number here comes from that file. It has no Android imports on purpose, so the unit tests
 * can run it on the server with a fake clock (MarkupTest.kt).
 *
 * Units, the one translation from the demo:
 *  - Marks are stored as 0..1 fractions of the screenshot, exactly like the demo.
 *  - W and H are the editor's size in pixels.
 *  - Every fixed size the demo gives in CSS px (hit radius 12, "moved" 8, "still" 2, hook 6, ...)
 *    is multiplied by [dp] (pixels per dp). On a phone, 1 CSS px in Chrome is 1 dp, so the editor
 *    feels the same under the finger as the demo did.
 */

/** A point as a 0..1 fraction of the screenshot. */
data class Pt(val x: Double, val y: Double)

/** A rectangle as 0..1 fractions of the screenshot (the crop, or the whole picture). */
data class Box(val l: Double, val t: Double, val r: Double, val b: Double) {
    fun contains(p: Pt) = p.x >= l && p.x <= r && p.y >= t && p.y <= b
    fun clamp(p: Pt) = Pt(min(r, max(l, p.x)), min(b, max(t, p.y)))
    /** The part both boxes share, or null when they don't meet. */
    fun meet(o: Box) = Box(max(l, o.l), max(t, o.t), min(r, o.r), min(b, o.b)).takeIf { it.r > it.l && it.b > it.t }
    /** The corners in the demo's order: 0 top left, 1 top right, 2 bottom right, 3 bottom left. */
    fun corner(i: Int) = when (i) { 0 -> Pt(l, t); 1 -> Pt(r, t); 2 -> Pt(r, b); else -> Pt(l, b) }

    companion object {
        val WHOLE = Box(0.0, 0.0, 1.0, 1.0)
    }
}

/**
 * The crop's numbers (the design demo): a corner grabs within 26 dp, each side keeps at least
 * 15% of the picture, and Send cuts the crop out of the full-size picture.
 */
object Crop {
    const val HIT_DP = 26.0
    const val MIN = 0.15

    /**
     * Drag corner [i] of [crop] to [p], the demo's pointermove: the finger is clamped to the picture
     * ([bounds]), and the opposite sides stay at least [MIN] of the picture away. While zoomed in, the
     * picture may end before its place at 1x does: the finger then stops at [reach].
     */
    fun drag(crop: Box, i: Int, p: Pt, bounds: Box, reach: Box = bounds): Box {
        val q = reach.clamp(p)
        val mx = MIN * (bounds.r - bounds.l); val my = MIN * (bounds.b - bounds.t)
        var (l, t, r, b) = listOf(crop.l, crop.t, crop.r, crop.b)
        if (i == 0 || i == 3) l = min(q.x, r - mx) else r = max(q.x, l + mx)
        if (i < 2) t = min(q.y, b - my) else b = max(q.y, t + my)
        return Box(l, t, r, b)
    }

    /**
     * The crop in the full-size picture's pixels, [left, top, right, bottom]: what Send cuts out, at
     * the picture's own resolution (the upload shrinks it to 1568 on the long side only if bigger).
     */
    fun pixels(crop: Box, width: Int, height: Int): IntArray {
        val l = Math.round(crop.l * width).toInt().coerceIn(0, width - 1)
        val t = Math.round(crop.t * height).toInt().coerceIn(0, height - 1)
        val r = Math.round(crop.r * width).toInt().coerceIn(l + 1, width)
        val b = Math.round(crop.b * height).toInt().coerceIn(t + 1, height)
        return intArrayOf(l, t, r, b)
    }

    /**
     * Where the shot sits once the editor has opened: the screen's shape, shrunk to stay [insetPx]
     * from the nearest screen edge, centered ([x, y, w, h] in pixels).
     */
    fun inset(w: Double, h: Double, insetPx: Double): DoubleArray {
        val s = min((w - 2 * insetPx) / w, (h - 2 * insetPx) / h)
        return doubleArrayOf((w - w * s) / 2, (h - h * s) / 2, w * s, h * s)
    }
}

/**
 * Zoom (docs/zoom/index.html, 0.6.14): only the picture moves; the crop corners stay where they are on
 * the screen. Two kinds of fractions, both of the box the whole shot fills at 1x: "on the shot" (how
 * marks are kept) and "on the screen" (where the corners are). At 1x they are the same.
 * [x], [y] = the picture's top left on the screen, [z] = how many times bigger it is.
 */
data class Zoom(val x: Double = 0.0, val y: Double = 0.0, val z: Double = 1.0) {
    val zoomed get() = z > 1.0

    fun toShot(p: Pt) = Pt((p.x - x) / z, (p.y - y) / z)
    fun toScreen(p: Pt) = Pt(x + p.x * z, y + p.y * z)
    fun toShot(b: Box) = Box((b.l - x) / z, (b.t - y) / z, (b.r - x) / z, (b.b - y) / z)
    fun toScreen(b: Box) = Box(x + b.l * z, y + b.t * z, x + b.r * z, y + b.b * z)

    /** The point between the fingers went from [from] to [to] (on the screen) and their distance grew [k] times. */
    fun pinch(from: Pt, to: Pt, k: Double): Zoom {
        val nz = (z * k).coerceIn(1.0, MAX)
        return Zoom(to.x - (from.x - x) * nz / z, to.y - (from.y - y) * nz / z, nz)
    }

    /** Slid back as far as it takes for the [picture] (on the shot) to fill the corners, [frame] (on the screen). */
    fun cover(frame: Box, picture: Box) = Zoom(
        min(frame.l - picture.l * z, max(frame.r - picture.r * z, x)),
        min(frame.t - picture.t * z, max(frame.b - picture.b * z, y)), z)

    companion object {
        const val MAX = 6.0
        /** Closer to 1x than this when the fingers lift: back to exactly 1x, so a pinch by accident never cuts what Send sends. */
        const val SNAP = 1.15
        val NONE = Zoom()
    }
}

/**
 * Crop spec 5: while a stroke passes within 16 dp of a floating control (the bar, the words box, the
 * ✕, the mic), that control fades out and ignores touches; all of them come back 0.7 s after the
 * finger lifts. A new stroke within that 0.7 s keeps them hidden, as the demo's clearTimeout does.
 */
class HideUnder(private val clock: Clock, private val changed: () -> Unit) {
    companion object {
        const val PAD_DP = 16.0
        const val BACK_MS = 700L

        /** True when (x, y) is within [pad] of rectangle [r] = [left, top, right, bottom]. */
        fun near(x: Double, y: Double, r: DoubleArray, pad: Double) =
            x > r[0] - pad && x < r[2] + pad && y > r[1] - pad && y < r[3] + pad
    }

    var hidden: Set<String> = emptySet()
        private set
    private var back: Any? = null

    /** The finger, mid-stroke, is at (x, y) in pixels; [controls] are the visible controls' rectangles. */
    fun stroke(x: Double, y: Double, controls: Map<String, DoubleArray>, pad: Double) {
        clock.cancel(back); back = null
        val under = controls.filter { (_, r) -> near(x, y, r, pad) }.keys
        if (!hidden.containsAll(under)) { hidden = hidden + under; changed() }
    }

    /** The finger lifted: everything comes back after [BACK_MS]. */
    fun lift() {
        clock.cancel(back); back = null
        if (hidden.isEmpty()) return
        back = clock.post(BACK_MS) { back = null; hidden = emptySet(); changed() }
    }
}

/** What the sheet edits: either a tool's ink (the next strokes) or one picked mark. */
interface Style {
    var type: String   // "pen", "highlighter" or "eraser"
    var color: Int     // ARGB
    var w: Double      // stroke width as a fraction of the shot's width on the screen at 1x, at any zoom
}

class Ink(override var type: String, override var color: Int, override var w: Double) : Style

/**
 * One mark. kind is "pen" (a free stroke, [pts]), "line", "arrow", "ring" or "rect" (both ends in
 * [a] and [b]). [n] is its place in drawing order (the sheet calls it "Mark ①").
 */
class Mark(
    var kind: String,
    var pts: MutableList<Pt>? = null,
    var a: Pt? = null,
    var b: Pt? = null,
    override var color: Int,
    override var w: Double,
    override var type: String = "pen",
    var n: Int = 0,
) : Style {
    fun copy() = Mark(kind, pts?.toMutableList(), a, b, color, w, type, n)
}

object Markup {
    const val THIN = 0.009
    const val BLUE = 0xFF2B7BD6.toInt()
    const val WHITE = 0xFFFFFFFF.toInt()

    /** The nine ink colors, in the demo's order. */
    val INKS = listOf(
        "Red" to 0xFFE5383B.toInt(), "Yellow" to 0xFFF5D000.toInt(), "Teal" to 0xFF2AD4C0.toInt(),
        "Sky" to 0xFF4AA3F0.toInt(), "Blue" to BLUE, "Purple" to 0xFF8B3CF0.toInt(),
        "Orange" to 0xFFD97757.toInt(), "Black" to 0xFF16191C.toInt(), "White" to WHITE,
    )
    /** Light colors get a dark check mark; the rest get a white one. */
    val LIGHT_INKS = setOf(WHITE, 0xFFF5D000.toInt(), 0xFF2AD4C0.toInt())

    val NAMES = mapOf("pen" to "Scribble", "arrow" to "Arrow", "ring" to "Circle", "rect" to "Box", "line" to "Line")

    /** Size 1..100 on the slider <-> stroke width as a fraction of the screen width. */
    fun wOf(z: Int) = 0.003 + z / 100.0 * 0.04
    fun zOf(w: Double) = max(1, Math.round((w - 0.003) / 0.04 * 100).toInt())

    /** The pen a style draws with. Anything unknown draws like the plain pen. */
    fun ty(o: Style) = when (o.type) {
        "highlighter", "hl" -> "highlighter"
        "eraser" -> "eraser"
        else -> "pen"
    }

    /** Line width multiplier per pen: the highlighter is 2.5x as wide. */
    fun widthFactor(ty: String) = if (ty == "highlighter") 2.5 else 1.0

    const val HIGHLIGHTER_ALPHA = 0.38

    /** The mark's outline as points (0..1). A ring is 49 points around its oval. */
    fun poly(o: Mark): List<Pt> {
        when (o.kind) {
            "pen" -> return o.pts!!
            "arrow", "line" -> return listOf(o.a!!, o.b!!)
            "rect" -> {
                val (x0, y0) = o.a!!; val (x1, y1) = o.b!!
                return listOf(Pt(x0, y0), Pt(x1, y0), Pt(x1, y1), Pt(x0, y1), Pt(x0, y0))
            }
        }
        val a = o.a!!; val b = o.b!!
        val cx = (a.x + b.x) / 2; val cy = (a.y + b.y) / 2
        val rx = abs(b.x - a.x) / 2; val ry = abs(b.y - a.y) / 2
        return (0..48).map { i -> val t = i / 48.0 * Math.PI * 2; Pt(cx + rx * cos(t), cy + ry * sin(t)) }
    }

    /** [x0, y0, x1, y1] in 0..1. */
    fun bbox(o: Mark): DoubleArray {
        var x0 = 9.0; var y0 = 9.0; var x1 = -9.0; var y1 = -9.0
        for ((x, y) in poly(o)) { x0 = min(x0, x); y0 = min(y0, y); x1 = max(x1, x); y1 = max(y1, y) }
        return doubleArrayOf(x0, y0, x1, y1)
    }

    /** The two short strokes of an arrow head at b, in pixels: L = max(12 px, 4 line widths), ±0.5 rad. */
    fun arrowHead(ax: Double, ay: Double, bx: Double, by: Double, lw: Double, dp: Double): DoubleArray {
        val an = atan2(by - ay, bx - ax)
        val l = max(12 * dp, lw * 4)
        return doubleArrayOf(
            bx - l * cos(an - 0.5), by - l * sin(an - 0.5),
            bx - l * cos(an + 0.5), by - l * sin(an + 0.5),
        )
    }
}

/** Timers, so the tests can run the hold logic with a fake clock. */
interface Clock {
    fun post(delayMs: Long, r: () -> Unit): Any
    fun cancel(token: Any?)
}

/** What the editor asks the screen to show. */
interface EditorUi {
    fun changed()
    fun say(text: String)
    fun vibrate(ms: Int)
    /** Show the growing dashed ring at p, growing over durationMs. */
    fun ring(p: Pt, durationMs: Long)
    fun ringOff()
}

/**
 * The editor: the marks plus the demo's pointer logic (down / move / up), the bar, the pick card and
 * the pen sheet. The Android view draws what this holds and feeds it touches.
 */
class Editor(private val clock: Clock, private val ui: EditorUi) {
    /** The size of the whole shot on the screen at 1x, in pixels. Ink widths are fractions of [w] at any zoom. */
    var w = 1.0
    var h = 1.0
    var dp = 1.0
    /** How far the picture is zoomed in, and where it has slid to. */
    var zoom = Zoom.NONE
        private set
    // The size of the whole shot on the screen now: distances between points on it are measured with these.
    private val pw get() = w * zoom.z
    private val ph get() = h * zoom.z
    /** A height on the shot (0..1) as a height on the screen (0..1). The same thing at 1x. */
    var onScreenY: (Double) -> Double = { it }
    /** The one hold time (the bubble, picking a mark, snapping a shape). Settings, default 300 ms. */
    var holdMs = 300L

    var objs = mutableListOf<Mark>()
        private set
    private var nextN = 1

    /**
     * The whole picture as fractions of the shot: all of it for a screenshot, just the photo for a
     * photo (the black frame around it is only for the editor). The crop never leaves it.
     */
    var bounds = Box.WHOLE
        set(v) { field = v; frame = v; zoom = Zoom.NONE }
    /** The four corners on the screen, as fractions of the box the shot fills at 1x. Zooming never moves them. */
    var frame = Box.WHOLE
        private set
    /** What is inside the corners, on the shot: what Send sends. Drawing happens only inside it. */
    val crop get() = zoom.toShot(frame)
    val cropped get() = frame != bounds

    private class Snap(val marks: List<Mark>, val n: Int, val frame: Box, val zoom: Zoom)
    private val undoS = ArrayList<Snap>()
    private val redoS = ArrayList<Snap>()
    val canUndo get() = undoS.isNotEmpty()
    val canRedo get() = redoS.isNotEmpty()

    var tool = "pen"
        private set
    var picked: Mark? = null
        private set
    val ink = mapOf(
        "pen" to Ink("pen", Markup.BLUE, Markup.THIN),
        "arrow" to Ink("pen", Markup.BLUE, Markup.THIN),
    )
    /** Each pen keeps its own size: switching pens brings back the size last set on that pen. */
    val sizes = mutableMapOf("pen" to Markup.THIN, "highlighter" to Markup.wOf(40), "eraser" to Markup.wOf(25))

    // The sheet ------------------------------------------------------------------------------
    var sheetTarget: Style? = null
        private set
    private var pushed = false
    val sheetOpen get() = sheetTarget != null
    /** True when the sheet sits at the top (styling a mark in the lower half of the screen). */
    var sheetAtTop = false
        private set

    /** The dashed eraser circle under the finger while erasing (center, radius in px). */
    var eraserAt: Pair<Pt, Double>? = null
        private set

    fun add(o: Mark): Mark { o.n = nextN++; objs.add(o); return o }

    // Undo -----------------------------------------------------------------------------------
    private fun snap() = Snap(objs.map { it.copy() }, nextN, frame, zoom)
    /** What Redo held before the last push, so an interrupted stroke leaves no trace. */
    private var redoBefore: List<Snap> = emptyList()
    private fun push() { undoS.add(snap()); redoBefore = redoS.toList(); redoS.clear() }
    private fun restore(s: Snap) {
        objs = s.marks.map { it.copy() }.toMutableList(); nextN = s.n; picked = null
        // The zoom goes back only together with the corners, so undoing a mark never moves the picture.
        if (s.frame != frame) { frame = s.frame; zoom = s.zoom }
        ui.changed()
    }

    /** "Whole shot": the corners and the zoom back at once. The bar's Undo brings a crop back. */
    fun wholeShot() {
        if (cropped) push()
        frame = bounds; zoom = Zoom.NONE; ui.changed()
    }

    /** Two fingers, on the screen (fractions of the 1x box): only the picture moves. */
    fun pinch(from: Pt, to: Pt, k: Double) { zoom = zoom.pinch(from, to, k).cover(frame, bounds); ui.changed() }

    /** The fingers lifted. */
    fun pinchEnd() { if (zoom.z < Zoom.SNAP) zoom = Zoom.NONE; ui.changed() }

    /** The crop corner within 26 dp of p, nearest first, or -1. */
    fun cornerAt(p: Pt): Int {
        var best = -1; var bd = Crop.HIT_DP * dp
        for (i in 0..3) {
            val c = crop.corner(i)
            val dd = hypot((c.x - p.x) * pw, (c.y - p.y) * ph)
            if (dd <= bd) { bd = dd; best = i }
        }
        return best
    }

    /** True while the finger is drawing, erasing or moving a mark (the floating controls step aside). */
    val stroking get() = mode == Mode.DRAW || mode == Mode.ERASE || mode == Mode.MOVE
    fun undo() { if (undoS.isEmpty()) return; redoS.add(snap()); restore(undoS.removeAt(undoS.size - 1)) }
    fun redo() { if (redoS.isEmpty()) return; undoS.add(snap()); restore(redoS.removeAt(redoS.size - 1)) }

    // Geometry in pixels -----------------------------------------------------------------------
    private fun dseg(p: Pt, a: Pt, b: Pt): Double {
        val dx = b.x - a.x; val dy = b.y - a.y; val l = dx * dx + dy * dy
        var t = if (l != 0.0) ((p.x - a.x) * dx + (p.y - a.y) * dy) / l else 0.0
        t = max(0.0, min(1.0, t))
        return hypot((a.x + t * dx - p.x) * pw, (a.y + t * dy - p.y) * ph)
    }

    /** Marks under p, top one first. Hit = within half the stroke width + 12 px of the outline. */
    fun hits(p: Pt): List<Mark> {
        val r = ArrayList<Mark>()
        for (i in objs.indices.reversed()) {
            val o = objs[i]; val pl = Markup.poly(o)
            var d = 1e9
            for (j in 1 until pl.size) d = min(d, dseg(p, pl[j - 1], pl[j]))
            if (pl.size == 1) d = dseg(p, pl[0], pl[0])
            if (d <= o.w * w / 2 + 12 * dp) r.add(o)
        }
        return r
    }

    fun inBox(p: Pt, o: Mark): Boolean {
        val (x0, y0, x1, y1) = Markup.bbox(o).let { listOf(it[0], it[1], it[2], it[3]) }
        val px = 14 * dp / pw; val py = 14 * dp / ph
        return p.x > x0 - px && p.x < x1 + px && p.y > y0 - py && p.y < y1 + py
    }

    /** True once the touch has really moved: 8 dp for a finger, half that for the S Pen, so small letters draw. */
    private fun far(a: Pt, b: Pt) = hypot((a.x - b.x) * pw, (a.y - b.y) * ph) > (if (pen) PEN_SLOP_DP else SLOP_DP) * dp

    // Pointer logic (the demo's pointerdown / pointermove / pointerup) ---------------------------
    private enum class Mode { NONE, MAYBE, MOVEWAIT, MOVE, PICKED, ERASE, DRAW, CROPWAIT, CROP }
    private var mode = Mode.NONE
    private var start = Pt(0.0, 0.0)
    private var last = start
    private var cur = start
    private var still: Pt? = null
    private var timer: Any? = null
    private var snapA: Any? = null
    private var snapB: Any? = null
    private var hitList: List<Mark> = emptyList()
    private var pend: Mark? = null
    private var corner = -1
    /** The mark that was picked before this touch (its number), for a touch that turns into a pinch. */
    private var pickedBefore: Int? = null

    // Writing: small strokes in quick succession. hold circles kept coming off the stylus
    // while he wrote next to other marks. A hold right after a letter takes HOLD_EXTRA_MS longer.
    private var writing = false
    private var writingEnds: Any? = null
    private var ringTimer: Any? = null
    /** This touch is the S Pen. */
    private var pen = false

    private fun disarm() { clock.cancel(timer); clock.cancel(ringTimer) }

    /** How long this touch must rest to pick a mark or snap a shape. */
    private val restMs get() = holdMs + if (writing) HOLD_EXTRA_MS else 0L
    /** The ring grows only over the last part of the hold, so a quick touch never flashes it. */
    private val ringMs get() = max(100L, holdMs - 150)

    /** A stroke just ended: a small one means he may be writing, for the next [WRITING_MS]. */
    private fun strokeEnded(o: Mark) {
        val b = Markup.bbox(o)
        writing = max((b[2] - b[0]) * pw, (b[3] - b[1]) * ph) <= LETTER_DP * dp
        if (writing) writingEnds = clock.post(WRITING_MS) { writing = false }
    }

    fun down(p: Pt, pen: Boolean = false) {
        clock.cancel(writingEnds)
        this.pen = pen
        if (sheetOpen) closeSheet()  // the same touch closes the sheet and starts drawing
        start = p; last = p; cur = p
        pickedBefore = picked?.n
        // A crop corner comes first (the demo's order); the undo point waits for the first real move.
        corner = cornerAt(p)
        if (corner >= 0) { mode = Mode.CROPWAIT; return }
        // Drawing happens only inside the crop box; a touch on the dimmed part does nothing.
        if (!crop.contains(p)) { mode = Mode.NONE; return }
        val pk = picked
        if (pk != null && inBox(p, pk)) { mode = Mode.MOVEWAIT; hitList = hits(p); armHold(p); return }
        hitList = hits(p); mode = Mode.MAYBE
        if (hitList.isNotEmpty()) armHold(p)
    }

    private fun armHold(p: Pt) {
        disarm()
        ringTimer = clock.post(restMs - ringMs) { if (!far(start, cur)) ui.ring(p, ringMs) }
        timer = clock.post(restMs) {
            ui.ringOff()
            if (far(start, cur)) return@post
            // hold again on the same spot moves the pick to the mark below
            var t = hitList.firstOrNull()
            val pk = picked
            if (pk != null && pk in hitList) { val k = hitList.indexOf(pk); t = hitList[(k + 1) % hitList.size] }
            if (t != null) { picked = t; mode = Mode.PICKED; ui.vibrate(15); ui.changed() }
        }
    }

    fun move(q: Pt) {
        if (mode == Mode.NONE || mode == Mode.PICKED) return
        if (mode == Mode.CROPWAIT || mode == Mode.CROP) {
            // the picture holds still: a corner stops at the whole shot's place at 1x, or where the picture ends
            val reach = zoom.toScreen(bounds).meet(bounds) ?: bounds
            val c = Crop.drag(frame, corner, zoom.toScreen(q), bounds, reach)
            if (c == frame) return
            if (mode == Mode.CROPWAIT) { picked = null; push(); mode = Mode.CROP }
            frame = c; ui.changed(); return
        }
        // a stroke stays inside the crop box, as the demo clamps its points (moving a mark doesn't)
        val p = if (mode == Mode.MOVEWAIT || mode == Mode.MOVE) q else crop.clamp(q)
        cur = p
        if (mode == Mode.MOVEWAIT && far(start, p)) { disarm(); ui.ringOff(); push(); mode = Mode.MOVE }
        if (mode == Mode.MOVE) {
            val pk = picked!!
            val dx = p.x - last.x; val dy = p.y - last.y
            val m = { q: Pt -> Pt(q.x + dx, q.y + dy) }
            if (pk.kind == "pen") pk.pts = pk.pts!!.map(m).toMutableList() else { pk.a = m(pk.a!!); pk.b = m(pk.b!!) }
            last = p; ui.changed(); return
        }
        if (mode == Mode.MAYBE && far(start, p) && tool == "pen" && ink.getValue("pen").type == "eraser") {
            disarm(); ui.ringOff(); picked = null; push(); mode = Mode.ERASE
        }
        if (mode == Mode.ERASE) {
            val r = ink.getValue("pen").w * w * 1.5 + 6 * dp
            val n0 = objs.size
            objs = objs.filter { o ->
                val pl = Markup.poly(o)
                (1 until pl.size).none { j -> dseg(p, pl[j - 1], pl[j]) <= r + o.w * w / 2 }
            }.toMutableList()
            if (objs.size != n0) ui.vibrate(8)
            eraserAt = p to r; ui.changed(); return
        }
        if (mode == Mode.MAYBE && far(start, p)) {
            disarm(); ui.ringOff(); picked = null; push(); mode = Mode.DRAW
            val k = ink.getValue(tool)
            pend = add(
                if (tool == "pen") Mark("pen", pts = mutableListOf(start, p), color = k.color, w = k.w, type = k.type)
                else Mark(tool, a = start, b = p, color = k.color, w = k.w, type = k.type)
            )
        }
        val pd = pend
        if (mode == Mode.DRAW && pd != null && pd.kind != "pen") { pd.b = p; ui.changed() }
        if (mode == Mode.DRAW && pd != null && pd.kind == "pen") {
            pd.pts!!.add(p); ui.changed()
            // any real movement (more than ~2 px since the last still point) restarts the snap wait,
            // so the ring never shows mid-scribble
            val st = still
            if (st == null || hypot((p.x - st.x) * pw, (p.y - st.y) * ph) > 2 * dp) {
                still = p
                clock.cancel(snapA); clock.cancel(snapB); ui.ringOff()
                snapA = clock.post(restMs - ringMs) { ui.ring(p, ringMs) }
                snapB = clock.post(restMs) { snapNow() }
            }
        }
    }

    private fun snapNow() {
        ui.ringOff()
        val pd = pend
        if (mode != Mode.DRAW || pd == null) return
        val sh = shape(pd.pts!!)
        val hd = if (sh == null || sh.kind == "line") head(pd) else false
        if (hd) {
            objs.remove(pd); nextN--; mode = Mode.NONE; ui.vibrate(15); ui.changed(); ui.say("Snapped to arrow"); return
        }
        if (sh == null) { ui.say("Not a shape, kept as drawn"); return }
        pd.kind = sh.kind; pd.a = sh.a; pd.b = sh.b; pd.pts = null
        ui.vibrate(15); mode = Mode.NONE; ui.changed(); ui.say("Snapped to " + Markup.NAMES.getValue(sh.kind).lowercase())
    }

    fun up() {
        disarm(); clock.cancel(snapA); clock.cancel(snapB); still = null; ui.ringOff()
        if (mode == Mode.MAYBE || mode == Mode.MOVEWAIT) {
            if (hitList.isEmpty()) { picked = null; ui.changed() }
            else if (mode == Mode.MAYBE && picked == null && !writing) ui.say("Hold on a mark to pick it")
        }
        val drawn = pend
        if (mode == Mode.DRAW && drawn != null) strokeEnded(drawn)
        else if (writing) writingEnds = clock.post(WRITING_MS) { writing = false }
        if (mode == Mode.ERASE) { eraserAt = null; ui.changed() }
        mode = Mode.NONE; pend = null
    }

    /**
     * A second finger landed, so this touch is a pinch. What the first finger just started is taken
     * back; with [keep] (it had been going for a while) it ends as if the finger had lifted.
     */
    fun interrupt(keep: Boolean) {
        val changed = stroking || mode == Mode.CROP
        if (keep && changed) { up(); return }
        disarm(); clock.cancel(snapA); clock.cancel(snapB); still = null; ui.ringOff()
        mode = Mode.NONE; pend = null; eraserAt = null; writing = false
        if (keep) return
        if (changed) {
            val redo = redoBefore
            restore(undoS.removeAt(undoS.size - 1))
            redoS.clear(); redoS.addAll(redo)
        }
        picked = objs.firstOrNull { it.n == pickedBefore }
        ui.changed()
    }

    // Shape snapping (the demo's shape() and head()) --------------------------------------------

    /** The guess for a held stroke: a line, an arrow, a box or an oval. Null = "not a shape". */
    fun shape(pts: List<Pt>): Mark? {
        val q = pts.map { doubleArrayOf(it.x * pw, it.y * ph) }
        if (q.size < 6) return null
        val d = { a: DoubleArray, b: DoubleArray -> hypot(a[0] - b[0], a[1] - b[1]) }
        var len = 0.0
        for (i in 1 until q.size) len += d(q[i - 1], q[i])
        if (len < 30 * dp) return null
        val u = { p: DoubleArray -> Pt(p[0] / pw, p[1] / ph) }
        if (d(q[0], q[q.size - 1]) > len * 0.22) {
            // open stroke. An arrow is a straight shaft plus a small hook at the point end.
            // The hook can come last (drawn tail first) or first (drawn from the top, like a 7).
            val off = { a: DoubleArray, b: DoubleArray, ps: List<DoubleArray> ->
                ps.maxOf { p -> abs((b[0] - a[0]) * (a[1] - p[1]) - (a[0] - p[0]) * (b[1] - a[1])) / (d(a, b).takeIf { it != 0.0 } ?: 1.0) }
            }
            val tryArrow = fun(ps: List<DoubleArray>): Mark? {  // ps runs tail -> tip -> hook
                var k = 0
                ps.forEachIndexed { i, p -> if (d(ps[0], p) > d(ps[0], ps[k])) k = i }
                val main = d(ps[0], ps[k])
                val hook = ps.subList(k, ps.size)
                var hl = 0.0
                if (hook.size > 1) for (i in 1 until hook.size) hl += d(hook[i - 1], hook[i])
                if (off(ps[0], ps[k], ps.subList(0, k + 1)) > main * 0.12) return null
                if (hl < max(6 * dp, main * 0.035) || hl > main * 0.75) return null
                // the hook must swing out sideways or back toward the tail, not just keep going along the shaft
                val tip = ps[k]; val end = ps[ps.size - 1]
                val side = off(ps[0], tip, listOf(end))
                val back = ((end[0] - tip[0]) * (ps[0][0] - tip[0]) + (end[1] - tip[1]) * (ps[0][1] - tip[1])) /
                    ((d(end, tip) * main).takeIf { it != 0.0 } ?: 1.0)
                if (side < 4 * dp && back < 0.3) return null
                return Mark("arrow", a = u(ps[0]), b = u(tip), color = 0, w = 0.0)
            }
            val straight = off(q[0], q[q.size - 1], q) < d(q[0], q[q.size - 1]) * 0.12
            val ar = tryArrow(q) ?: tryArrow(q.reversed())
            if (ar != null) return ar
            if (!straight) return null
            return Mark("line", a = u(q[0]), b = u(q[q.size - 1]), color = 0, w = 0.0)
        }
        // closed stroke: box or oval, whichever fits closer
        var x0 = 1e9; var y0 = 1e9; var x1 = -1e9; var y1 = -1e9
        for ((x, y) in q.map { it[0] to it[1] }) { x0 = min(x0, x); y0 = min(y0, y); x1 = max(x1, x); y1 = max(y1, y) }
        val cx = (x0 + x1) / 2; val cy = (y0 + y1) / 2
        val rx = ((x1 - x0) / 2).takeIf { it != 0.0 } ?: 1.0
        val ry = ((y1 - y0) / 2).takeIf { it != 0.0 } ?: 1.0
        val sc = min(rx, ry)
        var eR = 0.0; var eE = 0.0
        for ((x, y) in q.map { it[0] to it[1] }) {
            eR += minOf(abs(x - x0), abs(x - x1), abs(y - y0), abs(y - y1))
            val r = hypot((x - cx) / rx, (y - cy) / ry); eE += abs(r - 1) * sc
        }
        eR /= q.size; eE /= q.size
        if (min(eR, eE) > sc * 0.25) return null
        return Mark(if (eR < eE) "rect" else "ring", a = u(doubleArrayOf(x0, y0)), b = u(doubleArrayOf(x1, y1)), color = 0, w = 0.0)
    }

    /** A short caret drawn at the end of the mark before it turns that mark into an arrow. */
    fun head(o: Mark): Boolean {
        val i = objs.indexOf(o)
        val prev = objs.getOrNull(i - 1) ?: return false
        if (prev.kind !in setOf("pen", "line", "arrow")) return false
        val q = o.pts!!.map { doubleArrayOf(it.x * pw, it.y * ph) }
        val d = { a: DoubleArray, b: DoubleArray -> hypot(a[0] - b[0], a[1] - b[1]) }
        val a = q[0]; val b = q[q.size - 1]
        var k = 0; var best = -1.0
        q.forEachIndexed { j, p ->
            val dd = abs((b[0] - a[0]) * (a[1] - p[1]) - (a[0] - p[0]) * (b[1] - a[1])) / (d(a, b).takeIf { it != 0.0 } ?: 1.0)
            if (dd > best) { best = dd; k = j }
        }
        val apex = q[k]
        val pl = if (prev.kind == "pen") prev.pts!! else listOf(prev.a!!, prev.b!!)
        val e0 = doubleArrayOf(pl[0].x * pw, pl[0].y * ph)
        val e1 = doubleArrayOf(pl[pl.size - 1].x * pw, pl[pl.size - 1].y * ph)
        val size = max(d(a, apex), d(b, apex))
        if (size > max(d(e0, e1) * 0.6, 20 * dp)) return false
        val tip: DoubleArray; val tail: DoubleArray
        if (d(apex, e1) <= d(apex, e0)) { tip = e1; tail = e0 } else { tip = e0; tail = e1 }
        if (d(apex, tip) > max(28 * dp, size)) return false
        prev.kind = "arrow"; prev.a = Pt(tail[0] / pw, tail[1] / ph); prev.b = Pt(tip[0] / pw, tip[1] / ph); prev.pts = null
        return true
    }

    // The bar ----------------------------------------------------------------------------------

    /** Tap Pen or Arrow: pick it, or (already picked) open / close its sheet. */
    fun toolTap(t: String) {
        if (tool == t) {
            if (sheetOpen && sheetTarget === ink[t]) closeSheet() else openSheet(ink.getValue(t))
            return
        }
        tool = t; closeSheet()
    }

    // The pick card ----------------------------------------------------------------------------

    fun chipStyle() { picked?.let { openSheet(it) } }

    fun chipDelete() {
        val pk = picked ?: return
        push(); objs.remove(pk); picked = null; closeSheet(); ui.changed()
    }

    /** Tapping elsewhere or Send: no mark picked. */
    fun unpick() { picked = null; ui.changed() }

    // The sheet --------------------------------------------------------------------------------

    fun openSheet(o: Style) {
        sheetTarget = o; pushed = false
        // never cover the mark being styled: a mark low on the screen gets the sheet at the top
        sheetAtTop = o is Mark && Markup.bbox(o).let { onScreenY((it[1] + it[3]) / 2) > 0.45 }
        ui.changed()
    }

    fun closeSheet() { sheetTarget = null; ui.changed() }

    /** Pens the sheet offers: the eraser only for the Pen tool's own ink. */
    fun sheetPens(): List<String> =
        listOf("pen", "highlighter", "eraser").filter { it != "eraser" || sheetTarget === ink["pen"] }

    /** The sheet's title: Pen, Arrow, or Mark ①. */
    fun sheetLabel(): String {
        val o = sheetTarget ?: return ""
        return when {
            o === ink["pen"] -> "Pen"
            o === ink["arrow"] -> "Arrow"
            else -> "Mark " + circled((o as Mark).n)
        }
    }

    /** One restyle of a mark undoes in one step: only its first change pushes an undo point. */
    private fun edit(fn: (Style) -> Unit) {
        val t = sheetTarget ?: return
        if (t is Mark && !pushed) { push(); pushed = true }
        fn(t); ui.changed()
    }

    fun pickPen(p: String) = edit { o -> o.type = p; o.w = sizes[Markup.ty(o)] ?: o.w }
    fun pickColor(c: Int) = edit { o -> o.color = c }
    fun sizeStep(bigger: Boolean) = edit { o ->
        o.w = Markup.wOf(max(1, min(100, Markup.zOf(o.w) + if (bigger) 5 else -5))); sizes[Markup.ty(o)] = o.w
    }
    fun sizeSet(z: Int) = edit { o -> o.w = Markup.wOf(z); sizes[Markup.ty(o)] = o.w }

    /**
     * Zoomed in: the marks not at all inside the corners. Send leaves them out, and they can be off the
     * screen, so he may not know. (At 1x they are on the screen, dimmed, so he sees it.)
     */
    fun marksOutside() = if (!zoom.zoomed) 0 else objs.count { o ->
        val (l, t, r, b) = Markup.bbox(o).toList()
        // a dead straight line has no width of its own, so give every mark half its ink
        val ex = o.w / 2 / zoom.z; val ey = o.w * w / 2 / ph
        Box(l - ex, t - ey, r + ex, b + ey).meet(crop) == null
    }

    companion object {
        const val SLOP_DP = 8.0
        const val PEN_SLOP_DP = 4.0
        /** Strokes up to this big count as writing (his letters are about 45 dp tall). */
        const val LETTER_DP = 80.0
        /** The next stroke of a word starts within this long. */
        const val WRITING_MS = 1000L
        const val HOLD_EXTRA_MS = 400L

        fun circled(n: Int): String {
            val s = "①②③④⑤⑥⑦⑧⑨⑩⑪⑫⑬⑭⑮⑯⑰⑱⑲⑳"
            return if (n in 1..20) s[n - 1].toString() else n.toString()
        }
    }
}
