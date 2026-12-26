package com.monkeyhouse.claudebubble

import android.Manifest
import android.app.StatusBarManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Icon
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.widget.FrameLayout
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.monkeyhouse.claudebubble.photo.CameraOffCard

/**
 * The see-through "turn on" screen behind the Quick Settings tile and the app icon's "Claude bubble"
 * shortcut. It runs the steps Android insists on, in order, then disappears:
 *   1. "Display over other apps" (first time only): the bubble floats over other apps.
 *   2. Notifications (asked once): the bubble's notification carries the Stop button.
 *   3. Android's "Start recording or casting" consent, asked every time (a consent works once).
 * Opened while the bubble is already on, it turns it off instead, so the tile and the shortcut toggle.
 *
 * With ACTION_PHOTO (a double tap or the app's Photo chip asked for photo mode) it does photo mode's one step instead: ask
 * for the camera the first time, then, while this screen is still on top, let the bubble's service add
 * the "camera" type (Android allows that only while one of the app's screens is showing). Refused: a
 * short line says how to turn the camera on in Settings, and the bubble stays in screenshot mode.
 *
 * With ACTION_TALK (Talk mode, 0.5.0) it does the same for the microphone: ask the first time, then let
 * the service add the "microphone" type while this screen is on top. Refused: Talk mode still turns on,
 * and its words box shows the editor's mic-off line with a Settings button.
 */
class ClaudeBubbleActivity : AppCompatActivity() {

    companion object {
        const val ACTION_PHOTO = "com.monkeyhouse.claudebubble.PHOTO"
        /** The bubble is up but its screen capture ended at a lock: ask Android's Start box again. */
        const val ACTION_CAPTURE_AGAIN = "com.monkeyhouse.claudebubble.CAPTURE_AGAIN"
        /** Switch to Talk mode (and with EXTRA_LISTEN, start listening right away). */
        const val ACTION_TALK = "com.monkeyhouse.claudebubble.TALK"
        const val EXTRA_LISTEN = "listen"
        /** From the intro of the shareable app, which has settled the first two steps: only Android's Start box. */
        const val EXTRA_ONLY_START = "only_start"
    }

    private var waitingForOverlay = false
    private var askedNotifications = false

    private val consent = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { res ->
        val data = res.data
        if (res.resultCode != RESULT_OK || data == null) {
            finish()
            return@registerForActivityResult
        }
        startForegroundService(
            Intent(this, ClaudeBubbleService::class.java)
                .setAction(ClaudeBubbleService.ACTION_START)
                .putExtra(ClaudeBubbleService.EXTRA_RESULT_CODE, res.resultCode)
                .putExtra(ClaudeBubbleService.EXTRA_RESULT_DATA, data)
        )
        offerTileOnceThenFinish()
    }

