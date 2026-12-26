package com.monkeyhouse.claudebubble.talk

import com.monkeyhouse.claudebubble.voice.Words

/**
 * The bubble's three modes. A double tap moves
 * to the next one: Screenshot, then Photo, then Talk, then Screenshot again.
 */
enum class Mode(val label: String) {
    SCREENSHOT("Screenshot mode"),
    PHOTO("Photo mode"),
    TALK("Talk mode");

    /** The double tap's next mode. */
    val next: Mode
        get() = when (this) {
            SCREENSHOT -> PHOTO
            PHOTO -> TALK
            TALK -> SCREENSHOT
        }
}

/**
 * Where Talk mode's words box goes and what it says, with no Android in it so TalkLayoutTest can check
 * it. The numbers come from the demo's `.talk` box (the design demo,
 * tab C), whose phone screen is 312 x 668 CSS px: 70% wide, 4% from the side away from the bubble,
 * 44 px from the top when the bubble is in the lower half, otherwise 20 px from the bottom.
 */
object TalkLayout {
    const val WIDTH = 0.70f
    const val SIDE = 0.04f
    const val TOP = 44f / 668f
    const val BOTTOM = 20f / 668f
    /** Between the box and the keyboard while the user fixes the words. */
    const val KEYBOARD_GAP_DP = 8

    const val LISTENING = "Listening. Tap the bubble to stop and send."
    /** While the bubble is held down (0.6.14). */
    const val HOLDING = "Listening. Let go of the bubble to send."
    const val FIXING = "Fix your words, then Send words."
    const val SENDING = "Sending your words…"
    const val MICROPHONE = "Microphone"
    const val SPEECH_MODEL = "Speech model"
    const val YOUR_WORDS = "Your words"
    const val NOTHING_HEARD = "Nothing heard."
    const val COPIED = "Your words were copied."

    /** The box's left edge and width, and its top edge (px from the top of the screen). */
    data class Place(val x: Float, val y: Float, val w: Float, val atTop: Boolean)

    /**
     * The box for a bubble centred at (bubbleX, bubbleY). [boxH] is the box's current height (it grows
     * with the words), [topInset] / [bottomInset] the status and navigation bars, so the box never
     * slides under them. While the user fixes the words the box stands on the keyboard instead (Talk.typingParams).
     */
    fun place(
        bubbleX: Float, bubbleY: Float, screenW: Float, screenH: Float, boxH: Float,
        topInset: Float = 0f, bottomInset: Float = 0f,
    ): Place {
        val w = screenW * WIDTH
        val x = if (bubbleX > screenW / 2) screenW * SIDE else screenW * (1 - SIDE) - w
        val atTop = bubbleY > screenH / 2
        val y = if (atTop) maxOf(screenH * TOP, topInset)
        else screenH - maxOf(screenH * BOTTOM, bottomInset) - boxH
        return Place(x, y, w, atTop)
    }

    /**
     * A mode switch (double tap or the app's mode chips) with the box open closes it, as in the demo, but must not
     * lose the user's words: this is what goes on the clipboard, or null when nothing
     * was heard yet. While he types a fix, what is in the field counts ([typed]).
     */
    fun keepOnSwitch(words: Words, typed: String? = null): String? {
        val t = (if (words.editing && typed != null) typed else words.soFar).trim()
        return t.ifEmpty { null }
    }

    /** The small line at the top of the box. [held]: he holds the bubble while he talks. */
    fun label(words: Words, sending: Boolean, held: Boolean = false): String = when {
        words.micOff -> MICROPHONE
        words.editing -> FIXING
        sending -> SENDING
        words.modelLine != null -> SPEECH_MODEL
        words.listening -> if (held) HOLDING else LISTENING
        else -> YOUR_WORDS
    }

    /** The buttons under the words: none while listening (the bubble stops it). */
    enum class Row { NONE, CLOSE, SEND, SETTINGS }

    fun row(words: Words, sending: Boolean): Row = when {
        words.micOff -> Row.SETTINGS
        words.editing -> Row.SEND
        sending || words.listening -> Row.NONE
        else -> Row.CLOSE
    }
}
