package com.monkeyhouse.claudebubble.voice

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.BackgroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewOutlineProvider
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import androidx.core.graphics.PathParser
import com.monkeyhouse.claudebubble.ClaudeBubble
import com.monkeyhouse.claudebubble.R
import kotlin.random.Random

/*
 * The mic and the words box on the editor. Voice (0.2.0) put them at the top; the crop spec
 * (the design demo, 0.5.0) floats them small at the bottom, 1 CSS px = 1 dp:
 *   .mic    40 x 40 circle at right 12, bottom 72. Listening: orange #D97757, white stop square, a
 *           3 dp white ring and a 3 dp #16191c55 ring outside it. Off: #16191c, white mic icon, a 3 dp
 *           white ring (shape and rings, never color alone).
 *   .words  left 33%, right 26%, bottom 70, #16191ce6, radius 12, padding 4 9; header 10 semibold at 85%
 *           with the level bars and Clear, and the two newest lines of words. The words' size
 *           is the Text size slider's. While the user fixes the words it sits full width above the keyboard.
 */

/**
 * The height that shows [n] whole lines, the newest ones when there are more. Android leaves the extra line
 * spacing off the last line, so n times the line height would show a slice of the line above.
 */
internal fun TextView.heightOfLines(n: Int): Int {
    val l = layout
    return if (l == null || l.lineCount <= n) lineHeight * n else l.height - l.getLineTop(l.lineCount - n)
}

/** How many pixels of a line are cut off at the top of the box (0 = whole lines only). For tests. */
internal fun TextView.cutAtTop(): Int { val l = layout; return scrollY - l.getLineTop(l.getLineForVertical(scrollY)) }

private fun View.dp(v: Number) = v.toFloat() * resources.displayMetrics.density
private fun font(c: Context, id: Int): Typeface = runCatching { ResourcesCompat.getFont(c, id) }.getOrNull() ?: Typeface.DEFAULT

/** The mic at bottom right. The view is 52 dp so the 6 dp of rings fit around the 40 dp circle. */
class MicButton(context: Context) : View(context) {
    var on = false
        set(v) {
            field = v
            contentDescription = if (v) "Stop talking" else "Talk: turn your words into text"
            invalidate()
        }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val icMicStand = PathParser.createPathFromPathData("M5 11a7 7 0 0 0 14 0M12 18v3")
    private val icMicBody = RectF(9f, 3f, 15f, 14f)

    init {
        on = false
        isClickable = true
        isFocusable = true
    }

    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val r = dp(20)
        val u = dp(20) / 24f  // the 24-unit icons drawn 20 dp wide
        if (on) {
            fill.color = 0x5516191C; c.drawCircle(cx, cy, r + dp(6), fill)
            fill.color = Color.WHITE; c.drawCircle(cx, cy, r + dp(3), fill)
            fill.color = 0xFFD97757.toInt(); c.drawCircle(cx, cy, r, fill)
            // .stop: a 10 x 10 square (rx 2)
            fill.color = Color.WHITE
            c.drawRoundRect(cx - 5 * u, cy - 5 * u, cx + 5 * u, cy + 5 * u, 2 * u, 2 * u, fill)
        } else {
            fill.color = Color.WHITE; c.drawCircle(cx, cy, r + dp(3), fill)
            fill.color = 0xFF16191C.toInt(); c.drawCircle(cx, cy, r, fill)
            c.save(); c.translate(cx - 12 * u, cy - 12 * u); c.scale(u, u)
            stroke.color = Color.WHITE; stroke.strokeWidth = 2.2f
            c.drawRoundRect(icMicBody, 3f, 3f, stroke)
            c.drawPath(icMicStand, stroke)
            c.restore()
        }
    }
}

