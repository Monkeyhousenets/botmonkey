package com.monkeyhouse.claudebubble

import com.monkeyhouse.claudebubble.photo.LensUsed
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class LensUsedTest {
    @Test fun aTelephotoReadsLongerThanTheMainLens() {
        // Made-up round numbers: ten times the focal length on the same sensor.
        assertEquals(10f, LensUsed.glass(60f, 8f, 6f, 8f)!!, 0.001f)
        // The same focal length on a sensor half as wide sees twice as close.
        assertEquals(2f, LensUsed.glass(6f, 4f, 6f, 8f)!!, 0.001f)
    }

    @Test fun missingOrBrokenNumbersGiveNoAnswer() {
        assertNull(LensUsed.glass(null, 8f, 6f, 8f))
        assertNull(LensUsed.glass(6f, 0f, 6f, 8f))
        assertNull(LensUsed.glass(6f, 8f, Float.NaN, 8f))
    }

    @Test fun textIsShortAndSafeForAHeader() {
        assertEquals("lens 7, 10.0x glass, zoom 10.0", LensUsed.text("7", 10.02f, 10f))
        // A 10x zoom made by cropping the main lens shows itself.
        assertEquals("lens 5, 1.0x glass, zoom 10.0", LensUsed.text("5", 1f, 10f))
        assertEquals("lens 7", LensUsed.text("7\r\n", null, null))
        assertEquals("zoom 3.0", LensUsed.text(null, null, 3f))
        assertNull(LensUsed.text(null, null, null))
    }
}
