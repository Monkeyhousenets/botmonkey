package com.monkeyhouse.claudebubble.voice

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import com.k2fsa.sherpa.onnx.EndpointConfig
import com.k2fsa.sherpa.onnx.EndpointRule
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import com.monkeyhouse.claudebubble.BuildConfig
import com.monkeyhouse.claudebubble.home.HomeLayout
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.FutureTask
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.thread

/**
 * The speech engines: each a one-time download from the server, then loaded on the phone and kept warm.
 *
 * Streaming + Parakeet has no model of its own: it runs the two together,
 * Streaming for the words while he talks and Parakeet to correct each phrase at the pause. It uses the same
 * files as the single engines, so nothing is downloaded twice, and holds both in memory (~1.2 GB).
 *
 * The three single engines to pick from on the app's screen:
 *  - Parakeet TDT 0.6B v2 (int8), the default and most accurate, behind Silero VAD (voice activity
 *    detection = the small model that hears where speech starts and stops), which cuts the sound into
 *    phrases at each 0.5 s pause; each phrase is written with capitals and punctuation;
 *  - Moonshine v2 base (English), the same way but about 5x smaller and twice as fast;
 *  - a streaming Zipformer, which writes words while the user talks (no VAD: its own endpoint rule ends a
 *    phrase after the same 0.5 s pause).
 * All run by sherpa-onnx. The sound never leaves the phone and is never saved.
 *
 * Why downloads and not inside the APK: app updates stay small, and a model can be swapped without an
 * app update. `speech.json` is at BuildConfig.SPEECH_BASE. Its
 * top level is the one model 0.5.x phones read (Parakeet); "engines" lists all three:
 *   {"version": 1, "engine": "parakeet", ..., "engines": [
 *     {"id": "moonshine", "version": 1, "label": "Moonshine",
 *      "files": [{"name": "moonshine/encoder_model.ort", "size": 31..., "sha256": "..."}, ...],
 *      "model": {"type": "moonshine", "encoder": "...", "mergedDecoder": "...", "tokens": "..."}, "vad": "silero_vad.onnx"}, ...]}
 * Model types: "transducer" (Parakeet), "whisper" (the old fallback), "moonshine", "online_transducer".
 * Each engine's files are kept in filesDir/speech/<id>/v<version>/ (by their last path part) and
 * downloads resume where they stopped.
 */
object Speech {
    private const val TAG = "ClaudeBubbleSpeech"
    const val SAMPLE_RATE = 16000
    /** A pause this long ends a phrase. Short enough to feel quick, long enough not to cut at commas. */
    const val PAUSE_S = 0.5f
    /** Drop the loaded model after this long with no editor open (Parakeet holds ~1 GB of memory). */
    private const val IDLE_RELEASE_MS = 10 * 60 * 1000L
    const val DEFAULT = "parakeet"
    /** The engine before the user picks one. A new app starts from nothing, so those two start on the 114 MB Streaming. */
    val FIRST = if (BuildConfig.GITHUB_TEST || BuildConfig.PUBLIC_BUILD) "streaming" else DEFAULT
    private const val PREF = "speech_engine"
    /** The picked engine still downloading (0.6.2), so the switch survives the app being closed. */
    private const val PENDING = "speech_engine_pending"
    const val BOTH = "both"
    /** Set once the user's app has switched itself to [BOTH], so a later pick of his own stays. */
    private const val BOTH_OFFERED = "speech_both_offered"

    enum class State { UNKNOWN, MISSING, WAITING_WIFI, DOWNLOADING, FAILED, ON_PHONE, LOADING, READY }

    /**
     * One engine on the picker. [sizeMb] is the download (from speech.json once fetched; these defaults
     * are what the server serves today). [state] and [percent] are this engine's own, so a download keeps
     * showing on its row after the user picks another. [parts]: the engines this one runs together, if any.
     */
    class Engine(val id: String, val name: String, defaultMb: Int, val note: String, val streaming: Boolean,
                 val parts: List<String> = emptyList()) {
        @Volatile var state = State.UNKNOWN
            internal set
        @Volatile var percent = 0
            internal set
        @Volatile var sizeMb = defaultMb
            internal set
    }

