package com.monkeyhouse.claudebubble

import com.monkeyhouse.claudebubble.markup.Box
import com.monkeyhouse.claudebubble.markup.Clock
import com.monkeyhouse.claudebubble.markup.Crop
import com.monkeyhouse.claudebubble.markup.Editor
import com.monkeyhouse.claudebubble.markup.EditorUi
import com.monkeyhouse.claudebubble.markup.HideUnder
import com.monkeyhouse.claudebubble.markup.Pt
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/**
 * The crop and the hide-under-pen test (the design demo, 0.5.0): the corner drag with its 15%
 * minimum, the crop Send cuts at full resolution, drawing only inside the crop, undo of a crop, the
 * opening inset, and which controls step aside under a stroke and when they come back.
 * The editor's box on an Android phone is 1080 x 2340 px shrunk 16 dp from the nearest edge, at 2.625 px per dp.
 */
class CropTest {

    private class FakeClock : Clock {
        var now = 0L
        private val tasks = ArrayList<Triple<Long, Any, () -> Unit>>()
        override fun post(delayMs: Long, r: () -> Unit): Any { val t = Any(); tasks.add(Triple(now + delayMs, t, r)); return t }
        override fun cancel(token: Any?) { tasks.removeAll { it.second === token } }
        fun advance(ms: Long) {
            val end = now + ms
            while (true) {
                val next = tasks.filter { it.first <= end }.minByOrNull { it.first } ?: break
                tasks.remove(next); now = next.first; next.third()
            }
            now = end
        }
    }

    private val ui = object : EditorUi {
        override fun changed() {}
        override fun say(text: String) {}
        override fun vibrate(ms: Int) {}
        override fun ring(p: Pt, durationMs: Long) {}
        override fun ringOff() {}
    }

    private val dp = 2.625
    private lateinit var clock: FakeClock
    private lateinit var ed: Editor

    @Before fun setUp() {
        clock = FakeClock()
        ed = Editor(clock, ui)
        val b = Crop.inset(1080.0, 2340.0, 16 * dp)
        ed.w = b[2]; ed.h = b[3]; ed.dp = dp
    }

    private fun near(a: Double, b: Double) = assertEquals(a, b, 1e-9)

    // ---- the corner drag -------------------------------------------------------------------

    @Test fun dragTopLeftCorner() {
        val c = Crop.drag(Box.WHOLE, 0, Pt(0.2, 0.3), Box.WHOLE)
        assertEquals(Box(0.2, 0.3, 1.0, 1.0), c)
    }

    @Test fun eachCornerMovesItsOwnTwoSides() {
        assertEquals(Box(0.0, 0.1, 0.8, 1.0), Crop.drag(Box.WHOLE, 1, Pt(0.8, 0.1), Box.WHOLE))
        assertEquals(Box(0.0, 0.0, 0.7, 0.6), Crop.drag(Box.WHOLE, 2, Pt(0.7, 0.6), Box.WHOLE))
        assertEquals(Box(0.25, 0.0, 1.0, 0.9), Crop.drag(Box.WHOLE, 3, Pt(0.25, 0.9), Box.WHOLE))
    }

    @Test fun minimumIs15PercentPerSide() {
        // drag the top-left corner past the bottom-right one: it stops 15% short on both sides
        val c = Crop.drag(Box(0.0, 0.0, 0.6, 0.5), 0, Pt(0.95, 0.99), Box.WHOLE)
        near(0.45, c.l); near(0.35, c.t); near(0.6, c.r); near(0.5, c.b)
        // and the bottom-right corner can't come closer than 15% to the top-left one
        val d = Crop.drag(Box(0.3, 0.4, 1.0, 1.0), 2, Pt(0.0, 0.0), Box.WHOLE)
        near(0.45, d.r); near(0.55, d.b)
    }

    @Test fun fingerOffThePictureIsClampedToIt() {
        assertEquals(Box.WHOLE, Crop.drag(Box(0.1, 0.1, 1.0, 1.0), 0, Pt(-0.4, -2.0), Box.WHOLE))
    }

    @Test fun photoCropStaysInsideThePhotoAndItsMinimumIsOfThePhoto() {
        val photo = Box(0.0, 0.25, 1.0, 0.75)   // a landscape photo in its black frame
        val c = Crop.drag(photo, 0, Pt(0.0, 0.0), photo)
        assertEquals(photo, c)
        val d = Crop.drag(photo, 2, Pt(0.0, 0.0), photo)
        near(0.15, d.r); near(0.25 + 0.15 * 0.5, d.b)
    }

    // ---- what Send cuts out ----------------------------------------------------------------

    @Test fun sentCropIsAtFullResolution() {
        assertArrayEquals(intArrayOf(108, 468, 648, 2106), Crop.pixels(Box(0.1, 0.2, 0.6, 0.9), 1080, 2340))
        // an Android phone screenshot at its own 1080 x 2340: no crop = every pixel
        assertArrayEquals(intArrayOf(0, 0, 1080, 2340), Crop.pixels(Box.WHOLE, 1080, 2340))
    }

    @Test fun sentCropNeverLeavesThePictureOrCollapses() {
        assertArrayEquals(intArrayOf(0, 0, 1080, 2340), Crop.pixels(Box(-0.1, -0.1, 1.2, 1.2), 1080, 2340))
        val p = Crop.pixels(Box(0.5, 0.5, 0.5, 0.5), 100, 100)
        assertTrue(p[2] > p[0] && p[3] > p[1])
    }

