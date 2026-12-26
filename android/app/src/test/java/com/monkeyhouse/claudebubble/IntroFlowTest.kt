package com.monkeyhouse.claudebubble

import com.monkeyhouse.claudebubble.github.GitHub
import com.monkeyhouse.claudebubble.github.Repo
import com.monkeyhouse.claudebubble.intro.Gesture
import com.monkeyhouse.claudebubble.intro.Practice
import com.monkeyhouse.claudebubble.intro.Practice.Effect
import com.monkeyhouse.claudebubble.intro.Step
import com.monkeyhouse.claudebubble.intro.inIntroWords
import com.monkeyhouse.claudebubble.talk.Mode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The intro's order and the seven practice moves, with no phone. */
class IntroFlowTest {
    private val p = Practice()
    private fun screenTap() { assertEquals(Effect.SEND_SCREEN, p.on(Gesture.TAP)); p.flown() }
    private fun editor(e: Effect = Effect.EDIT_SCREEN) { assertEquals(e, p.on(Gesture.HOLD)); p.edited(true) }
    private fun double() = assertEquals(Effect.SAY, p.on(Gesture.DOUBLE_TAP))
    private fun toPhoto() { screenTap(); editor(); double() }
    private fun toTalk() { toPhoto(); assertEquals(Effect.SEND_PHOTO, p.on(Gesture.TAP)); p.flown(); double() }

    @Test fun screensInOrder() {
        assertEquals(listOf(Step.WELCOME, Step.PRACTICE, Step.SETUP, Step.TURN_ON, Step.FIRST_SHOT, Step.READY), Step.entries.toList())
        assertEquals(listOf(1, 2, 3, 4, 5, 5), Step.entries.map { it.of5 })
        assertEquals(Step.PRACTICE, Step.WELCOME.next)
        assertEquals(Step.READY, Step.READY.next)
    }

    @Test fun backGoesOneScreenBackAndOverASkippedPractice() {
        assertNull(Step.WELCOME.back(false))
        assertEquals(Step.PRACTICE, Step.SETUP.back(false))
        assertEquals(Step.WELCOME, Step.SETUP.back(true))
        assertEquals(Step.SETUP, Step.TURN_ON.back(true))
        assertEquals(Step.FIRST_SHOT, Step.READY.back(false))
    }

    @Test fun comingBackHalfwayFindsTheSavedScreen() {
        for (s in Step.entries) assertEquals(s, Step.of(s.name))
        assertEquals(Step.WELCOME, Step.of(null))
        assertEquals(Step.WELCOME, Step.of("GONE"))
    }

    @Test fun allSevenMoves() {
        toTalk()
        assertEquals(Mode.TALK, p.mode)
        assertEquals(2, p.teaching)
        assertEquals(Effect.LISTEN, p.on(Gesture.TAP))
        assertEquals("Add ice and extra cups.", p.sample)
        assertEquals(Effect.END_TALK, p.on(Gesture.TAP))
        assertTrue(p.endTalk("Add ice")); p.talkSent()
        assertEquals(6, p.move)
        assertEquals(Effect.LISTEN, p.on(Gesture.HOLD))
        assertEquals("Bring the big blanket too.", p.sample)
        assertEquals(Effect.END_TALK, p.on(Gesture.RELEASE))
        assertTrue(p.endTalk("Bring")); p.talkSent()
        assertTrue(p.done)
        assertEquals(3, p.teaching)
        assertEquals("That's all of it.", p.coach.first)
    }

    @Test fun aWrongMoveSaysWhatItWasAndDoesNotCount() {
        assertEquals(Effect.SAY, p.on(Gesture.HOLD)); assertEquals("That was a hold.", p.coach.first)
        assertEquals(Effect.SAY, p.on(Gesture.DOUBLE_TAP)); assertEquals("Tap just once.", p.coach.second)
        assertEquals(0, p.move); assertEquals(Mode.SCREENSHOT, p.mode)
        screenTap()
        assertEquals(Effect.SAY, p.on(Gesture.TAP)); assertEquals("Keep your finger down a little longer.", p.coach.second)
        editor()
        assertEquals(Effect.SAY, p.on(Gesture.TAP)); assertEquals("That was one tap.", p.coach.first)
        assertEquals(2, p.move)
    }

    @Test fun wrongMovesInPhotoAndTalk() {
        toPhoto()
        assertEquals(Effect.SAY, p.on(Gesture.HOLD)); assertEquals("Take a photo first. Tap just once.", run { p.on(Gesture.DOUBLE_TAP); p.coach.second })
        p.on(Gesture.TAP); p.flown()
        double()
        assertEquals(Effect.SAY, p.on(Gesture.HOLD)); assertEquals("That one is next. Tap once for now.", p.coach.second)
        p.on(Gesture.TAP); p.endTalk("Add"); p.talkSent()
        assertEquals(Effect.SAY, p.on(Gesture.TAP)); assertEquals("This time, keep your finger down while you talk.", p.coach.second)
    }

    @Test fun nothingHeardIsNotSent() {
        toTalk()
        p.on(Gesture.TAP); p.on(Gesture.TAP)
        assertFalse(p.endTalk(""))
        assertEquals("Nothing heard.", p.coach.first)
        assertFalse(p.busy); assertEquals(5, p.move)
    }

    @Test fun twoTapsWhileListeningStopIt() {
        toTalk()
        p.on(Gesture.TAP)
        assertEquals(Effect.SAY, p.on(Gesture.DOUBLE_TAP))
        assertFalse(p.listening); assertEquals(Mode.TALK, p.mode); assertEquals(5, p.move)
    }

    @Test fun movesWaitWhileSomethingFliesOff() {
        p.on(Gesture.TAP)
        assertTrue(p.busy)
        for (g in Gesture.entries) assertEquals(Effect.NONE, p.on(g))
        p.flown(); assertEquals(1, p.move)
    }

    @Test fun aThrownAwayPictureDoesNotCount() {
        screenTap()
        p.on(Gesture.HOLD); p.edited(false)
        assertEquals(1, p.move); assertFalse(p.busy)
    }

    @Test fun leavingInTheMiddleDoesNotCount() {
        p.on(Gesture.TAP); p.interrupt()
        assertEquals(0, p.move); assertFalse(p.busy)
        assertEquals("Tap the bubble.", p.coach.first)
    }

    @Test fun afterTheLastMoveTheBubbleKeepsPlaying() {
        toTalk()
        p.on(Gesture.TAP); p.endTalk("a"); p.talkSent(); p.on(Gesture.HOLD); p.endTalk("a"); p.talkSent()
        double(); assertEquals("Screenshot mode", p.coach.first)
        screenTap(); editor()
        double(); editor(Effect.EDIT_PHOTO)
        assertTrue(p.done)
    }

    @Test fun lettingGoOfAnEditorHoldDoesNothing() {
        screenTap()
        p.on(Gesture.HOLD)
        assertEquals(Effect.NONE, p.on(Gesture.RELEASE))
    }

    @Test fun aFailureNamesOnlyWhatThePageHas() {
        assertEquals("GitHub didn't accept the key. Make a new one and paste it.", inIntroWords(GitHub.BAD_TOKEN))
        val repo = Repo.parse("sam-example/botmonkey-inbox")!!
        assertEquals("This key can't open botmonkey-inbox. Make a new one and pick botmonkey-inbox this time. You can delete the old key on GitHub.",
            inIntroWords(GitHub.cantOpen(repo)))
        assertEquals("That's the same key as before, and it can't open botmonkey-inbox. Copy the new one on GitHub's page, then paste it here.",
            inIntroWords(GitHub.sameToken(repo)))
    }
}
