package com.monkeyhouse.claudebubble.talk

import android.Manifest
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.PixelFormat
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Toast
import com.monkeyhouse.claudebubble.ClaudeBubble
import com.monkeyhouse.claudebubble.github.GitHub
import com.monkeyhouse.claudebubble.send.Shot
import com.monkeyhouse.claudebubble.send.WhereTo
import com.monkeyhouse.claudebubble.voice.Listener
import com.monkeyhouse.claudebubble.voice.Speech
import com.monkeyhouse.claudebubble.voice.Words
import java.util.concurrent.ExecutorService
import kotlin.math.roundToInt

/**
 * Talk mode:
 *
 *  - a tap on the bubble opens a small glowing words box away from the bubble and listens,
 *    with the same speech engine as the markup editor (voice/Listener, voice/Speech; the one picked on the app's screen);
 *  - a second tap stops, waits for the last phrase and sends just the words (no picture), then closes;
 *  - or hold the bubble: it listens while held, and letting go stops and sends the same way;
 *  - a tap on the words stops listening and opens them for typing (the box's window takes the keyboard
 *    only then, and stands on it); then ✕ and Send words show and
 *    nothing sends by itself.
 *
 * The microphone works behind other apps because the bubble's foreground service carries the type
 * "microphone" (ClaudeBubbleService makes sure of that before it calls [tap]).
 */
