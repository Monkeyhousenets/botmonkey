package com.monkeyhouse.claudebubble

import com.monkeyhouse.claudebubble.voice.Words
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The words box's rules, from the voice demo (the design demo, voice.js). */
class WordsTest {
    @Test fun opensListeningWithThePlaceholder() {
        val w = Words(); w.listening = true
        assertTrue(w.visible)
        assertEquals("Listening", w.header)
        assertEquals(Words.PLACEHOLDER, w.placeholder)
        assertFalse(w.showClear)
        assertTrue(w.showBars)
    }

    @Test fun phrasesAddToTheEndAndTheNewestIsHighlighted() {
        val w = Words(); w.listening = true
        w.addPhrase("The circled step is still right.")
        w.addPhrase("  But step one   is old. ")
        assertEquals("The circled step is still right. But step one is old.", w.text)
        assertEquals("But step one is old.", w.lastNew)
        assertTrue(w.showClear)
        w.newExpired("an older phrase")  // a stale timer doesn't clear the newest highlight
        assertEquals("But step one is old.", w.lastNew)
        w.newExpired("But step one is old.")
        assertEquals("", w.lastNew)
        assertFalse(w.addPhrase("   "))
    }

    @Test fun headerFollowsTheDemo() {
        val w = Words(); w.listening = true; w.speaking = true
        assertEquals("Hearing you…", w.header)
        w.listening = false; w.speaking = false
        assertFalse(w.visible)  // stopped with no words: no box
        w.addPhrase("Hi.")
        assertEquals("Your words · tap them to fix", w.header)
        w.editing = true
        assertEquals("Fix your words", w.header)
        assertTrue(w.showDone); assertFalse(w.showClear); assertFalse(w.showBars)
        w.commitEdit("Hi   there. ")
        assertEquals("Hi there.", w.text); assertFalse(w.editing)
    }

    @Test fun theNoteStopsAt4000Characters() {
        val w = Words()
        repeat(500) { w.addPhrase("This is a phrase of words.") }
        assertEquals(Words.NOTE_MAX, w.text.length)
        w.commitEdit("x".repeat(5000))
        assertEquals(4000, w.text.length)
        assertEquals(4000, ClaudeBubble.NOTE_MAX)
    }

    @Test fun micOffShowsOneLineAndSettings() {
        val w = Words()
        assertFalse(w.visible)  // no nagging when the editor opens
        w.micOff = true
        assertTrue(w.visible)
        assertEquals("Microphone", w.header)
        assertEquals(Words.MIC_OFF, w.placeholder)
        assertTrue(w.showSettings); assertFalse(w.showClear); assertFalse(w.showBars)
    }

    @Test fun modelLineShowsTheBoxEvenWhenNotListening() {
        val w = Words(); w.modelLine = "Getting the speech model, 40%."
        assertTrue(w.visible)
        assertEquals("Speech model", w.header)
        assertEquals("Getting the speech model, 40%.", w.placeholder)
    }

    /** Crop spec 6: the editor's small box has its own words, and says when it stopped listening. */
    @Test fun editorBoxPlaceholderAndNotListening() {
        val w = Words(); w.editorBox = true
        assertFalse(w.visible)                          // mic never listened (refused): no box, no nagging
        w.listening = true; w.everListened = true
        assertEquals(Words.EDITOR_PLACEHOLDER, w.placeholder)
        assertEquals("Listening", w.header)
        w.listening = false
        assertTrue(w.visible)
        assertEquals("Not listening", w.header)
        assertEquals("Tap the mic to talk again.", w.placeholder)
        w.addPhrase("Hello there.")
        assertEquals("Your words · tap them to fix", w.header)
        // Talk mode's box keeps its own placeholder
        val t = Words(); t.listening = true
        assertEquals(Words.PLACEHOLDER, t.placeholder)
    }

