package com.monkeyhouse.claudebubble.markup

import android.app.Activity
import android.graphics.Bitmap
import android.os.Bundle
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.Toast
import com.monkeyhouse.claudebubble.ClaudeBubble
import com.monkeyhouse.claudebubble.github.GitHub
import com.monkeyhouse.claudebubble.send.Shot
import com.monkeyhouse.claudebubble.send.WhereTo
import com.monkeyhouse.claudebubble.ClaudeBubbleService
import com.monkeyhouse.claudebubble.voice.Voice
import com.monkeyhouse.claudebubble.voice.VoiceLayer
import com.monkeyhouse.claudebubble.voice.Words
import java.util.concurrent.Executors

/**
 * The full-screen markup editor, opened by holding the bubble. It shows the screenshot the bubble
 * just took (handed over in [shot], since a screenshot is far too big for an Intent), lets the user mark
 * it up, then Send flattens the marks onto it and uploads it the same way a tap does. ✕ throws the
 * shot away and sends nothing. The bubble hides while the editor is open.
 *
 * It opens already listening (voice/Voice.kt): what the user says while he draws becomes words in the small
 * box at the bottom, and Send carries them with the picture as its note. The corners crop it (0.5.0,
 * the design demo): Send cuts just the crop, marks included, out of the full-size picture.
 * Two fingers zoom the picture behind the corners (0.6.14, docs/zoom/index.html); Send sends what is inside them.
 */
class MarkupActivity : Activity() {

    companion object {
        /** The screenshot to mark up. Set by the bubble right before it opens this screen. */
        @Volatile
        var shot: Bitmap? = null
        /**
         * Photo mode: where the photo sits inside [shot] (the rest is black), and its lens. Send crops
         * back to just the photo and marks it as a photo. Null for a screenshot.
         */
        @Volatile
        var photoRect: android.graphics.Rect? = null
        @Volatile
        var photoLens: String? = null
        /** What the phone says it really used (LensUsed). */
        @Volatile
        var photoLensUsed: String? = null
        private val sendQueue = Executors.newSingleThreadExecutor()
    }

    private lateinit var view: MarkupView
    private var voice: Voice? = null
    private var sending = false
    private var sendBox: Box? = null
    private var sendZoomed = false
    private var bitmap: Bitmap? = null
    private var photoArea: android.graphics.Rect? = null
    private var lens: String? = null
    private var lensUsed: String? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The screen never dims or sleeps while the user marks up a shot or photo.
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val b = shot
        if (b == null) {
            // The app was restarted in between and the screenshot is gone.
            Toast.makeText(this, "The screenshot is gone. Hold the bubble again.", Toast.LENGTH_LONG).show()
            finish()
            return
        }
        shot = null
        bitmap = b
        photoArea = photoRect
        lens = photoLens
        lensUsed = photoLensUsed
        photoRect = null
        photoLens = null
        photoLensUsed = null
        // Draw under the status bar, nav bar and the camera cutout, so the shot maps 1:1 to the screen.
        window.attributes = window.attributes.apply {
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        window.setDecorFitsSystemWindows(false)
        view = MarkupView(this)
        view.shot = b
        // A photo's own area is the whole picture for the crop; the black frame around it never counts.
        photoArea?.let { a ->
            view.editor.bounds = Box(a.left.toDouble() / b.width, a.top.toDouble() / b.height,
                a.right.toDouble() / b.width, a.bottom.toDouble() / b.height)
        }
        view.editor.holdMs = ClaudeBubble.holdMs(this).toLong()
        view.onDiscard = { finish() }
        view.onSend = { send() }
        // The mic and the words box float over the editor; touches elsewhere fall through to it.
        val words = Words()
        val layer = VoiceLayer(this, words, ClaudeBubble.wordsDp(this))
        layer.box.size = ClaudeBubble.wordsBox(this)
        val root = EditorRoot(this, view, layer) { ClaudeBubble.setWordsBox(this, it) }
        // The shot never resizes (decorFitsSystemWindows is off); only the words box moves up over the keyboard.
        root.setOnApplyWindowInsetsListener { _, i ->
            layer.keyboard(i.getInsets(WindowInsets.Type.ime()).bottom, i.isVisible(WindowInsets.Type.ime()))
            i
        }
        setContentView(root)
        val v = Voice(this, layer, words)
        voice = v
        // The glow pulses while the mic listens.
        v.onRender = { view.listening = words.listening }
        // The mic and the words box step aside while a pen sheet sits at the bottom over them, and
        // while a stroke passes under them.
        view.onDrawn = { layer.sheetOver = view.editor.sheetOpen && !view.editor.sheetAtTop }
        view.overlayRects = { layer.controlRects() }
        view.onHiddenChanged = { layer.strokeHidden(it) }
        v.open()
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    override fun onStart() { super.onStart(); voice?.activityVisible = true; ClaudeBubbleService.editorOpen(true) }
    override fun onStop() {
        super.onStop()
        voice?.activityVisible = false
        // Home button or a call: the mic goes off (Android would cut it anyway); the words stay.
        if (!sending) voice?.pause()
        ClaudeBubbleService.editorOpen(false)
    }

    override fun onResume() { super.onResume(); voice?.resume() }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == Voice.PERMISSION_REQUEST)
            voice?.onPermission(grantResults.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED)
    }

    /**
     * Send: stop listening and wait for the last phrase, then flatten the marks onto the screenshot
     * at its own size and upload it with the words, in one upload.
     */
    private fun send() {
        if (bitmap == null || sending) return
        if (!WhereTo.gate(this)) return
        // What was on the screen when he tapped, even if the last phrase takes a moment.
        sendBox = view.sendBox()
        sendZoomed = view.zoomedIn
        val v = voice
        if (v == null) { upload(""); return }
        sending = true
        v.finish { note -> upload(note) }
    }

    private fun upload(note: String) {
        val src = bitmap ?: return
        // The marks look as they did on the screen: a line's width and the fixed 12 dp arrow head are the
        // screen's, so the more he is zoomed in, the fewer of the picture's own pixels they take.
        val inkW = (src.width / view.editor.zoom.z).toFloat()
        val unit = (resources.displayMetrics.density * inkW / view.editor.w).toFloat()
        val app = applicationContext
        val area = photoArea
        val photoLens = lens
        val photoLensUsed = lensUsed
        // Just what is inside the corners (for a photo, never the black frame), at the picture's full size.
        val (cl, ct, cr, cb) = Crop.pixels(sendBox ?: view.sendBox(), src.width, src.height).toList()
        val cut = if (area == null) android.graphics.Rect(cl, ct, cr, cb)
            else android.graphics.Rect(cl, ct, cr, cb).apply { if (!intersect(area)) set(area) }
        val out = MarkupView.sentPicture(src, view.editor.objs, cut, inkW, unit, if (sendZoomed) MarkupView.sentScale(cut) else 1f)
        sendQueue.execute {
            // A shot from the editor counts as marked, so it always wakes Claude.
            WhereTo.send(app, Shot(if (area == null) GitHub.Kind.SCREENSHOT else GitHub.Kind.PHOTO, note, marked = true,
                lens = if (area == null) null else photoLens, lensUsed = if (area == null) null else photoLensUsed) {
                try { ClaudeBubble.toJpeg(out) } finally { out.recycle() }
            })
        }
        finish()
    }

    override fun onDestroy() {
        voice?.close(); voice = null
        // The editor owns the screenshot now; free it when it closes (Send made its own copy).
        if (isFinishing) bitmap?.recycle()
        bitmap = null
        super.onDestroy()
    }
}
