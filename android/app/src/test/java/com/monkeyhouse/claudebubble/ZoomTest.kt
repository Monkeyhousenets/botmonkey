package com.monkeyhouse.claudebubble

import com.monkeyhouse.claudebubble.markup.Box
import com.monkeyhouse.claudebubble.markup.Clock
import com.monkeyhouse.claudebubble.markup.Editor
import com.monkeyhouse.claudebubble.markup.EditorUi
import com.monkeyhouse.claudebubble.markup.Markup
import com.monkeyhouse.claudebubble.markup.Pt
import com.monkeyhouse.claudebubble.markup.Zoom
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Zooming in the editor (docs/zoom, 0.6.14): the corners stay, the picture moves, ink keeps its size, and a pinch that cuts a stroke short. */
class ZoomTest {

    private val ui = object : EditorUi {
        override fun changed() {}
        override fun say(text: String) {}
        override fun vibrate(ms: Int) {}
        override fun ring(p: Pt, durationMs: Long) {}
        override fun ringOff() {}
    }
    private val noTimers = object : Clock {
        override fun post(delayMs: Long, r: () -> Unit): Any = Any()
        override fun cancel(token: Any?) {}
    }
    private fun editor() = Editor(noTimers, ui).apply { w = 996.0; h = 2158.0; dp = 2.625 }

    private fun Editor.pinchAt(x: Double, y: Double, k: Double) = pinch(Pt(x, y), Pt(x, y), k)
    private fun near(a: Pt, b: Pt) { assertEquals(a.x, b.x, 1e-9); assertEquals(a.y, b.y, 1e-9) }
    private fun near(a: Box, b: Box) { near(a.corner(0), b.corner(0)); near(a.corner(2), b.corner(2)) }

    @Test fun pointUnderTheFingersStaysUnderThem() {
        val e = editor()
        val p = e.zoom.toShot(Pt(0.5, 0.4))
        e.pinch(Pt(0.5, 0.4), Pt(0.52, 0.43), 2.5)
        near(Pt(0.52, 0.43), e.zoom.toScreen(p))
    }

    /** "The crop corners should stay in place and only the image zooms". */
    @Test fun theCornersStayAndSendGetsWhatIsInsideThem() {
        val e = editor()
        e.down(Pt(0.0, 0.0)); e.move(Pt(0.2, 0.1)); e.up()
        e.down(Pt(1.0, 1.0)); e.move(Pt(0.8, 0.5)); e.up()
        val corners = e.frame
        assertEquals(Box(0.2, 0.1, 0.8, 0.5), corners)
        e.pinchAt(0.5, 0.3, 2.0)
        assertEquals(corners, e.frame)
        near(Box(0.35, 0.2, 0.65, 0.4), e.crop)
        near(corners, e.zoom.toScreen(e.crop))
    }

    @Test fun staysBetweenOneAndSix() {
        val e = editor()
        e.pinchAt(0.5, 0.5, 50.0); assertEquals(6.0, e.zoom.z, 1e-9)
        e.pinchAt(0.5, 0.5, 0.001); assertEquals(1.0, e.zoom.z, 1e-9)
        e.pinchEnd()
        assertEquals(Zoom.NONE, e.zoom); assertEquals(Box.WHOLE, e.crop)
    }

    @Test fun thePictureAlwaysFillsTheCorners() {
        val e = editor(); val r = java.util.Random(7)
        e.down(Pt(0.0, 0.0)); e.move(Pt(0.3, 0.2)); e.up()
        repeat(20000) {
            e.pinch(Pt(r.nextDouble(), r.nextDouble()), Pt(r.nextDouble() * 3 - 1, r.nextDouble() * 3 - 1), 0.3 + r.nextDouble() * 2)
            val c = e.crop
            assertTrue("$c", c.l > -1e-9 && c.t > -1e-9 && c.r < 1 + 1e-9 && c.b < 1 + 1e-9)
        }
    }

    @Test fun nearlyOneSettlesToOne() {
        val e = editor()
        e.pinchAt(0.5, 0.5, 1.12); e.pinchEnd(); assertEquals(Zoom.NONE, e.zoom)
        e.pinchAt(0.5, 0.5, 1.2); e.pinchEnd(); assertTrue(e.zoom.zoomed)
    }