/** The five level bars: 3 dp wide, 2 dp apart, 12 dp tall box; tall and lively while speech comes in. */
class LevelBars(context: Context) : View(context) {
    var speaking = false
    var level = 0f
    private val heights = FloatArray(5) { 3f }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val tick = object : Runnable {
        override fun run() {
            // As the voice demo, scaled to the small box: 3..12 px while speaking, 2..4 px while quiet,
            // every 90 ms. The real sound level scales it, so the bars also move before the detector is sure.
            for (i in heights.indices) heights[i] = if (speaking || level > 0.25f)
                3f + Random.nextFloat() * 9f * maxOf(level, if (speaking) 0.6f else 0f).coerceAtMost(1f)
            else 2f + Random.nextFloat() * 2f
            invalidate(); postDelayed(this, 90)
        }
    }
    override fun onAttachedToWindow() { super.onAttachedToWindow(); post(tick) }
    override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(dp(5 * 3 + 4 * 2).toInt(), dp(12).toInt())
    override fun onDraw(c: Canvas) {
        for (i in 0 until 5) {
            val x = dp(i * 5); val h = dp(heights[i]); val cy = height / 2f
            c.drawRoundRect(x, cy - h / 2, x + dp(3), cy + h / 2, dp(2), dp(2), fill)
        }
    }
}

/**
 * The words box beside the mic. Tap the words to fix them (a text field and the phone's keyboard,
 * with Done); Clear empties it. It only draws what [Words] says.
 */
