package com.monkeyhouse.claudebubble.intro

import android.animation.ObjectAnimator
import android.animation.PropertyValuesHolder
import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.Rect
import android.util.TypedValue
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.accessibility.AccessibilityNodeInfoCompat.AccessibilityActionCompat
import com.monkeyhouse.claudebubble.BubbleView
import com.monkeyhouse.claudebubble.ClaudeBubble
import com.monkeyhouse.claudebubble.markup.Box
import com.monkeyhouse.claudebubble.markup.MarkupView
import com.monkeyhouse.claudebubble.photo.CameraWindowView
import com.monkeyhouse.claudebubble.talk.Mode
import com.monkeyhouse.claudebubble.talk.TalkBoxView
import com.monkeyhouse.claudebubble.talk.TalkGlowView
import com.monkeyhouse.claudebubble.voice.VoiceLayer
import com.monkeyhouse.claudebubble.voice.Words

/**
 * Screen 2 of the intro: the bubble on a made-up page, to try every move. The bubble, the camera window, the
 * words box and the editor are the app's own views, but nothing is behind them: the camera window shows a
 * drawing, the words are typed in by a timer, and Send throws the picture away. [Practice] decides what
 * each move does. The camera, the microphone and the screen capture are never touched here.
 */
@SuppressLint("ViewConstructor", "SetTextI18n")
class PracticeView(context: Context, val practice: Practice, private val onSkip: () -> Unit, private val onContinue: () -> Unit) : ViewGroup(context) {
    private fun d(v: Number) = context.dp(v)

    /** The practice editor opened or closed (the activity hides Android's bars, like the real editor). */
    var onEditor: (Boolean) -> Unit = {}
    /** The whole window's size, for the made-up screenshot (null = this view's own size). */
    var screen: Rect? = null
    /** Room to keep at the edges for Android's bars. */
    var insets = Rect()
        set(v) { field = v; requestLayout() }