    @Test fun aCornerDragHoldsThePictureStill() {
        val e = editor(); e.pinchAt(0.5, 0.5, 2.0)
        val z = e.zoom
        // the finger is on the corner on the screen; touches come in as points on the shot
        e.down(z.toShot(Pt(0.0, 0.0))); e.move(z.toShot(Pt(0.3, 0.2))); e.up()
        assertEquals(z, e.zoom)
        near(Box(0.3, 0.2, 1.0, 1.0), e.frame)
        // back out past where it came from: it stops at its place at 1x
        e.down(z.toShot(Pt(0.3, 0.2))); e.move(z.toShot(Pt(-0.2, -0.2))); e.up()
        assertEquals(Box.WHOLE, e.frame); assertFalse(e.cropped)
    }

    @Test fun aCornerStopsWhereAZoomedPhotoEnds() {
        val e = editor(); e.bounds = Box(0.0, 0.25, 1.0, 0.75)      // a photo in its black frame
        assertFalse(e.cropped)
        e.pinchAt(0.2, 0.3, 2.0)
        val c = e.crop
        assertTrue("$c", c.l > -1e-9 && c.t > 0.25 - 1e-9 && c.r < 1 + 1e-9 && c.b < 0.75 + 1e-9)
        assertEquals(e.bounds, e.frame)
    }

    /** "Like I zoom in and my tools stay the same size." */
    @Test fun inkKeepsItsSizeOnTheScreen() {
        val e = editor()
        fun draw(): Double { e.down(Pt(0.45, 0.5)); e.move(Pt(0.55, 0.5)); e.up(); return e.objs.last().w }
        assertEquals(Markup.THIN, draw(), 0.0)
        e.pinchAt(0.5, 0.5, 4.0)
        assertEquals(Markup.THIN, draw(), 0.0)
        assertEquals(996.0, e.w, 0.0)
        // a touch counts as near a mark by its distance on the screen: 40 px off is a miss at 4x, a hit at 1x
        val off = Pt(0.5, 0.5 + 40 / 2158.0 / 1.0)
        assertTrue(e.hits(off).isEmpty())
        val near = Pt(0.5, 0.5 + 30 / 2158.0 / 4)
        assertFalse(e.hits(near).isEmpty())
    }

    @Test fun undoingAMarkNeverMovesThePicture() {
        val e = editor()
        e.down(Pt(0.4, 0.5)); e.move(Pt(0.6, 0.5)); e.up()
        e.pinchAt(0.5, 0.5, 3.0)
        val z = e.zoom
        e.undo(); assertEquals(z, e.zoom); assertTrue(e.objs.isEmpty())
        e.redo(); assertEquals(z, e.zoom); assertEquals(1, e.objs.size)
    }

    @Test fun wholeShotPutsBothBackAndUndoBringsThemBack() {
        val e = editor()
        e.pinchAt(0.5, 0.5, 3.0)
        e.wholeShot(); assertEquals(Zoom.NONE, e.zoom); assertFalse("only zoomed: nothing to undo", e.canUndo)
        e.pinchAt(0.5, 0.5, 3.0)
        val z = e.zoom
        e.down(z.toShot(Pt(0.0, 0.0))); e.move(z.toShot(Pt(0.2, 0.2))); e.up()
        val f = e.frame
        e.wholeShot(); assertEquals(Zoom.NONE, e.zoom); assertEquals(Box.WHOLE, e.crop)
        e.undo(); assertEquals(z, e.zoom); assertEquals(f, e.frame)
    }

    @Test fun pinchTakesBackTheStartOfAStroke() {
        val e = editor()
        e.down(Pt(0.2, 0.2)); e.move(Pt(0.3, 0.2)); e.up()
        e.down(Pt(0.2, 0.6)); e.move(Pt(0.3, 0.6)); e.up()
        e.undo()
        assertTrue(e.canRedo)
        e.down(Pt(0.5, 0.5)); e.move(Pt(0.6, 0.5))
        assertEquals(2, e.objs.size)
        e.interrupt(keep = false)
        assertEquals(1, e.objs.size)
        assertTrue(e.canRedo)          // Redo still works, as if nothing happened
        e.move(Pt(0.7, 0.5)); e.up()   // the rest of that touch draws nothing
        assertEquals(1, e.objs.size)
        e.redo(); assertEquals(2, e.objs.size)
    }

    @Test fun pinchKeepsALongStroke() {
        val e = editor()
        e.down(Pt(0.5, 0.5)); e.move(Pt(0.6, 0.5)); e.interrupt(keep = true)
        assertEquals(1, e.objs.size); assertTrue(e.canUndo)
    }

