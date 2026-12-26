package com.monkeyhouse.claudebubble.voice

/**
 * The words box's state, with no Android in it so WordsTest can drive it (like Markup.kt).
 * Copied from the voice demo's voice.js (the design demo): what the header says, when the box
 * shows, how a new phrase is added and lightly highlighted for 1.2 s, and the 4,000-character cap.
 */
class Words {
    companion object {
        /** The note limit, the same on the phone and in the server inbox (server/inbox.py NOTE_MAX). */
        const val NOTE_MAX = 4000
        /** How long a new phrase stays lightly highlighted. */
        const val NEW_MS = 1200L
        const val PLACEHOLDER = "Talk now. Your words show up here after each pause."
        val MIC_OFF = "The microphone is off for ${com.monkeyhouse.claudebubble.ClaudeBubble.NAME}. Turn it on in Settings."
        /** The editor's small words box (crop spec 6, 0.5.0). Talk mode keeps [PLACEHOLDER]. */
        const val EDITOR_PLACEHOLDER = "Talk now. Your words show up here."
        const val NOT_LISTENING = "Not listening"
        const val TALK_AGAIN = "Tap the mic to talk again."

        /**
         * The streaming engine writes in capitals with no punctuation ("MOVE THE STOP BUTTON I THINK").
         * Each of its phrases ends at a pause, so it becomes one sentence: "Move the stop button I think."
         */
        fun tidyStreaming(raw: String): String = tidyPartial(raw).let { if (it.isEmpty() || it.last() in ".?!") it else "$it." }

        /** What a draft becomes: Parakeet's version, or the draft itself when Parakeet failed or wrote nothing. */
        fun corrected(draft: String, parakeet: String?) = parakeet?.trim().orEmpty().ifEmpty { draft }

        /** The phrase being said, so far: the same tidying without the closing period. */
        fun tidyPartial(raw: String): String {
            val t = raw.replace(Regex("\\s+"), " ").trim().lowercase()
            if (t.isEmpty()) return ""
            val i = t.replace(Regex("\\bi\\b"), "I")
            return i.replaceFirstChar { it.uppercaseChar() }
        }
    }

    /**
     * The markup editor's small box (crop spec 6): its own placeholder, and once the mic has listened
     * it stays up when stopped with no words, saying "Not listening / Tap the mic to talk again."
     */
    var editorBox = false
    /** The intro's practice: made-up words, with the microphone off. No bars and no Clear, so the header has room to say so. */
    var sample = false
    /** The mic has listened at least once since the editor opened (so the stopped line can show). */
    var everListened = false

    var text = ""
        private set
    /**
     * Streaming engine only (0.6.0): the phrase being said, not final yet, shown dimmed after [text].
     * Cleared when the phrase becomes final ([addPhrase]) and never part of what is sent.
     */
    var partial = ""
    /**
     * Streaming + Parakeet only (0.6.15): phrases Streaming has finished and Parakeet is still correcting,
     * oldest first. Shown dimmed after [text] like [partial]; each leaves when Parakeet's version is added.
     */
    private val drafts = ArrayDeque<String>()
    /** Drafts wiped by Clear: Parakeet's versions of these are thrown away when they arrive. */
    private var wiped = 0
    /** Everything still dimmed: the drafts, then the phrase being said. */
    val dimmed get() = (drafts + partial).filter { it.isNotEmpty() }.joinToString(" ")
    /** [text] plus the drafts in Streaming's words, for when the words must go before Parakeet is done. */
    val soFar get() = (listOf(text) + drafts).filter { it.isNotEmpty() }.joinToString(" ").take(NOTE_MAX)
    /** The phrase that just came in (highlighted until [NEW_MS] passes), or "". */
    var lastNew = ""
        private set
    var listening = false
    /** The voice detector hears speech right now ("Hearing you…"). */
    var speaking = false
    /** The text field is open for fixing words. */
    var editing = false
    /**
     * A full sentence about the speech model when it can't write words yet (downloading, missing,
     * failed), or null when it is ready. While set, it replaces the placeholder.
     */
    var modelLine: String? = null
    /**
     * the user tapped the mic but Android has the microphone turned off for the app. Shown only after his tap,
     * never when the editor opens.
     */
    var micOff = false

