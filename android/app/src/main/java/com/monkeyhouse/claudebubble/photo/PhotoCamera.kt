package com.monkeyhouse.claudebubble.photo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Matrix
import android.hardware.camera2.CameraCaptureSession
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.CaptureResult
import android.hardware.camera2.TotalCaptureResult
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.Camera2Interop
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.CameraState
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry

/**
 * The bubble's camera (CameraX). It lives inside the bubble's foreground service (type "camera"), which
 * is what lets Android run the camera while another app, like Chrome, is in front.
 *
 * CameraX ties the camera to a Lifecycle; a service has none, so this class is its own: RESUMED = camera
 * on, CREATED = camera closed (CameraX closes it for us), DESTROYED = released.
 *
 * Two ways to run:
 * - shown: Preview (into the window's PreviewView) + ImageCapture.
 * - tucked: ImageCapture only. With no window on screen the preview would never get a surface, and the
 *   photo must not wait for one.
 */
class PhotoCamera(
    private val context: Context,
    private val previewView: PreviewView,
    private val onState: (State) -> Unit,
) : LifecycleOwner {

    enum class State { OFF, STARTING, LIVE, IN_USE, FAILED }

    private val registry = LifecycleRegistry(this)
    override val lifecycle: Lifecycle get() = registry
    private val main = Handler(Looper.getMainLooper())
    private var provider: ProcessCameraProvider? = null
    private var camera: Camera? = null
    private var capture: ImageCapture? = null
    private var preview: Preview? = null
    private var withPreview = true
    var state = State.OFF
        private set
    /** Waiting for the camera to open so a tucked tap can take its photo. */
    private val whenLive = mutableListOf<() -> Unit>()

    /**
     * The zoom for the lens chip: 0.6 (the wide lens on the phone), 1, 3 or 10. The phone picks the lens
     * for it; [lensUsed] says which one it really was.
     */
    var zoom = 1f
        set(v) { field = v; camera?.cameraControl?.setZoomRatio(clampZoom(v)) }

    /**
     * The flash chip: the light stays on while the
     * camera is open, so the preview shows what the photo will look like in a dark shop. It goes out by
     * itself whenever the camera closes (tucked, paused, editor, screenshot mode).
     */
    var torch = false
        set(v) { field = v; applyTorch() }

    private fun applyTorch() {
        val cam = camera ?: return
        if (cam.cameraInfo.hasFlashUnit()) cam.cameraControl.enableTorch(torch)
    }

    /** What the newest camera frame says about its lens (written on the camera's thread). */
    private class Frame(val id: String?, val focalMm: Float?, val zoom: Float?)
    @Volatile private var frame: Frame? = null
    private var logicalId: String? = null

    private val frameWatcher = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(s: CameraCaptureSession, r: CaptureRequest, result: TotalCaptureResult) {
            frame = Frame(
                result.get(CaptureResult.LOGICAL_MULTI_CAMERA_ACTIVE_PHYSICAL_ID),
                result.get(CaptureResult.LENS_FOCAL_LENGTH),
                result.get(CaptureResult.CONTROL_ZOOM_RATIO),
            )
        }
    }

    /** The lens the phone really used for the newest frame, in words (see [LensUsed]), or null. */
    fun lensUsed(): String? = runCatching {
        val f = frame ?: return null
        val cm = context.getSystemService(CameraManager::class.java)
        val main = logicalId?.let { cm.getCameraCharacteristics(it) }
        val used = f.id?.let { id -> runCatching { cm.getCameraCharacteristics(id) }.getOrNull() }
        fun focal(c: CameraCharacteristics?) = c?.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.firstOrNull()
        fun sensor(c: CameraCharacteristics?) = c?.get(CameraCharacteristics.SENSOR_INFO_PHYSICAL_SIZE)?.width
        val glass = LensUsed.glass(focal(used) ?: f.focalMm, sensor(used), focal(main), sensor(main))
        LensUsed.text(f.id, glass, f.zoom)
    }.getOrNull()

    init {
        registry.currentState = Lifecycle.State.CREATED
    }

    private fun clampZoom(v: Float): Float {
        val z = camera?.cameraInfo?.zoomState?.value ?: return v
        return v.coerceIn(z.minZoomRatio, z.maxZoomRatio)
    }

    private fun set(s: State) {
        if (s == state) return
        state = s
        onState(s)
        if (s == State.LIVE) { val run = whenLive.toList(); whenLive.clear(); run.forEach { it() } }
    }

    /** Turn the camera on: with the preview (window shown) or for a photo only (tucked). */
    fun start(showPreview: Boolean) {
        if (registry.currentState == Lifecycle.State.DESTROYED) return
        val rebind = provider == null || showPreview != withPreview
        withPreview = showPreview
        if (state == State.OFF || state == State.FAILED) set(State.STARTING)
        registry.currentState = Lifecycle.State.RESUMED
        if (!rebind) return
        val future = ProcessCameraProvider.getInstance(context)
        future.addListener({
            if (registry.currentState == Lifecycle.State.DESTROYED) return@addListener
            val p = runCatching { future.get() }.getOrNull()
            if (p == null) { set(State.FAILED); return@addListener }
            provider = p
            bind(p)
        }, ContextCompat.getMainExecutor(context))
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun bind(p: ProcessCameraProvider) {
        p.unbindAll()
        frame = null
        val cap = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .setFlashMode(ImageCapture.FLASH_MODE_OFF)
            .also { Camera2Interop.Extender(it).setSessionCaptureCallback(frameWatcher) }
            .build()
        capture = cap
        val cases = mutableListOf<androidx.camera.core.UseCase>(cap)
        if (withPreview) {
            val pv = Preview.Builder().build().also { it.setSurfaceProvider(previewView.surfaceProvider) }
            preview = pv
            cases.add(0, pv)
        } else preview = null
        val cam = runCatching {
            p.bindToLifecycle(this, CameraSelector.DEFAULT_BACK_CAMERA, *cases.toTypedArray())
        }.getOrNull()
        if (cam == null) { set(State.FAILED); return }
        camera = cam
        logicalId = runCatching { Camera2CameraInfo.from(cam.cameraInfo).cameraId }.getOrNull()
        cam.cameraControl.setZoomRatio(clampZoom(zoom))
        applyTorch()
        cam.cameraInfo.cameraState.removeObservers(this)
        cam.cameraInfo.cameraState.observe(this) { cs -> onCameraState(cs) }
    }

    private fun onCameraState(cs: CameraState) {
        if (registry.currentState != Lifecycle.State.RESUMED) return
        val err = cs.error?.code
        when {
            // Another app holds the camera. CameraX keeps trying and opens it by itself once that app
            // lets go, so the window just says so and comes back on its own.
            err == CameraState.ERROR_CAMERA_IN_USE || err == CameraState.ERROR_MAX_CAMERAS_IN_USE -> set(State.IN_USE)
            cs.type == CameraState.Type.OPEN -> {
                applyTorch()  // reopening after a pause turns the light back on if it was on
                set(State.LIVE)
            }
            err == CameraState.ERROR_CAMERA_DISABLED || err == CameraState.ERROR_CAMERA_FATAL_ERROR ||
                err == CameraState.ERROR_OTHER_RECOVERABLE_ERROR && cs.type == CameraState.Type.CLOSED -> set(State.FAILED)
            cs.type == CameraState.Type.OPENING || cs.type == CameraState.Type.PENDING_OPEN ->
                if (state != State.IN_USE) set(State.STARTING)
        }
    }

    /** Close the camera (tucked, paused, the editor open, or screenshot mode). Android's camera dot goes. */
    fun stop() {
        whenLive.clear()
        if (registry.currentState == Lifecycle.State.DESTROYED) return
        registry.currentState = Lifecycle.State.CREATED
        set(State.OFF)
    }

    fun release() {
        whenLive.clear()
        provider?.unbindAll()
        provider = null
        camera = null
        registry.currentState = Lifecycle.State.DESTROYED
        state = State.OFF
    }

    /**
     * Take a photo, upright, with its long side at most [longSide]. [rotation] is the display's
     * Surface.ROTATION_* now, so a turned phone gives a turned photo. The result comes on the main thread:
     * null if the camera couldn't take one within [timeoutMs] (including the wait for it to open).
     */
    fun takePhoto(rotation: Int, longSide: Int, timeoutMs: Long = 4000, done: (Bitmap?) -> Unit) {
        var finished = false
        val finish = { b: Bitmap? -> if (!finished) { finished = true; done(b) } }
        main.postDelayed({ finish(null) }, timeoutMs)
        val shoot = shoot@{
            val cap = capture ?: run { finish(null); return@shoot }
            cap.targetRotation = rotation
            cap.takePicture(ContextCompat.getMainExecutor(context), object : ImageCapture.OnImageCapturedCallback() {
                override fun onCaptureSuccess(image: ImageProxy) {
                    val bmp = runCatching { image.use { upright(it, longSide) } }.getOrNull()
                    finish(bmp)
                }
                override fun onError(exception: ImageCaptureException) = finish(null)
            })
        }
        if (state == State.LIVE) shoot() else whenLive.add(shoot)
    }

    /** The captured frame, turned upright and shrunk so the long side is at most [longSide]. */
    private fun upright(image: ImageProxy, longSide: Int): Bitmap {
        val raw = image.toBitmap()
        val deg = image.imageInfo.rotationDegrees
        val scale = (longSide.toFloat() / maxOf(raw.width, raw.height)).coerceAtMost(1f)
        if (deg == 0 && scale == 1f) return raw
        val m = Matrix().apply { postScale(scale, scale); postRotate(deg.toFloat()) }
        val out = Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, m, true)
        if (out !== raw) raw.recycle()
        return out
    }
}