    @Test fun pinchTakesBackTheStartOfACrop() {
        val e = editor()
        e.down(Pt(0.0, 0.0)); e.move(Pt(0.05, 0.05))
        assertTrue(e.cropped)
        e.interrupt(keep = false)
        assertFalse(e.cropped); assertFalse(e.canUndo)
    }

    @Test fun pinchBeforeAnyMoveLeavesNoTrace() {
        val e = editor()
        e.down(Pt(0.5, 0.5)); e.interrupt(keep = false)
        assertTrue(e.objs.isEmpty()); assertFalse(e.canUndo)
    }

    /** Everything a stray first finger could have done, compared before and after the pinch. */
    private fun state(e: Editor) = listOf(e.objs.map { listOf(it.n, it.kind, it.pts?.toList(), it.a, it.b) }, e.crop, e.picked?.n, e.canUndo, e.canRedo)

    private fun lineAcross(e: Editor) { e.down(Pt(0.3, 0.5)); e.move(Pt(0.5, 0.5)); e.move(Pt(0.7, 0.5)); e.up() }

    @Test fun pinchWithTheEraserErasesNothing() {
        val e = editor(); lineAcross(e)
        e.openSheet(e.ink.getValue("pen")); e.pickPen("eraser"); e.closeSheet()
        val before = state(e)
        e.down(Pt(0.5, 0.45)); e.move(Pt(0.5, 0.5))
        assertTrue(e.objs.isEmpty())
        e.interrupt(keep = false)
        assertEquals(before, state(e)); assertEquals(null, e.eraserAt)
    }

    /** Timers that run when told to, for the hold that picks a mark. */
    private class Held : Clock {
        val waiting = LinkedHashMap<Any, () -> Unit>()
        override fun post(delayMs: Long, r: () -> Unit): Any = Any().also { waiting[it] = r }
        override fun cancel(token: Any?) { waiting.remove(token) }
        fun run() { val w = waiting.values.toList(); waiting.clear(); w.forEach { it() } }
    }

    @Test fun pinchOnAMarkPicksAndMovesNothing() {
        val clock = Held()
        val e = Editor(clock, ui).apply { w = 996.0; h = 2158.0; dp = 2.625 }
        lineAcross(e); clock.run()
        val before = state(e)
        // the hold ran out just before the second finger landed
        e.down(Pt(0.5, 0.5)); clock.run()
        assertTrue(e.picked != null)
        e.interrupt(keep = false)
        assertEquals(before, state(e))
        // the second finger landed first: the hold must not pick later
        e.down(Pt(0.5, 0.5)); e.interrupt(keep = false); clock.run()
        assertEquals(before, state(e))
        // a mark picked before the pinch stays picked and where it was
        e.down(Pt(0.5, 0.5)); clock.run(); e.up()
        val picked = state(e)
        e.down(Pt(0.5, 0.5)); e.move(Pt(0.5, 0.6)); e.interrupt(keep = false)
        assertEquals(picked, state(e))
    }

    // Send sends what is inside the corners ---------------------------------------------------------

    @Test fun marksTheZoomPushedOutAreCounted() {
        val e = Editor(Held(), ui).apply { w = 996.0; h = 2158.0; dp = 2.625 }
        fun line(y: Double) { e.down(Pt(0.2, y)); e.move(Pt(0.4, y)); e.move(Pt(0.8, y)); e.up() }
        line(0.1); line(0.5); line(0.9)
        assertEquals(0, e.marksOutside())
        e.pinchAt(0.5, 0.5, 4.0)
        assertEquals(2, e.marksOutside())     // the middle line runs off both sides: it shows
        e.wholeShot(); assertEquals(0, e.marksOutside())
    }

    /** At 1x he sees a mark dimmed when he crops it out, so Send doesn't ask. */
    @Test fun marksACropHidesDontCount() {
        val e = Editor(Held(), ui).apply { w = 996.0; h = 2158.0; dp = 2.625 }
        e.down(Pt(0.2, 0.05)); e.move(Pt(0.8, 0.05)); e.up()
        e.down(Pt(0.0, 0.0)); e.move(Pt(0.1, 0.1)); e.move(Pt(0.1, 0.2)); e.up()
        assertTrue(e.cropped)
        assertEquals(0, e.marksOutside())
    }
}
