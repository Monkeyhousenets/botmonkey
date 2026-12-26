package com.monkeyhouse.claudebubble

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.provider.Settings
import android.util.Log
import android.widget.Toast
import androidx.core.content.IntentCompat
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * Check for updates: the app is sideloaded (no Play Store), so it updates itself from the folder at
 * BuildConfig.UPDATE_BASE, which holds the APK and a `latest.json`:
 *   {"versionCode": 2, "versionName": "0.2.0", "apk": "Claude-Bubble-0.2.0.apk", "sha256": "...", "notes": "..."}
 *
 * The check is quiet: if the phone can't reach that folder (no signal, say) nothing
 * happens. Android always shows its own "Update this app?" confirmation; a sideloaded app can't
 * skip that. Android also refuses the update unless it's signed with the same key as the
 * installed app, so a wrong APK can't replace this one.
 */
object Updater {
    /**
     * The folder with latest.json and the APK (build.gradle.kts). In the shareable build it is the newest
     * GitHub release, which answers with a redirect to GitHub's file host: HttpURLConnection follows it. These
     * are public downloads, so no key or token goes along; the SHA-256 and the signature are the check.
     */
    const val BASE = BuildConfig.UPDATE_BASE

    class Release(val code: Int, val name: String, val apk: String, val sha256: String, val notes: String)

    /** True when the last [check] reached the server, so "no release" really means up to date. */
    @Volatile var lastCheckReached = false
        private set

    /** Network call: run off the main thread. Returns a newer release, or null. */
    fun check(): Release? = try {
        lastCheckReached = false
        val c = URL(BASE + "latest.json").openConnection() as HttpURLConnection
        c.connectTimeout = 3000; c.readTimeout = 5000; c.useCaches = false
        val j = JSONObject(c.inputStream.bufferedReader().use { it.readText() })
        val r = Release(j.getInt("versionCode"), j.getString("versionName"), j.getString("apk"),
            j.getString("sha256"), j.optString("notes"))
        lastCheckReached = true
        if (r.code > BuildConfig.VERSION_CODE) r else null
    } catch (e: Exception) {
        Log.i("ClaudeBubble", "update check skipped: ${e.message}")
        null
    }

    /** Network call: download and verify the APK. [progress] gets 0..100. */
    fun download(context: Context, r: Release, progress: (Int) -> Unit): File {
        val out = File(context.cacheDir, "update.apk")
        val c = URL(BASE + r.apk).openConnection() as HttpURLConnection
        c.connectTimeout = 5000; c.readTimeout = 15000
        val total = c.contentLengthLong
        val sha = MessageDigest.getInstance("SHA-256")
        c.inputStream.use { input ->
            out.outputStream().use { o ->
                val buf = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    o.write(buf, 0, n); sha.update(buf, 0, n); done += n
                    if (total > 0) progress((done * 100 / total).toInt())
                }
            }
        }
        val got = sha.digest().joinToString("") { "%02x".format(it) }
        check(got.equals(r.sha256, ignoreCase = true)) { "download corrupted (checksum mismatch); try again" }
        return out
    }

    /**
     * Hand the APK to Android's installer. Returns false if Claude Bubble first needs the one-time
     * "install unknown apps" permission (we open that settings page instead).
     */
    fun install(activity: Activity, apk: File): Boolean {
        if (!activity.packageManager.canRequestPackageInstalls()) {
            activity.startActivity(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}")))
            return false
        }
        val installer = activity.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        params.setAppPackageName(activity.packageName)
        val id = installer.createSession(params)
        installer.openSession(id).use { s ->
            s.openWrite("claudebubble.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                s.fsync(out)
            }
            val pending = PendingIntent.getBroadcast(
                activity, id, Intent(activity, InstallResultReceiver::class.java),
                // MUTABLE: the installer fills in the result extras.
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
            )
            s.commit(pending.intentSender)
        }
        return true
    }
}

/** Android reports install progress here; the first report asks us to show its confirmation screen. */
class InstallResultReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)?.let {
                    it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                    context.startActivity(it)
                }
            }
            PackageInstaller.STATUS_SUCCESS -> {}
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "status $status"
                Log.w("ClaudeBubble", "update install failed: $msg")
                Toast.makeText(context, "Update not installed: $msg", Toast.LENGTH_LONG).show()
            }
        }
    }
}
