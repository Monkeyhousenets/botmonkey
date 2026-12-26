package com.monkeyhouse.claudebubble

import com.monkeyhouse.claudebubble.home.HomeLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The app screen's pure logic (home/HomeLayout.kt): the gesture rows and the Speech card's tiles and bar. */
class HomeLayoutTest {
    // one phone: 661 MB, 2.1 s load, 45 phrases, words 1.4 s after he stops, slowest 4.2 s.
    private val tims = HomeLayout.Speech(mb = 661, loadS = 2.1f, phrases = 45, pauseS = 0.5f, avgDecodeS = 0.9f, maxDecodeS = 3.7f)

    @Test fun fiveRowsInTheDemosOrder() {
        assertEquals(listOf("Tap", "Hold", "Double tap", "Drag to ✕", "Camera"), HomeLayout.gestures.map { it.verb })
        assertEquals(listOf("Send screen", "Mark up", "Switch mode", "Close", "Pinch, ⚡"), HomeLayout.gestures.map { it.result })
    }

    @Test fun barMatchesTheDemoForTimsNumbers() {
        val b = HomeLayout.bar(tims)
        // The demo: pause 11.9% wide, writing 21.4% after it, slowest marker at the right end.
        assertEquals(0.119f, b.pauseFrac, 0.001f)
        assertEquals(0.214f, b.writeFrac, 0.001f)
        assertEquals("0.5", b.pauseLabel)
        assertEquals("0.9", b.writeLabel)
        assertEquals("1.4 s", b.waitLabel)
        assertEquals("slowest 4.2 s", b.slowestLabel)
    }

    @Test fun ticksSitAtTheirTruePlaces() {
        val t = HomeLayout.bar(tims).ticks
        assertEquals(listOf("0 s", "1 s", "2 s", "3 s", "4.2 s"), t.map { it.label })
        assertEquals(0f, t[0].frac, 1e-4f)
        assertEquals(3 / 4.2f, t[3].frac, 1e-4f)
        assertEquals(1f, t.last().frac, 1e-4f)
    }

    @Test fun aWholeSecondTooCloseToTheEndIsLeftOut() {
        // Slowest 4.1 s: "4 s" would sit 2% from "4.1 s".
        val t = HomeLayout.bar(tims.copy(maxDecodeS = 3.6f)).ticks
        assertEquals(listOf("0 s", "1 s", "2 s", "3 s", "4.1 s"), t.map { it.label })
        // Slowest 5 s exactly: one label at the end, not "5 s" twice.
        assertEquals(listOf("0 s", "1 s", "2 s", "3 s", "4 s", "5 s"), HomeLayout.bar(tims.copy(maxDecodeS = 4.5f)).ticks.map { it.label })
    }

    @Test fun segmentsNeverRunPastTheEnd() {
        // A slowest phrase faster than the average can't happen, but the bar still fits.
        val b = HomeLayout.bar(tims.copy(maxDecodeS = 0.1f))
        assertTrue(b.pauseFrac + b.writeFrac <= 1f + 1e-6f)
    }

    @Test fun tiles() {
        assertEquals(listOf("661 MB", "2.1 s", "45"), HomeLayout.tiles(tims).map { it.value })
        assertEquals(listOf("on this phone", "to load", "phrases so far"), HomeLayout.tiles(tims).map { it.label })
        assertEquals("phrase so far", HomeLayout.tiles(tims.copy(phrases = 1))[2].label)
    }

    @Test fun statsShowOnlyWithTheModelAndAPhrase() {
        assertTrue(HomeLayout.showStats(661, 45))
        assertFalse(HomeLayout.showStats(0, 45))
        assertFalse(HomeLayout.showStats(661, 0))
    }

    @Test fun secondsAreWrittenLikeTheDemo() {
        assertEquals("2.1", HomeLayout.oneDecimal(2.1f))
        assertEquals("4", HomeLayout.oneDecimal(4.0f))
        assertEquals("0.5", HomeLayout.oneDecimal(0.5f))
        assertEquals("1.4", HomeLayout.oneDecimal(0.5f + 0.9f))
    }

    /** 0.6.0's Speech engine picker: words for each state, and the check mark only on the picked row. */
    @Test fun engineRows() {
        val r = HomeLayout.engineRow("moonshine", "Moonshine", 142, "Smaller and faster", HomeLayout.EngineState.DOWNLOADING, 34, true)
        assertEquals("142 MB", r.size)
        assertEquals("Downloading, 34%", r.status)
        assertEquals("Moonshine, 142 MB. Smaller and faster. Downloading, 34%. Selected.", r.description)
        assertEquals("On this phone", HomeLayout.engineStatus(HomeLayout.EngineState.ON_PHONE, 0, false))
        assertEquals("Tap to download", HomeLayout.engineStatus(HomeLayout.EngineState.MISSING, 0, false))
        assertEquals("Downloads the next time you talk", HomeLayout.engineStatus(HomeLayout.EngineState.MISSING, 0, true))
        assertEquals("Downloads when you're on Wi-Fi", HomeLayout.engineStatus(HomeLayout.EngineState.WAITING_WIFI, 0, true))
        assertEquals("Speed with Streaming", HomeLayout.speedFor("Streaming"))
        assertFalse(HomeLayout.engineRow("parakeet", "Parakeet", 662, "Most accurate", HomeLayout.EngineState.ON_PHONE, 0, false).selected)
    }

    /** 0.6.2: the picked engine still downloading says which engine keeps writing meanwhile. */
    @Test fun pendingEngineRowSaysWhoKeepsWorking() {
        val r = HomeLayout.engineRow("moonshine", "Moonshine", 142, "Smaller and faster", HomeLayout.EngineState.DOWNLOADING, 34, false,
            keepsWorking = "Parakeet")
        assertEquals("Downloading, 34%. Parakeet keeps working until then.", r.status)
        assertFalse(r.selected)
        assertEquals("Downloads when you're on Wi-Fi. Parakeet keeps working until then.",
            HomeLayout.engineStatus(HomeLayout.EngineState.WAITING_WIFI, 0, false, "Parakeet"))
        assertEquals("Couldn't download. Tap to try again.",
            HomeLayout.engineStatus(HomeLayout.EngineState.FAILED, 0, false, "Parakeet"))
    }
}