    @Test fun openingInsetIs16dpFromTheNearestEdge() {
        val (x, y, w, h) = Crop.inset(1080.0, 2340.0, 42.0).toList()
        near(42.0, x)                      // the sides are nearest on a tall phone
        assertTrue(y > 42.0)               // so top and bottom get a little more
        near(1080.0 / 2340.0, w / h)       // the screen's own shape
        near(2340.0, h + 2 * y)
    }

    // ---- the editor with a crop ------------------------------------------------------------

    private fun px(x: Double, y: Double) = Pt(x / ed.w, y / ed.h)

    @Test fun cornerGrabsWithin26dp() {
        assertEquals(0, ed.cornerAt(px(20 * dp, 15 * dp)))     // 25 dp from the top-left corner
        assertEquals(-1, ed.cornerAt(px(20 * dp, 20 * dp)))    // 28 dp away
        assertEquals(2, ed.cornerAt(Pt(0.99, 0.99)))
    }

    @Test fun dragCropThenUndoAndUndoCrop() {
        ed.down(Pt(0.0, 0.0)); ed.move(Pt(0.2, 0.1)); ed.move(Pt(0.3, 0.2)); ed.up()
        assertEquals(Box(0.3, 0.2, 1.0, 1.0), ed.crop)
        assertTrue(ed.cropped); assertTrue(ed.canUndo)
        assertTrue(ed.objs.isEmpty())                           // a corner drag never draws
        ed.undo(); assertFalse(ed.cropped)                      // the bar's Undo undoes a crop
        ed.redo(); assertTrue(ed.cropped)
        ed.wholeShot(); assertEquals(Box.WHOLE, ed.crop)        // "Whole shot"
        ed.undo(); assertEquals(Box(0.3, 0.2, 1.0, 1.0), ed.crop)
    }

    @Test fun cornerTouchWithoutMovingLeavesNoUndoStep() {
        ed.down(Pt(0.0, 0.0)); ed.up()
        assertFalse(ed.canUndo)
    }

    @Test fun drawingOnlyInsideTheCrop() {
        ed.down(Pt(0.0, 0.0)); ed.move(Pt(0.3, 0.3)); ed.up()
        // a stroke that starts on the dimmed part does nothing
        ed.down(Pt(0.1, 0.5)); ed.move(Pt(0.15, 0.55)); ed.move(Pt(0.5, 0.6)); ed.up()
        assertTrue(ed.objs.isEmpty())
        // one that starts inside and wanders out stays at the crop's edge
        ed.down(Pt(0.5, 0.5)); ed.move(Pt(0.55, 0.55)); ed.move(Pt(0.05, 0.6)); ed.up()
        assertEquals(1, ed.objs.size)
        assertTrue(ed.objs[0].pts!!.all { it.x >= 0.3 - 1e-12 && it.y >= 0.3 - 1e-12 })
    }

    @Test fun photoBoundsStartAsTheCrop() {
        ed.bounds = Box(0.0, 0.25, 1.0, 0.75)
        assertFalse(ed.cropped)
        assertEquals(ed.bounds, ed.crop)
        ed.down(Pt(0.5, 0.1)); ed.move(Pt(0.5, 0.15)); ed.move(Pt(0.6, 0.2)); ed.up()   // on the black frame
        assertTrue(ed.objs.isEmpty())
    }

    // ---- hide under the pen ----------------------------------------------------------------

    private val pad = HideUnder.PAD_DP * dp
    private val bar = doubleArrayOf(26.0, 2177.0, 1054.0, 2314.0)
    private val mic = doubleArrayOf(975.0, 2049.0, 1080.0 - 31.5, 2151.0)
    private val controls get() = mapOf("bar" to bar, "mic" to mic)

    @Test fun nearIsWithin16dpOfTheRectangle() {
        assertTrue(HideUnder.near(500.0, 2177.0 - pad + 1, bar, pad))
        assertFalse(HideUnder.near(500.0, 2177.0 - pad - 1, bar, pad))
        assertTrue(HideUnder.near(26.0 - pad + 1, 2200.0, bar, pad))
        assertFalse(HideUnder.near(1054.0 + pad + 1, 2200.0, bar, pad))
        assertTrue(HideUnder.near(600.0, 2250.0, bar, pad))    // right over it
    }

    @Test fun strokeHidesOnlyWhatItPassesUnderAndAllComeBackAfterTheLift() {
        var changes = 0
        val h = HideUnder(clock) { changes++ }
        h.stroke(500.0, 1000.0, controls, pad)
        assertTrue(h.hidden.isEmpty()); assertEquals(0, changes)
        h.stroke(500.0, 2150.0, controls, pad)                  // within 16 dp above the bar
        assertEquals(setOf("bar"), h.hidden); assertEquals(1, changes)
        h.stroke(990.0, 2100.0, controls, pad)                  // now under the mic too; the bar stays hidden
        assertEquals(setOf("bar", "mic"), h.hidden)
        h.lift()
        clock.advance(699); assertEquals(setOf("bar", "mic"), h.hidden)
        clock.advance(1); assertTrue(h.hidden.isEmpty())
    }

    @Test fun aNewStrokeSoonAfterTheLiftKeepsThemHidden() {
        val h = HideUnder(clock) {}
        h.stroke(500.0, 2200.0, controls, pad); h.lift()
        clock.advance(500)
        h.stroke(100.0, 1000.0, controls, pad)                  // far from everything, but a stroke
        clock.advance(500); assertEquals(setOf("bar"), h.hidden)
        h.lift(); clock.advance(700); assertTrue(h.hidden.isEmpty())
    }

    @Test fun liftWithNothingHiddenSchedulesNothing() {
        var changes = 0
        val h = HideUnder(clock) { changes++ }
        h.lift(); clock.advance(2000)
        assertEquals(0, changes)
    }
}