class Talk(
    private val context: Context,
    private val wm: WindowManager,
    private val sendQueue: ExecutorService,
    /** The bubble's centre on screen. */
    private val bubbleCentre: () -> Pair<Float, Float>,
) {
    private companion object { const val LET_GO_TAIL_MS = 300L }

    private val main = Handler(Looper.getMainLooper())
    private var words = Words()
    private var box: TalkBoxView? = null
    private var boxParams: WindowManager.LayoutParams? = null
    private var glow: TalkGlowView? = null
    private var glowParams: WindowManager.LayoutParams? = null
    private var listener: Listener? = null
    private val finishing = mutableListOf<Listener>()
    private var afterDone: (() -> Unit)? = null
    private var sending = false
    private var typing = false
    /** The bubble is held down and letting go will send. */
    private var held = false
    /** Extra px to raise the box if the keyboard still covers it (see [checkKeyboard]). */
    private var lift = 0
    private val speechChanged: () -> Unit = { onSpeechChanged() }

    val open get() = box != null

    private val hasMic get() =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** A tap on the bubble in Talk mode. */
    fun tap() {
        when {
            !open -> start()
            // Typing a fix: only Send words sends.
            words.editing || sending -> Unit
            listener != null -> stopAndSend()
            else -> close()  // the mic-off or speech-model line: a tap puts it away
        }
    }

    /** A hold: listen until he lets go. With the box already open it does what a tap does. */
    fun hold() { if (open) tap() else start(held = true) }

    /** He let go. Nothing happens unless this hold is what's listening (a fix or a message stays up). */
    fun letGo() {
        if (!held) return
        held = false
        if (listener == null || words.editing || sending) { render(); return }
        sending = true
        render()
        // People let go on their last word, so the mic hears a moment more before it stops.
        main.postDelayed({ if (sending) whenWritten { send(words.soFar.trim()) } }, LET_GO_TAIL_MS)
    }

    /** Android took the touch away mid-hold: keep listening, and the next tap sends. */
    fun holdLost() { if (held) { held = false; render() } }

    /** Open the box and listen (or say why it can't). [held]: until he lets go of the bubble. */
    fun start(held: Boolean = false) {
        if (open) close()
        this.held = held
        words = Words()
        sending = false
        show()
        Speech.addListener(speechChanged)
        if (!hasMic) { words.micOff = true; render(); return }
        listen()
    }

    private fun listen() {
        Speech.prepare(context)
        words.modelLine = Speech.line()
        if (!Speech.canListen) { render(); return }  // downloading or missing: the box says so
        lateinit var l: Listener
        l = Listener(context.applicationContext,
            onPhrase = { p -> addPhrase(p) },
            onSpeaking = { s -> if (listener === l) { words.speaking = s; render() } },
            onLevel = {},
            onDone = { listenerDone(l) },
            onPartial = { p -> if (!words.editing) { words.partial = p; render() } },
            onDraft = { d -> words.addDraft(d); render() },
            onFixed = { p -> if (words.takeDraft() && p.isNotEmpty()) addPhrase(p, fixed = true) else render() },
        )
        if (!l.start()) {
            Toast.makeText(context, "The microphone is busy in another app, so listening didn't start.", Toast.LENGTH_LONG).show()
            close()
            return
        }
        listener = l
        words.listening = true
        render()
    }

    private fun addPhrase(p: String, fixed: Boolean = false) {
        if (words.editing) { box?.appendToField(p); return }
        if (words.addPhrase(p, keepPartial = fixed)) render()
    }

    private fun stopListening() {
        listener?.let { it.stop(); finishing += it }
        listener = null
        words.listening = false; words.speaking = false
    }

    private fun listenerDone(l: Listener) {
        finishing.remove(l)
        if (listener === l) { listener = null; words.listening = false }
        render()
        if (listener == null && finishing.isEmpty()) afterDone?.let { afterDone = null; it() }
    }

    /** Wait for the last phrase (at most 8 s, so a stuck model can't hold the words), then [then]. */
    private fun whenWritten(then: () -> Unit) {
        if (listener == null && finishing.isEmpty()) { then(); return }
        afterDone = then
        stopListening()
        main.postDelayed({ if (afterDone === then) { afterDone = null; then() } }, 8000)
    }

    /** The second tap: stop, wait for the last phrase, send the words by themselves. */
    private fun stopAndSend() {
        sending = true
        render()
        whenWritten { send(words.soFar.trim()) }
    }

    private fun send(text: String) {
        close()
        if (text.isEmpty()) {
            Toast.makeText(context, TalkLayout.NOTHING_HEARD, Toast.LENGTH_SHORT).show()
            return
        }
        val app = context.applicationContext
        sendQueue.execute {
            WhereTo.send(app, Shot(GitHub.Kind.WORDS, text))
        }
    }

    // Fixing the words ---------------------------------------------------------------------------

    private fun editStart() {
        if (words.editing || sending || words.micOff) return
        if (listener != null) stopListening()  // the phrase being said still lands, at the end of the field
        words.modelLine = null
        words.editing = true; words.partial = ""
        render()
        setFocusable(true)
    }

    private fun sendTyped() {
        val typed = box?.typed ?: return
        box?.hideKeyboard()
        words.commitEdit(typed)
        sending = true
        render()
        whenWritten { send(words.soFar.trim()) }
    }

    /** The window takes the keyboard only while the user types; otherwise typing goes to the app below. */
    private fun setFocusable(on: Boolean) {
        val b = box ?: return
        typing = on
        lift = 0
        relayout()
        main.removeCallbacks(checkKeyboard)
        if (on) { b.showKeyboard(); main.postDelayed(checkKeyboard, 700) } else b.hideKeyboard()
    }

    /** Android keeps the typing window off the keyboard by itself; if this phone doesn't, raise the box. */
    private val checkKeyboard = Runnable {
        val over = box?.rootWindowInsets?.getInsets(WindowInsets.Type.ime())?.bottom ?: 0
        if (typing && over > 0) { lift = over; relayout() }
    }

    /** While the user fixes the words: the box stands on the keyboard, or on the navigation bar without one. */
    private fun typingParams(place: TalkLayout.Place) =
        overlayParams(if (typing) 0 else WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE).apply {
            flags = flags and WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS.inv()
            softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
            setFitInsetsTypes(WindowInsets.Type.systemBars() or WindowInsets.Type.ime())
            setFitInsetsSides(WindowInsets.Side.BOTTOM)
            gravity = Gravity.BOTTOM or Gravity.START
            x = place.x.roundToInt(); width = place.w.roundToInt()
            y = (TalkLayout.KEYBOARD_GAP_DP * context.resources.displayMetrics.density).roundToInt() + lift
        }

    // Windows ------------------------------------------------------------------------------------

    private fun overlayParams(extra: Int) = WindowManager.LayoutParams(
        1, WindowManager.LayoutParams.WRAP_CONTENT,
        WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
        // Not touch-modal: touches outside the box always go to the app underneath, even while typing.
        WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or extra,
        PixelFormat.TRANSLUCENT,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        softInputMode = WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
    }

    private fun show() {
        // The glow first, so the box draws over it. It never takes touches.
        val g = TalkGlowView(context)
        val gp = overlayParams(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE)
        runCatching { wm.addView(g, gp) }.onSuccess { glow = g; glowParams = gp }
        val b = TalkBoxView(context, words, ClaudeBubble.wordsDp(context)).apply {
            onEditStart = { editStart() }
            onFieldTouched = { if (!typing && words.editing) setFocusable(true) }
            onClose = { close() }
            onSend = { sendTyped() }
            onSettings = {
                context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                close()
            }
            // Back while typing: the keyboard goes away, the words and Send words stay.
            onBack = { setFocusable(false) }
        }
        val bp = overlayParams(WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE)
        b.addOnLayoutChangeListener { _, _, top, _, bottom, _, oldTop, _, oldBottom ->
            if (bottom - top != oldBottom - oldTop) main.post { relayout() }
        }
        runCatching { wm.addView(b, bp) }.onSuccess { box = b; boxParams = bp }
        relayout()
    }

    /** Put the box (and its glow) where TalkLayout says, for the bubble's place and the box's height. */
    fun relayout() {
        val b = box ?: return
        val p = boxParams ?: return
        val m = wm.currentWindowMetrics
        val sw = m.bounds.width().toFloat(); val sh = m.bounds.height().toFloat()
        val bars = m.windowInsets.getInsets(WindowInsets.Type.systemBars())
        val (cx, cy) = bubbleCentre()
        // Before its first layout the box has no height yet: measure it, so a bottom box starts in place.
        val boxH = if (b.height > 0) b.height else {
            b.measure(View.MeasureSpec.makeMeasureSpec((sw * TalkLayout.WIDTH).roundToInt(), View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED))
            b.measuredHeight
        }
        val place = TalkLayout.place(cx, cy, sw, sh, boxH.toFloat(), bars.top.toFloat(), bars.bottom.toFloat())
        // The glow means "listening", and it can't follow the keyboard: away while he types.
        glow?.visibility = if (words.editing) View.INVISIBLE else View.VISIBLE
        if (words.editing) { runCatching { wm.updateViewLayout(b, typingParams(place)) }; return }
        p.x = place.x.roundToInt(); p.y = place.y.roundToInt(); p.width = place.w.roundToInt()
        runCatching { wm.updateViewLayout(b, p) }
        val g = glow ?: return
        val gp = glowParams ?: return
        val gm = (TalkGlowView.MARGIN_DP * context.resources.displayMetrics.density).roundToInt()
        gp.x = p.x - gm; gp.y = p.y - gm; gp.width = p.width + 2 * gm
        gp.height = boxH + 2 * gm
        runCatching { wm.updateViewLayout(g, gp) }
    }

    private fun render() {
        box?.render(sending, held)
        glow?.pulsing = words.listening && !sending
    }

    private fun onSpeechChanged() {
        if (!open || words.micOff) return
        val wasLine = words.modelLine
        words.modelLine = Speech.line()
        // The model just arrived while the box waits: start listening.
        if (wasLine != null && words.modelLine == null && listener == null && !words.editing && !sending) listen()
        else render()
    }

    /**
     * A mode switch: the box closes like [close], but words already heard go on the clipboard with a
     * toast instead of being dropped. Returns true if it copied (the caller then skips its mode toast,
     * so the two don't queue up). A phrase still being written when the switch comes is not waited for.
     */
    fun leave(): Boolean {
        val kept = if (open) TalkLayout.keepOnSwitch(words, box?.typed) else null
        close()
        if (kept == null) return false
        (context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
            .setPrimaryClip(ClipData.newPlainText("Your words", kept))
        Toast.makeText(context, TalkLayout.COPIED, Toast.LENGTH_SHORT).show()
        return true
    }

    /** ✕, or the bubble closing: mic off, box gone, anything not yet sent is dropped. */
    fun close() {
        listener?.cancel(); listener = null
        finishing.forEach { it.cancel() }; finishing.clear()
        afterDone = null
        if (box != null) { Speech.removeListener(speechChanged); Speech.idle() }
        box?.hideKeyboard()
        box?.let { runCatching { wm.removeView(it) } }
        glow?.let { runCatching { wm.removeView(it) } }
        box = null; boxParams = null; glow = null; glowParams = null
        typing = false
        held = false
        lift = 0
        main.removeCallbacks(checkKeyboard)
        sending = false
    }
}
