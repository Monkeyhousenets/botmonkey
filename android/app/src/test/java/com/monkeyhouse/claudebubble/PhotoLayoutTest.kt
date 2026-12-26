package com.monkeyhouse.claudebubble

import com.monkeyhouse.claudebubble.photo.PhotoLayout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Photo mode's layout, checked against the demo's lay() numbers on a 411 x 891 dp screen. */
class PhotoLayoutTest {
    private val w = 411f
    private val h = 891f
    private val bw = 52f

    @Test fun windowAboveBubbleOnTheRight() {
        val bx = w * 0.86f; val by = h * 0.5f
        val b = PhotoLayout.window(bx, by, bw, w, h)
        assertEquals(w * 0.36f, b.w, 0.01f)
        assertEquals(b.w * 4f / 3f, b.h, 0.01f)
        // The bubble's centre sits 0.3 of its width inside the window's bottom right corner.
        assertEquals(bx + bw * 0.3f, b.right, 0.01f)
        assertEquals(by + bw * 0.3f, b.bottom, 0.01f)
    }

    @Test fun windowFlipsOnTheLeft() {
        val bx = w * 0.14f; val by = h * 0.5f
        val b = PhotoLayout.window(bx, by, bw, w, h)
        assertEquals(bx - bw * 0.3f, b.x, 0.01f)
        assertTrue(PhotoLayout.lensOnLeft(w * 0.86f, w))
        assertFalse(PhotoLayout.lensOnLeft(bx, w))
    }

    @Test fun windowHangsBelowNearTheTop() {
        val by = h * 0.12f
        val b = PhotoLayout.window(w * 0.86f, by, bw, w, h)
        assertEquals(by - bw * 0.3f, b.y, 0.01f)
        assertTrue(PhotoLayout.windowBelow(by, bw, w, h))
    }

    @Test fun windowStaysOnScreenSideways() {
        val b = PhotoLayout.window(w * 0.98f, h * 0.5f, bw, w, h)
        assertEquals(w - b.w, b.x, 0.01f)
        val l = PhotoLayout.window(w * 0.02f, h * 0.5f, bw, w, h)
        assertEquals(0f, l.x, 0.01f)
    }

    @Test fun pinchResizesFromTheBubblesCorner() {
        val bx = w * 0.86f; val by = h * 0.6f
        val big = PhotoLayout.window(bx, by, bw, w, h, 1.8f)
        assertEquals(w * 0.36f * 1.8f, big.w, 0.01f)
        // The corner under the bubble doesn't move; the window grows away from it.
        assertEquals(bx + bw * 0.3f, big.right, 0.01f)
        assertEquals(by + bw * 0.3f, big.bottom, 0.01f)
        val small = PhotoLayout.window(bx, by, bw, w, h, 0.1f)
        assertEquals(w * 0.36f * PhotoLayout.SIZE_MIN, small.w, 0.01f)
    }

    /** A size remembered from before 0.6.4 (down to 0.6x) opens at the new smallest. */
    @Test fun oldSmallSizesOpenAtTheNewSmallest() {
        assertEquals(PhotoLayout.SIZE_MIN, PhotoLayout.clampSize(0.6f), 0f)
    }

    /** On the phone (411 dp wide, 52 dp bubble) two fingers fit, and the bubble leaves the chips alone. */
    @Test fun smallestWindowFitsTwoFingersAndItsChips() {
        val sw = 411f; val sh = 891f; val bubble = 52f
        // 6 margin + 40 lens chip (10x is the widest) + 4 gap + 26 flash chip, from the far corner.
        val chips = 6f + 40f + 4f + 26f
        val right = PhotoLayout.window(sw * 0.86f, sh * 0.5f, bubble, sw, sh, 0f)
        assertTrue(right.w >= 130f && right.h >= 170f)
        assertTrue(right.x + chips < sw * 0.86f - bubble / 2)
        val left = PhotoLayout.window(sw * 0.14f, sh * 0.5f, bubble, sw, sh, 0f)
        assertTrue(left.right - chips > sw * 0.14f + bubble / 2)
    }

    @Test fun pinchNeverOutgrowsTheScreen() {
        val b = PhotoLayout.window(w * 0.5f, h * 0.84f, bw, w, h, 99f)
        assertTrue(b.w <= w * PhotoLayout.MAX_W + 0.01f)
        assertTrue(b.h <= h * PhotoLayout.MAX_H + 0.01f)
        assertTrue(b.x >= 0f && b.right <= w + 0.01f)
    }

    @Test fun tabAboveTheBubbleAtTheEdge() {
        val bx = w * 0.93f; val by = h * 0.5f
        val t = PhotoLayout.tab(bx, by, bw, w, h)
        assertEquals(w * 0.056f, t.w, 0.01f)
        assertEquals(h * 0.08f, t.h, 0.01f)
        assertEquals(w, t.right, 0.01f)
        // The bubble covers the tab's bottom end by 0.12 of its width.
        assertEquals(by - bw / 2 + bw * 0.12f, t.bottom, 0.01f)
        // No room above: below the bubble.
        val low = PhotoLayout.tab(bx, h * 0.05f, bw, w, h)
        assertEquals(h * 0.05f + bw / 2 - bw * 0.12f, low.y, 0.01f)
    }

    @Test fun tuckAtTheEdgeOnly() {
        assertTrue(PhotoLayout.shouldTuck(w * 0.95f, w))
        assertTrue(PhotoLayout.shouldTuck(w * 0.05f, w))
        assertFalse(PhotoLayout.shouldTuck(w * 0.86f, w))
        assertTrue(PhotoLayout.shouldUntuck(w * 0.5f, w))
        assertFalse(PhotoLayout.shouldUntuck(w * 0.9f, w))
    }

    @Test fun lensCycles() {
        assertEquals(2, PhotoLayout.nextLens(1))
        assertEquals(3, PhotoLayout.nextLens(2))
        assertEquals(0, PhotoLayout.nextLens(3))
        assertEquals("10×", PhotoLayout.LENS_LABELS[3])
        assertEquals("10x", PhotoLayout.LENS_PLAIN[3])
        assertEquals(10f, PhotoLayout.LENS_RATIOS[3], 0f)
        assertEquals("1×", PhotoLayout.LENS_LABELS[PhotoLayout.LENS_DEFAULT])
    }

    @Test fun closeTargetSitsAtTheBottomMiddle() {
        val c = PhotoLayout.closeCenter(w, h, 1f, 13f)
        // Its bottom (circle + 4 + label) is 6% up from the bottom, centred across.
        assertEquals(h * 0.94f, c.second + 26f + 4f + 13f, 0.01f)
        assertEquals(w / 2, c.first, 0.01f)
        assertTrue(PhotoLayout.hit(c.first + 40f, c.second, c, 1f))
        assertFalse(PhotoLayout.hit(c.first + 50f, c.second, c, 1f))
    }

    @Test fun letterboxKeepsThePhotoWhole() {
        val (cw, ch) = ClaudeBubble.letterboxSize(1176, 1568, 411f / 891f)
        assertEquals(1176, cw)
        assertTrue(ch >= 1568)
        val (lw, lh) = ClaudeBubble.letterboxSize(1568, 1176, 891f / 411f)
        assertEquals(1176, lh)
        assertTrue(lw >= 1568)
    }
}