    val engines = listOf(
        Engine(BOTH, "Streaming + Parakeet", 776, "Words appear while you talk, then Parakeet corrects them", streaming = true,
            parts = listOf("streaming", "parakeet")),
        Engine("parakeet", "Parakeet", 662, "Most accurate", streaming = false),
        Engine("moonshine", "Moonshine", 142, "Smaller and faster", streaming = false),
        Engine("streaming", "Streaming", 114, "Words appear while you talk", streaming = true),
    )

    fun engine(id: String?) = engines.firstOrNull { it.id == id } ?: engines.first { it.id == DEFAULT }

    /**
     * The engine that writes words.
     * Since 0.6.2 a picked engine that isn't on the phone waits as [pending] until it is downloaded.
     */
    @Volatile var current: Engine = engine(DEFAULT)
        private set
    private var pick = EnginePick(FIRST)
    private var restored = false
    private var app: Context? = null
    /** The engine the user picked that is still downloading, or null. */
    val pending get() = pick.pending?.let(::engine)

    /** The picked engine's state, download percent, name and size (what the words boxes talk about). */
    val state get() = current.state
    val percent get() = current.percent
    val label get() = current.name
    val sizeMb get() = current.sizeMb

    private val main = Handler(Looper.getMainLooper())
    private val listeners = CopyOnWriteArrayList<() -> Unit>()
    fun addListener(l: () -> Unit) = listeners.add(l)
    fun removeListener(l: () -> Unit) = listeners.remove(l)
    private fun changed() = main.post { listeners.forEach { it() } }

    /** Only one listener at a time may use the voice detector and the model. */
    val lock = ReentrantLock()
    /** The loaded offline engine (Parakeet, Moonshine) and its voice detector, or null. */
    @Volatile var recognizer: OfflineRecognizer? = null
        private set
    @Volatile var vad: Vad? = null
        private set
    /** The loaded streaming engine, or null. Only one of [recognizer] and [online] is loaded at a time. */
    @Volatile var online: OnlineRecognizer? = null
        private set
    /**
     * Streaming + Parakeet only: Parakeet, loading on its own thread after [online] so listening can start
     * right away (null inside if it couldn't load). A listener that holds [lock] may use it until it lets go.
     */
    @Volatile var second: FutureTask<OfflineRecognizer?>? = null
        private set
    /** Which engine [recognizer] / [online] belong to (for the per-engine stats). */
    @Volatile var loadedId: String? = null
        private set
    private val readyWait = java.lang.Object()

    private fun root(c: Context) = File(c.filesDir, "speech")
    private fun engineRoot(c: Context, id: String) = File(root(c), id)
    private fun installed(c: Context, id: String): JSONObject? = runCatching {
        JSONObject(File(engineRoot(c, id), "installed.json").readText())
    }.getOrNull()?.takeIf { j -> dirOf(c, id, j).let { d -> files(j).all { File(d, base(it.first)).length() == it.second } } }

    /** Every model [e] needs is on the phone. */
    private fun onPhone(c: Context, e: Engine) = e.parts.ifEmpty { listOf(e.id) }.all { installed(c, it) != null }

    private fun dirOf(c: Context, id: String, j: JSONObject) = File(engineRoot(c, id), "v" + j.getInt("version"))
    private fun base(name: String) = name.substringAfterLast('/')
    private fun files(j: JSONObject): List<Pair<String, Long>> {
        val a = j.getJSONArray("files")
        return (0 until a.length()).map { a.getJSONObject(it).let { f -> f.getString("name") to f.getLong("size") } }
    }

