package com.monkeyhouse.claudebubble

import com.monkeyhouse.claudebubble.talk.Mode
import com.monkeyhouse.claudebubble.talk.TalkLayout
import com.monkeyhouse.claudebubble.voice.Words
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Talk mode's pure logic (talk/TalkLayout.kt): the double tap's cycle, the box's place and words. */
class TalkLayoutTest {
    private val w = 1080f
    private val h = 2340f

    @Test fun doubleTapCyclesScreenshotPhotoTalk() {
        assertEquals(Mode.PHOTO, Mode.SCREENSHOT.next)
        assertEquals(Mode.TALK, Mode.PHOTO.next)
        assertEquals(Mode.SCREENSHOT, Mode.TALK.next)
        // Three double taps come back to the start.
        assertEquals(Mode.SCREENSHOT, Mode.SCREENSHOT.next.next.next)
    }

    @Test fun bubbleLowerRightPutsBoxTopLeft() {
        val p = TalkLayout.place(w * 0.95f, h * 0.7f, w, h, boxH = 200f)
        assertTrue(p.atTop)
        assertEquals(w * 0.04f, p.x, 0.5f)
        assertEquals(w * 0.70f, p.w, 0.5f)
        assertEquals(h * 44f / 668f, p.y, 0.5f)
    }

    @Test fun bubbleUpperLeftPutsBoxBottomRight() {
        val p = TalkLayout.place(w * 0.05f, h * 0.2f, w, h, boxH = 200f)
        assertFalse(p.atTop)
        // Its right edge 4% from the screen's right edge (the demo's left: 26%).
        assertEquals(w * 0.26f, p.x, 0.5f)
        assertEquals(w * 0.96f, p.x + p.w, 0.5f)
        assertEquals(h - h * 20f / 668f - 200f, p.y, 0.5f)
    }

    @Test fun boxGrowsUpwardFromTheBottom() {
        val small = TalkLayout.place(w * 0.95f, h * 0.3f, w, h, boxH = 150f)
        val big = TalkLayout.place(w * 0.95f, h * 0.3f, w, h, boxH = 400f)
        // The bottom edge stays put.
        assertEquals(small.y + 150f, big.y + 400f, 0.5f)
    }

    @Test fun boxStaysClearOfTheSystemBars() {
        val top = TalkLayout.place(w * 0.95f, h * 0.9f, w, h, boxH = 200f, topInset = 200f)
        assertEquals(200f, top.y, 0.5f)
        val bottom = TalkLayout.place(w * 0.95f, h * 0.1f, w, h, boxH = 200f, bottomInset = 150f)
        assertEquals(h - 150f - 200f, bottom.y, 0.5f)
    }

    @Test fun labelsAndButtonsFollowTheState() {
        val words = Words().apply { listening = true }
        assertEquals(TalkLayout.LISTENING, TalkLayout.label(words, sending = false))
        assertEquals(TalkLayout.HOLDING, TalkLayout.label(words, sending = false, held = true))
        assertEquals(TalkLayout.SENDING, TalkLayout.label(words, sending = true, held = true))
        assertEquals(TalkLayout.Row.NONE, TalkLayout.row(words, sending = false))
        assertEquals(TalkLayout.SENDING, TalkLayout.label(words, sending = true))
        words.listening = false; words.editing = true
        assertEquals(TalkLayout.FIXING, TalkLayout.label(words, sending = false))
        assertEquals(TalkLayout.Row.SEND, TalkLayout.row(words, sending = false))
        val off = Words().apply { micOff = true }
        assertEquals(TalkLayout.MICROPHONE, TalkLayout.label(off, sending = false))
        assertEquals(TalkLayout.Row.SETTINGS, TalkLayout.row(off, sending = false))
        assertEquals(Words.MIC_OFF, off.placeholder)
        val model = Words().apply { modelLine = "The speech model isn't on this phone yet." }
        assertEquals(TalkLayout.SPEECH_MODEL, TalkLayout.label(model, sending = false))
        assertEquals(TalkLayout.Row.CLOSE, TalkLayout.row(model, sending = false))
    }

    @Test fun modeSwitchKeepsHeardWordsForTheClipboard() {
        // Nothing heard yet: just switch, nothing copied.
        assertEquals(null, TalkLayout.keepOnSwitch(Words().apply { listening = true }))
        assertEquals(null, TalkLayout.keepOnSwitch(Words().apply { micOff = true }))
        // Words heard while listening: they are kept.
        val heard = Words().apply { listening = true; addPhrase("Order more black cord."); addPhrase("Call the supplier.") }
        assertEquals("Order more black cord. Call the supplier.", TalkLayout.keepOnSwitch(heard))
        // Fixing the words: what is in the field counts, even if he typed it all himself.
        assertEquals("Order cord. Call them.", TalkLayout.keepOnSwitch(Words().apply { addPhrase("Order cord."); addDraft("Call them.") }))
        val fixing = Words().apply { addPhrase("Order more black cord."); editing = true }
        assertEquals("Order more blue cord.", TalkLayout.keepOnSwitch(fixing, "  Order more blue cord. "))
        assertEquals("Typed only", TalkLayout.keepOnSwitch(Words().apply { editing = true }, "Typed only"))
        assertEquals(null, TalkLayout.keepOnSwitch(Words().apply { editing = true }, "   "))
        // Not fixing: a stale field doesn't replace the heard words.
        assertEquals("Order more black cord. Call the supplier.", TalkLayout.keepOnSwitch(heard, "old"))
        assertEquals("Your words were copied.", TalkLayout.COPIED)
    }
}