    private val page = PicnicPage(context)
    private val pips = LinearLayout(context)
    private val title = label(context, "", 21f, WHITE, bold = true).apply { ViewCompat.setAccessibilityHeading(this, true) }
    private val line = label(context, "", 15.5f, 0xFFE6E9EC.toInt())
    private val skip = label(context, "Skip", 14f, WHITE, bold = true).apply {
        gravity = Gravity.CENTER; minHeight = d(48); minWidth = d(56)
        paintFlags = paintFlags or Paint.UNDERLINE_TEXT_FLAG
        setPadding(d(10), 0, d(10), 0)
        contentDescription = "Skip the practice"
        setOnClickListener { onSkip() }
    }
    private val coach = FrameLayout(context).apply {
        background = box(INK, d(22).toFloat())
        minimumHeight = d(134)
        addView(LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(d(18), d(14), d(18), d(15))
            addView(pips, lp())
            addView(title, lp(top = d(8))); addView(line, lp(top = d(3)))
            accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        }, FrameLayout.LayoutParams(-1, -2))
        addView(skip, FrameLayout.LayoutParams(-2, d(48), Gravity.TOP or Gravity.END).apply { marginEnd = d(6) })
    }
    private val notice = note(context, Practice.NOTICE).apply { gravity = Gravity.CENTER }
    private val go = Btn(context, "Continue", Btn.Kind.MAIN) { onContinue() }
    private val cue = CueRing(context)
    private val bubble = BubbleView(context)
    private val photo: Bitmap = Picnic.photo(d(300))
    private val camera = CameraWindowView(context, photo).apply { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS }
    private var talk: TalkSample? = null
    private var editor: FrameLayout? = null
    private var flying: View? = null
    /** TalkBack can't draw, so an editor opened by its hold sends without a circle. */
    private var byService = false
    private val serviceRelease = Runnable { gesture(Gesture.RELEASE) }
    /** For pictures of this page: no timers, and the sample words are all there at once. */
    internal var still = false
    internal var editorForShots: MarkupView? = null

    init {
        clipChildren = false
        for (v in listOf(page, camera, coach, notice, go, cue, bubble)) addView(v)
        bubble.setOnTouchListener(Fingers())
        bubble.isClickable = true; bubble.isFocusable = true
        ViewCompat.replaceAccessibilityAction(bubble, AccessibilityActionCompat.ACTION_CLICK, "tap") { _, _ -> gesture(Gesture.TAP); true }
        ViewCompat.replaceAccessibilityAction(bubble, AccessibilityActionCompat.ACTION_LONG_CLICK, "hold") { _, _ -> serviceHold(); true }
        ViewCompat.addAccessibilityAction(bubble, "Double tap") { _, _ -> gesture(Gesture.DOUBLE_TAP); true }
        render()
    }

    // What the screen shows ----------------------------------------------------------------------

    private fun render() {
        val (t, l) = practice.coach
        if (title.text.toString() != t) title.text = t
        if (line.text.toString() != l) line.text = l
        pips.removeAllViews()
        // Pills stay on one line beside Skip, so their text stops growing at 1.3 times.
        val size = 13f * minOf(1.3f, resources.configuration.fontScale)
        listOf("Screenshot", "Photo", "Talk").forEachIndexed { i, name ->
            val now = i == practice.teaching; val done = i < practice.teaching
            pips.addView(TextView(context).apply {
                text = if (done) "✓ $name" else name
                typeface = context.semibold(); includeFontPadding = false
                setTextSize(TypedValue.COMPLEX_UNIT_DIP, size)
                setTextColor(if (now) INK else if (done) WHITE else 0xFFD5DADD.toInt())
                background = box(if (now) WHITE else 0, d(12).toFloat(), if (now || done) WHITE else 0xFF8A939B.toInt(), d(1.5f))
                setPadding(d(9), d(3), d(9), d(3))
                importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(-2, -2).apply { if (i > 0) marginStart = d(6) })
        }
        bubble.mode = practice.mode
        // Its shadow would lift it above the editor. The real bubble steps aside there too.
        bubble.visibility = if (editing) INVISIBLE else VISIBLE
        bubble.contentDescription = "The BotMonkey bubble, ${practice.mode.label}"
        camera.visibility = if (practice.mode == Mode.PHOTO && !editing) VISIBLE else GONE
        cue.on = !practice.done && !practice.busy && !practice.listening
        skip.visibility = if (practice.done) GONE else VISIBLE
        notice.visibility = if (practice.done) GONE else VISIBLE
        go.visibility = if (practice.done) VISIBLE else GONE
        if (!practice.listening) stopTalk()
    }

    // Fingers on the bubble ----------------------------------------------------------------------

    /** Tap, hold (the app's own Hold time) and double tap, timed as on the real bubble. */
    private inner class Fingers : OnTouchListener {
        private var taps = 0
        private var held = false
        private val single = Runnable { taps = 0; gesture(Gesture.TAP) }
        private val hold = Runnable {
            held = true; taps = 0
            bubble.performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS)
            press(false); gesture(Gesture.HOLD)
        }

        private fun press(on: Boolean) { bubble.scaleX = if (on) .92f else 1f; bubble.scaleY = bubble.scaleX }

        @SuppressLint("ClickableViewAccessibility")  // TalkBack has its own three actions on the bubble
        override fun onTouch(v: View, e: MotionEvent): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    held = false; press(true)
                    v.removeCallbacks(single)
                    v.postDelayed(hold, ClaudeBubble.holdMs(context).toLong())
                }
                MotionEvent.ACTION_UP -> {
                    v.removeCallbacks(hold); press(false)
                    if (held) gesture(Gesture.RELEASE)
                    else if (++taps == 2) { taps = 0; gesture(Gesture.DOUBLE_TAP) }
                    else v.postDelayed(single, DOUBLE_TAP_MS)
                }
                MotionEvent.ACTION_CANCEL -> {
                    v.removeCallbacks(hold); press(false); taps = 0
                    if (held) gesture(Gesture.RELEASE)
                }
            }
            return true
        }
    }

    private fun serviceHold() {
        byService = true
        gesture(Gesture.HOLD)
        // A TalkBack hold has no letting go: it ends by itself once the sample words are there.
        if (practice.listening && practice.byHold) postDelayed(serviceRelease, 2500)
    }

    internal fun gesture(g: Gesture) {
        when (practice.on(g)) {
            Practice.Effect.NONE -> return
            Practice.Effect.SAY -> Unit
            Practice.Effect.SEND_SCREEN -> {
                flashScreen()
                fly(picture(picnicShot()), d(74), bubble.left - d(4), bubble.top - d(50))
                after(1500) { practice.flown() }
            }
            Practice.Effect.SEND_PHOTO -> {
                camera.flash()
                fly(picture(photo), camera.card.width, camera.left + camera.card.left, camera.top + camera.card.top)
                after(1700) { practice.flown() }
            }
            Practice.Effect.EDIT_SCREEN -> openEditor(picnicShot(), null, Practice.SCREEN_WORDS)
            Practice.Effect.EDIT_PHOTO -> photoShot().let { (b, area) -> openEditor(b, area, Practice.PHOTO_WORDS) }
            Practice.Effect.LISTEN -> talk = TalkSample(practice.sample, practice.byHold).also { addView(it, indexOfChild(cue)) }
            Practice.Effect.END_TALK -> endTalk()
        }
        render()
    }

    private var pending: Runnable? = null
    private fun after(ms: Long, then: () -> Unit) {
        pending = Runnable { pending = null; then(); render() }.also { postDelayed(it, ms) }
    }

    // The made-up words --------------------------------------------------------------------------

    /** Talk mode's own words box, its words typed in one by one. */
    private inner class TalkSample(sample: String, byHold: Boolean) : ViewGroup(context) {
        val words = Words().apply { listening = true }
        private val glow = TalkGlowView(context)
        private val box = TalkBoxView(context, words, ClaudeBubble.wordsDp(context))
        private val margin = d(TalkGlowView.MARGIN_DP)
        private val rest = ArrayDeque(sample.split(" "))
        private val next = object : Runnable {
            override fun run() {
                words.addPhrase(rest.removeFirstOrNull() ?: return)
                this@TalkSample.box.render(false, byHold)
                postDelayed(this, 230)
            }
        }

        init {
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            addView(glow); addView(box)
            box.render(false, byHold)
            if (still) { words.addPhrase(sample); glow.frozenAt = .5f; box.render(false, byHold) } else postDelayed(next, 230)
        }

        override fun onInterceptTouchEvent(ev: MotionEvent) = true
        override fun onMeasure(w: Int, h: Int) {
            val width = MeasureSpec.getSize(w)
            box.measure(MeasureSpec.makeMeasureSpec(width - 2 * margin, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            val height = box.measuredHeight + 2 * margin
            glow.measure(MeasureSpec.makeMeasureSpec(width, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(height, MeasureSpec.EXACTLY))
            setMeasuredDimension(width, height)
        }
        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            glow.layout(0, 0, r - l, b - t)
            box.layout(margin, margin, r - l - margin, b - t - margin)
        }
        fun stop() { removeCallbacks(next) }
    }

    private fun stopTalk() { removeCallbacks(serviceRelease); talk?.let { it.stop(); removeView(it) }; talk = null }

    private fun endTalk() {
        val sample = talk ?: return
        val said = sample.words.text
        val edge = d(TalkGlowView.MARGIN_DP)
        val x = sample.left + edge; val y = sample.top + edge; val w = sample.width - 2 * edge
        stopTalk()
        if (!practice.endTalk(said)) return
        fly(label(context, "“$said”", 17f, INK, bold = true).apply {
            background = box(ORANGE, d(16).toFloat()); setPadding(d(16), d(13), d(16), d(13))
        }, w, x, y, 1600)
        after(1900) { practice.talkSent() }
    }

    // The made-up pictures -----------------------------------------------------------------------

    private fun size() = screen?.let { it.width() to it.height() } ?: (maxOf(1, width) to maxOf(1, height))

    /** The practice page as a screenshot of the whole screen, without the bubble and the black card. */
    private fun picnicShot(): Bitmap {
        val (w, h) = size()
        return Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also {
            Picnic.drawPage(context, Canvas(it), page.left0, page.top0, w - page.left0)
        }
    }

    /** The photo in a black frame the size of the screen, as the real editor gets it, and where it sits. */
    private fun photoShot(): Pair<Bitmap, Box> {
        val (w, h) = size()
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val pw = minOf(w.toFloat(), h * .75f); val ph = pw * 4 / 3
        val l = (w - pw) / 2; val t = (h - ph) / 2
        Canvas(b).apply {
            drawColor(0xFF000000.toInt())
            drawBitmap(photo, null, android.graphics.RectF(l, t, l + pw, t + ph), Paint(Paint.FILTER_BITMAP_FLAG))
        }
        return b to Box(l.toDouble() / w, t.toDouble() / h, (l + pw).toDouble() / w, (t + ph).toDouble() / h)
    }

    private fun picture(b: Bitmap) = ImageView(context).apply {
        setImageBitmap(b); adjustViewBounds = true
        background = box(WHITE, d(10).toFloat(), INK, d(3)); setPadding(d(3), d(3), d(3), d(3))
    }

    private fun flashScreen() {
        val f = View(context).apply { setBackgroundColor(WHITE); importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }
        addView(f)
        f.animate().alpha(0f).setDuration(350).withEndAction { removeView(f) }.start()
    }

    /** Something flies up and away to the right: it was "sent". */
    private fun fly(v: View, w: Int, x: Int, y: Int, ms: Long = 1000) {
        flying?.let { removeView(it) }
        flying = v
        v.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        v.tag = Rect(x, y, x + w, y)
        addView(v)
        v.animate().translationX(d(60).toFloat()).translationY(-d(560).toFloat()).scaleX(.3f).scaleY(.3f).alpha(0f)
            .setStartDelay(ms * 3 / 10).setDuration(ms * 7 / 10).setInterpolator(PathInterpolator(.5f, 0f, .8f, .4f))
            .withEndAction { removeView(v); if (flying === v) flying = null }.start()
    }

    // The editor ---------------------------------------------------------------------------------

    val editing get() = editor != null

    /** The app's own markup editor on a made-up picture. Its mic is a picture of a mic here. */
    private fun openEditor(shot: Bitmap, area: Box?, sample: String) {
        val view = MarkupView(context)
        if (still) { view.timersOffForShots = true; view.glowForShots = .6f; editorForShots = view }
        view.shot = shot
        if (area != null) view.editor.bounds = area
        view.editor.holdMs = ClaudeBubble.holdMs(context).toLong()
        view.listening = true
        val words = Words().apply { this.sample = true; listening = true; everListened = true }
        val layer = VoiceLayer(context, words, ClaudeBubble.wordsDp(context))
        layer.drawing = view
        layer.instantForShots = still
        if (still) words.addPhrase(sample)
        layer.mic.on = true
        val tip = label(context, Practice.DRAW_TIP, 16f, WHITE, bold = true).apply {
            background = box(INK, d(16).toFloat()); gravity = Gravity.CENTER
            setPadding(d(14), d(10), d(14), d(10))
            accessibilityLiveRegion = ACCESSIBILITY_LIVE_REGION_POLITE
        }
        view.onDrawn = {
            layer.sheetOver = view.editor.sheetOpen && !view.editor.sheetAtTop
            if (view.editor.objs.isNotEmpty() && tip.alpha == 1f) tip.alpha = 0f
        }
        view.overlayRects = { layer.controlRects() }
        view.onHiddenChanged = { layer.strokeHidden(it) }
        view.onDiscard = { closeEditor(false) }
        view.onSend = {
            if (view.editor.objs.isEmpty() && !byService) { tip.text = Practice.DRAW_FIRST; tip.alpha = 1f } else closeEditor(true)
        }
        layer.box.onClear = { words.clear(); layer.box.render() }
        layer.box.render()
        editor = FrameLayout(context).apply {
            isMotionEventSplittingEnabled = false
            isClickable = true
            addView(view); addView(layer)
            addView(tip, FrameLayout.LayoutParams(-1, -2, Gravity.TOP).apply { setMargins(d(28), d(44), d(28), 0) })
        }
        for (v in listOf(page, camera, coach, notice, go, cue, bubble)) v.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(editor)
        if (!still) sample.split(" ").forEachIndexed { i, w ->
            postDelayed({ if (editor != null && layer.isAttachedToWindow) { words.addPhrase(w); layer.box.render() } }, 900L + i * 260)
        }
        onEditor(true)
    }

    private fun closeEditor(sent: Boolean) {
        val e = editor ?: return
        editor = null; byService = false
        removeView(e)
        for (v in listOf(page, coach, notice, go, cue, bubble)) v.importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_AUTO
        onEditor(false)
        practice.edited(sent)
        render()
    }

    /** Android's back button: closes the practice editor if it is open. */
    fun back(): Boolean = editing.also { if (it) closeEditor(false) }

    /** Another app came on top: stop whatever was playing. The open editor stays. */
    fun pause() {
        pending?.let { removeCallbacks(it) }; pending = null
        if (editing) return
        practice.interrupt()
        render()
    }

    override fun onDetachedFromWindow() { pause(); super.onDetachedFromWindow() }

    // Layout: the demo's places, measured from the edges ------------------------------------------

    override fun onMeasure(wSpec: Int, hSpec: Int) {
        val w = MeasureSpec.getSize(wSpec); val h = MeasureSpec.getSize(hSpec)
        setMeasuredDimension(w, h)
        fun exact(v: Int) = MeasureSpec.makeMeasureSpec(maxOf(0, v), MeasureSpec.EXACTLY)
        val free = MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED)
        val col = column(w)
        coach.measure(exact(col.last - col.first), free)
        for (v in listOf(notice, go)) v.measure(exact(col.last - col.first - d(20)), free)
        bubble.measure(exact(d(66)), exact(d(66)))
        cue.measure(exact(d(94)), exact(d(94)))
        page.measure(exact(w), exact(h))
        val m = 2 * d(CameraWindowView.MARGIN_DP)
        val camH = minOf(d(198), bubbleTop(h) + d(20) - camRoof() - d(8)).coerceAtLeast(d(120))
        camera.measure(exact(camH * 3 / 4 + m), exact(camH + m))
        talk?.measure(exact(minOf(d(289), w - insets.right - d(14 + 66 + 12) - pageLeft(w) - d(18)) + 2 * d(TalkGlowView.MARGIN_DP)), free)
        flying?.let { v -> v.measure(exact((v.tag as Rect).width()), free) }
        for (i in 0 until childCount) getChildAt(i).let { if (it === editor || it.tag == null && it !in placed) it.measure(exact(w), exact(h)) }
    }

    private val placed get() = setOf<View?>(page, camera, coach, notice, go, cue, bubble, talk, flying)

    /** The black card's column: the whole width, or the left half when the phone is sideways. */
    private fun column(w: Int): IntRange =
        insets.left + d(12)..(if (context.sideways) (w * .47f).toInt() else w - insets.right - d(12))
    private fun pageLeft(w: Int) = if (context.sideways) column(w).last else insets.left
    private fun camRoof() = if (context.sideways) insets.top + d(8) else insets.top + coach.measuredHeight
    private fun bubbleTop(h: Int): Int {
        val lowest = h - insets.bottom - (if (context.sideways) d(24) else d(22 + 30) + maxOf(notice.measuredHeight, go.measuredHeight)) - d(66)
        val want = (h * 520L / 883).toInt()
        return if (context.sideways) lowest else minOf(lowest, maxOf(want, insets.top + coach.measuredHeight + d(24)))
    }

    override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
        val w = r - l; val h = b - t
        fun put(v: View, x: Int, y: Int) = v.layout(x, y, x + v.measuredWidth, y + v.measuredHeight)
        val col = column(w)
        put(coach, col.first, insets.top + d(if (context.sideways) 8 else 2))
        for (v in listOf(notice, go)) put(v, col.first + d(10), h - insets.bottom - d(22) - v.measuredHeight)
        page.left0 = pageLeft(w).toFloat()
        page.top0 = (if (context.sideways) insets.top + d(20) else coach.bottom + d(30)).toFloat()
        put(page, 0, 0)
        val bx = w - insets.right - d(14 + 66); val by = bubbleTop(h)
        put(bubble, bx, by); put(cue, bx - d(14), by - d(14))
        val m = d(CameraWindowView.MARGIN_DP)
        put(camera, bx + d(20) - camera.measuredWidth + m, by + d(20) - camera.measuredHeight + m)
        val glow = d(TalkGlowView.MARGIN_DP)
        talk?.let { put(it, pageLeft(w) + d(18) - glow, page.top0.toInt() - glow) }
        flying?.let { v -> (v.tag as Rect).let { put(v, it.left, it.top) } }
        for (i in 0 until childCount) getChildAt(i).let { if (it !in placed) put(it, 0, 0) }
    }

    /** The dashed ring that says "this one". It breathes, or stands still with animations off. */
    private class CueRing(c: Context) : View(c) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; color = INK; strokeWidth = c.dp(3).toFloat()
            pathEffect = DashPathEffect(floatArrayOf(c.dp(9).toFloat(), c.dp(7).toFloat()), 0f)
        }
        private var anim: ObjectAnimator? = null
        var on = true
            set(v) { field = v; visibility = if (v) VISIBLE else GONE; update() }

        init { importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO }

        private fun update() {
            val run = on && isAttachedToWindow && ValueAnimator.areAnimatorsEnabled()
            if (run && anim == null) anim = ObjectAnimator.ofPropertyValuesHolder(this,
                PropertyValuesHolder.ofFloat(SCALE_X, 1f, 1.14f), PropertyValuesHolder.ofFloat(SCALE_Y, 1f, 1.14f),
                PropertyValuesHolder.ofFloat(ALPHA, 1f, .45f)).apply {
                duration = 650; repeatMode = ValueAnimator.REVERSE; repeatCount = ValueAnimator.INFINITE; start()
            } else if (!run) { anim?.cancel(); anim = null; scaleX = 1f; scaleY = 1f; alpha = 1f }
        }
        override fun onAttachedToWindow() { super.onAttachedToWindow(); update() }
        override fun onDetachedFromWindow() { anim?.cancel(); anim = null; super.onDetachedFromWindow() }
        override fun onDraw(canvas: Canvas) = canvas.drawCircle(width / 2f, height / 2f, context.dp(66 / 2 + 7).toFloat(), paint)
    }

    private companion object { const val DOUBLE_TAP_MS = 250L }
}