    /**
     * 0.5.x kept the one model in filesDir/speech/v1 with speech/installed.json. Move it to
     * speech/parakeet/ once, so the 662 MB already on the phone is not downloaded again.
     */
    private fun migrate(c: Context) {
        val old = File(root(c), "installed.json")
        if (!old.isFile) return
        runCatching {
            val j = JSONObject(old.readText())
            val from = File(root(c), "v" + j.getInt("version"))
            if (j.optString("engine", DEFAULT) == DEFAULT && from.isDirectory) {
                val to = engineRoot(c, DEFAULT).apply { mkdirs() }
                check(from.renameTo(File(to, from.name)))
                check(old.renameTo(File(to, "installed.json")))
                Log.i(TAG, "moved the Parakeet model to speech/parakeet")
            }
        }.onFailure { Log.w(TAG, "couldn't move the old model", it) }
        // Anything else left at the top (a Whisper fallback, a half move) is no longer used.
        if (old.isFile) old.delete()
        root(c).listFiles()?.filter { it.isDirectory && it.name.startsWith("v") }?.forEach { it.deleteRecursively() }
    }

    /**
     * Read the picked engine and which engines are on the phone (for the picker's rows). Cheap: file
     * sizes only. Called before anything reads [state].
     */
    fun refresh(context: Context) {
        val c = context.applicationContext
        app = c
        migrate(c)
        if (!restored) {
            val p = c.getSharedPreferences("settings", Context.MODE_PRIVATE)
            pick = EnginePick(engine(p.getString(PREF, FIRST)).id, p.getString(PENDING, null)?.let { engine(it).id })
            restored = true
            // the user asked for Streaming + Parakeet, so his own app picks it once, as if he had tapped it: right
            // away with both models on the phone, else once the missing one is downloaded.
            if (!BuildConfig.GITHUB_TEST && !BuildConfig.PUBLIC_BUILD && !p.getBoolean(BOTH_OFFERED, false)) {
                p.edit().putBoolean(BOTH_OFFERED, true).apply()
                pick.pick(BOTH) { onPhone(c, engine(it)) }
                save(c)
            }
        }
        current = engine(pick.active)
        for (e in engines) {
            val busy = e.state == State.DOWNLOADING || e.state == State.LOADING || e.state == State.READY
            if (busy) continue
            val have = e.parts.ifEmpty { listOf(e.id) }.map { installed(c, it) }
            if (have.all { it != null }) { e.state = State.ON_PHONE; e.sizeMb = have.sumOf { mbOf(it!!) } }
            else if (e.state != State.WAITING_WIFI && e.state != State.FAILED) e.state = State.MISSING
        }
        // A pending engine that finished downloading while the app was closed.
        pick.pending?.let { if (onPhone(c, engine(it)) && pick.downloaded(it)) { save(c); current = engine(pick.active) } }
    }

    private fun save(c: Context) = c.getSharedPreferences("settings", Context.MODE_PRIVATE).edit()
        .putString(PREF, pick.active).putString(PENDING, pick.pending).apply()

    private fun mbOf(j: JSONObject) = Math.round(files(j).sumOf { it.second } / 1e6).toInt()

    /** The picker's rows for the home screen (home/HomeLayout keeps the words; this maps the states). */
    fun rows(): List<HomeLayout.EngineRow> = engines.map { e ->
        val s = when (e.state) {
            State.ON_PHONE, State.LOADING, State.READY -> HomeLayout.EngineState.ON_PHONE
            State.DOWNLOADING -> HomeLayout.EngineState.DOWNLOADING
            State.WAITING_WIFI -> HomeLayout.EngineState.WAITING_WIFI
            State.FAILED -> HomeLayout.EngineState.FAILED
            else -> HomeLayout.EngineState.MISSING
        }
        HomeLayout.engineRow(e.id, e.name, e.sizeMb, e.note, s, e.percent, e === current,
            keepsWorking = if (e.id == pick.pending) current.name else null)
    }