    /** The box shows while listening, fixing, holding words, or telling about the model. */
    val visible get() = listening || editing || hasWords || modelLine != null || micOff || stoppedLine

    private val hasWords get() = text.isNotEmpty() || drafts.any { it.isNotEmpty() }

    /** The editor's box, stopped with no words: "Not listening" + "Tap the mic to talk again." */
    private val stoppedLine get() = editorBox && everListened && !listening && !editing && !hasWords && modelLine == null && !micOff

    /** The header's words: the demo's three states. */
    val header: String
        get() = when {
            editing -> "Fix your words"
            sample && listening -> "Listening (sample words)"
            listening -> if (speaking) "Hearing you…" else "Listening"
            hasWords -> "Your words · tap them to fix"
            micOff -> "Microphone"
            stoppedLine -> NOT_LISTENING
            else -> "Speech model"
        }

    /** The level bars show only while listening (as in the demo). */
    val showBars get() = listening && !editing && !sample
    /** Clear shows while listening once there are words, and always when stopped with words. */
    val showClear get() = !editing && hasWords && !showSettings && !(sample && listening)
    /** The Settings button that opens the app's permission page. */
    val showSettings get() = micOff && !editing && !listening
    val showDone get() = editing

    /** What the body shows when there are no words yet. */
    val placeholder get() = when {
        micOff -> MIC_OFF
        modelLine != null -> modelLine!!
        listening -> if (editorBox) EDITOR_PLACEHOLDER else PLACEHOLDER
        stoppedLine -> TALK_AGAIN
        else -> ""
    }

    /**
     * Add one phrase at the end. Parakeet and Moonshine already write capitals and punctuation (the
     * streaming engine's phrases come through [tidyStreaming] first); this only tidies
     * spaces and keeps the whole note under [NOTE_MAX]. Returns false for an empty phrase.
     * [keepPartial]: a correction of an earlier phrase, so the one being said now stays on screen.
     */
    fun addPhrase(phrase: String, keepPartial: Boolean = false): Boolean {
        val p = phrase.replace(Regex("\\s+"), " ").trim()
        if (!keepPartial) partial = ""
        if (p.isEmpty()) return false
        val joined = if (text.isEmpty()) p else "$text $p"
        text = joined.take(NOTE_MAX)
        lastNew = if (text.endsWith(p)) p else ""
        return true
    }

    /** Streaming finished a phrase; Parakeet's version of it is on its way ([takeDraft]). */
    fun addDraft(phrase: String) { partial = ""; drafts.addLast(phrase) }

    /**
     * Parakeet's version of the oldest draft is here: that draft goes, and the caller adds the new words.
     * False when Clear wiped the draft meanwhile, so its words must not come back.
     */
    fun takeDraft(): Boolean {
        if (wiped > 0) { wiped--; return false }
        drafts.removeFirstOrNull()
        return true
    }

    /** The highlight timer ran out for [p] (ignored if a newer phrase came in since). */
    fun newExpired(p: String) { if (lastNew == p) lastNew = "" }

    /** Done in the text field: keep what was typed, tidied and capped. */
    fun commitEdit(typed: String) {
        text = typed.replace(Regex("\\s+"), " ").trim().take(NOTE_MAX)
        lastNew = ""
        editing = false
    }

    fun clear() { text = ""; lastNew = ""; partial = ""; wiped += drafts.size; drafts.clear() }

    /** "Words: 12" style counts, for screenshots and the app's own checks. */
    val wordCount get() = if (text.isBlank()) 0 else text.trim().split(Regex("\\s+")).size
}
