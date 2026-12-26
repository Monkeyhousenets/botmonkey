package com.monkeyhouse.claudebubble

import android.animation.ValueAnimator
import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.KeyguardManager
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Rect
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.Looper
import android.os.VibrationEffect
import android.os.VibratorManager
import android.service.quicksettings.TileService
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewOutlineProvider
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import com.monkeyhouse.claudebubble.github.GitHub
import com.monkeyhouse.claudebubble.markup.MarkupActivity
import com.monkeyhouse.claudebubble.photo.CameraWindowView
import com.monkeyhouse.claudebubble.photo.PhotoCamera
import com.monkeyhouse.claudebubble.photo.PhotoLayout
import com.monkeyhouse.claudebubble.photo.TabView
import com.monkeyhouse.claudebubble.photo.TargetsView
import com.monkeyhouse.claudebubble.send.Shot
import com.monkeyhouse.claudebubble.send.WhereTo
import com.monkeyhouse.claudebubble.talk.Mode
import com.monkeyhouse.claudebubble.talk.Talk
import java.lang.ref.WeakReference
import java.nio.ByteBuffer
import java.util.concurrent.Executors
import kotlin.math.hypot
import kotlin.math.roundToInt

/**
 * The Claude bubble: a 52 dp Claude-logo disc with a camera badge, floating over every app, plus the
 * screen capture behind it.
 *
 * Why it is built this way (Android 14+ rules):
 * - Screen capture needs a foreground service of type "mediaProjection", started BEFORE we turn the
 *   consent result into a MediaProjection, or Android refuses.
 * - Each consent works once, and a MediaProjection may make only ONE VirtualDisplay. So the virtual
 *   display (a live mirror of the screen into an ImageReader) is made once when the bubble turns on and
 *   kept for the whole session; a tap just takes the newest frame from it. A turn of the phone resizes
 *   that same display instead of making a new one.
 * - The callback is registered before the display is made, so we hear when the capture stops (the user
 *   taps the status-bar chip, or Android ends it) and can close the bubble cleanly.
 *
 * Tap = hide the bubble, wait ~150 ms so a frame without it arrives, take that frame, show the bubble
 * again (tick + white flash), then shrink to JPEG and upload in the background.
 * Hold (the Hold time setting, default 0.3 s) = the same hidden grab, but the shot opens the markup
 * editor (markup/MarkupActivity) instead of going straight out. The bubble stays hidden until the
 * editor closes.
 * Drag = move it; while dragging, a dashed ✕ target shows near the bottom, and dropping the bubble on
 * it closes the bubble (like chat heads). The notification's Stop still works. Long press no longer
 * closes it.
 *
 * Photo mode: while dragging, a second target beside
 * Close switches between screenshot mode and photo mode. In photo mode the bubble carries a small live
 * camera window (photo/CameraWindowView) joined to it; a tap takes a photo instead of the screen, a hold
 * takes one into the markup editor. Dragging the bubble off the side tucks the window into a tab and
 * turns the camera off. The camera runs inside THIS foreground service, with the extra type "camera";
 * Android only lets a service gain that type while one of the app's screens is on top, so the first
 * switch to photo mode goes through ClaudeBubbleActivity (see enablePhoto()).
 *
 * Talk mode: a double tap cycles Screenshot -> Photo -> Talk. In Talk mode a tap
 * opens a small glowing words box (talk/Talk) and listens; the next tap sends just the words. A hold
 * listens while it lasts, and letting go sends.
 * The microphone works behind other apps for the same reason the camera does: the service gains the
 * extra type "microphone", which Android allows only while one of our screens is on top, so the first
 * switch to Talk mode goes through ClaudeBubbleActivity too (see enableTalk()).
 */
class ClaudeBubbleService : Service() {

    companion object {
        const val ACTION_START = "com.monkeyhouse.claudebubble.START"
        const val ACTION_STOP = "com.monkeyhouse.claudebubble.STOP"
        const val EXTRA_RESULT_CODE = "result_code"
        const val EXTRA_RESULT_DATA = "result_data"
        private const val CHANNEL = "claude_bubble"
        private const val NOTIFICATION_ID = 7757  // any number; 7757 for Claude's #D97757
        private const val BUBBLE_DP = 52
        // The window is a little bigger than the disc: the artwork (ic_claude_bubble, 256 units) has
        // a 240-unit disc, and the camera badge reaches just past it. EDGE_DP is measured to the
        // window, so the disc still sits about 6 dp from the screen edge.
        private const val BOX_PER_DISC = 256f / 240f
        private const val EDGE_DP = 4
        private const val HIDE_MS = 150L
        /** How long a tap waits for a second tap (a double tap switches modes). */
        private const val DOUBLE_TAP_MS = 250L
        /** After a new Start, wait for Android's box to leave the screen before the screenshot. */
        private const val RESHOOT_MS = 700L
        /** The camera stops after 5 minutes without a tap (battery). */
        private const val IDLE_MS = 5 * 60 * 1000L
        const val PREFS = "settings"
        const val PREF_PHOTO = "photo_mode"
        const val PREF_LENS = "lens"
        const val PREF_WINDOW_SIZE = "window_size"
        const val PREF_TALK = "talk_mode"

        /** True while the bubble is on: the tile and the turn-on screen read it. */
        @Volatile
        var running = false
            private set

        private var instance: WeakReference<ClaudeBubbleService>? = null

        /** The markup editor opened or closed: hide the bubble (and the camera window) while it is open. */
        fun editorOpen(open: Boolean) {
            instance?.get()?.let { s -> s.main.post { s.onEditor(open) } }
        }

        /**
         * Switch the running bubble to photo mode. Called by ClaudeBubbleActivity while it is on screen,
         * right after the camera permission is granted: that is the moment Android lets the service add
         * the "camera" type. False if Android refused (photo mode then stays off).
         */
        fun enablePhoto(): Boolean = instance?.get()?.enablePhotoNow() ?: false

        /** The camera was refused: a double tap in screenshot mode goes on to Talk mode instead. */
        fun photoRefused() { instance?.get()?.let { s -> s.main.post { s.skipPhoto = true } } }

        /**
         * Switch the running bubble to Talk mode (and start listening if [listen]). Called by
         * ClaudeBubbleActivity while it is on screen, right after the microphone permission is granted:
         * the moment Android lets the service add the "microphone" type. False if Android refused.
         */
        fun enableTalk(listen: Boolean): Boolean = instance?.get()?.enableTalkNow(listen) ?: false

        /** The microphone was refused: Talk mode anyway, with the box saying how to turn the mic on. */
        fun talkWithoutMic() { instance?.get()?.let { s -> s.main.post { s.enterTalk(announce = true); s.talk?.start() } } }

        /** Called on the main thread when the bubble turns on or off (the app screen sets it). */
        var modeListener: (() -> Unit)? = null

        /**
         * The intro's "Send your first shot" is about the hold. While it shows, a tap (false) or a double tap
         * (true) is handed to it first; when it answers true, the bubble does nothing.
         */
        var onlyHold: ((double: Boolean) -> Boolean)? = null
    }