    /**
     * the user picked an engine on the app's screen. On the phone: switch to it and let the other engine's model
     * go so its memory is free. Not on the phone (0.6.2): start its download (Wi-Fi only, as always) and
     * keep the working engine until it's there; the switch then happens by itself. Tapping the working
     * engine again drops the pending switch. With no engine on the phone yet it switches at once, as before.
     */
    fun select(context: Context, id: String) {
        val c = context.applicationContext
        refresh(c)
        val r = pick.pick(engine(id).id) { onPhone(c, engine(it)) }
        save(c)
        current = engine(pick.active)
        val e = pending ?: current.takeIf { r == EnginePick.Result.SWITCHED }
        if (e != null && !onPhone(c, e) && e.state != State.DOWNLOADING) download(c, e)
        if (r == EnginePick.Result.SWITCHED) {
            val keep = current.id
            thread(name = "speech-switch") {
                lock.lock()
                try { if (loadedId != null && loadedId != keep) releaseLoaded() } finally { lock.unlock() }
                changed()
            }
        }
        changed()
    }

    /** The pending engine just became [current]: save it and load it so the next words use it. */
    private fun switched(c: Context) {
        save(c)
        current = engine(pick.active)
        Log.i(TAG, "switched to ${current.name}")
        changed()
        prepare(c); idle()
    }

    /** A listener started (it keeps the engine it found until it ends, so no switch meanwhile). */
    fun listenStarted() = pick.listenStarted()

    /** A listener ended: a switch that waited for it happens now. */
    fun listenEnded() {
        if (pick.listenEnded()) app?.let { c -> main.post { switched(c) } }
    }

    /** A full sentence for the words box while the model can't write words, or null when it can. */
    fun line(): String? = when (state) {
        State.DOWNLOADING -> "Getting the speech model ($sizeMb MB), $percent%. Your words show up once it's on the phone."
        State.WAITING_WIFI -> "The speech model ($sizeMb MB) downloads when you're on Wi-Fi."
        State.MISSING, State.UNKNOWN -> "The speech model isn't on this phone yet. It downloads once from ${BuildConfig.DOWNLOADS_FROM} when the phone can reach it."
        State.FAILED -> "The speech model couldn't download from ${BuildConfig.DOWNLOADS_FROM}. It tries again the next time you hold the bubble."
        else -> null
    }

    /** Words can be heard (now or once loading finishes): record and keep the sound until then. */
    val canListen get() = state == State.ON_PHONE || state == State.LOADING || state == State.READY

    /**
     * Called when the editor opens: if the picked model is on the phone, load it in the background (the
     * listener keeps the sound until it's ready); if not, start the one-time download.
     */
    fun prepare(context: Context) {
        val c = context.applicationContext
        main.removeCallbacks(releaseRunnable)
        refresh(c)
        // A pending engine waiting for Wi-Fi (or left behind when the app closed) picks up its download.
        pending?.let { p ->
            if (p.state == State.MISSING || (p.state == State.WAITING_WIFI && onWifi(c))) download(c, p)
        }
        val e = current
        if (e.state == State.READY && loadedId == e.id) return
        if (e.state == State.LOADING || e.state == State.DOWNLOADING) return
        if (e.state == State.WAITING_WIFI && !onWifi(c)) return
        if (!onPhone(c, e)) { download(c, e); return }
        e.state = State.LOADING; changed()
        thread(name = "speech-load") { load(c, e) }
    }

    /** The editor closed: let the model go after a while with no use. */
    fun idle() { main.removeCallbacks(releaseRunnable); main.postDelayed(releaseRunnable, IDLE_RELEASE_MS) }

    private val releaseRunnable = Runnable {
        thread(name = "speech-release") {
            lock.lock()
            try {
                if (loadedId == null) return@thread
                releaseLoaded()
                Log.i(TAG, "model released after idle")
            } finally { lock.unlock() }
            changed()
        }
    }

