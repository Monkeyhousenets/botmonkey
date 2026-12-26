package com.monkeyhouse.claudebubble.talk

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.SpannableStringBuilder
import android.text.method.ScrollingMovementMethod
import android.util.TypedValue
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.animation.AccelerateDecelerateInterpolator
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.res.ResourcesCompat
import com.monkeyhouse.claudebubble.ClaudeBubble
import com.monkeyhouse.claudebubble.R
import com.monkeyhouse.claudebubble.voice.Words
import com.monkeyhouse.claudebubble.voice.appendPartial
import com.monkeyhouse.claudebubble.voice.cutAtTop
import com.monkeyhouse.claudebubble.voice.heightOfLines

/*
 * Talk mode's words box, copied from the demo's CSS (tab C of
 * the design demo), 1 CSS px = 1 dp:
 *   .talk   70% wide, #16191cf2, radius 16, padding 10 12. No border: a soft #D97757 glow that pulses
 *           (box-shadow 0 0 8px 2px #D9775799 <-> 0 0 22px 9px #D97757d9, 1.4 s, ease-in-out); with
 *           reduced motion a steady 0 0 14px 5px #D97757b3.
 *   b       12 semibold, white at 85%.   .w  13, at least 20 tall, 3 below the label.
 *   editing the words turn white with dark text, radius 6, padding 4 6.
 *   buttons 13 semibold, radius 18, padding 7 14, at least 36 tall, 8 apart, right-aligned, 8 below:
 *           ✕ #ffffff26, Send words #2b7bd6.
 * The glow is its own window that never takes touches (TalkGlowView), so the space around the box
 * still reaches the app underneath.
 */

private fun View.dp(v: Number) = v.toFloat() * resources.displayMetrics.density
private fun font(c: Context, id: Int): Typeface = runCatching { ResourcesCompat.getFont(c, id) }.getOrNull() ?: Typeface.DEFAULT

/** The pulsing orange glow around the box: drawn around a rect inset [MARGIN_DP] from its own edges. */
class TalkGlowView(context: Context) : View(context) {
    companion object {
        /** Room around the box for the widest glow (22 px blur + 9 px spread). */
        const val MARGIN_DP = 32
        private const val ORANGE = 0xD97757
    }

    /** Pulsing (listening) or steady. Reduced motion (animations off) is always steady. */
    var pulsing = true
        set(v) { field = v; update() }
    /** For screenshots: hold the pulse at this point (0 = smallest, 1 = biggest). */
    var frozenAt: Float? = null
        set(v) { field = v; update() }

    private var phase = 0.5f
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var anim: ValueAnimator? = null

    init { setLayerType(LAYER_TYPE_SOFTWARE, null) }  // BlurMaskFilter draws only in software

    private val motionOn get() = ValueAnimator.areAnimatorsEnabled()

    private fun update() {
        val run = pulsing && frozenAt == null && motionOn && isAttachedToWindow
        if (run && anim == null) {
            anim = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 700  // half of the demo's 1.4 s cycle, then back
                repeatMode = ValueAnimator.REVERSE
                repeatCount = ValueAnimator.INFINITE
                interpolator = AccelerateDecelerateInterpolator()
                addUpdateListener { phase = it.animatedValue as Float; invalidate() }
                start()
            }
        } else if (!run) {
            anim?.cancel(); anim = null
        }
        invalidate()
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); update() }
    override fun onDetachedFromWindow() { anim?.cancel(); anim = null; super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        // CSS: blur B, spread S, alpha A. Steady = the reduced-motion glow.
        val steady = frozenAt == null && (!pulsing || !motionOn)
        val t = frozenAt ?: phase
        val blur = if (steady) 14f else 8f + 14f * t
        val spread = if (steady) 5f else 2f + 7f * t
        val alpha = if (steady) 0xB3 else (0x99 + (0xD9 - 0x99) * t).toInt()
        // A CSS blur B is a Gaussian of sigma B/2; Skia's blur radius r gives sigma 0.577 r + 0.5.
        val radius = dp(maxOf(1f, (blur / 2f - 0.5f) / 0.57735f))
        val m = dp(MARGIN_DP); val s = dp(spread)
        rect.set(m - s, m - s, width - m + s, height - m + s)
        paint.color = (alpha shl 24) or ORANGE
        paint.maskFilter = BlurMaskFilter(radius, BlurMaskFilter.Blur.NORMAL)
        val r = dp(16) + s
        c.drawRoundRect(rect, r, r, paint)
    }
}

