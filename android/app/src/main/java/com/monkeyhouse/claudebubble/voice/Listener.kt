package com.monkeyhouse.claudebubble.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread
import kotlin.math.sqrt

/**
 * One listening run: from the mic on to the mic off. Two threads:
 *
 *  - the reader pulls 0.1 s of sound at a time from the microphone (16 kHz, mono) into a queue, and
 *    reports a loudness level for the five bars;
 *  - the worker waits for the model (the sound piles up meanwhile, so nothing said right after the
 *    editor opens is lost), then feeds the voice detector; each time it hears a pause it hands that
 *    phrase to the engine (Parakeet or Moonshine) and posts the words. With the streaming engine
 *    (0.6.0) there is no detector: the sound goes straight in, the words so far are posted to
 *    [onPartial] as they change, and each phrase is posted to [onPhrase] when the engine's endpoint
 *    rule hears the 0.5 s pause.
 *
 * With Streaming + Parakeet (0.6.15) the sound goes to both the streaming engine and the detector
 * ([bothLoop]). At each pause Streaming's words go to [onDraft] and the phrase's sound to a third thread
 * where Parakeet writes it again ([onFixed]), so the live words never wait for Parakeet. Every draft gets
 * exactly one [onFixed], in order.
 *
 * [stop] stops the mic but lets the worker finish: whatever was being said when the user tapped stop is
 * still written (the detector is flushed), then [onDone] runs. The sound lives only in memory.
 * All callbacks run on the main thread.
 */