    /** Free the loaded model. Call with [lock] held. */
    private fun releaseLoaded() {
        recognizer?.release(); online?.release(); vad?.release()
        recognizer = null; online = null; vad = null
        // Parakeet may still be loading: a thread of its own waits for that, then frees it.
        second?.let { t -> thread(name = "speech-release-second") { runCatching { t.get() }.getOrNull()?.release() } }
        second = null
        engines.firstOrNull { it.id == loadedId }?.let { if (it.state == State.READY) it.state = State.ON_PHONE }
        loadedId = null
    }

    /** Wait (on a worker thread) until the picked model is ready or can't be. True when ready. */
    fun awaitReady(): Boolean {
        val until = SystemClock.elapsedRealtime() + 90_000
        synchronized(readyWait) {
            while ((state == State.LOADING || state == State.ON_PHONE) && SystemClock.elapsedRealtime() < until) readyWait.wait(500)
        }
        return state == State.READY
    }

    private fun load(c: Context, e: Engine) {
        // Waits for a listener still using the other engine to finish.
        lock.lock()
        try {
            if (loadedId != null) releaseLoaded()
            val t0 = SystemClock.elapsedRealtime()
            // For Streaming + Parakeet the first part is what has to be ready; the second follows.
            val j = checkNotNull(installed(c, e.parts.firstOrNull() ?: e.id)) { "its files are missing" }
            val d = dirOf(c, e.parts.firstOrNull() ?: e.id, j)
            if (j.getJSONObject("model").getString("type") == "online_transducer") {
                // Beside Parakeet it gets two cores, so the two don't fight over the four big ones.
                online = streamingModel(j, d, threads = if (e.parts.isEmpty()) 4 else 2)
            } else {
                recognizer = phraseModel(j, d)
                vad = pauseDetector(j, d)
            }
            e.parts.getOrNull(1)?.let { id ->
                val k = checkNotNull(installed(c, id)) { "its files are missing" }
                vad = pauseDetector(k, dirOf(c, id, k))
                second = FutureTask { loadSecond(c, engine(id)) }.also { thread(name = "speech-load-second") { it.run() } }
            }
            loadedId = e.id
            val ms = SystemClock.elapsedRealtime() - t0
            Stats.loaded(c, e.id, ms)
            Log.i(TAG, "${e.name} loaded in $ms ms")
            e.state = State.READY
        } catch (t: Throwable) {
            Log.e(TAG, "${e.name} load failed", t)
            Stats.note(c, "The ${e.name} speech model didn't load: ${t.message}")
            e.state = State.FAILED
        } finally {
            lock.unlock()
        }
        synchronized(readyWait) { readyWait.notifyAll() }
        changed()
    }

    /** Parakeet beside Streaming. Null if it can't load: Streaming's words are kept, and the app's screen says why. */
    private fun loadSecond(c: Context, e: Engine): OfflineRecognizer? = try {
        val t0 = SystemClock.elapsedRealtime()
        val j = checkNotNull(installed(c, e.id)) { "its files are missing" }
        phraseModel(j, dirOf(c, e.id, j)).also { Log.i(TAG, "${e.name} joined in ${SystemClock.elapsedRealtime() - t0} ms") }
    } catch (t: Throwable) {
        Log.e(TAG, "${e.name} couldn't join", t)
        Stats.note(c, "${e.name} didn't load, so your words aren't being corrected: ${t.message}")
        null
    }

    private fun pauseDetector(j: JSONObject, d: File) = Vad(config = VadModelConfig(
        sileroVadModelConfig = SileroVadModelConfig(
            model = File(d, j.getString("vad")).absolutePath,
            threshold = 0.5f,
            minSilenceDuration = PAUSE_S,
            minSpeechDuration = 0.25f,
            windowSize = 512,
            // A phrase is cut at 20 s even without a pause, so a long ramble still shows up.
            maxSpeechDuration = 20f,
        ),
        sampleRate = SAMPLE_RATE, numThreads = 1,
    ))

