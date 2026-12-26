package com.monkeyhouse.claudebubble.intro

import com.monkeyhouse.claudebubble.talk.Mode

/**
 * The first-open intro of the shareable app, with no Android in it so IntroFlowTest can walk through it.
 * Six screens in a fixed order. [Step.of5] is the bar at the top (the last two share its end).
 */
enum class Step(val of5: Int) {
    WELCOME(1), PRACTICE(2), SETUP(3), TURN_ON(4), FIRST_SHOT(5), READY(5);

    val next: Step get() = entries[minOf(ordinal + 1, entries.size - 1)]

    /** Android's back button. [skipped] = "I know how it works" jumped over the practice. Null = leave the intro. */
    fun back(skipped: Boolean): Step? = when {
        this == WELCOME -> null
        this == SETUP && skipped -> WELCOME
        else -> entries[ordinal - 1]
    }

    companion object {
        /** The saved screen, or the first one. */
        fun of(name: String?) = entries.firstOrNull { it.name == name } ?: WELCOME
    }
}

/** What a finger did on the practice bubble. RELEASE = it let go after a hold. */
enum class Gesture { TAP, HOLD, RELEASE, DOUBLE_TAP }

/**
 * The practice on screen 2: seven moves with a drawn bubble. It decides what each gesture means and what the
 * black card at the top says; PracticeView draws it. Nothing here records, takes or sends anything.
 */
class Practice {
    companion object {
        /** Moves to do. At [LAST] all are done and the bubble can be played with. */
        const val LAST = 7
        private val COACH = listOf(
            "Tap the bubble." to "It takes a picture of your screen and sends it.",
            "Now press and hold it." to "Hold until the picture opens. You can draw on it and talk.",
            "Tap it twice, quickly." to "That switches to the next mode, which is photo.",
            "Now tap once to take the photo." to "The small camera shows what your phone sees.",
            "Tap it twice again." to "The last mode is talk.",
            "Tap once and start talking." to "Your words show up. Tap again to send them.",
            "Now hold it while you talk." to "Let go, and your words are sent.",
            "That's all of it." to "Keep playing, or continue. Double tap switches modes.",
        )
        private val NOT_DOUBLE = listOf("Tap just once.", "Press and hold for now.", "", "Take a photo first. Tap just once.", "",
            "Tap once to start talking.", "Press and hold while you talk.")
        const val DRAW_TIP = "Circle something, then tap Send."
        const val DRAW_FIRST = "Draw a circle on the picture first."
        const val NOTICE = "This is practice. Nothing is sent, and the microphone and camera are off."
        private const val TAP_WORDS = "Add ice and extra cups."
        private const val HOLD_WORDS = "Bring the big blanket too."
        const val SCREEN_WORDS = "Can we make this pink lemonade?"
        const val PHOTO_WORDS = "Is this enough lemonade for six?"
    }

    /** What the screen does after a gesture. */
    enum class Effect { NONE, SAY, SEND_SCREEN, SEND_PHOTO, EDIT_SCREEN, EDIT_PHOTO, LISTEN, END_TALK }

    var move = 0
        private set
    var mode = Mode.SCREENSHOT
        private set
    /** A made-up send is flying off: gestures wait. */
    var busy = false
        private set
    var listening = false
        private set
    /** Listening because the bubble is held down. */
    var byHold = false
        private set
    /** The sample words of the talk that is on. */
    val sample get() = if (byHold) HOLD_WORDS else TAP_WORDS
    private var said: Pair<String, String>? = null

    val done get() = move == LAST
    /** The card's title and its line. */
    val coach: Pair<String, String> get() = said ?: COACH[move]
    /** The mode the moves are teaching now: 0 to 2, or 3 when all are done (the check marks at the top). */
    val teaching get() = when { move < 3 -> 0; move < 5 -> 1; move < LAST -> 2; else -> 3 }

    private fun say(title: String, line: String): Effect { said = title to line; return Effect.SAY }

