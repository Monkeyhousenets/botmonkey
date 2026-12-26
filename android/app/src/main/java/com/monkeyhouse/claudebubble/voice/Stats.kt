package com.monkeyhouse.claudebubble.voice

import android.content.Context
import com.monkeyhouse.claudebubble.home.HomeLayout

/**
 * Speed numbers measured on the phone itself, shown on the app's own screen so the user (or Claude, from
 * a screenshot of it) can read them: how long the model took to load, and how long each phrase took
 * from the end of the pause to the words showing. Kept per engine (0.6.0: "parakeet.phrases" and so on),
 * so the picker can compare them. Kept in the app's settings, never sent anywhere.
 */
object Stats {
    private val KEYS = listOf("load_ms", "download_bytes", "phrases", "decode_total_ms", "decode_last_ms", "decode_max_ms", "audio_total_s")

    private fun prefs(c: Context) = c.getSharedPreferences("speech_stats", Context.MODE_PRIVATE).also { p ->
        // 0.5.x had one engine and unprefixed keys: those numbers are Parakeet's.
        if (p.contains("phrases") || p.contains("load_ms")) {
            val e = p.edit()
            for (k in KEYS) {
                val v = p.all[k] ?: continue
                when (v) {
                    is Int -> e.putInt("${Speech.DEFAULT}.$k", v)
                    is Long -> e.putLong("${Speech.DEFAULT}.$k", v)
                    is Float -> e.putFloat("${Speech.DEFAULT}.$k", v)
                }
                e.remove(k)
            }
            e.remove("label").commit()
        }
    }

    fun loaded(c: Context, engine: String, ms: Long) =
        prefs(c).edit().putLong("$engine.load_ms", ms).remove("note").apply()

    fun downloaded(c: Context, engine: String, bytes: Long) = prefs(c).edit().putLong("$engine.download_bytes", bytes).apply()

    fun note(c: Context, s: String) = prefs(c).edit().putString("note", s).apply()

    /**
     * One phrase written by [engine]: [decodeMs] is the model's time for it, [audioS] how long the phrase
     * was. The time the user waits after he stops talking is the pause the detector (or the streaming engine's
     * endpoint) needs plus [decodeMs]. For Streaming + Parakeet that is until Parakeet's version is there.
     */
    fun phrase(c: Context, engine: String, decodeMs: Long, audioS: Float) {
        val p = prefs(c)
        val n = p.getInt("$engine.phrases", 0)
        p.edit()
            .putInt("$engine.phrases", n + 1)
            .putLong("$engine.decode_total_ms", p.getLong("$engine.decode_total_ms", 0) + decodeMs)
            .putLong("$engine.decode_last_ms", decodeMs)
            .putLong("$engine.decode_max_ms", maxOf(decodeMs, p.getLong("$engine.decode_max_ms", 0)))
            .putFloat("$engine.audio_total_s", p.getFloat("$engine.audio_total_s", 0f) + audioS)
            .apply()
    }

    /**
     * The Speech card's tiles and bar for [engine] (home/HomeLayout, 0.5.3), or null until its model is on
     * the phone and at least one phrase was written. The slowest wait is the pause plus the slowest
     * phrase's writing.
     */
    fun numbers(c: Context, engine: String): HomeLayout.Speech? {
        val p = prefs(c)
        // Streaming + Parakeet has no download of its own: it's the two models it runs.
        val bytes = Speech.engine(engine).parts.ifEmpty { listOf(engine) }.sumOf { p.getLong("$it.download_bytes", 0) }
        val mb = Math.round(bytes / 1e6)
        val n = p.getInt("$engine.phrases", 0)
        if (!HomeLayout.showStats(mb, n)) return null
        return HomeLayout.Speech(mb, p.getLong("$engine.load_ms", 0) / 1000f, n, Speech.PAUSE_S,
            p.getLong("$engine.decode_total_ms", 0) / n / 1000f, p.getLong("$engine.decode_max_ms", 0) / 1000f)
    }

    /** A problem the phone wrote down (the model didn't load, listening stopped), shown under the bar. */
    fun lastNote(c: Context): String? = prefs(c).getString("note", null)
}