class Listener(
    private val context: Context,
    private val onPhrase: (String) -> Unit,
    private val onSpeaking: (Boolean) -> Unit,
    private val onLevel: (Float) -> Unit,
    private val onDone: () -> Unit,
    /** Streaming engine only: the phrase being said, so far ("" once it is final). */
    private val onPartial: (String) -> Unit = {},
    /** Streaming + Parakeet only: a phrase in Streaming's words, about to be corrected. */
    private val onDraft: (String) -> Unit = {},
    /** Streaming + Parakeet only: the oldest draft, corrected (Streaming's own words if Parakeet wrote nothing). */
    private val onFixed: (String) -> Unit = {},
) {
    private companion object {
        const val TAG = "ClaudeBubbleSpeech"
        const val CHUNK = Speech.SAMPLE_RATE / 10
        const val WINDOW = 512  // Silero VAD's window at 16 kHz
        /** Sound kept while the model loads: two minutes is far more than a load takes. */
        const val MAX_WAITING_CHUNKS = 1200
        val END = FloatArray(0)
    }

    private val main = Handler(Looper.getMainLooper())
    private val queue = LinkedBlockingQueue<FloatArray>()
    @Volatile private var recording = false
    @Volatile private var cancelled = false
    private var record: AudioRecord? = null

    /** False if the microphone couldn't start (permission off, or another app holds it). */
    @SuppressLint("MissingPermission")  // MarkupActivity checks RECORD_AUDIO before it creates a Listener
    fun start(): Boolean {
        val min = AudioRecord.getMinBufferSize(Speech.SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val r = try {
            // VOICE_RECOGNITION: the phone's own tuning for speech (no automatic volume pumping).
            AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Speech.SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, CHUNK * 2) * 4)
        } catch (e: Exception) {
            Log.w(TAG, "mic unavailable", e); return false
        }
        if (r.state != AudioRecord.STATE_INITIALIZED) { r.release(); return false }
        record = r
        r.startRecording()
        recording = true
        // No engine switch while this listener runs (0.6.2): a pending one waits for listenEnded.
        Speech.listenStarted()
        thread(name = "speech-mic") { readLoop(r) }
        thread(name = "speech-worker") { try { workLoop() } finally { Speech.listenEnded() } }
        return true
    }

    /** Mic off; the last phrase is still written, then [onDone]. */
    fun stop() { recording = false }

    /** ✕: mic off and throw away anything not yet written. [onDone] does not run. */
    fun cancel() { cancelled = true; recording = false }

    private fun readLoop(r: AudioRecord) {
        val buf = ShortArray(CHUNK)
        try {
            while (recording) {
                val n = r.read(buf, 0, buf.size)
                if (n <= 0) continue
                val f = FloatArray(n) { buf[it] / 32768f }
                queue.put(f)
                var sum = 0.0
                for (x in f) sum += x * x
                // Speech sits around 0.02-0.2 RMS; map that onto 0..1 for the bars.
                val level = (sqrt(sum / n).toFloat() * 8f).coerceIn(0f, 1f)
                main.post { onLevel(level) }
            }
        } finally {
            runCatching { r.stop() }
            r.release()
            queue.put(END)
        }
    }

    private fun workLoop() {
        // The model may still be loading: keep the sound in the queue meanwhile (it's only memory).
        while (!Speech.awaitReady()) {
            if (cancelled || !recording) { drainUntilEnd(); post { onDone() }; return }
            if (!Speech.canListen) {
                // No model after all: nothing can be written, so just wait for the mic to stop.
                drainUntilEnd(); post { onDone() }; return
            }
            while (queue.size > MAX_WAITING_CHUNKS) queue.poll()
        }
        Speech.lock.lock()
        try {
            val engine = Speech.loadedId ?: Speech.DEFAULT
            val online = Speech.online
            val second = Speech.second
            val vad = Speech.vad
            if (online != null && second != null && vad != null) Fixer(second, engine).use { bothLoop(online, vad, it) }
            else if (online != null) streamLoop(online, engine) else offlineLoop(engine)
        } catch (e: Throwable) {
            Log.e(TAG, "listening failed", e)
            Stats.note(context, "Listening stopped with an error: ${e.message}")
        } finally {
            Speech.lock.unlock()
        }
        if (!cancelled) post { onDone() }
    }

    /** Parakeet or Moonshine: the voice detector cuts phrases at each pause, the engine writes each one. */
    private fun offlineLoop(engine: String) {
        val vad = Speech.vad ?: run { drainUntilEnd(); return }
        val rec = Speech.recognizer ?: run { drainUntilEnd(); return }
        vad.reset()
        val pending = ArrayList<Float>(WINDOW * 4)
        var wasSpeaking = false
        while (true) {
            val chunk = queue.take()
            if (cancelled) { if (chunk === END) return else continue }
            if (chunk === END) {
                // Write out whatever was being said when the mic stopped.
                vad.flush()
                decodeAll(vad, rec, engine)
                break
            }
            for (x in chunk) pending.add(x)
            var off = 0
            while (off + WINDOW <= pending.size) {
                val w = FloatArray(WINDOW) { pending[off + it] }
                vad.acceptWaveform(w)
                off += WINDOW
            }
            if (off > 0) pending.subList(0, off).clear()
            val sp = vad.isSpeechDetected()
            if (sp != wasSpeaking) { wasSpeaking = sp; post { onSpeaking(sp) } }
            decodeAll(vad, rec, engine)
        }
        if (wasSpeaking) post { onSpeaking(false) }
    }

    /**
     * The streaming engine: every 0.1 s of sound goes in as it comes, the words so far go to [onPartial],
     * and a phrase is final when the endpoint rule hears a 0.5 s pause (or the mic stops). The time
     * counted for the stats is the engine's work after the pause, so "words show up" = the pause + that.
     */
    private fun streamLoop(rec: com.k2fsa.sherpa.onnx.OnlineRecognizer, engine: String) {
        val stream = rec.createStream()
        try {
            // 1.5 s of silence first: without it this model drops the first word or two when the user starts
            // talking right away (measured on the server, the design demo).
            stream.acceptWaveform(FloatArray(Speech.SAMPLE_RATE * 3 / 2), Speech.SAMPLE_RATE)
            while (rec.isReady(stream)) rec.decode(stream)
            var partial = ""
            var samples = 0
            while (true) {
                val chunk = queue.take()
                if (cancelled) { if (chunk === END) return else continue }
                val last = chunk === END
                val t0 = SystemClock.elapsedRealtime()
                if (last) {
                    // The mic stopped: a little silence lets the engine finish the last word.
                    stream.acceptWaveform(FloatArray(Speech.SAMPLE_RATE / 2), Speech.SAMPLE_RATE)
                    stream.inputFinished()
                } else {
                    stream.acceptWaveform(chunk, Speech.SAMPLE_RATE)
                    samples += chunk.size
                }
                while (rec.isReady(stream)) rec.decode(stream)
                val raw = rec.getResult(stream).text
                if (last || rec.isEndpoint(stream)) {
                    val ms = SystemClock.elapsedRealtime() - t0
                    val text = Words.tidyStreaming(raw)
                    if (text.isNotEmpty()) {
                        Stats.phrase(context, engine, ms, samples / Speech.SAMPLE_RATE.toFloat())
                        Log.i(TAG, "streaming phrase final ${ms} ms after the pause")
                        post { onPhrase(text) }
                    }
                    if (partial.isNotEmpty()) { partial = ""; post { onPartial(""); onSpeaking(false) } }
                    if (last) break
                    rec.reset(stream); samples = 0
                } else {
                    val p = Words.tidyPartial(raw)
                    if (p != partial) {
                        if (partial.isEmpty() != p.isEmpty()) { val sp = p.isNotEmpty(); post { onSpeaking(sp) } }
                        partial = p
                        post { onPartial(p) }
                    }
                }
            }
        } finally {
            stream.release()
        }
    }

    /**
     * Streaming + Parakeet: Streaming writes the words being said into [onPartial], and the voice detector
     * cuts the phrases, exactly as it does for Parakeet alone. Why not Streaming's own endpoint rule: it
     * counts the time since the last word it understood, so in noise it ended phrases in the middle of
     * speech and Parakeet wrote the words at the cut twice (tried on recordings, the design demo).
     */
    private fun bothLoop(rec: com.k2fsa.sherpa.onnx.OnlineRecognizer, vad: com.k2fsa.sherpa.onnx.Vad, fixer: Fixer) {
        vad.reset()
        val stream = rec.createStream()
        try {
            // The same 1.5 s of silence first as in streamLoop.
            stream.acceptWaveform(FloatArray(Speech.SAMPLE_RATE * 3 / 2), Speech.SAMPLE_RATE)
            while (rec.isReady(stream)) rec.decode(stream)
            var partial = ""
            var wasSpeaking = false
            var rest = FloatArray(0)
            while (true) {
                val chunk = queue.take()
                if (cancelled) { if (chunk === END) return else continue }
                val last = chunk === END
                val t0 = SystemClock.elapsedRealtime()
                if (last) {
                    stream.acceptWaveform(FloatArray(Speech.SAMPLE_RATE / 2), Speech.SAMPLE_RATE)
                    stream.inputFinished()
                    vad.flush()
                } else {
                    stream.acceptWaveform(chunk, Speech.SAMPLE_RATE)
                    val sound = rest + chunk
                    var off = 0
                    while (off + WINDOW <= sound.size) { vad.acceptWaveform(sound.copyOfRange(off, off + WINDOW)); off += WINDOW }
                    rest = sound.copyOfRange(off, sound.size)
                }
                while (rec.isReady(stream)) rec.decode(stream)
                var p = Words.tidyPartial(rec.getResult(stream).text)
                var cut = false
                while (!vad.empty()) {
                    val seg = vad.front()
                    vad.pop()
                    // Streaming's words since the last pause. Two phrases at once is rare: the first takes them all.
                    val draft = if (cut) "" else Words.tidyStreaming(p)
                    cut = true
                    post { onDraft(draft) }
                    fixer.add(draft, seg.samples, t0)
                }
                if (cut) { p = ""; partial = ""; if (!last) rec.reset(stream) }
                else if (last && p.isNotEmpty()) {
                    // Words that the detector took for background: he saw them, so they stay.
                    val text = Words.tidyStreaming(p)
                    post { onDraft(text) }
                    fixer.add(text, END, t0)
                    p = ""; partial = ""
                }
                if (p != partial) { partial = p; post { onPartial(p) } }
                val sp = !last && vad.isSpeechDetected()
                if (sp != wasSpeaking) { wasSpeaking = sp; post { onSpeaking(sp) } }
                if (last) break
            }
        } finally {
            stream.release()
        }
    }

    /**
     * Parakeet's half of Streaming + Parakeet, on its own thread. [close] waits until every phrase handed
     * over is written (or, after ✕, only for the one being written), so the models are free afterwards.
     */
    private inner class Fixer(
        private val second: java.util.concurrent.Future<com.k2fsa.sherpa.onnx.OfflineRecognizer?>,
        private val engine: String,
    ) : AutoCloseable {
        private inner class Job(val draft: String, val sound: FloatArray, val pausedAt: Long)
        private val jobs = LinkedBlockingQueue<Job>()
        private val done = Job("", END, 0)
        private val worker = thread(name = "speech-fixer") {
            while (true) {
                val job = jobs.take()
                if (job === done) break
                if (cancelled) continue
                val text = try { write(job.sound) } catch (e: Throwable) {
                    Log.w(TAG, "Parakeet couldn't correct a phrase", e)
                    null
                }
                val ms = SystemClock.elapsedRealtime() - job.pausedAt
                if (text != null) {
                    Stats.phrase(context, engine, ms, job.sound.size / Speech.SAMPLE_RATE.toFloat())
                    Log.i(TAG, "phrase of ${job.sound.size / 16} ms corrected $ms ms after the pause")
                }
                // Words he saw never vanish: if Parakeet writes nothing for them, Streaming's stay.
                post { onFixed(Words.corrected(job.draft, text)) }
            }
        }

        /** Null when Parakeet didn't load (Speech wrote the reason down) or has no sound: Streaming's words stay. */
        private fun write(sound: FloatArray): String? {
            if (sound.isEmpty()) return null
            val rec = second.get() ?: return null
            val stream = rec.createStream()
            return try {
                stream.acceptWaveform(sound, Speech.SAMPLE_RATE)
                rec.decode(stream)
                rec.getResult(stream).text.trim()
            } finally { stream.release() }
        }

        fun add(draft: String, sound: FloatArray, pausedAt: Long) { jobs.put(Job(draft, sound, pausedAt)) }
        override fun close() { jobs.put(done); worker.join() }
    }

    /** Hand every finished phrase the detector holds to the model, in order. */
    private fun decodeAll(vad: com.k2fsa.sherpa.onnx.Vad, rec: com.k2fsa.sherpa.onnx.OfflineRecognizer, engine: String) {
        while (!vad.empty()) {
            val seg = vad.front()
            vad.pop()
            if (cancelled) continue
            val t0 = SystemClock.elapsedRealtime()
            val stream = rec.createStream()
            val text = try {
                stream.acceptWaveform(seg.samples, Speech.SAMPLE_RATE)
                rec.decode(stream)
                rec.getResult(stream).text
            } finally { stream.release() }
            val ms = SystemClock.elapsedRealtime() - t0
            Stats.phrase(context, engine, ms, seg.samples.size / Speech.SAMPLE_RATE.toFloat())
            Log.i(TAG, "phrase of ${seg.samples.size / 16} ms decoded in $ms ms")
            val clean = text.trim()
            if (clean.isNotEmpty()) post { onPhrase(clean) }
        }
    }

    private fun drainUntilEnd() { while (queue.take() !== END) Unit }

    private fun post(r: () -> Unit) { main.post { if (!cancelled) r() } }
}