    private fun streamingModel(j: JSONObject, d: File, threads: Int): OnlineRecognizer {
        val m = j.getJSONObject("model")
        fun f(key: String) = File(d, m.getString(key)).absolutePath
        // The endpoint rules: a phrase ends after the same 0.5 s pause the VAD waits for (rule 2),
        // after 2.4 s of nothing at all (rule 1), or at 20 s even without a pause (rule 3).
        val model = OnlineModelConfig(
            transducer = OnlineTransducerModelConfig(encoder = f("encoder"), decoder = f("decoder"), joiner = f("joiner")),
            tokens = f("tokens"),
        )
        model.numThreads = threads
        return OnlineRecognizer(config = OnlineRecognizerConfig(
            featConfig = FeatureConfig(sampleRate = SAMPLE_RATE, featureDim = 80),
            modelConfig = model,
            endpointConfig = EndpointConfig(
                rule1 = EndpointRule(false, 2.4f, 0f),
                rule2 = EndpointRule(true, PAUSE_S, 0f),
                rule3 = EndpointRule(false, 0f, 20f),
            ),
            enableEndpoint = true,
        ))
    }

    private fun phraseModel(j: JSONObject, d: File): OfflineRecognizer {
        val m = j.getJSONObject("model")
        fun f(key: String) = File(d, m.getString(key)).absolutePath
        val model = when (m.getString("type")) {
            "whisper" -> OfflineModelConfig(
                whisper = OfflineWhisperModelConfig(encoder = f("encoder"), decoder = f("decoder"), language = "en"),
                tokens = f("tokens"), modelType = "whisper",
            )
            "moonshine" -> OfflineModelConfig(
                moonshine = OfflineMoonshineModelConfig(encoder = f("encoder"), mergedDecoder = f("mergedDecoder")),
                tokens = f("tokens"),
            )
            else -> OfflineModelConfig(
                transducer = OfflineTransducerModelConfig(encoder = f("encoder"), decoder = f("decoder"), joiner = f("joiner")),
                tokens = f("tokens"), modelType = m.optString("modelType", "nemo_transducer"),
            )
        }
        // The phone's four big cores; the rest of the phone keeps the little ones.
        model.numThreads = 4
        return OfflineRecognizer(config = OfflineRecognizerConfig(modelConfig = model))
    }

    // ---------------------------------------------------------------------------------------------
    // The one-time downloads
    // ---------------------------------------------------------------------------------------------

