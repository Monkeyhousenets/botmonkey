package com.monkeyhouse.claudebubble

import com.monkeyhouse.claudebubble.voice.EnginePick
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.6.2: picking an engine that isn't on the phone keeps the working one until the new one is downloaded. */
class EnginePickTest {
    private val phone = mutableSetOf("parakeet")
    private fun onPhone(id: String) = id in phone

    @Test fun workingEngineKeepsWritingWhileTheNewOneDownloads() {
        val p = EnginePick("parakeet")
        assertEquals(EnginePick.Result.PENDING, p.pick("moonshine", ::onPhone))
        assertEquals("parakeet", p.active)
        assertEquals("moonshine", p.pending)
    }

    @Test fun switchesByItselfOnceDownloaded() {
        val p = EnginePick("parakeet")
        p.pick("moonshine", ::onPhone)
        phone += "moonshine"
        assertTrue(p.downloaded("moonshine"))
        assertEquals("moonshine", p.active)
        assertNull(p.pending)
    }

    @Test fun noEngineOnThePhoneSwitchesAtOnceAsBefore() {
        phone.clear()
        val p = EnginePick("parakeet")
        assertEquals(EnginePick.Result.SWITCHED, p.pick("moonshine", ::onPhone))
        assertEquals("moonshine", p.active)
        assertNull(p.pending)
    }

    @Test fun engineAlreadyOnThePhoneSwitchesAtOnce() {
        phone += "streaming"
        val p = EnginePick("parakeet")
        assertEquals(EnginePick.Result.SWITCHED, p.pick("streaming", ::onPhone))
        assertEquals("streaming", p.active)
    }

    @Test fun failedDownloadLeavesTheWorkingEngine() {
        val p = EnginePick("parakeet")
        p.pick("moonshine", ::onPhone)
        p.failed("moonshine")
        assertEquals("parakeet", p.active)
        assertNull(p.pending)
        assertFalse(p.downloaded("moonshine"))
        assertEquals("parakeet", p.active)
    }

    @Test fun tappingTheWorkingEngineCancelsThePendingSwitch() {
        val p = EnginePick("parakeet")
        p.pick("moonshine", ::onPhone)
        assertEquals(EnginePick.Result.CANCELLED, p.pick("parakeet", ::onPhone))
        assertNull(p.pending)
        phone += "moonshine"
        assertFalse(p.downloaded("moonshine"))
        assertEquals("parakeet", p.active)
        assertEquals(EnginePick.Result.NOTHING, p.pick("parakeet", ::onPhone))
    }

    @Test fun noSwitchInTheMiddleOfListening() {
        val p = EnginePick("parakeet")
        p.pick("moonshine", ::onPhone)
        p.listenStarted()
        phone += "moonshine"
        assertFalse(p.downloaded("moonshine"))
        assertEquals("parakeet", p.active)
        assertTrue(p.listenEnded())
        assertEquals("moonshine", p.active)
        assertNull(p.pending)
    }

    @Test fun pickingAnEngineOnThePhoneWhileListeningWaitsToo() {
        phone += "streaming"
        val p = EnginePick("parakeet")
        p.listenStarted()
        assertEquals(EnginePick.Result.PENDING, p.pick("streaming", ::onPhone))
        assertEquals("parakeet", p.active)
        assertTrue(p.listenEnded())
        assertEquals("streaming", p.active)
    }

    @Test fun pickingAnotherReplacesThePendingOne() {
        val p = EnginePick("parakeet")
        p.pick("moonshine", ::onPhone)
        p.pick("streaming", ::onPhone)
        assertEquals("streaming", p.pending)
        phone += "moonshine"
        assertFalse(p.downloaded("moonshine"))
        assertEquals("parakeet", p.active)
    }

    @Test fun pendingRestoredAfterTheAppClosed() {
        val p = EnginePick("parakeet", "moonshine")
        phone += "moonshine"
        assertTrue(p.downloaded("moonshine"))
        assertEquals("moonshine", p.active)
    }
}
