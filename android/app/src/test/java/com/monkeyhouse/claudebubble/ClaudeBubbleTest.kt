package com.monkeyhouse.claudebubble

import org.junit.Assert.assertEquals
import org.junit.Test

/** The Claude bubble's pure helpers: how big the screenshot is sent, and how the note is encoded. */
class ClaudeBubbleTest {
    @Test
    fun s23UltraScreenFitsClaudeSize() {
        assertEquals(731 to 1568, ClaudeBubble.fitLongSide(1440, 3088))
        assertEquals(1568 to 731, ClaudeBubble.fitLongSide(3088, 1440))
        assertEquals(1080 to 2316, ClaudeBubble.fitLongSide(1080, 2316, longSide = 2400))
    }

    @Test
    fun smallScreensAreNeverEnlarged() {
        assertEquals(720 to 1280, ClaudeBubble.fitLongSide(720, 1280))
        assertEquals(1568 to 1568, ClaudeBubble.fitLongSide(1568, 1568))
    }

    @Test
    fun noteIsPlainAsciiForTheHeader() {
        assertEquals("look%20at%20this%20%E2%9C%93", ClaudeBubble.encodeNote("look at this ✓"))
        assertEquals(4000, ClaudeBubble.encodeNote("a".repeat(5000)).length)
    }
}