    private val main = Handler(Looper.getMainLooper())
    private lateinit var windowManager: WindowManager
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private val sendQueue = Executors.newSingleThreadExecutor()

    // The newest frame the screen mirror has produced. Older ones are closed straight away so the
    // mirror never runs out of buffers; we only ever need "what is on screen right now".
    private val frameLock = Any()
    private var latest: Image? = null

    private var bubble: BubbleView? = null
    private var params: WindowManager.LayoutParams? = null
    private var target: TargetsView? = null
    private var busy = false
    private var editorShowing = false

    // Photo mode -----------------------------------------------------------------------------------
    private val prefs by lazy { getSharedPreferences(PREFS, MODE_PRIVATE) }
    private var photoMode = false
    private var tucked = false
    private var paused = false
    private var lensIndex = PhotoLayout.LENS_DEFAULT
    /** The camera window's pinch size (PhotoLayout.SIZE_*), remembered between sessions. */
    private var windowSize = PhotoLayout.SIZE_DEFAULT
    /** The service runs with the "camera" type too (so the camera may run behind other apps). */
    private var cameraTypeOn = false
    private var camWindow: CameraWindowView? = null
    private var camParams: WindowManager.LayoutParams? = null
    private var tab: TabView? = null
    private var tabParams: WindowManager.LayoutParams? = null
    private var camera: PhotoCamera? = null
    /** The window's drag handler, made on its first touch (it needs the bubble's params). */
    private var windowTouch: DragTouch? = null
    private val idleStop = Runnable { pauseCamera() }

    // Talk mode ------------------------------------------------------------------------------------
    private var talkMode = false
    /** The service runs with the "microphone" type too (so the bubble may listen behind other apps). */
    private var micTypeOn = false
    private var talk: Talk? = null
    /** The camera was refused this session: the double tap skips photo mode. */
    private var skipPhoto = false

    private val mode: Mode get() = when {
        photoMode -> Mode.PHOTO
        talkMode -> Mode.TALK
        else -> Mode.SCREENSHOT
    }