    private val notificationAsk = registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        step()  // either answer is fine; without it the bubble still works, just no notification
    }

    private val cameraAsk = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) turnOnPhoto() else showCameraOff()
    }

    private val micAsk = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) turnOnTalk() else { ClaudeBubbleService.talkWithoutMic(); finish() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return  // re-created mid-flow: the pending result still arrives
        if (intent?.action == ACTION_PHOTO) {
            photoStep()
            return
        }
        if (intent?.action == ACTION_TALK) {
            talkStep()
            return
        }
        if (intent?.action == ACTION_CAPTURE_AGAIN) {
            step()  // overlay and notifications are already settled, so this goes straight to Start
            return
        }
        if (ClaudeBubbleService.running) {
            stopService(Intent(this, ClaudeBubbleService::class.java))
            Toast.makeText(this, "${ClaudeBubble.NAME} off", Toast.LENGTH_SHORT).show()
            finish()
            return
        }
        askedNotifications = onlyStart
        step()
    }

    private val onlyStart get() = intent?.getBooleanExtra(EXTRA_ONLY_START, false) == true

    override fun onResume() {
        super.onResume()
        if (waitingForOverlay) {
            // Back from the settings page.
            waitingForOverlay = false
            if (Settings.canDrawOverlays(this)) step() else finish()
        }
    }

    private fun step() {
        if (!Settings.canDrawOverlays(this)) {
            MaterialAlertDialogBuilder(this, R.style.ThemeOverlay_ClaudeBubble_Dialog)
                .setTitle(R.string.claude_bubble)
                .setMessage(R.string.claude_bubble_overlay_why)
                .setPositiveButton(R.string.claude_bubble_open_setting) { _, _ ->
                    waitingForOverlay = true
                    startActivity(
                        Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))
                    )
                }
                .setNegativeButton(R.string.claude_bubble_not_now) { _, _ -> finish() }
                .setOnCancelListener { finish() }
                .show()
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && !askedNotifications &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            askedNotifications = true
            notificationAsk.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        val mpm = getSystemService(MediaProjectionManager::class.java)
        // Android 14+: ask for the whole screen only, so the dialog skips its "one app" choice.
        val ask = if (Build.VERSION.SDK_INT >= 34) {
            mpm.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
        } else {
            mpm.createScreenCaptureIntent()
        }
        consent.launch(ask)
    }

    // Photo mode ---------------------------------------------------------------------------------

    private fun photoStep() {
        if (!ClaudeBubbleService.running) { finish(); return }
        if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
            turnOnPhoto()
            return
        }
        val prefs = getSharedPreferences("claude_bubble", MODE_PRIVATE)
        // Asked before and Android won't show its box again ("Don't allow" twice): straight to the line.
        if (prefs.getBoolean("camera_asked", false) && !shouldShowRequestPermissionRationale(Manifest.permission.CAMERA)) {
            showCameraOff()
            return
        }
        prefs.edit().putBoolean("camera_asked", true).apply()
        cameraAsk.launch(Manifest.permission.CAMERA)
    }

    private fun turnOnPhoto() {
        if (!ClaudeBubbleService.enablePhoto()) {
            Toast.makeText(this, "Android didn't let the bubble use the camera, so it stays in screenshot mode.", Toast.LENGTH_LONG).show()
        }
        finish()
    }

    // Talk mode ----------------------------------------------------------------------------------

    private fun talkStep() {
        if (!ClaudeBubbleService.running) { finish(); return }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            turnOnTalk()
            return
        }
        // The markup editor asks for the mic too and keeps the same "asked" mark.
        val prefs = getSharedPreferences(ClaudeBubbleService.PREFS, MODE_PRIVATE)
        if (prefs.getBoolean("mic_asked", false) && !shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            ClaudeBubbleService.talkWithoutMic()
            finish()
            return
        }
        prefs.edit().putBoolean("mic_asked", true).apply()
        micAsk.launch(Manifest.permission.RECORD_AUDIO)
    }

    private fun turnOnTalk() {
        if (!ClaudeBubbleService.enableTalk(intent?.getBooleanExtra(EXTRA_LISTEN, false) == true)) {
            Toast.makeText(this, "Android didn't let the bubble use the microphone, so Talk mode didn't start.", Toast.LENGTH_LONG).show()
        }
        finish()
    }

    /** The camera is refused: the Settings line near the bottom. A tap anywhere else closes it. */
    private fun showCameraOff() {
        ClaudeBubbleService.photoRefused()
        val root = FrameLayout(this).apply { setOnClickListener { finish() } }
        val card = CameraOffCard(this) {
            startActivity(
                Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName"))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            finish()
        }
        val side = (resources.displayMetrics.widthPixels * 0.04f).toInt()
        root.addView(card, FrameLayout.LayoutParams(FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM).apply {
            setMargins(side, 0, side, (resources.displayMetrics.heightPixels * 0.12f).toInt())
        })
        setContentView(root)
    }

    /** First time only (Android 13+): Android's own "Add tile to Quick Settings?" prompt. */
    private fun offerTileOnceThenFinish() {
        val prefs = getSharedPreferences("claude_bubble", MODE_PRIVATE)
        if (Build.VERSION.SDK_INT < 33 || onlyStart || prefs.getBoolean("tile_offered", false)) {
            finish()
            return
        }
        prefs.edit().putBoolean("tile_offered", true).apply()
        runCatching {
            getSystemService(StatusBarManager::class.java).requestAddTileService(
                ComponentName(this, ClaudeBubbleTile::class.java),
                getString(R.string.claude_bubble),
                Icon.createWithResource(this, R.drawable.ic_claude_spark),
                mainExecutor,
            ) { finish() }
        }.onFailure { finish() }
    }
}