    /**
     * 662 MB is too much for mobile data: download only on an unmetered
     * network (Wi-Fi). A download that loses Wi-Fi halfway stops and picks up next time. The same rule
     * holds for the smaller engines.
     */
    private fun onWifi(c: Context): Boolean {
        val cm = c.getSystemService(Context.CONNECTIVITY_SERVICE) as android.net.ConnectivityManager
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private class NoWifi : Exception()

    /** The engine's entry in speech.json: from "engines", or the top level for Parakeet on an old feed. */
    private fun entryFor(feed: JSONObject, id: String): JSONObject? {
        val a = feed.optJSONArray("engines")
            ?: return feed.takeIf { id == DEFAULT && it.optString("engine", DEFAULT) == DEFAULT }
        return (0 until a.length()).map { a.getJSONObject(it) }.firstOrNull { it.optString("id") == id }
    }

    private fun download(c: Context, e: Engine) {
        if (!onWifi(c)) { e.state = State.WAITING_WIFI; changed(); return }
        e.state = State.DOWNLOADING; e.percent = 0; changed()
        thread(name = "speech-download-${e.id}") {
            try {
                val feed = JSONObject(get(BuildConfig.SPEECH_BASE + "speech.json"))
                val parts = e.parts.ifEmpty { listOf(e.id) }.map { id ->
                    engine(id) to (entryFor(feed, id) ?: error("${BuildConfig.DOWNLOADS_FROM} has no ${engine(id).name} model yet"))
                }
                val total = parts.sumOf { (_, j) -> files(j).sumOf { it.second } }.coerceAtLeast(1)
                e.sizeMb = Math.round(total / 1e6).toInt(); changed()
                var before = 0L
                for ((part, j) in parts) {
                    fetchModel(c, part, j) { done ->
                        val p = ((before + done) * 100 / total).toInt()
                        if (p != e.percent) { e.percent = p; changed() }
                    }
                    before += files(j).sumOf { it.second }
                }
                e.state = State.ON_PHONE; changed()
                // Load right away if it's the one in use (or the pending one, now switched to, unless the user is
                // talking: then the switch waits for listenEnded), so the editor that's open (or the next
                // one) is ready; let it go again after a while if nothing uses it.
                if (pick.downloaded(e.id)) main.post { switched(c) }
                else if (e === current) main.post { prepare(c); idle() }
            } catch (x: NoWifi) {
                Log.i(TAG, "${e.name} download paused: off Wi-Fi")
                e.state = State.WAITING_WIFI; changed()
            } catch (x: Throwable) {
                Log.w(TAG, "${e.name} download failed", x)
                // The working engine stays in use; the row offers another try.
                pick.failed(e.id); save(c)
                e.state = State.FAILED; changed()
            }
        }
    }

    /**
     * Get one model's files unless they are on the phone already. One download per model at a time: Streaming
     * + Parakeet shares its files with the single engines, and both may be asked for at once.
     */
    private fun fetchModel(c: Context, e: Engine, j: JSONObject, progress: (Long) -> Unit) = synchronized(e) {
        installed(c, e.id)?.let { if (it.optInt("version") == j.optInt("version")) return@synchronized }
        val d = dirOf(c, e.id, j).apply { mkdirs() }
        var before = 0L
        val arr = j.getJSONArray("files")
        for (i in 0 until arr.length()) {
            val f = arr.getJSONObject(i)
            val name = f.getString("name"); val size = f.getLong("size")
            val out = File(d, base(name))
            if (out.length() != size || !sha(out).equals(f.getString("sha256"), true))
                fetch(c, BuildConfig.SPEECH_BASE + name, out, size, f.getString("sha256")) { done -> progress(before + done) }
            before += size
        }
        File(engineRoot(c, e.id), "installed.json").writeText(j.toString())
        // Older versions of this engine are no longer needed (the other engines stay).
        engineRoot(c, e.id).listFiles()?.filter { it.isDirectory && it != d }?.forEach { it.deleteRecursively() }
        Stats.downloaded(c, e.id, before)
    }

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 5000; c.readTimeout = 10000; c.useCaches = false
        return c.inputStream.bufferedReader().use { it.readText() }
    }

    /** Download to [out].part, picking up where an earlier try stopped, then check its SHA-256. */
    private fun fetch(c0: Context, url: String, out: File, size: Long, sha256: String, progress: (Long) -> Unit) {
        val part = File(out.path + ".part")
        if (part.length() > size) part.delete()
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 6000; c.readTimeout = 20000
        if (part.length() > 0) c.setRequestProperty("Range", "bytes=${part.length()}-")
        val resumed = c.responseCode == 206
        if (!resumed) part.delete()
        RandomAccessFile(part, "rw").use { raf ->
            raf.seek(part.length())
            var done = raf.length()
            c.inputStream.use { input ->
                val buf = ByteArray(256 * 1024)
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    raf.write(buf, 0, n); done += n
                    progress(done)
                    // Every ~16 MB: still on Wi-Fi? If not, stop here and resume later.
                    if (done % (16L shl 20) < n && !onWifi(c0)) throw NoWifi()
                }
            }
        }
        check(part.length() == size) { "the download stopped early" }
        check(sha(part).equals(sha256, true)) { part.delete(); "the download was damaged" }
        out.delete()
        check(part.renameTo(out)) { "couldn't save $out" }
    }

    private fun sha(f: File): String {
        if (!f.isFile) return ""
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { i -> val b = ByteArray(1 shl 20); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