    /** The foreground types the service has now, plus [add] (the screen capture's only while it runs). */
    private fun fgTypes(add: Int = 0): Int =
        (if (projection != null) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0) or
            (if (cameraTypeOn) ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA else 0) or
            (if (micTypeOn) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0) or add

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            main.post {
                // Android 15 ends every screen share when the phone locks, and no app can stop that.
                // Then the bubble stays (photo mode needs no screen capture at all) and the next
                // screenshot asks Android's Start box again ("make sure that it stays open
                // when I lock my phone and come back"). A stop with the phone unlocked is the user tapping
                // Stop in the status bar: close everything, as before.
                val locked = getSystemService(KeyguardManager::class.java).isKeyguardLocked ||
                    !getSystemService(PowerManager::class.java).isInteractive
                if (locked) stopCapture() else stopSelf()
            }
        }
    }

    /** A screenshot asked for while the capture was off (after a lock): taken once Start is tapped. */
    private var pendingShot: Boolean? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        instance = WeakReference(this)
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.claude_bubble), NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (projection != null) return START_NOT_STICKY  // already on
        val code = intent?.getIntExtra(EXTRA_RESULT_CODE, 0) ?: 0
        val data = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_RESULT_DATA, Intent::class.java) }
        if (bubble != null) {
            // The bubble is still up and the capture ended (the phone was locked): start the capture
            // again with the new Start, keeping everything else as it is.
            restartCapture(code, data)
            return START_NOT_STICKY
        }
        // Foreground first (Android 14 requires it before getMediaProjection). The turn-on screen is still
        // on top here, so if photo mode was on last time the "camera" type can come along now.
        photoMode = prefs.getBoolean(PREF_PHOTO, false)
        talkMode = !photoMode && prefs.getBoolean(PREF_TALK, false)
        lensIndex = prefs.getInt(PREF_LENS, PhotoLayout.LENS_DEFAULT).coerceIn(0, PhotoLayout.LENS_LABELS.size - 1)
        windowSize = PhotoLayout.clampSize(prefs.getFloat(PREF_WINDOW_SIZE, PhotoLayout.SIZE_DEFAULT))
        if (photoMode && hasCameraPermission()) {
            cameraTypeOn = runCatching {
                startForeground(NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA)
            }.isSuccess
        }
        if (talkMode && hasMicPermission()) {
            micTypeOn = runCatching {
                startForeground(NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
            }.isSuccess
        }
        if (!cameraTypeOn && !micTypeOn) {
            photoMode = false
            // Talk mode stays without the type: the first tap asks for it through ClaudeBubbleActivity.
            startForeground(NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        }
        if (data == null || !startCapture(code, data)) {
            Toast.makeText(this, "${ClaudeBubble.NAME} couldn't start the screen capture", Toast.LENGTH_LONG).show()
            stopSelf()
            return START_NOT_STICKY
        }
        showBubble()
        talk = Talk(this, windowManager, sendQueue) { bubbleCx() to bubbleCy() }
        if (photoMode) enterPhoto(announce = false)
        if (talkMode) bubble?.mode = Mode.TALK
        running = true
        refreshTile()
        modeListener?.invoke()
        // Not sticky: a consent can't be reused, so after a crash the user turns it on again.
        return START_NOT_STICKY
    }

    // Screen capture -----------------------------------------------------------------------------

    /** After a lock: foreground again (Android 14 asks for it before each new capture), then capture. */
    private fun restartCapture(code: Int, data: Intent?) {
        // The camera and microphone types come along: ClaudeBubbleActivity is on top right now.
        runCatching { startForeground(NOTIFICATION_ID, buildNotification(), fgTypes(ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)) }
        val want = pendingShot
        pendingShot = null
        if (data == null || !startCapture(code, data)) {
            Toast.makeText(this, "${ClaudeBubble.NAME} couldn't start the screen capture", Toast.LENGTH_LONG).show()
            return
        }
        // Take the screenshot the user asked for, once Android's Start box has gone from the screen.
        if (want != null) main.postDelayed({ shoot(markUp = want) }, RESHOOT_MS)
    }

    /** Ask Android's Start box again (the capture ended when the phone locked). */
    private fun askCaptureAgain(markUp: Boolean) {
        pendingShot = markUp
        startActivity(
            Intent(this, ClaudeBubbleActivity::class.java)
                .setAction(ClaudeBubbleActivity.ACTION_CAPTURE_AGAIN)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /** End the screen capture but keep the bubble (also the first half of closing everything). */
    private fun stopCapture() {
        display?.release()
        display = null
        synchronized(frameLock) {
            latest?.close()
            latest = null
        }
        reader?.close()
        reader = null
        projection?.let {
            it.unregisterCallback(projectionCallback)
            it.stop()  // ends the status-bar capture chip too
        }
        projection = null
        captureThread?.quitSafely()
        captureThread = null
    }

    private fun startCapture(code: Int, data: Intent): Boolean {
        val mpm = getSystemService(MediaProjectionManager::class.java)
        val mp = runCatching { mpm.getMediaProjection(code, data) }.getOrNull() ?: return false
        projection = mp
        val thread = HandlerThread("claude-bubble").also { it.start() }
        captureThread = thread
        captureHandler = Handler(thread.looper)
        mp.registerCallback(projectionCallback, main)  // before createVirtualDisplay, as Android asks
        val (w, h, dpi) = mirrorSize()
        val r = newReader(w, h)
        reader = r
        display = runCatching {
            mp.createVirtualDisplay(
                "claude-bubble", w, h, dpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, r.surface, null, captureHandler
            )
        }.getOrNull()
        return display != null
    }

    /**
     * The mirror is made at most 1568 px on the long side (Claude's image size) instead of the full
     * 1440 x 3088: Android scales the screen into it for free, and every frame is 4x smaller to copy.
     */
    private fun mirrorSize(): Triple<Int, Int, Int> {
        val b = windowManager.maximumWindowMetrics.bounds
        val (w, h) = ClaudeBubble.fitLongSide(b.width(), b.height())
        val dpi = (resources.configuration.densityDpi * w.toFloat() / b.width()).roundToInt().coerceAtLeast(1)
        return Triple(w, h, dpi)
    }

    @SuppressLint("WrongConstant")  // RGBA_8888 is the documented format for screen mirrors
    private fun newReader(w: Int, h: Int): ImageReader =
        ImageReader.newInstance(w, h, PixelFormat.RGBA_8888, 3).apply {
            setOnImageAvailableListener({ r ->
                val img = runCatching { r.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
                synchronized(frameLock) {
                    latest?.close()
                    latest = img
                }
            }, captureHandler)
        }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        // The phone turned: point the SAME virtual display at a new, turned ImageReader (a second
        // virtual display isn't allowed), then put the bubble back on a side edge.
        val vd = display ?: return
        val (w, h, dpi) = mirrorSize()
        val old = reader ?: return
        if (old.width != w || old.height != h) {
            val r = newReader(w, h)
            vd.resize(w, h, dpi)
            vd.surface = r.surface
            reader = r
            synchronized(frameLock) {
                latest?.close()
                latest = null
            }
            old.close()
        }
        params?.let { p ->
            if (photoMode) {
                moveBubbleTo(PhotoLayout.clampX(bubbleCx(), screenWidth().toFloat()), PhotoLayout.clampY(bubbleCy(), screenHeight().toFloat()))
            } else {
                p.y = p.y.coerceIn(0, screenHeight() - p.height)
                snapToEdge(animate = false)
            }
        }
        // The target strip follows the new screen height.
        target?.let { t ->
            val lp = t.layoutParams as WindowManager.LayoutParams
            lp.height = (screenHeight() * TargetsView.STRIP).roundToInt()
            lp.y = screenHeight() - lp.height
            t.screenH = screenHeight()
            runCatching { windowManager.updateViewLayout(t, lp) }
        }
        talk?.relayout()
    }

    // Tap: take the screen and send it. Hold: take it and open the editor. ------------------------

    /**
     * Double tap the bubble = switch between screenshots and photos. So a single tap waits DOUBLE_TAP_MS for a second one before it shoots.
     * Since 0.5.0 the double tap cycles three modes: Screenshot -> Photo -> Talk -> Screenshot.
     */
    private var tapWaiting = false

    private fun tapOrDoubleTap() {
        if (tapWaiting) {
            tapWaiting = false
            pendingTap?.let { main.removeCallbacks(it) }
            tick(VibrationEffect.EFFECT_HEAVY_CLICK)
            if (onlyHold?.invoke(true) == true) return
            nextMode()
            return
        }
        tapWaiting = true
        val r = Runnable { tapWaiting = false; onTap() }
        pendingTap = r
        main.postDelayed(r, DOUBLE_TAP_MS)
    }

    private var pendingTap: Runnable? = null

    /**
     * The second press has started: stop the waiting tap now, or it would shoot while the finger is
     * still down (a slow double tap would take two screenshots, and a hold would never reach the editor).
     * The lift decides: a tap = double tap, a hold = editor, a drag = the first tap is dropped.
     */
    private fun secondPressDown() {
        if (tapWaiting) pendingTap?.let { main.removeCallbacks(it) }
    }

    /** A hold on the second press is a hold, not a double tap: drop the waiting tap. */
    private fun dropWaitingTap() {
        tapWaiting = false
        pendingTap?.let { main.removeCallbacks(it) }
        pendingTap = null
    }

    private fun onTap() {
        if (busy || onlyHold?.invoke(false) == true) return
        if (!WhereTo.gate(this, open = true)) return
        if (talkMode) { talkTap(); return }
        if (photoMode) { photo(markUp = false); return }
        shoot(markUp = false)
    }

    /** Hide the bubble and take the screen; ask Start again first if the capture ended at a lock. */
    private fun shoot(markUp: Boolean) {
        if (busy) return
        if (projection == null) { askCaptureAgain(markUp); return }
        val view = bubble ?: return
        busy = true
        if (markUp) tick(VibrationEffect.EFFECT_CLICK)
        view.visibility = View.INVISIBLE
        val hiddenAt = System.nanoTime()
        main.postDelayed({ grab(hiddenAt, 0, markUp) }, HIDE_MS)
    }

    private fun onHold() {
        dropWaitingTap()
        if (busy) return
        val view = bubble ?: return
        if (BuildConfig.PUBLIC_BUILD && !WhereTo.gate(this, open = true)) return
        if (talkMode) { tick(VibrationEffect.EFFECT_CLICK); talkHold(); return }
        if (photoMode) { tick(VibrationEffect.EFFECT_CLICK); photo(markUp = true); return }
        shoot(markUp = true)
    }

    /** Hand the shot to the markup editor. The bubble stays hidden until the editor closes. */
    private fun openEditor(frame: Image) {
        val bmp = runCatching { frame.use { toBitmap(it) } }.getOrNull()
        busy = false
        if (bmp == null) {
            bubble?.visibility = View.VISIBLE
            Toast.makeText(this, "Couldn't capture the screen", Toast.LENGTH_SHORT).show()
            return
        }
        MarkupActivity.shot = bmp
        editorShowing = true
        // Allowed from the background because the app may draw over other apps.
        startActivity(Intent(this, MarkupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /**
     * Take the newest frame drawn after the bubble disappeared. Mirror frames are stamped with the
     * same clock as System.nanoTime(). A still screen may send no new frame, so after a few short
     * retries we settle for the newest one there is.
     */
    private fun grab(hiddenAt: Long, attempt: Int, markUp: Boolean) {
        val fresh = synchronized(frameLock) {
            latest?.takeIf { it.timestamp >= hiddenAt }?.also { latest = null }
        }
        if (fresh == null && attempt < 4) {
            main.postDelayed({ grab(hiddenAt, attempt + 1, markUp) }, 80)
            return
        }
        val frame = fresh ?: synchronized(frameLock) { latest.also { latest = null } }
        if (markUp && frame != null) {
            openEditor(frame)
            return
        }
        bubble?.let {
            it.visibility = View.VISIBLE
            it.flash()
        }
        tick()
        if (frame == null) {
            busy = false
            Toast.makeText(this, "Couldn't capture the screen", Toast.LENGTH_SHORT).show()
            return
        }
        sendQueue.execute {
            WhereTo.send(this, Shot(GitHub.Kind.SCREENSHOT, noPicture = "Couldn't capture the screen") {
                val bmp = frame.use { toBitmap(it) }
                ClaudeBubble.toJpeg(bmp).also { bmp.recycle() }
            }) { busy = false }
        }
    }

    /** An RGBA frame to a Bitmap. Rows can carry padding at the end, which is cropped off. */
    private fun toBitmap(img: Image): Bitmap {
        val plane = img.planes[0]
        val rowPixels = plane.rowStride / plane.pixelStride
        val padded = Bitmap.createBitmap(rowPixels, img.height, Bitmap.Config.ARGB_8888)
        // Some phones leave the padding off the last row, so the buffer is a little short of a
        // full padded bitmap; copy it into one that is long enough.
        val need = plane.rowStride * img.height
        val src = plane.buffer
        padded.copyPixelsFromBuffer(
            if (src.remaining() >= need) src else ByteBuffer.allocate(need).put(src).also { it.rewind() }
        )
        if (rowPixels == img.width) return padded
        val exact = Bitmap.createBitmap(padded, 0, 0, img.width, img.height)
        padded.recycle()
        return exact
    }

    private fun tick(effect: Int = VibrationEffect.EFFECT_TICK) {
        val v = (getSystemService(VIBRATOR_MANAGER_SERVICE) as VibratorManager).defaultVibrator
        v.vibrate(VibrationEffect.createPredefined(effect))
    }

    // The bubble window --------------------------------------------------------------------------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()
    private fun screenWidth() = windowManager.currentWindowMetrics.bounds.width()
    private fun screenHeight() = windowManager.currentWindowMetrics.bounds.height()

    @SuppressLint("ClickableViewAccessibility")  // the bubble handles tap, hold and drag itself
    private fun showBubble() {
        // Order matters: overlay windows stack in the order they are added. The camera window and the
        // tab go first so the bubble draws over them; the Close target goes after the bubble (see showTarget).
        showCameraWindow()
        val size = (dp(BUBBLE_DP) * BOX_PER_DISC).roundToInt()
        val p = WindowManager.LayoutParams(
            size, size,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            // Not focusable: typing and the back button keep going to the app underneath. No limits: in
            // photo mode the bubble may hang a little past the edge, which is how it tucks.
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            x = screenWidth() - size - dp(EDGE_DP)
            y = screenHeight() / 3
        }
        val view = BubbleView(this)
        view.contentDescription = getString(R.string.claude_bubble)
        view.setOnTouchListener(DragTouch(p, fromWindow = false))
        windowManager.addView(view, p)
        bubble = view
        params = p
        // Added after the bubble so the Close target draws above it (demo: targets z 6, bubble z 5) and the user
        // sees the target light up under his finger. The strip never takes touches, so the bubble still drags.
        showTarget()
    }

    /**
     * A still tap sends; a hold (the Hold time setting) opens the editor; a drag moves the bubble and
     * shows the Close target. Letting go on Close closes the bubble (since 0.5.5 there is no mode target:
     * the double tap and the app's mode chips switch modes). Otherwise, in screenshot mode it glides to the nearer side edge; in
     * photo mode it stays where it is let go, or tucks if it was let go at the very edge.
     * The camera window uses the same handler (fromWindow): dragging it moves both, a tap on it wakes a
     * paused camera.
     */
    private inner class DragTouch(private val p: WindowManager.LayoutParams, private val fromWindow: Boolean) : View.OnTouchListener {
        private val slop = ViewConfiguration.get(this@ClaudeBubbleService).scaledTouchSlop
        private var downX = 0f
        private var downY = 0f
        private var startX = 0
        private var startY = 0
        private var startCx = 0f
        private var startCy = 0f
        private var dragging = false
        private var held = false
        private var overClose = false
        private val hold = Runnable {
            held = true
            onHold()
        }

        override fun onTouch(v: View, e: MotionEvent): Boolean {
            val bp = params ?: return true
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    downX = e.rawX; downY = e.rawY
                    startX = bp.x; startY = bp.y
                    startCx = bubbleCx(); startCy = bubbleCy()
                    dragging = false; held = false; overClose = false
                    if (!fromWindow) {
                        secondPressDown()
                        main.postDelayed(hold, ClaudeBubble.holdMs(this@ClaudeBubbleService).toLong())
                    }
                }
                MotionEvent.ACTION_MOVE -> {
                    val dx = e.rawX - downX
                    val dy = e.rawY - downY
                    if (!dragging && !held && hypot(dx, dy) > slop) {
                        dragging = true
                        main.removeCallbacks(hold)
                        dropWaitingTap()
                        target?.visibility = View.VISIBLE
                        camWindow?.alpha = 0.45f  // the target shows through while dragging
                        resetIdle()
                    }
                    if (dragging) {
                        if (photoMode) {
                            val w = screenWidth().toFloat(); val h = screenHeight().toFloat()
                            val cx = PhotoLayout.clampX(startCx + dx, w)
                            if (tucked && PhotoLayout.shouldUntuck(cx, w)) untuck(moveBubble = false)
                            moveBubbleTo(cx, PhotoLayout.clampY(startCy + dy, h))
                        } else {
                            bp.x = (startX + dx).roundToInt().coerceIn(0, screenWidth() - bp.width)
                            bp.y = (startY + dy).roundToInt().coerceIn(0, screenHeight() - bp.height)
                            bubble?.let { b -> runCatching { windowManager.updateViewLayout(b, bp) } }
                        }
                        val t = target
                        if (t != null) {
                            val oc = PhotoLayout.hit(e.rawX, e.rawY, t.center(screenWidth()), resources.displayMetrics.density)
                            if (oc != overClose) {
                                if (oc) tick()
                                overClose = oc
                                t.setHot(oc)
                            }
                        }
                    }
                }
                MotionEvent.ACTION_UP -> {
                    main.removeCallbacks(hold)
                    endDrag()
                    when {
                        dragging && overClose -> {
                            tick(VibrationEffect.EFFECT_HEAVY_CLICK)
                            Toast.makeText(this@ClaudeBubbleService, "${ClaudeBubble.NAME} off", Toast.LENGTH_SHORT).show()
                            stopSelf()
                        }
                        dragging && photoMode -> if (!tucked && PhotoLayout.shouldTuck(bubbleCx(), screenWidth().toFloat())) tuck()
                        dragging -> { snapToEdge(animate = true); talk?.relayout() }
                        fromWindow -> wakeFromWindow()
                        !held -> tapOrDoubleTap()
                        else -> talkHoldEnded(lost = false)
                    }
                }
                MotionEvent.ACTION_CANCEL -> {
                    main.removeCallbacks(hold)
                    dropWaitingTap()
                    talkHoldEnded(lost = true)
                    endDrag()
                    if (dragging && !photoMode) snapToEdge(animate = true)
                }
            }
            return true
        }
    }

    private val pinch = Pinch()

    /**
     * Two fingers on the camera window resize it (spread = bigger, pinch = smaller). The second finger
     * cancels the one-finger drag, and the rest of that touch belongs to the pinch, so lifting doesn't
     * take a photo or wake the camera. Spans use screen coordinates because the window itself moves
     * while it resizes.
     */
    private inner class Pinch {
        private var active = false
        private var rebase = false
        private var startSpan = 0f
        private var startSize = PhotoLayout.SIZE_DEFAULT

        private fun span(e: MotionEvent) = hypot(e.getRawX(0) - e.getRawX(1), e.getRawY(0) - e.getRawY(1))

        /** True when the pinch took this event. */
        fun onTouch(e: MotionEvent, drag: DragTouch, v: View): Boolean {
            when (e.actionMasked) {
                MotionEvent.ACTION_DOWN -> active = false
                // A finger added or lifted mid-pinch: measure again from the next move, or the size jumps.
                MotionEvent.ACTION_POINTER_UP -> if (active) rebase = true
                MotionEvent.ACTION_POINTER_DOWN -> if (active) rebase = true else if (e.pointerCount == 2) {
                    val cancel = MotionEvent.obtain(e).apply { action = MotionEvent.ACTION_CANCEL }
                    drag.onTouch(v, cancel)
                    cancel.recycle()
                    active = true
                    rebase = false
                    startSpan = span(e).coerceAtLeast(1f)
                    startSize = windowSize
                    resetIdle()
                    return true
                }
                MotionEvent.ACTION_MOVE -> if (active) {
                    if (e.pointerCount >= 2 && rebase) {
                        rebase = false
                        startSpan = span(e).coerceAtLeast(1f)
                        startSize = windowSize
                    } else if (e.pointerCount >= 2) {
                        val size = PhotoLayout.clampSize(startSize * span(e) / startSpan)
                        if (size != windowSize) {
                            windowSize = size
                            layoutPhoto()
                        }
                    }
                    return true
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (active) {
                    active = false
                    prefs.edit().putFloat(PREF_WINDOW_SIZE, windowSize).apply()
                    return true
                }
            }
            return active
        }
    }

    private fun endDrag() {
        target?.let { it.setHot(false); it.visibility = View.GONE }
        camWindow?.alpha = 1f
    }

    // The Close target ---------------------------------------------------------------------------

    /**
     * A full-width strip at the bottom of the screen that shows the Close target while the
     * bubble is dragged. It never takes touches. It is added after the bubble, so it draws above it,
     * as in the demo.
     */
    private fun showTarget() {
        val h = (screenHeight() * TargetsView.STRIP).roundToInt()
        val p = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT, h,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply {
            gravity = Gravity.TOP or Gravity.START
            y = screenHeight() - h
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
        val view = TargetsView(this, screenHeight())
        view.visibility = View.GONE
        runCatching { windowManager.addView(view, p) }.onSuccess { target = view }
    }

    // Photo mode ---------------------------------------------------------------------------------

    private fun hasCameraPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED

    private fun discPx() = dp(BUBBLE_DP).toFloat()
    private fun bubbleCx(): Float = params?.let { it.x + it.width / 2f } ?: 0f
    private fun bubbleCy(): Float = params?.let { it.y + it.height / 2f } ?: 0f

    /** Put the bubble's centre at (cx, cy) and the camera window or tab with it. */
    private fun moveBubbleTo(cx: Float, cy: Float) {
        val p = params ?: return
        p.x = (cx - p.width / 2f).roundToInt()
        p.y = (cy - p.height / 2f).roundToInt()
        bubble?.let { runCatching { windowManager.updateViewLayout(it, p) } }
        layoutPhoto()
    }

    /** The camera window and the tab, made once (hidden) so they stack under the bubble. */
    @SuppressLint("ClickableViewAccessibility")
    private fun showCameraWindow() {
        val win = CameraWindowView(this)
        win.visibility = View.GONE
        win.setLens(lensIndex)
        win.lens.setOnClickListener { cycleLens() }
        win.flashChip.setOnClickListener { toggleFlash() }
        val cp = WindowManager.LayoutParams(
            1, 1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
        runCatching { windowManager.addView(win, cp) }.onSuccess {
            camWindow = win
            camParams = cp
            // Touches on the shadow margin around the window aren't the window: let only the card drag.
            win.card.setOnTouchListener { v, e ->
                val p = params ?: return@setOnTouchListener false
                val drag = windowTouch ?: DragTouch(p, fromWindow = true).also { windowTouch = it }
                if (pinch.onTouch(e, drag, v)) true else drag.onTouch(v, e)
            }
        }
        val t = TabView(this, onRight = true)
        t.visibility = View.GONE
        t.setOnClickListener { untuck(moveBubble = true) }
        val tp = WindowManager.LayoutParams(
            1, 1, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT,
        ).apply { gravity = Gravity.TOP or Gravity.START }
        runCatching { windowManager.addView(t, tp) }.onSuccess { tab = t; tabParams = tp }
        camera = PhotoCamera(this, win.preview) { state -> onCameraState(state) }
        camera?.zoom = PhotoLayout.LENS_RATIOS[lensIndex]
    }

    /** Lay out the camera window or the tab around the bubble (the demo's lay()). */
    private fun layoutPhoto() {
        val win = camWindow ?: return
        val t = tab ?: return
        val showWindow = photoMode && !tucked && !editorShowing
        val showTab = photoMode && tucked && !editorShowing
        val w = screenWidth().toFloat(); val h = screenHeight().toFloat()
        val bx = bubbleCx(); val by = bubbleCy(); val bw = discPx()
        if (showWindow) {
            val box = PhotoLayout.window(bx, by, bw, w, h, windowSize)
            val m = dp(CameraWindowView.MARGIN_DP)
            camParams?.let { cp ->
                cp.x = box.x.roundToInt() - m
                cp.y = box.y.roundToInt() - m
                cp.width = box.w.roundToInt() + 2 * m
                cp.height = box.h.roundToInt() + 2 * m
                runCatching { windowManager.updateViewLayout(win, cp) }
            }
            win.setLensOnLeft(PhotoLayout.lensOnLeft(bx, w))
        }
        win.visibility = if (showWindow) View.VISIBLE else View.GONE
        if (showTab) {
            val box = PhotoLayout.tab(bx, by, bw, w, h)
            t.onRight = PhotoLayout.onRight(bx, w)
            tabParams?.let { tp ->
                tp.x = box.x.roundToInt(); tp.y = box.y.roundToInt()
                tp.width = box.w.roundToInt(); tp.height = box.h.roundToInt()
                runCatching { windowManager.updateViewLayout(t, tp) }
            }
            t.invalidateOutline(); t.invalidate()
        }
        t.visibility = if (showTab) View.VISIBLE else View.GONE
        bubble?.mode = mode
    }

    /** Switch to photo mode (double tap or mode chip): now if allowed, else let the see-through screen ask first. */
    private fun askForPhoto() {
        if (cameraTypeOn && hasCameraPermission()) {
            enterPhoto(announce = true)
            return
        }
        // The camera permission and the "camera" type both need one of our screens on top.
        startActivity(
            Intent(this, ClaudeBubbleActivity::class.java)
                .setAction(ClaudeBubbleActivity.ACTION_PHOTO)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /** Called by the see-through screen while it is on top (see the companion's enablePhoto). */
    private fun enablePhotoNow(): Boolean {
        if (!hasCameraPermission()) return false
        if (!cameraTypeOn) {
            // After a lock there is no capture (and no fresh Start), so Android may refuse the
            // mediaProjection type: ask for the camera alone then. restartCapture adds it back.
            cameraTypeOn = runCatching {
                startForeground(NOTIFICATION_ID, buildNotification(), fgTypes(ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA))
            }.isSuccess
        }
        if (!cameraTypeOn) return false
        main.post { enterPhoto(announce = true) }
        return true
    }

    private fun enterPhoto(announce: Boolean) {
        if (talkMode) { talk?.leave(); talkMode = false; prefs.edit().putBoolean(PREF_TALK, false).apply() }
        photoMode = true
        tucked = false
        paused = false
        prefs.edit().putBoolean(PREF_PHOTO, true).apply()
        camWindow?.setNote(null)
        // The demo's starting place: 86% across, half way down.
        val w = screenWidth().toFloat(); val h = screenHeight().toFloat()
        moveBubbleTo(w * PhotoLayout.SHOWN_X, h * 0.5f)
        if (!editorShowing) camera?.start(showPreview = true)
        resetIdle()
        if (announce) Toast.makeText(this, "Photo mode", Toast.LENGTH_SHORT).show()
        modeListener?.invoke()
    }

    private fun leavePhoto(announce: Boolean = true) {
        photoMode = false
        tucked = false
        paused = false
        prefs.edit().putBoolean(PREF_PHOTO, false).apply()
        main.removeCallbacks(idleStop)
        camera?.torch = false
        camWindow?.setFlash(false)
        camera?.stop()
        params?.let { it.y = (screenHeight() * 0.5f - it.height / 2f).roundToInt() }
        layoutPhoto()
        snapToEdge(animate = false)
        if (announce) Toast.makeText(this, "Screenshot mode", Toast.LENGTH_SHORT).show()
        modeListener?.invoke()
    }

    // Talk mode ----------------------------------------------------------------------------------

    private fun hasMicPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** The double tap: Screenshot -> Photo -> Talk -> Screenshot. */
    private fun nextMode() {
        when (mode) {
            // Camera refused earlier this session: go straight on to Talk, or Talk could never be reached.
            Mode.SCREENSHOT -> if (skipPhoto && !hasCameraPermission()) askForTalk(listen = false) else askForPhoto()
            Mode.PHOTO -> { leavePhoto(announce = false); askForTalk(listen = false) }
            Mode.TALK -> leaveTalk()
        }
    }

    /** Switch to Talk mode now if the service may already listen, else let the see-through screen ask first. */
    private fun askForTalk(listen: Boolean) {
        if (micTypeOn && hasMicPermission()) {
            enterTalk(announce = !listen)
            if (listen) talk?.start(held = holdingTalk)
            return
        }
        // The microphone permission and the "microphone" type both need one of our screens on top.
        startActivity(
            Intent(this, ClaudeBubbleActivity::class.java)
                .setAction(ClaudeBubbleActivity.ACTION_TALK)
                .putExtra(ClaudeBubbleActivity.EXTRA_LISTEN, listen)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    /** Called by the see-through screen while it is on top (see the companion's enableTalk). */
    private fun enableTalkNow(listen: Boolean): Boolean {
        if (!hasMicPermission()) return false
        if (!micTypeOn) {
            micTypeOn = runCatching {
                startForeground(NOTIFICATION_ID, buildNotification(), fgTypes(ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE))
            }.isSuccess
        }
        if (!micTypeOn) return false
        main.post {
            if (!talkMode) enterTalk(announce = !listen)
            if (listen) talk?.start(held = holdingTalk)
        }
        return true
    }

    private fun enterTalk(announce: Boolean) {
        if (photoMode) leavePhoto(announce = false)
        talkMode = true
        prefs.edit().putBoolean(PREF_TALK, true).apply()
        bubble?.mode = Mode.TALK
        if (announce) Toast.makeText(this, "Talk mode", Toast.LENGTH_SHORT).show()
        modeListener?.invoke()
    }

    private fun leaveTalk() {
        // Words already heard go on the clipboard ("Your words were copied.") instead of being lost.
        val copied = talk?.leave() ?: false
        talkMode = false
        prefs.edit().putBoolean(PREF_TALK, false).apply()
        bubble?.mode = Mode.SCREENSHOT
        if (!copied) Toast.makeText(this, "Screenshot mode", Toast.LENGTH_SHORT).show()
        modeListener?.invoke()
    }

    /** A finger is holding the bubble down in Talk mode. */
    private var holdingTalk = false

    /** A hold in Talk mode: listen while it lasts; letting go sends (0.6.14). */
    private fun talkHold() {
        val t = talk ?: return
        holdingTalk = true
        if (!t.open && hasMicPermission() && !micTypeOn) { askForTalk(listen = true); return }
        t.hold()
    }

    /** The hold ended: he let go, or ([lost]) Android took the touch away. */
    private fun talkHoldEnded(lost: Boolean) {
        if (!holdingTalk) return
        holdingTalk = false
        if (lost) talk?.holdLost() else talk?.letGo()
    }

    /** A tap in Talk mode: open the words box and listen, or stop and send. */
    private fun talkTap() {
        val t = talk ?: return
        // Listening needs the "microphone" type; get it first (the box then opens already listening).
        if (!t.open && hasMicPermission() && !micTypeOn) { askForTalk(listen = true); return }
        t.tap()
    }

    /** Let go at the very edge: the window tucks into a tab and the camera turns off at once. */
    private fun tuck() {
        tucked = true
        main.removeCallbacks(idleStop)
        camera?.stop()
        moveBubbleTo(PhotoLayout.tuckedX(bubbleCx(), screenWidth().toFloat()), bubbleCy())
        Toast.makeText(this, "Camera window tucked, camera off", Toast.LENGTH_SHORT).show()
    }

    /** The tab was tapped (moveBubble) or the bubble was dragged back toward the middle. */
    private fun untuck(moveBubble: Boolean) {
        if (!tucked) return
        tucked = false
        paused = false
        camWindow?.setNote(null)
        if (moveBubble) moveBubbleTo(PhotoLayout.shownX(bubbleCx(), screenWidth().toFloat()), bubbleCy()) else layoutPhoto()
        camera?.start(showPreview = true)
        resetIdle()
        if (moveBubble) Toast.makeText(this, "Camera on", Toast.LENGTH_SHORT).show()
    }

    /** The flash chip: the light on or off. Starts off each time photo mode starts (no surprise light). */
    private fun toggleFlash() {
        val on = !(camera?.torch ?: false)
        camera?.torch = on
        camWindow?.setFlash(on)
        wakeFromWindow()
    }

    private fun cycleLens() {
        lensIndex = PhotoLayout.nextLens(lensIndex)
        prefs.edit().putInt(PREF_LENS, lensIndex).apply()
        camWindow?.setLens(lensIndex)
        camera?.zoom = PhotoLayout.LENS_RATIOS[lensIndex]
        wakeFromWindow()
    }

    /** A tap on the window: wakes a paused camera (or retries one that failed). */
    private fun wakeFromWindow() {
        if (!photoMode || tucked) return
        if (paused || camera?.state == PhotoCamera.State.FAILED || camera?.state == PhotoCamera.State.OFF) {
            paused = false
            camWindow?.setNote(null)
            camera?.start(showPreview = true)
        }
        resetIdle()
    }

    private fun resetIdle() {
        main.removeCallbacks(idleStop)
        if (photoMode && !tucked) main.postDelayed(idleStop, IDLE_MS)
    }

    /** 5 minutes without a tap: the camera stops and the window says how to wake it. */
    private fun pauseCamera() {
        if (!photoMode || tucked || editorShowing) return
        paused = true
        camera?.stop()
        camWindow?.setNote(CameraWindowView.PAUSED)
    }

    private fun onCameraState(state: PhotoCamera.State) {
        val win = camWindow ?: return
        when (state) {
            PhotoCamera.State.IN_USE -> win.setNote(CameraWindowView.IN_USE)
            PhotoCamera.State.FAILED -> win.setNote(CameraWindowView.FAILED)
            PhotoCamera.State.LIVE -> win.setNote(if (paused) CameraWindowView.PAUSED else null)
            PhotoCamera.State.OFF -> win.setNote(if (paused) CameraWindowView.PAUSED else null)
            PhotoCamera.State.STARTING -> Unit
        }
    }

    @Suppress("DEPRECATION")  // a service has no display of its own; the default display is the phone's
    private fun rotation() = windowManager.defaultDisplay.rotation

    /**
     * Tap (or hold) in photo mode: take a photo with the bubble's camera. The bubble and the window are
     * never in it (it comes from the camera, not the screen). Tucked, the camera wakes for it first.
     */
    private fun photo(markUp: Boolean) {
        val cam = camera ?: return
        if (busy) return
        busy = true
        val wasTucked = tucked
        if (wasTucked) cam.start(showPreview = false)
        else if (paused || cam.state == PhotoCamera.State.OFF || cam.state == PhotoCamera.State.FAILED) {
            paused = false
            camWindow?.setNote(null)
            cam.start(showPreview = true)
        }
        resetIdle()
        cam.takePhoto(rotation(), ClaudeBubble.LONG_SIDE) { bmp ->
            val lensUsed = cam.lensUsed()
            if (tucked && !editorShowing) cam.stop()
            if (bmp == null) {
                busy = false
                val inUse = cam.state == PhotoCamera.State.IN_USE
                Toast.makeText(this, if (inUse) CameraWindowView.IN_USE else "Couldn't take the photo", Toast.LENGTH_SHORT).show()
                return@takePhoto
            }
            if (markUp) {
                openPhotoEditor(bmp, lensUsed)
                return@takePhoto
            }
            camWindow?.flash()
            tick()
            if (wasTucked) Toast.makeText(this, "Camera waking… photo taken", Toast.LENGTH_SHORT).show()
            val lens = PhotoLayout.LENS_PLAIN[lensIndex]
            sendQueue.execute {
                WhereTo.send(this, Shot(GitHub.Kind.PHOTO, lens = lens, lensUsed = lensUsed, noPicture = "Couldn't take the photo") {
                    ClaudeBubble.toJpeg(bmp).also { bmp.recycle() }
                }) { busy = false }
            }
        }
    }

    /**
     * Hold in photo mode: the photo goes into the markup editor. The editor fills the screen, so the
     * photo is placed in the middle of a screen-shaped picture (black around it) at its own resolution;
     * MarkupActivity sends just the photo's part back, marks included.
     */
    private fun openPhotoEditor(photo: Bitmap, lensUsed: String?) {
        busy = false
        val sw = screenWidth().toFloat(); val sh = screenHeight().toFloat()
        val (cw, ch) = ClaudeBubble.letterboxSize(photo.width, photo.height, sw / sh)
        val canvasBmp = runCatching { Bitmap.createBitmap(cw, ch, Bitmap.Config.ARGB_8888) }.getOrNull()
        if (canvasBmp == null) {
            photo.recycle()
            Toast.makeText(this, "Couldn't open the photo", Toast.LENGTH_SHORT).show()
            return
        }
        val left = (cw - photo.width) / 2
        val top = (ch - photo.height) / 2
        Canvas(canvasBmp).apply {
            drawColor(0xFF000000.toInt())
            drawBitmap(photo, left.toFloat(), top.toFloat(), null)
        }
        photo.recycle()
        MarkupActivity.shot = canvasBmp
        MarkupActivity.photoRect = Rect(left, top, left + (cw - 2 * left), top + (ch - 2 * top))
        MarkupActivity.photoLens = PhotoLayout.LENS_PLAIN[lensIndex]
        MarkupActivity.photoLensUsed = lensUsed
        editorShowing = true
        onEditor(true)
        startActivity(Intent(this, MarkupActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    /** The editor opened or closed: the bubble, window and tab hide while it is open; the camera rests. */
    private fun onEditor(open: Boolean) {
        editorShowing = open
        bubble?.visibility = if (open) View.INVISIBLE else View.VISIBLE
        if (open) camera?.stop()
        else if (photoMode && !tucked && !paused) { camera?.start(showPreview = true); resetIdle() }
        layoutPhoto()
    }

    private fun snapToEdge(animate: Boolean) {
        val p = params ?: return
        val view = bubble ?: return
        val left = dp(EDGE_DP)
        val right = screenWidth() - p.width - dp(EDGE_DP)
        val target = if (p.x + p.width / 2 < screenWidth() / 2) left else right
        if (!animate) {
            p.x = target
            runCatching { windowManager.updateViewLayout(view, p) }
            return
        }
        ValueAnimator.ofInt(p.x, target).apply {
            duration = 180
            addUpdateListener {
                p.x = it.animatedValue as Int
                if (view.isAttachedToWindow) runCatching { windowManager.updateViewLayout(view, p) }
            }
            start()
        }
    }

    // Notification and tile ----------------------------------------------------------------------

    private fun buildNotification(): Notification {
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ClaudeBubbleService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_claude_spark)
            .setContentTitle(getString(R.string.claude_bubble_on))
            .setContentText(getString(R.string.claude_bubble_how))
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, getString(R.string.claude_bubble_stop), stop)
            .build()
    }

    private fun refreshTile() {
        runCatching { TileService.requestListeningState(this, ComponentName(this, ClaudeBubbleTile::class.java)) }
    }

    override fun onDestroy() {
        running = false
        talk?.close()
        talk = null
        main.removeCallbacksAndMessages(null)
        bubble?.let { runCatching { windowManager.removeView(it) } }
        bubble = null
        target?.let { runCatching { windowManager.removeView(it) } }
        target = null
        camera?.release()
        camera = null
        camWindow?.let { runCatching { windowManager.removeView(it) } }
        camWindow = null
        tab?.let { runCatching { windowManager.removeView(it) } }
        tab = null
        if (instance?.get() === this) instance = null
        stopCapture()
        sendQueue.shutdown()  // an upload already under way still finishes
        stopForeground(STOP_FOREGROUND_REMOVE)
        refreshTile()
        modeListener?.invoke()
        super.onDestroy()
    }
}

/**
 * The white monkey on an orange disc with a mode badge (camera: ic_claude_bubble.xml; phone screen:
 * ic_claude_bubble_screen.xml), with a
 * soft shadow under the disc. flash() blinks the disc white to say "got it".
 */
internal class BubbleView(context: Context) : View(context) {
    // Disc geometry inside the 256-unit artwork: centre (128, 128), radius 120.
    private val cameraArt = requireNotNull(ContextCompat.getDrawable(context, R.drawable.ic_claude_bubble))
    private val screenArt = requireNotNull(ContextCompat.getDrawable(context, R.drawable.ic_claude_bubble_screen))
    private val talkArt = requireNotNull(ContextCompat.getDrawable(context, R.drawable.ic_claude_bubble_talk))
    private var art = screenArt

    /** The badge shows the mode: a phone screen, a camera, or a voice waveform (Talk mode, 0.5.0). */
    var mode = Mode.SCREENSHOT
        set(v) {
            if (v == field) return
            field = v
            art = when (v) { Mode.SCREENSHOT -> screenArt; Mode.PHOTO -> cameraArt; Mode.TALK -> talkArt }
            art.setBounds(0, 0, width, height)
            invalidate()
        }

    /** Photo mode on or off (screenshot mode), as PhotoShots sets it. */
    var photo: Boolean
        get() = mode == Mode.PHOTO
        set(v) { mode = if (v) Mode.PHOTO else Mode.SCREENSHOT }
    private val white = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }
    private var flashAlpha = 0

    init {
        elevation = 4 * resources.displayMetrics.density
        // The view has no background, so give the shadow the disc's shape explicitly.
        outlineProvider = object : ViewOutlineProvider() {
            override fun getOutline(view: View, outline: Outline) {
                val u = view.width / 256f
                outline.setOval(
                    (8 * u).roundToInt(), (8 * u).roundToInt(), (248 * u).roundToInt(), (248 * u).roundToInt()
                )
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        cameraArt.setBounds(0, 0, w, h)
        screenArt.setBounds(0, 0, w, h)
        talkArt.setBounds(0, 0, w, h)
    }

    fun flash() {
        ValueAnimator.ofInt(230, 0).apply {
            duration = 320
            addUpdateListener {
                flashAlpha = it.animatedValue as Int
                invalidate()
            }
            start()
        }
    }

    override fun onDraw(canvas: Canvas) {
        art.draw(canvas)
        if (flashAlpha > 0) {
            val u = width / 256f
            white.alpha = flashAlpha
            canvas.drawCircle(128 * u, 128 * u, 120 * u, white)
        }
    }
}