    fun on(g: Gesture): Effect {
        if (g == Gesture.RELEASE) return if (listening && byHold) Effect.END_TALK else Effect.NONE
        if (busy) return Effect.NONE
        if (listening) {
            if (g != Gesture.DOUBLE_TAP) return Effect.END_TALK
            listening = false
            return say("Two taps switch modes.", "Tap once to start, then once to send.")
        }
        return when (g) {
            Gesture.DOUBLE_TAP -> doubleTap()
            Gesture.TAP -> tap()
            else -> hold()
        }
    }

    private fun doubleTap(): Effect = when {
        move == 2 || move == 4 -> { move++; mode = mode.next; said = null; Effect.SAY }
        done -> {
            mode = mode.next
            say(mode.label, when (mode) {
                Mode.SCREENSHOT -> "Tap sends your screen. Hold lets you draw on it."
                Mode.PHOTO -> "Tap takes a photo. Hold lets you draw on the photo."
                Mode.TALK -> "Tap to start and send, or hold and let go."
            })
        }
        else -> say("That was two taps.", NOT_DOUBLE[move])
    }

    private fun tap(): Effect = when (mode) {
        Mode.SCREENSHOT -> when (move) {
            1 -> say("That was a tap.", "Keep your finger down a little longer.")
            2 -> say("That was one tap.", "Tap twice, a little faster.")
            else -> { busy = true; say("Got it.", "That picture would go straight to Claude."); Effect.SEND_SCREEN }
        }
        Mode.PHOTO -> { busy = true; say("Got your photo.", "It would go straight to Claude."); Effect.SEND_PHOTO }
        Mode.TALK -> if (move == 6) say("That was a tap.", "This time, keep your finger down while you talk.") else listen(false)
    }

    private fun hold(): Effect = when (mode) {
        Mode.SCREENSHOT -> if (move == 0) say("That was a hold.", "That one is next. Just a quick tap for now.")
            else { busy = true; Effect.EDIT_SCREEN }
        Mode.PHOTO -> if (move == 3) say("That was a hold.", "A hold lets you draw on the photo. For now, just tap.")
            else { busy = true; Effect.EDIT_PHOTO }
        Mode.TALK -> if (move == 5) say("That was a hold.", "That one is next. Tap once for now.") else listen(true)
    }

    private fun listen(hold: Boolean): Effect {
        listening = true; byHold = hold
        say("Listening (sample words)", if (hold) "Keep holding. Let go when you are done." else "Tap the bubble again to send.")
        return Effect.LISTEN
    }

    /** The made-up picture or photo has flown off. */
    fun flown() {
        busy = false; said = null
        if (mode == Mode.SCREENSHOT && move == 0 || mode == Mode.PHOTO && move == 3) move++
    }

    /** The practice editor closed: with Send, or thrown away. */
    fun edited(sent: Boolean) {
        busy = false; said = null
        if (sent && mode == Mode.SCREENSHOT && move == 1) move++
    }

    /** The talk ended. False = no words had come yet, so nothing would be sent. [talkSent] follows when they have flown off. */
    fun endTalk(words: String): Boolean {
        listening = false
        if (words.isBlank()) {
            say("Nothing heard.", if (byHold) "Hold a little longer while you talk." else "Wait for some words, then tap to send.")
            return false
        }
        busy = true
        say("Your words went to Claude.", "Only the words are sent, never the sound.")
        return true
    }

    fun talkSent() {
        busy = false; said = null
        if (move == (if (byHold) 6 else 5)) move++
    }

    /** The page went away in the middle of something: stop it without counting it. */
    fun interrupt() { busy = false; listening = false; said = null }
}

/**
 * A failure's sentence as the setup page says it: it calls GitHub's token a key, and it checks by itself after
 * a paste. The setup by hand has a Check button and keeps the sentence as it is.
 */
fun inIntroWords(sentence: String) = sentence.replace("token", "key").replace(", paste it, and check again.", " and paste it.")