/** The ✕ as two strokes (Inter has no ✕ glyph), on the demo's .btn-x pill. */
class CloseButton(context: Context) : View(context) {
    private val stroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE; style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND
    }
    init {
        background = GradientDrawable().apply { setColor(0x26FFFFFF); cornerRadius = dp(18) }
        contentDescription = "Throw your words away"
        isClickable = true; isFocusable = true
    }
    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(dp(44).toInt(), dp(36).toInt())
    override fun onDraw(c: Canvas) {
        val cx = width / 2f; val cy = height / 2f; val a = dp(5)
        stroke.strokeWidth = dp(1.8f)
        c.drawLine(cx - a, cy - a, cx + a, cy + a, stroke)
        c.drawLine(cx + a, cy - a, cx - a, cy + a, stroke)
    }
}

/**
 * The box itself. It only draws what [Words] and [TalkLayout] say; Talk.kt owns the logic.
 * A tap on the words opens them for typing (onEditStart).
 */
@SuppressLint("ViewConstructor", "ClickableViewAccessibility")
class TalkBoxView(context: Context, private val words: Words, textDp: Int = ClaudeBubble.WORDS_DEFAULT_DP) : LinearLayout(context) {
    var onEditStart: () -> Unit = {}
    var onFieldTouched: () -> Unit = {}
    var onClose: () -> Unit = {}
    var onSend: () -> Unit = {}
    var onSettings: () -> Unit = {}
    /** The back key while typing (the window has focus only then). */
    var onBack: () -> Unit = {}

    private val semibold = font(context, R.font.inter_semibold)
    private val regular = font(context, R.font.inter_regular)
    private val label = TextView(context)
    private val body = TextView(context)
    private val input = EditText(context)
    private val row = LinearLayout(context)
    private val close = CloseButton(context)
    private val action = TextView(context)
    private fun TextView.sizeDp(v: Float) = setTextSize(TypedValue.COMPLEX_UNIT_DIP, v)

    init {
        orientation = VERTICAL
        setPadding(dp(12).toInt(), dp(10).toInt(), dp(12).toInt(), dp(10).toInt())
        background = GradientDrawable().apply { setColor(0xF216191C.toInt()); cornerRadius = dp(16) }
        isClickable = true

        label.apply { typeface = semibold; sizeDp(12f); setTextColor(0xD9FFFFFF.toInt()) }
        addView(label, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))

