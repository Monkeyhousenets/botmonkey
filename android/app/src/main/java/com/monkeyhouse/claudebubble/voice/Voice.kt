package com.monkeyhouse.claudebubble.voice

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Handler
import android.os.Looper
import android.widget.Toast

/**
 * Talk while you mark up: holding the bubble opens the editor
 * already listening. The mic at top right stops and restarts; new phrases add to the end. Send
 * waits for the last phrase, then the words travel with the picture as its note.
 *
 * This ties together the words ([Words]), the views ([VoiceLayer]), the microphone ([Listener]) and
 * the model ([Speech]). The microphone permission is asked once, the first time the editor opens;
 * if the user says no, the mic stays off, there is no words box, and nothing nags him.
 */
class Voice(private val activity: Activity, val layer: VoiceLayer, val words: Words) {
    companion object {
        const val PERMISSION_REQUEST = 41
    }

    private val main = Handler(Looper.getMainLooper())
    /** The listener hearing now, if any. */
    private var listener: Listener? = null
    /** Listeners still writing their last phrase after Stop (a new one may already be hearing). */
    private val finishing = mutableListOf<Listener>()
    /** Runs once the last listener has written its last phrase (Send waits on this). */
    private var afterDone: (() -> Unit)? = null
    private val speechChanged: () -> Unit = { onSpeechChanged() }

    init {
        layer.mic.setOnClickListener { if (words.listening) stop() else start(userTap = true) }
        layer.box.onClear = { words.clear(); render() }
        layer.box.onEditStart = {
            // While he fixes words, listening stops (the last phrase still lands).
            if (words.listening) stop()
            words.editing = true; words.partial = ""; render()
        }
        layer.box.onEditDone = { commitEdit() }
        layer.box.onSettings = {
            activity.startActivity(android.content.Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                android.net.Uri.parse("package:" + activity.packageName)))
        }
    }

    private val hasMic get() = activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** The editor just opened: listen right away (option C), asking for the mic the first time. */
    fun open() {
        Speech.addListener(speechChanged)
        val prefs = activity.getSharedPreferences("settings", android.content.Context.MODE_PRIVATE)
        when {
            hasMic -> start(userTap = false)
            !prefs.getBoolean("mic_asked", false) -> {
                prefs.edit().putBoolean("mic_asked", true).apply()
                activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), PERMISSION_REQUEST)
            }
            // He said no before: the editor works as it did, quietly.
        }
        render()
    }

    fun onPermission(granted: Boolean) { if (granted) start(userTap = false) else render() }

    /** Back from Android settings: if he turned the mic on there, start listening. */
    fun resume() { if (words.micOff && hasMic) start(userTap = false) }

    private fun start(userTap: Boolean) {
        if (!hasMic) {
            // Only on his own tap: ask again, or say where the switch is if Android won't ask anymore.
            if (userTap) {
                if (activity.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO))
                    activity.requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), PERMISSION_REQUEST)
                else {
                    // Android won't ask again: say so in the box, with a Settings button.
                    words.micOff = !words.micOff
                    render()
                }
            }
            return
        }
        if (words.editing) commitEdit()
        words.micOff = false
        Speech.prepare(activity)
        words.modelLine = Speech.line()
        if (!Speech.canListen) { render(); return }  // downloading or missing: the box says so
        if (listener != null) return
        lateinit var l: Listener
        l = Listener(activity.applicationContext,
            onPhrase = { p -> addPhrase(p) },
            onSpeaking = { s -> if (listener === l) { words.speaking = s; render() } },
            onLevel = { v -> layer.box.bars.level = v },
            onDone = { listenerDone(l) },
            onPartial = { p -> if (!words.editing) { words.partial = p; render() } },
            onDraft = { d -> words.addDraft(d); render() },
            onFixed = { p -> if (words.takeDraft() && p.isNotEmpty()) addPhrase(p, fixed = true) else render() },
        )
        if (!l.start()) {
            Toast.makeText(activity, "The microphone is busy in another app, so listening didn't start.", Toast.LENGTH_LONG).show()
            return
        }
        listener = l
        words.listening = true
        words.everListened = true
        render()
    }

    /** Mic off. The phrase being said when he tapped still gets written. */
    fun stop() {
        listener?.let { it.stop(); finishing += it }
        listener = null
        words.listening = false; words.speaking = false
        render()
    }

    private fun listenerDone(l: Listener) {
        finishing.remove(l)
        if (listener === l) { listener = null; words.listening = false }
        if (listener == null) words.speaking = false
        render()
        if (listener == null && finishing.isEmpty()) afterDone?.let { afterDone = null; it() }
    }

    private fun addPhrase(p: String, fixed: Boolean = false) {
        // He tapped the words while this phrase was still being written: it goes at the end of the field.
        if (words.editing) { layer.box.appendToField(p); return }
        if (!words.addPhrase(p, keepPartial = fixed)) return
        val n = words.lastNew
        main.postDelayed({ words.newExpired(n); render() }, Words.NEW_MS)
        render()
    }

    private fun commitEdit() { words.commitEdit(layer.box.typed); render() }

    /** Send: stop listening, wait for the last phrase, then hand over the words. */
    fun finish(then: (String) -> Unit) {
        if (words.editing) commitEdit()
        if (listener == null && finishing.isEmpty()) { then(words.text.trim()); return }
        val send = { then(words.soFar.trim()) }
        afterDone = send
        stop()
        // Never let a stuck model hold the picture back: send after 8 s with what's there.
        main.postDelayed({ if (afterDone === send) { afterDone = null; send() } }, 8000)
    }

    /** ✕ or leaving the editor: mic off, throw away anything not yet written. */
    fun close() {
        listener?.cancel(); listener = null
        finishing.forEach { it.cancel() }; finishing.clear()
        afterDone = null
        Speech.removeListener(speechChanged)
        Speech.idle()
    }

    /** The editor went to the background (home, a call): stop the mic, keep the words. */
    fun pause() { if (words.listening) stop() }

    private fun onSpeechChanged() {
        val wasLine = words.modelLine
        words.modelLine = if (hasMic) Speech.line() else null
        // The model just arrived while the editor is open: start listening, as option C does.
        if (wasLine != null && words.modelLine == null && listener == null && hasMic && !words.editing && activityVisible) start(userTap = false)
        render()
    }

    var activityVisible = true
    /** After each render: the editor's glow follows the mic. */
    var onRender: () -> Unit = {}

    fun render() {
        layer.mic.on = words.listening
        layer.box.render()
        onRender()
    }
}
