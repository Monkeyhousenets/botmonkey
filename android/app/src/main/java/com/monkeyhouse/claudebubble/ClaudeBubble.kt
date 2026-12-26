package com.monkeyhouse.claudebubble

import android.content.Context
import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Claude Bubble: a floating
 * button over any app. A tap grabs the screen and sends it straight to the server's screenshot inbox (no
 * share sheet); a hold opens the markup editor first. Any Claude with the server connector then calls
 * `see_screen` and sees the picture.
 *
 *   MainActivity          the app's own screen: bubble on/off, Hold time, updates
 *   ClaudeBubbleActivity  turn-on steps: "Display over other apps", then Android's screen-capture consent
 *   ClaudeBubbleService   the bubble itself, plus the screen capture (MediaProjection) it keeps open
 *   ClaudeBubbleTile      the Quick Settings tile "Claude bubble"
 *   markup/               the markup editor (hold the bubble)
 *   res/xml/shortcuts.xml the "Claude bubble" entry on the app icon's long-press menu
 *
 * No AccessibilityService anywhere, on purpose: any accessibility app turns off S Pen hover in
 * Chrome for the user. MediaProjection (the "Start recording or casting" consent) is the only way left.
 *
 * The inbox address and its secret token come in at build time (build.gradle.kts reads them from
 * the private settings on the server or from -P properties); they are never committed to git.
 */
object ClaudeBubble {
    /** The shown name in toasts and lines; test builds say so, to tell the apps apart. */
    const val NAME = BuildConfig.SHOWN_NAME

    /** The one hold time: holding the bubble, picking a mark and snapping a shape. the user: default 0.3 s. */
    const val HOLD_DEFAULT_MS = 300
    const val HOLD_MIN_MS = 150
    const val HOLD_MAX_MS = 1000

    fun holdMs(context: Context): Int =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("hold_ms", HOLD_DEFAULT_MS)
            .coerceIn(HOLD_MIN_MS, HOLD_MAX_MS)

    fun setHoldMs(context: Context, ms: Int) =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
            .putInt("hold_ms", ms.coerceIn(HOLD_MIN_MS, HOLD_MAX_MS)).apply()

    /** How big the words are while the user talks, in both words boxes (0.6.12). 13 dp is the size he settled on in 0.6.11. */
    const val WORDS_DEFAULT_DP = 13
    const val WORDS_MIN_DP = 10
    const val WORDS_MAX_DP = 22

    fun wordsDp(context: Context): Int =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).getInt("words_dp", WORDS_DEFAULT_DP)
            .coerceIn(WORDS_MIN_DP, WORDS_MAX_DP)

    fun setWordsDp(context: Context, dp: Int) =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
            .putInt("words_dp", dp.coerceIn(WORDS_MIN_DP, WORDS_MAX_DP)).apply()

    /** How big he pinched the editor's words box (0.6.16): 1 = the small one. */
    fun wordsBox(context: Context): Float =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).getFloat("words_box", 1f)

    fun setWordsBox(context: Context, size: Float) =
        context.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putFloat("words_box", size).apply()

    /** "0.30 s", as the demo's Hold time slider shows it. */
    fun holdLabel(ms: Int) = String.format(java.util.Locale.US, "%.2f s", ms / 1000.0)

    /** Claude's own image size: anything larger is shrunk by Claude anyway and just costs upload time. */
    const val LONG_SIDE = 1568
    const val JPEG_QUALITY = 80

    /** Size to scale a w x h screen to so the long side is at most LONG_SIDE (never enlarges). */
    fun fitLongSide(w: Int, h: Int, longSide: Int = LONG_SIDE): Pair<Int, Int> {
        val scale = longSide.toFloat() / max(w, h)
        if (scale >= 1f) return w to h
        return max(1, (w * scale).roundToInt()) to max(1, (h * scale).roundToInt())
    }

    fun toJpeg(screen: Bitmap): ByteArray {
        val (w, h) = fitLongSide(screen.width, screen.height)
        val scaled = if (w == screen.width && h == screen.height) screen
            else Bitmap.createScaledBitmap(screen, w, h, true)
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)
        if (scaled !== screen) scaled.recycle()
        return out.toByteArray()
    }

    /** The note's limit, the same as the server inbox's NOTE_MAX (was 280 before voice, 2026-12-20). */
    const val NOTE_MAX = com.monkeyhouse.claudebubble.voice.Words.NOTE_MAX

    /**
     * HTTP headers only carry plain ASCII, so a note is percent-encoded (the inbox decodes it).
     * 4,000 characters encode to at most 36 KB, inside the inbox's 64 KB header line limit.
     */
    fun encodeNote(note: String): String = URLEncoder.encode(note.take(NOTE_MAX), "UTF-8").replace("+", "%20")

    /**
     * The markup editor fills the screen, so a photo goes in the middle of a screen-shaped picture
     * (black around it) at the photo's own size. Returns that picture's width and height for a
     * photo of photoW x photoH on a screen of width / height = screenAspect.
     */
    fun letterboxSize(photoW: Int, photoH: Int, screenAspect: Float): Pair<Int, Int> {
        val tall = (photoW / screenAspect).roundToInt()
        return if (tall >= photoH) photoW to tall else (photoH * screenAspect).roundToInt() to photoH
    }
}