        body.apply {
            typeface = regular; sizeDp(textDp.toFloat()); setTextColor(Color.WHITE); setHintTextColor(0x99FFFFFF.toInt())
            setLineSpacing(0f, 1.3f)
            minHeight = dp(20).toInt()
            // Only as tall as the words need, up to seven lines at 13 dp (five when the words are big); then it scrolls, newest in view.
            // [onMeasure] sets the exact height; the box never passes about a third of an upright screen.
            movementMethod = ScrollingMovementMethod()
            contentDescription = "Your words, tap to fix them"
        }
        body.setOnTouchListener(TapOrScroll { onEditStart() })
        addView(body, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(3).toInt() })

        input.apply {
            typeface = regular; sizeDp(textDp.toFloat()); setTextColor(0xFF16191C.toInt())
            setLineSpacing(0f, 1.3f)
            background = GradientDrawable().apply { setColor(Color.WHITE); cornerRadius = dp(6) }
            setPadding(dp(6).toInt(), dp(4).toInt(), dp(6).toInt(), dp(4).toInt())
            minHeight = dp(20).toInt(); maxHeight = maxOf(dp(13) * 1.3f * 8, dp(textDp) * 1.6f * 5).toInt()
            // Phone sideways the keyboard leaves room for about two lines.
            if (resources.displayMetrics.run { widthPixels > heightPixels }) maxHeight = (dp(textDp) * 1.3f * 2 + dp(8)).toInt()
            gravity = Gravity.TOP or Gravity.START
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            imeOptions = EditorInfo.IME_FLAG_NO_EXTRACT_UI
            filters = arrayOf<android.text.InputFilter>(android.text.InputFilter.LengthFilter(Words.NOTE_MAX))
            contentDescription = "Your words"
            visibility = GONE
            setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_DOWN) onFieldTouched(); false }
        }
        addView(input, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(3).toInt() })

        row.apply { orientation = HORIZONTAL; gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        close.setOnClickListener { onClose() }
        row.addView(close)
        action.apply {
            typeface = semibold; sizeDp(13f); setTextColor(Color.WHITE); gravity = Gravity.CENTER
            setPadding(dp(14).toInt(), 0, dp(14).toInt(), 0)
            minHeight = dp(36).toInt()
            background = GradientDrawable().apply { setColor(0xFF2B7BD6.toInt()); cornerRadius = dp(18) }
            setOnClickListener { if (words.micOff) onSettings() else onSend() }
        }
        row.addView(action, LayoutParams(LayoutParams.WRAP_CONTENT, dp(36).toInt()).apply { marginStart = dp(8).toInt() })
        addView(row, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8).toInt() })
    }

    private val shownLines = maxOf(5, 7 * 13 / textDp)
    internal fun cutForShots() = body.cutAtTop()

    override fun onMeasure(w: Int, h: Int) {
        super.onMeasure(w, h)
        val cap = body.heightOfLines(shownLines)
        if (body.maxHeight != cap) { body.maxHeight = cap; super.onMeasure(w, h) }
    }

    /** What the box shows right now, solid words then dimmed ones (for the tests). */
    internal val shown: String get() = body.text.toString()

    /** The text being typed right now. */
    val typed: String get() = input.text.toString()

    /** A phrase that arrived while the user types (the one he was saying when he tapped): add it at the end. */
    fun appendToField(p: String) {
        val t = input.text.toString().trimEnd()
        input.setText(if (t.isEmpty()) p else "$t $p")
        input.setSelection(input.text.length)
    }

    fun render(sending: Boolean, held: Boolean = false) {
        label.text = TalkLayout.label(words, sending, held)
        val r = TalkLayout.row(words, sending)
        row.visibility = if (r == TalkLayout.Row.NONE) GONE else VISIBLE
        action.visibility = if (r == TalkLayout.Row.SEND || r == TalkLayout.Row.SETTINGS) VISIBLE else GONE
        action.text = if (r == TalkLayout.Row.SETTINGS) "Settings" else "Send words"
        action.contentDescription = if (r == TalkLayout.Row.SETTINGS) "Open Android settings to turn on the microphone" else "Send your words to ${com.monkeyhouse.claudebubble.send.WhereTo.who(context)}"
        if (words.editing) {
            if (input.visibility != VISIBLE) {
                body.visibility = GONE
                input.visibility = VISIBLE
                input.setText(words.text); input.setSelection(input.text.length)
            }
            return
        }
        if (input.visibility == VISIBLE) { input.visibility = GONE; input.clearFocus() }
        body.visibility = VISIBLE
        body.hint = words.placeholder
        body.text = SpannableStringBuilder(words.text).also { appendPartial(it, words.dimmed, body.currentTextColor) }
        body.post { scrollToNewest() }
    }

    internal fun scrollToNewest() {
        val l = body.layout ?: return
        body.scrollTo(0, maxOf(0, l.height - (body.height - body.paddingTop - body.paddingBottom)))
    }

    /** The window just became focusable: put the cursor in the words and bring up the keyboard. */
    fun showKeyboard() {
        input.requestFocus()
        input.post {
            (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .showSoftInput(input, InputMethodManager.SHOW_IMPLICIT)
        }
    }

    fun hideKeyboard() {
        (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager).hideSoftInputFromWindow(input.windowToken, 0)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.keyCode == KeyEvent.KEYCODE_BACK) {
            if (event.action == KeyEvent.ACTION_UP) onBack()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    /** A tap opens the words for typing; a drag scrolls them instead. */
    private class TapOrScroll(val onTap: () -> Unit) : OnTouchListener {
        private var downY = 0f; private var moved = false
        @SuppressLint("ClickableViewAccessibility")
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downY = e.y; moved = false }
                MotionEvent.ACTION_MOVE -> if (kotlin.math.abs(e.y - downY) > v.resources.displayMetrics.density * 8) moved = true
                MotionEvent.ACTION_UP -> if (!moved) { onTap(); return true }
            }
            return false
        }
    }
}