    /** 0.6.0: the streaming engine's capitals become sentences; its partial words never get sent. */
    @Test fun streamingTidyAndPartial() {
        assertEquals("Move the stop button I think.", Words.tidyStreaming("MOVE THE STOP  BUTTON I THINK"))
        assertEquals("I'm done.", Words.tidyStreaming("I'M DONE"))
        assertEquals("Is it on", Words.tidyPartial(" IS IT ON "))
        assertEquals("", Words.tidyStreaming("   "))
        val w = Words(); w.listening = true
        w.partial = "Move the"
        assertEquals("", w.text)
        w.addPhrase(Words.tidyStreaming("MOVE THE STOP BUTTON"))
        assertEquals("", w.partial)
        assertEquals("Move the stop button.", w.text)
        w.partial = "And"
        w.clear()
        assertEquals("", w.partial)
    }

    /** 0.6.15, Streaming + Parakeet: Streaming's words wait dimmed until Parakeet's version takes their place. */
    @Test fun draftsAreCorrectedInOrder() {
        val w = Words(); w.listening = true; w.editorBox = true
        w.partial = "Move the bat"
        w.addDraft("Move the batten left.")
        w.partial = "And make"
        assertEquals("", w.text)
        assertEquals("Move the batten left. And make", w.dimmed)
        w.addDraft("And make it blew.")
        w.partial = "Then"
        assertTrue(w.takeDraft())
        assertTrue(w.addPhrase("Move the button left.", keepPartial = true))
        assertEquals("Move the button left.", w.text)
        assertEquals("And make it blew. Then", w.dimmed)
        assertEquals("Move the button left.", w.lastNew)
        // If the words must go before Parakeet is done, Streaming's version of the rest goes along.
        assertEquals("Move the button left. And make it blew.", w.soFar)
        assertTrue(w.takeDraft())
        w.addPhrase("And make it blue.", keepPartial = true)
        assertEquals("Move the button left. And make it blue.", w.soFar)
        assertEquals("Then", w.dimmed)
    }

    /** Words he saw never vanish because Parakeet wrote nothing or failed. */
    @Test fun draftStaysWithoutACorrection() {
        assertEquals("Move it left.", Words.corrected("Move it left.", ""))
        assertEquals("Move it left.", Words.corrected("Move it left.", null))
        assertEquals("Move it up.", Words.corrected("Move it left.", " Move it up. "))
    }

    /** Done before the correction arrives: what he typed stays, and the late phrase goes after it, once. */
    @Test fun lateCorrectionNeverOverwritesTyping() {
        val w = Words()
        w.addPhrase("Make it bigger."); w.addDraft("Then move it.")
        w.editing = true
        w.commitEdit("Make it much bigger.")
        assertTrue(w.takeDraft())
        w.addPhrase("Then remove it.", keepPartial = true)
        assertEquals("Make it much bigger. Then remove it.", w.soFar)
    }

    /** Clear while a phrase is being corrected: it must not come back, and later phrases still land. */
    @Test fun clearWipesDrafts() {
        val w = Words(); w.listening = true
        w.addDraft("One."); w.addDraft("Two.")
        assertTrue(w.showClear)
        w.clear()
        assertEquals("", w.dimmed); assertEquals("", w.soFar); assertFalse(w.showClear)
        w.addDraft("Three.")
        assertFalse(w.takeDraft()); assertFalse(w.takeDraft())
        assertEquals("Three.", w.dimmed)
        assertTrue(w.takeDraft())
        assertEquals("", w.dimmed)
    }

    /** Stopped with only a phrase still being corrected: the box holds words, not "Not listening". */
    @Test fun draftCountsAsWords() {
        val w = Words(); w.editorBox = true; w.everListened = true
        w.addDraft("Move it left.")
        assertTrue(w.visible)
        assertEquals("Your words · tap them to fix", w.header)
    }

    /** The intro's practice must say that the words are made up, on the one line there is. */
    @Test fun sampleWordsSaySo() {
        val w = Words().apply { sample = true; editorBox = true; listening = true; addPhrase("Can we make this pink lemonade?") }
        assertEquals("Listening (sample words)", w.header)
        assertFalse(w.showBars); assertFalse(w.showClear)
    }
}