// ClickableViewAccessibility: a tap on the words opens the text field; the words carry a label.
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class WordsBox(context: Context, private val words: Words, private val textDp: Int = ClaudeBubble.WORDS_DEFAULT_DP) : LinearLayout(context) {
    companion object {
        /** The small box shows this many lines, the newest ones: about 58 dp tall at the usual words size. */
        const val LINES = 2
        /** Room for a whole sentence about the speech download or the microphone: its start must not be cut off. */
        const val SENTENCE_LINES = 8
        /**
         * Pinching the box: from the small
         * box to this many times its lines. Its width stops at the mic; its height at half the screen.
         */
        const val SIZE_MIN = 1f
        const val SIZE_MAX = 8f
        /** A little more solid while words show, so the shot's own text doesn't compete with them. */
        private const val QUIET = 0xE616191C.toInt()
        private const val WITH_WORDS = 0xF216191C.toInt()
    }

    var onClear: () -> Unit = {}
    var onEditStart: () -> Unit = {}
    var onEditDone: () -> Unit = {}
    var onSettings: () -> Unit = {}

    private val semibold = font(context, R.font.inter_semibold)
    private val regular = font(context, R.font.inter_regular)
    val bars = LevelBars(context)
    private val headText = TextView(context)
    private val button = TextView(context)
    private val body = TextView(context)
    private val field = EditText(context)
    private val ground = GradientDrawable().apply { setColor(QUIET); cornerRadius = dp(12) }
    private fun TextView.sizeDp(v: Float) = setTextSize(TypedValue.COMPLEX_UNIT_DIP, v)

    init {
        orientation = VERTICAL
        setPadding(dp(9).toInt(), dp(4).toInt(), dp(9).toInt(), dp(4).toInt())
        background = ground
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(v: View, o: Outline) = o.setRoundRect(0, 0, v.width, v.height, dp(12))
        }
        // [VoiceLayer] sorts the touches: a tap is the box's, a stroke is the drawing's.
        isClickable = true

        val head = LinearLayout(context).apply {
            orientation = HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = dp(16).toInt()
        }
        head.addView(bars, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(5).toInt() })
        headText.apply { typeface = semibold; sizeDp(10f); setTextColor(0xD9FFFFFF.toInt()); maxLines = 1; includeFontPadding = false }
        head.addView(headText, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
        button.apply {
            typeface = semibold; sizeDp(10f); setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setPadding(dp(7).toInt(), 0, dp(7).toInt(), 0)
            background = GradientDrawable().apply { setColor(0x24FFFFFF); cornerRadius = dp(8) }
            includeFontPadding = false
            minHeight = dp(16).toInt(); height = dp(16).toInt()
            setOnClickListener { when { words.editing -> onEditDone(); words.showSettings -> onSettings(); else -> onClear() } }
        }
        head.addView(button, LayoutParams(LayoutParams.WRAP_CONTENT, dp(16).toInt()))
        addView(head, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        body.apply {
            typeface = regular; sizeDp(textDp.toFloat()); setTextColor(Color.WHITE); setHintTextColor(Color.WHITE)
            setLineSpacing(0f, 1.15f)
            includeFontPadding = false
            // Before each draw Android scrolls a TextView back to its first line, or to its last with this.
            gravity = Gravity.BOTTOM or Gravity.START
            contentDescription = "Your words, tap to fix them"
        }
        body.setOnClickListener { onEditStart() }
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        field.apply {
            typeface = regular; sizeDp(textDp.toFloat()); setTextColor(0xFF111111.toInt())
            setLineSpacing(0f, 1.35f)
            background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(8) }
            setPadding(dp(6).toInt(), dp(6).toInt(), dp(6).toInt(), dp(6).toInt())
            minHeight = dp(70).toInt(); maxHeight = maxOf(dp(104), dp(textDp) * 1.65f * 4 + dp(12)).toInt()
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
            filters = arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(Words.NOTE_MAX))
            contentDescription = "Your words"
            visibility = GONE
        }
        addView(field, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(2).toInt() })
        render()
    }

    internal fun cutForShots() = body.cutAtTop()

    /** How big he pinched it; 1 = the small box. */
    var size = SIZE_MIN
        set(v) { val n = v.coerceIn(SIZE_MIN, SIZE_MAX); if (field != n) { field = n; requestLayout() } }
    /** His fingers are on it: the height follows them smoothly and settles on whole lines when they lift. */
    var pinching = false
        set(v) { if (field != v) { field = v; requestLayout() } }
    /** The tallest the box may be, in px (half the screen; set by [VoiceLayer]). */
    var room = Int.MAX_VALUE

    override fun onMeasure(w: Int, h: Int) {
        super.onMeasure(w, h)
        // The words have wrapped now, so the box can end exactly on a line.
        val free = maxOf(body.lineHeight * LINES, room - (measuredHeight - body.measuredHeight))
        val high = minOf((body.lineHeight * LINES * size).toInt(), free)
        val lines = maxOf(LINES, minOf(Math.round(LINES * size), free / body.lineHeight))
        val sentence = words.text.isEmpty() && (words.modelLine != null || words.micOff)
        val cap = if (pinching && !sentence) high else body.heightOfLines(if (sentence) maxOf(SENTENCE_LINES, lines) else lines)
        // The small box grows with the words; one he made bigger keeps the size he gave it.
        val least = when { words.editing || size == SIZE_MIN && !pinching -> 0; sentence -> body.lineHeight * lines; else -> cap }
        if (body.maxHeight != cap || body.minHeight != least) {
            body.maxHeight = cap; body.minHeight = least
            super.onMeasure(w, h)
        }
    }

    /** How many lines fit in the tallest box this screen allows. */
    fun mostLines() = maxOf(LINES, (room - (height - body.height)) / body.lineHeight)

    /**
     * Where a tap presses Clear (or Settings), in the parent's pixels: 44 dp tall, reaching up and to
     * the side but never down into the words, where a near miss would wipe what he meant to fix.
     */
    fun buttonArea(): RectF? {
        if (visibility != VISIBLE || button.visibility != VISIBLE) return null
        val head = button.parent as View
        val under = (top + head.top + button.bottom).toFloat()
        return RectF(left + head.left + button.left - dp(6), under - dp(44), right.toFloat(), under)
    }

    /** Screenshots: how far the words are scrolled, and how far they can be, in px. */
    fun scrollForShots(): Pair<Int, Int> = body.scrollY to maxOf(0, (body.layout?.height ?: 0) - body.height)

    /** A tap (not a stroke) at this spot, in the parent's pixels. */
    fun tapped(x: Float, y: Float) {
        if (buttonArea()?.contains(x, y) == true) button.performClick()
        else if (y >= top + body.top) body.performClick()
    }

    /** What the box shows right now, solid words then dimmed ones (for the tests). */
    internal val shown: String get() = body.text.toString()

    /** The text being fixed right now. */
    val typed: String get() = this.field.text.toString()

    /** A phrase that was still being written when he tapped: at the end, leaving his cursor where it is. */
    fun appendToField(p: String) { field.append(if (field.text.isBlank() || field.text.last().isWhitespace()) p else " $p") }

    fun render() {
        visibility = if (words.visible) VISIBLE else GONE
        bars.visibility = if (words.showBars) VISIBLE else GONE
        bars.speaking = words.speaking
        headText.text = words.header
        button.text = when { words.showDone -> "Done"; words.showSettings -> "Settings"; else -> "Clear" }
        button.contentDescription = when {
            words.showDone -> "Done fixing words"
            words.showSettings -> "Open Android settings to turn on the microphone"
            else -> "Clear your words"
        }
        // Done is bigger than Clear: it is the one way out while the keyboard is up.
        val high = dp(if (words.showDone) 36 else 16).toInt()
        if (button.layoutParams.height != high) {
            val side = dp(if (words.showDone) 18 else 7).toInt()
            button.sizeDp(if (words.showDone) 15f else 10f)
            button.setPadding(side, 0, side, 0)
            button.height = high
            (button.background as GradientDrawable).cornerRadius = high / 2f
            button.layoutParams = button.layoutParams.apply { height = high }
        }
        button.visibility = if (words.showDone || words.showClear || words.showSettings) VISIBLE else GONE
        if (words.editing) {
            if (field.visibility != VISIBLE) {
                body.visibility = GONE
                field.visibility = VISIBLE
                field.setText(words.text); field.setSelection(field.text.length)
                field.requestFocus()
                field.post {
                    (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                        .showSoftInput(field, InputMethodManager.SHOW_IMPLICIT)
                }
            }
            return
        }
        if (field.visibility == VISIBLE) {
            (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(field.windowToken, 0)
            field.visibility = GONE; field.clearFocus()
        }
        body.visibility = VISIBLE
        val t = words.text
        body.hint = words.placeholder
        val n = words.lastNew
        val s = SpannableStringBuilder(t)
        if (n.isNotEmpty() && t.endsWith(n))
            s.setSpan(BackgroundColorSpan(0x26FFFFFF), t.length - n.length, t.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        appendPartial(s, words.dimmed, body.currentTextColor)
        body.text = s
        // Android sizes the box for the hint too, so one line of words would sit under an empty one.
        if (s.isNotEmpty()) body.hint = null
        ground.setColor(if (s.isEmpty()) QUIET else WITH_WORDS)
        requestLayout()
    }

    /** More words than lines: the newest stay in view. */
    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        super.onLayout(changed, l, t, r, b)
        val words = body.layout ?: return
        val over = words.height - (body.height - body.paddingTop - body.paddingBottom)
        // Few words in a big box start at its top; more than fit stay on the newest (see the note at [body]).
        body.gravity = (if (over > 0) Gravity.BOTTOM else Gravity.TOP) or Gravity.START
        body.scrollTo(0, maxOf(0, over))
    }
}

/**
 * Puts the mic and the words box over the editor at the crop demo's spots, and steps them aside:
 * under a pen stroke (crop spec 5: fade out in .12 s, back in .25 s) or under a pen sheet at the
 * bottom. A stepped-aside control lets touches through to the drawing, and so does the words box for
 * anything but a tap: a stroke or a pinch that starts on it belongs to the shot underneath (0.6.10).
 */
@SuppressLint("ViewConstructor")
class VoiceLayer(context: Context, private val words: Words, wordsDp: Int = ClaudeBubble.WORDS_DEFAULT_DP) : FrameLayout(context) {
    val mic = MicButton(context)
    val box = WordsBox(context, words, wordsDp)
    private var strokeHidden = emptySet<String>()
    /** A pen sheet sits at the bottom, over the mic and the box. */
    var sheetOver = false
        set(v) { if (field != v) { field = v; apply() } }
    /** Screenshots: no fade animation. */
    var instantForShots = false

    init {
        words.editorBox = true
        val d = resources.displayMetrics.density
        addView(mic, LayoutParams((52 * d).toInt(), (52 * d).toInt()))
        addView(box, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        // Let touches outside the mic and the box fall through to the drawing.
        isClickable = false
    }

    /** The controls a pen stroke passed under (from the editor's [com.monkeyhouse.claudebubble.markup.HideUnder]). */
    fun strokeHidden(ids: Set<String>) { if (ids != strokeHidden) { strokeHidden = ids; apply() } }

    /**
     * A pinch around this point is for the words box, not the shot: between the two fingers, on the box or
     * just beside it (two fingers hardly fit on the small one). [soon] = the first finger only just landed,
     * so a box that stepped aside for it still counts.
     */
    fun pinchIsMine(x: Float, y: Float, soon: Boolean): Boolean {
        if (box.visibility != VISIBLE || words.editing || sheetOver || "words" in strokeHidden && !soon) return false
        val near = 12 * resources.displayMetrics.density
        return x >= box.left - near && x <= box.right + near && y >= box.top - near && y <= box.bottom + near
    }

    fun pinchStart() { strokeHidden(emptySet()); box.pinching = true }

    fun pinch(by: Float) {
        // Stop at the biggest this screen can show, so pinching back answers at once.
        val most = maxOf(WordsBox.SIZE_MIN, minOf(WordsBox.SIZE_MAX, maxOf(box.mostLines() / WordsBox.LINES.toFloat(), widest(width) / small(width))))
        box.size = (box.size * by).coerceAtMost(most)
    }

    /** The fingers lifted. Nearly the small box = the small box. Returns the size to remember. */
    fun pinchEnd(): Float {
        if (box.size < 1.15f) box.size = WordsBox.SIZE_MIN
        box.pinching = false
        return box.size
    }

    private fun gone(id: String) = !words.editing && (id in strokeHidden || sheetOver)

    private fun apply() {
        for ((id, v) in listOf("mic" to mic, "words" to box)) {
            val a = if (gone(id)) 0f else 1f
            v.animate().cancel()
            if (instantForShots) v.alpha = a else v.animate().alpha(a).setDuration(if (a == 0f) 120L else 250L).start()
        }
    }

    /** The mic's circle and the words box (when showing), in this layer's pixels, for the stroke test. */
    fun controlRects(): Map<String, RectF> {
        val m = mutableMapOf<String, RectF>()
        val ring = 6 * resources.displayMetrics.density
        m["mic"] = RectF(mic.left + ring, mic.top + ring, mic.right - ring, mic.bottom - ring)
        if (box.visibility == VISIBLE && !words.editing) m["words"] = RectF(box.left.toFloat(), box.top.toFloat(), box.right.toFloat(), box.bottom.toFloat())
        return m
    }

    /** How much of the bottom of the screen the phone's keyboard covers, in px (0 = no keyboard). */
    private var keyboard = 0
    private var keyboardOpen = false

    /** The keyboard's height changed, or it opened or closed (a floating one is open with no height). */
    fun keyboard(height: Int, open: Boolean) {
        if (keyboard != height) { keyboard = height; if (words.editing) requestLayout() }
        // Closed with the back swipe while he fixes words: the same as Done.
        val closed = keyboardOpen && !open
        keyboardOpen = open
        if (closed && words.editing) box.onEditDone()
    }

    /** A finger on Done's 44 dp touch area while he fixes words. */
    private var doneDown = false

    /** The drawing under this layer (same size and place), for strokes that start on the words box. */
    var drawing: View? = null
    /** The touch that landed on the words box, until it turns out to be a tap or a stroke. */
    private var pressed: MotionEvent? = null
    private var drawingHasIt = false

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (doneDown) {
            if (e.actionMasked == MotionEvent.ACTION_UP && box.buttonArea()?.contains(e.x, e.y) == true) box.tapped(e.x, e.y)
            if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) doneDown = false
            return true
        }
        if (e.actionMasked == MotionEvent.ACTION_DOWN) {
            forget()
            if (words.editing && box.buttonArea()?.contains(e.x, e.y) == true) { doneDown = true; return true }
            val x = e.x.toInt(); val y = e.y.toInt()
            val onMic = mic.left <= x && x < mic.right && mic.top <= y && y < mic.bottom
            val onBox = box.visibility == VISIBLE &&
                (box.left <= x && x < box.right && box.top <= y && y < box.bottom || !words.editing && box.buttonArea()?.contains(e.x, e.y) == true)
            // A hidden control ignores touches: they go to the drawing underneath instead.
            if ((onMic && gone("mic")) || (onBox && gone("words"))) return false
            if (onBox && !onMic && !words.editing) { pressed = MotionEvent.obtain(e); return true }
        }
        val down = pressed ?: return super.dispatchTouchEvent(e)
        if (!drawingHasIt) {
            // The S Pen draws after 4 dp and a finger after 8, as in the editor.
            val slop = (if (down.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS) 4 else 8) * resources.displayMetrics.density
            val strokes = e.actionMasked == MotionEvent.ACTION_POINTER_DOWN ||
                e.actionMasked == MotionEvent.ACTION_MOVE && kotlin.math.hypot(e.x - down.x, e.y - down.y) > slop
            if (strokes) { drawingHasIt = true; drawing?.dispatchTouchEvent(down) }
        }
        if (drawingHasIt) drawing?.dispatchTouchEvent(e)
        val tap = !drawingHasIt && e.actionMasked == MotionEvent.ACTION_UP
        if (e.actionMasked == MotionEvent.ACTION_UP || e.actionMasked == MotionEvent.ACTION_CANCEL) forget()
        if (tap) box.tapped(down.x, down.y)
        return true
    }

    private fun forget() { pressed?.recycle(); pressed = null; drawingHasIt = false }

    /** The small box's width (the crop demo's, left 33% to right 26%), and the widest: 12 dp from the edge to 8 dp from the mic. */
    private fun small(w: Int) = 0.41f * w
    private fun widest(w: Int) = w - (12 + 66) * resources.displayMetrics.density
    private fun boxWidth(w: Int) =
        if (words.editing) w - 2 * (0.04f * w).toInt() else minOf(small(w) * box.size, maxOf(small(w), widest(w))).toInt()

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        box.layoutParams.width = boxWidth(MeasureSpec.getSize(wSpec))
        box.room = MeasureSpec.getSize(hSpec) / 2
        super.onMeasure(wSpec, hSpec)
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l; val h = b - t; val d = resources.displayMetrics.density
        // The 40 dp circle sits right 12, bottom 72; the view is 6 dp bigger on every side.
        val micR = (w - 12 * d + 6 * d).toInt(); val micB = (h - 72 * d + 6 * d).toInt()
        mic.layout(micR - mic.measuredWidth, micB - mic.measuredHeight, micR, micB)
        if (words.editing) {
            // Fixing words: full width, just above the keyboard.
            // Without a keyboard on the screen it sits above the mic and the ✕.
            val bl = (0.04f * w).toInt()
            val bb = h - maxOf(keyboard + 8 * d, 168 * d).toInt()
            box.measure(MeasureSpec.makeMeasureSpec(w - 2 * bl, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(maxOf(0, bb - (12 * d).toInt()), MeasureSpec.AT_MOST))
            box.layout(bl, bb - box.measuredHeight, bl + box.measuredWidth, bb)
            return
        }
        // In the middle, left of the mic; it grows upward, and to both sides when he pinches it bigger.
        val bw = boxWidth(w); val bb = (h - 70 * d).toInt()
        val most = maxOf(0.74f * w, w - 66 * d)
        val br = minOf(0.535f * w + bw / 2f, most).toInt()
        val bl = maxOf(br - bw, minOf((12 * d).toInt(), (0.33f * w).toInt()))
        box.measure(MeasureSpec.makeMeasureSpec(bw, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(h / 2, MeasureSpec.AT_MOST))
        box.layout(bl, bb - box.measuredHeight, bl + bw, bb)
    }
}

/**
 * The streaming engine's phrase still being said, after the final words and dimmed to 60% (0.6.0): a
 * lighter shade of the same text color, so it reads as "not done yet" without a hue.
 */
fun appendPartial(s: SpannableStringBuilder, partial: String, color: Int) {
    if (partial.isEmpty()) return
    if (s.isNotEmpty()) s.append(' ')
    val at = s.length
    s.append(partial)
    val dim = (color and 0x00FFFFFF) or (((color ushr 24) * 6 / 10) shl 24)
    s.setSpan(android.text.style.ForegroundColorSpan(dim), at, s.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
}
