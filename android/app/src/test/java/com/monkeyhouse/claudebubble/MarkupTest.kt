package com.monkeyhouse.claudebubble

import com.monkeyhouse.claudebubble.markup.Clock
import com.monkeyhouse.claudebubble.markup.Editor
import com.monkeyhouse.claudebubble.markup.EditorUi
import com.monkeyhouse.claudebubble.markup.Mark
import com.monkeyhouse.claudebubble.markup.Markup
import com.monkeyhouse.claudebubble.markup.Pt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The markup editor's logic, ported from the demo's own cases: snapping (box, oval, line, arrow tail
 * first and head first, the ">" caret), what must NOT snap, picking, moving, the eraser, restyling and
 * undo. Runs on an Android phone-sized editor: 1080 x 2340 px at 2.625 px per dp, with a fake clock.
 */
class MarkupTest {

    /** A clock that only moves when the test says so. */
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

    private class RecUi : EditorUi {
        val said = ArrayList<String>()
        var rings = 0
        var ringOn = false
        override fun changed() {}
        override fun say(text: String) { said.add(text) }
        override fun vibrate(ms: Int) {}
        override fun ring(p: Pt, durationMs: Long) { rings++; ringOn = true }
        override fun ringOff() { ringOn = false }
    }

    private lateinit var clock: FakeClock
    private lateinit var ui: RecUi
    private lateinit var ed: Editor

    private val W = 1080.0
    private val H = 2340.0
    private fun p(x: Double, y: Double) = Pt(x / W, y / H)

    @Before fun setUp() {
        clock = FakeClock(); ui = RecUi()
        ed = Editor(clock, ui).apply { w = W; h = H; dp = 2.625; holdMs = 300 }
    }

    /** Draw a stroke through px points, one sample every 16 ms, then hold still at the end or lift. */
    private fun stroke(pts: List<Pt>, holdAtEnd: Boolean) {
        ed.down(pts[0])
        for (q in pts.drop(1)) { clock.advance(16); ed.move(q) }
        if (holdAtEnd) clock.advance(ed.holdMs + 20)
        ed.up()
    }

    private fun line(x0: Double, y0: Double, x1: Double, y1: Double, n: Int) =
        (0..n).map { i -> val t = i.toDouble() / n; p(x0 + (x1 - x0) * t, y0 + (y1 - y0) * t) }

    private fun near(a: Pt, x: Double, y: Double, tol: Double = 3.0) =
        assertTrue("expected ($x, $y), got (${a.x * W}, ${a.y * H})", hypot(a.x * W - x, a.y * H - y) < tol)

    // Widths ---------------------------------------------------------------------------------

    @Test fun sizeAndWidthMatchTheDemo() {
        assertEquals(Markup.THIN, Markup.wOf(15), 1e-12)        // pen default 15 = the demo's THIN
        assertEquals(15, Markup.zOf(Markup.THIN))
        assertEquals(0.0034, Markup.wOf(1), 1e-12)
        assertEquals(0.043, Markup.wOf(100), 1e-12)
        assertEquals(40, Markup.zOf(ed.sizes.getValue("highlighter")))
        assertEquals(25, Markup.zOf(ed.sizes.getValue("eraser")))
    }

    // Snapping -------------------------------------------------------------------------------

    @Test fun roughCircleSnapsToOval() {
        val pts = (0..40).map { i -> val t = i / 40.0 * 2 * PI; p(540 + 200 * cos(t) + 6 * sin(5 * t), 1000 + 150 * sin(t)) }
        val s = ed.shape(pts)
        assertEquals("ring", s?.kind)
    }

    @Test fun roughBoxSnapsToBox() {
        val pts = line(300.0, 800.0, 700.0, 800.0, 12) + line(700.0, 800.0, 700.0, 1100.0, 10) +
            line(700.0, 1100.0, 300.0, 1100.0, 12) + line(300.0, 1100.0, 302.0, 810.0, 10)
        assertEquals("rect", ed.shape(pts)?.kind)
    }

    @Test fun straightStrokeSnapsToLine() {
        val pts = (0..30).map { i -> val t = i / 30.0; p(200 + 600 * t, 500 + 400 * t + 4 * sin(i.toDouble())) }
        val s = ed.shape(pts)!!
        assertEquals("line", s.kind)
        near(s.a!!, 200.0, 500.0, 6.0)
    }

    @Test fun arrowDrawnTailFirstSnapsWithPointAtTheHook() {
        val pts = line(200.0, 1500.0, 700.0, 1000.0, 30) + line(700.0, 1000.0, 620.0, 1020.0, 5).drop(1)
        val s = ed.shape(pts)!!
        assertEquals("arrow", s.kind)
        near(s.a!!, 200.0, 1500.0); near(s.b!!, 700.0, 1000.0)
    }

    /** the user draws arrows head first, like a 7: a tiny tick at the top, then down the shaft. */
    @Test fun sevenShapedArrowDrawnHeadFirstSnaps() {
        val tick = line(300.0, 400.0, 340.0, 410.0, 4)
        val shaft = line(340.0, 410.0, 100.0, 1100.0, 40).drop(1)
        val s = ed.shape(tick + shaft)!!
        assertEquals("arrow", s.kind)
        near(s.a!!, 100.0, 1100.0)   // tail at the bottom
        near(s.b!!, 340.0, 410.0)    // point where the tick was
    }

    @Test fun hookAsSmallAsFourPercentStillCounts() {
        // shaft 800 px straight up; hook 32 px (4%) bending sideways at the top
        val pts = line(500.0, 1800.0, 500.0, 1000.0, 40) + line(500.0, 1000.0, 477.0, 1022.0, 3).drop(1)
        assertEquals("arrow", ed.shape(pts)?.kind)
    }

    @Test fun hookUnderThreePointFivePercentIsJustALine() {
        // 16 px hook on an 800 px shaft = 2%: too small to mean an arrow head
        val pts = line(500.0, 1800.0, 500.0, 1000.0, 40) + line(500.0, 1000.0, 489.0, 1011.0, 2).drop(1)
        assertEquals("line", ed.shape(pts)?.kind)
    }

    @Test fun hookThatKeepsGoingAlongTheShaftIsNotAnArrowHead() {
        val pts = line(500.0, 1800.0, 500.0, 1000.0, 40) + line(500.0, 1000.0, 501.0, 950.0, 4).drop(1)
        assertEquals("line", ed.shape(pts)?.kind)
    }

    @Test fun squiggleIsNotAShape() {
        val pts = (0..60).map { i -> p(100 + i * 12.0, 1200 + 80 * sin(i / 4.0)) }
        assertNull(ed.shape(pts))
    }

    @Test fun caretNearThePreviousMarkTurnsItIntoAnArrow() {
        stroke(line(200.0, 1600.0, 800.0, 1600.0, 30), holdAtEnd = false)
        assertEquals(1, ed.objs.size)
        val caret = line(770.0, 1570.0, 800.0, 1600.0, 5) + line(800.0, 1600.0, 770.0, 1630.0, 5).drop(1)
        stroke(caret, holdAtEnd = true)
        assertEquals(1, ed.objs.size)                 // the caret is used up
        val m = ed.objs[0]
        assertEquals("arrow", m.kind)
        near(m.a!!, 200.0, 1600.0); near(m.b!!, 800.0, 1600.0)
        assertTrue(ui.said.contains("Snapped to arrow"))
    }

    @Test fun heldStrokeSnapsThroughTheEditor() {
        val pts = (0..40).map { i -> val t = i / 40.0 * 2 * PI; p(540 + 200 * cos(t), 1000 + 150 * sin(t)) }
        stroke(pts, holdAtEnd = true)
        assertEquals("ring", ed.objs.single().kind)
        assertTrue(ui.said.contains("Snapped to circle"))
    }

    /** the user, comment 14: a small highlighter scribble must not snap, and no ring may flash while it moves. */
    @Test fun tinyHighlighterScribbleDoesNotSnap() {
        ed.toolTap("pen"); ed.pickPen("highlighter"); ed.closeSheet()
        // ~40 px of wiggle in 1.5 px steps: a real hand, never still for 150 ms
        val pts = (0..26).map { i -> p(500 + 10 * sin(i / 2.0), 900 + i * 0.8) }
        ed.down(pts[0])
        for (q in pts.drop(1)) { clock.advance(16); ed.move(q); assertFalse("ring showed mid-scribble", ui.ringOn) }
        clock.advance(400)
        ed.up()
        assertEquals("pen", ed.objs.single().kind)
        assertEquals("highlighter", ed.objs.single().type)
        assertTrue(ui.said.contains("Not a shape, kept as drawn"))
    }

    @Test fun ringNeverShowsWhileThePenMoves() {
        ed.down(p(100.0, 1000.0))
        for (i in 1..120) {   // two seconds of slow drawing, 3 px every 16 ms
            clock.advance(16); ed.move(p(100.0 + i * 3, 1000.0 + 40 * sin(i / 10.0)))
            assertEquals("ring showed while moving (sample $i)", 0, ui.rings)
        }
        clock.advance(160)   // now still for 150 ms: the ring may start
        assertEquals(1, ui.rings)
        ed.up()
    }

    // Picking --------------------------------------------------------------------------------

    /** The demo's three seeded marks, on its 732 x 1568 screenshot. */
    private fun seed() {
        val s = { x: Double, y: Double -> Pt(x / 732, y / 1568) }
        ed.add(Mark("ring", a = s(48.0, 1000.0), b = s(684.0, 1112.0), color = Markup.BLUE, w = Markup.THIN))
        ed.add(Mark("arrow", a = s(700.0, 440.0), b = s(560.0, 560.0), color = Markup.BLUE, w = Markup.THIN))
        ed.add(Mark("pen", pts = (60..540 step 20).map { x -> s(x.toDouble(), 1180 + sin(x / 30.0) * 6) }.toMutableList(),
            color = 0xFFD97757.toInt(), w = Markup.THIN))
    }

    @Test fun holdOnAMarkPicksIt() {
        seed()
        val onRing = Pt(366 / 732.0, 1112 / 1568.0)   // bottom of the oval
        ed.down(onRing); clock.advance(310); ed.up()
        assertSame(ed.objs[0], ed.picked)
    }

    @Test fun tapOnAMarkDoesNotPickButExplains() {
        seed()
        ed.down(Pt(366 / 732.0, 1112 / 1568.0)); clock.advance(100); ed.up()
        assertNull(ed.picked)
        assertTrue(ui.said.contains("Hold on a mark to pick it"))
    }

    @Test fun movingDuringTheHoldCancelsThePick() {
        seed()
        ed.down(Pt(366 / 732.0, 1112 / 1568.0)); clock.advance(100)
        ed.move(Pt(366 / 732.0 + 40 / W, 1112 / 1568.0)); clock.advance(300); ed.up()
        assertNull(ed.picked)
    }

    @Test fun holdingAgainPicksTheMarkUnderneath() {
        val a = ed.add(Mark("line", a = p(200.0, 1000.0), b = p(900.0, 1000.0), color = Markup.BLUE, w = Markup.THIN))
        val b = ed.add(Mark("line", a = p(200.0, 1004.0), b = p(900.0, 1004.0), color = Markup.BLUE, w = Markup.THIN))
        ed.down(p(500.0, 1002.0)); clock.advance(310); ed.up()
        assertSame(b, ed.picked)                    // the top one first
        ed.down(p(500.0, 1002.0)); clock.advance(310); ed.up()
        assertSame(a, ed.picked)                    // then the one below
    }

    @Test fun hitRadiusIsHalfTheStrokePlusTwelvePx() {
        val m = ed.add(Mark("line", a = p(200.0, 1000.0), b = p(900.0, 1000.0), color = Markup.BLUE, w = Markup.THIN))
        val reach = m.w * W / 2 + 12 * 2.625
        assertEquals(1, ed.hits(p(500.0, 1000 + reach - 1)).size)
        assertEquals(0, ed.hits(p(500.0, 1000 + reach + 1)).size)
    }

    @Test fun dragInsideThePickBoxMovesTheMarkAndUndoes() {
        seed()
        ed.down(Pt(366 / 732.0, 1112 / 1568.0)); clock.advance(310); ed.up()
        val before = ed.objs[0].a!!
        val start = Pt(366 / 732.0, 1056 / 1568.0)   // inside the box
        ed.down(start); clock.advance(16)
        ed.move(Pt(start.x + 50 / W, start.y)); clock.advance(16)
        ed.move(Pt(start.x + 100 / W, start.y)); ed.up()
        assertEquals(before.x + 100 / W, ed.objs[0].a!!.x, 1e-9)
        ed.undo()
        assertEquals(before.x, ed.objs[0].a!!.x, 1e-9)
    }

    @Test fun tapOnEmptySpaceUnpicks() {
        seed()
        ed.down(Pt(366 / 732.0, 1112 / 1568.0)); clock.advance(310); ed.up()
        ed.down(p(540.0, 200.0)); ed.up()
        assertNull(ed.picked)
    }

    @Test fun deleteRemovesOnlyThePickedMark() {
        seed()
        ed.down(Pt(366 / 732.0, 1112 / 1568.0)); clock.advance(310); ed.up()
        ed.chipDelete()
        assertEquals(listOf("arrow", "pen"), ed.objs.map { it.kind })
        ed.undo()
        assertEquals(3, ed.objs.size)
    }

    // Eraser ---------------------------------------------------------------------------------

    @Test fun eraserTakesWholeMarksWithOneUndoPerSwipe() {
        seed()
        ed.toolTap("pen"); ed.pickPen("eraser"); ed.closeSheet()
        // swipe down through the oval and the underline
        stroke((0..30).map { i -> Pt(200 / 732.0, (950 + i * 10) / 1568.0) }, holdAtEnd = false)
        assertEquals(listOf("arrow"), ed.objs.map { it.kind })
        assertNull(ed.eraserAt)
        ed.undo()
        assertEquals(3, ed.objs.size)
    }

    // The sheet ------------------------------------------------------------------------------

    @Test fun eachPenKeepsItsOwnSize() {
        ed.toolTap("pen")                           // already the tool: opens its sheet
        assertTrue(ed.sheetOpen)
        assertEquals("Pen", ed.sheetLabel())
        ed.sizeSet(60)
        ed.pickPen("highlighter"); assertEquals(40, Markup.zOf(ed.ink.getValue("pen").w))
        ed.pickPen("eraser"); assertEquals(25, Markup.zOf(ed.ink.getValue("pen").w))
        ed.pickPen("pen"); assertEquals(60, Markup.zOf(ed.ink.getValue("pen").w))
    }

    @Test fun eraserIsOnlyOfferedForThePen() {
        ed.toolTap("pen")
        assertEquals(listOf("pen", "highlighter", "eraser"), ed.sheetPens())
        ed.toolTap("arrow"); ed.toolTap("arrow")
        assertEquals("Arrow", ed.sheetLabel())
        assertEquals(listOf("pen", "highlighter"), ed.sheetPens())
    }

    @Test fun touchOnTheScreenshotClosesTheSheetAndDraws() {
        ed.toolTap("pen")
        assertTrue(ed.sheetOpen)
        stroke(line(100.0, 300.0, 400.0, 300.0, 10), holdAtEnd = false)
        assertFalse(ed.sheetOpen)
        assertEquals(1, ed.objs.size)
    }

    @Test fun restyleIsOneUndo() {
        seed()
        ed.down(Pt(366 / 732.0, 1112 / 1568.0)); clock.advance(310); ed.up()
        ed.chipStyle()
        assertEquals("Mark ①", ed.sheetLabel())
        ed.pickColor(0xFFE5383B.toInt()); ed.sizeSet(40); ed.sizeSet(55); ed.pickPen("highlighter")
        ed.closeSheet()
        ed.undo()
        val m = ed.objs[0]
        assertEquals(Markup.BLUE, m.color); assertEquals(Markup.THIN, m.w, 1e-12); assertEquals("pen", m.type)
        assertFalse(ed.canUndo)
    }

    @Test fun styleSheetMovesToTheTopForALowMark() {
        seed()
        ed.openSheet(ed.objs[0]); assertTrue(ed.sheetAtTop)     // oval at ~68% down
        ed.openSheet(ed.objs[1]); assertFalse(ed.sheetAtTop)    // arrow at ~32% down
        ed.openSheet(ed.ink.getValue("pen")); assertFalse(ed.sheetAtTop)
    }

    @Test fun tappingTheActiveToolTogglesItsSheet() {
        ed.toolTap("pen"); assertTrue(ed.sheetOpen)
        ed.toolTap("pen"); assertFalse(ed.sheetOpen)
        ed.toolTap("arrow"); assertFalse(ed.sheetOpen); assertEquals("arrow", ed.tool)
    }

    @Test fun arrowToolDrawsAStraightArrow() {
        ed.toolTap("arrow")
        stroke(line(200.0, 800.0, 600.0, 500.0, 12), holdAtEnd = false)
        val m = ed.objs.single()
        assertEquals("arrow", m.kind)
        near(m.a!!, 200.0, 800.0); near(m.b!!, 600.0, 500.0)
    }

    @Test fun undoRedoRoundTrip() {
        stroke(line(100.0, 300.0, 400.0, 300.0, 10), holdAtEnd = false)
        stroke(line(100.0, 500.0, 400.0, 500.0, 10), holdAtEnd = false)
        ed.undo(); assertEquals(1, ed.objs.size)
        ed.redo(); assertEquals(2, ed.objs.size)
        assertNotNull(ed.objs[1].pts)
    }

    // Writing ------

    /** One small pen stroke starting at (x, y), resting [rest] ms before it moves and before it lifts. */
    private fun letter(x: Double, y: Double, rest: Long) {
        ed.down(p(x, y), pen = true); clock.advance(rest)
        for (i in 1..8) { ed.move(p(x + i * 3, y + i * 9)); clock.advance(16) }
        clock.advance(rest); ed.up()
    }

    @Test fun writingNextToMarksNeverShowsARing() {
        seed()
        // letters written right on top of the seeded wave and each other, the pen resting 120 ms at both
        // ends of the first stroke, then up to 350 ms (longer than the hold) once he is writing
        val y = 1180 * H / 1568
        letter(300.0, y, 120)
        repeat(12) { i -> clock.advance(250); letter(320.0 + i * 25, y, if (i % 2 == 0) 140 else 350) }
        assertEquals(0, ui.rings)
        assertNull(ed.picked)
        assertEquals(3 + 13, ed.objs.size)
        assertTrue(ed.objs.drop(3).all { it.kind == "pen" })     // no letter turned into a line
        assertTrue(ui.said.isEmpty())
    }

    @Test fun holdStillPicksRightAfterWritingWithALongerHold() {
        letter(300.0, 1000.0, 0)
        val m = ed.objs.single()
        clock.advance(200); ed.down(p(312.0, 1036.0), pen = true)
        clock.advance(400); assertNull(ed.picked); assertEquals(0, ui.rings)
        clock.advance(310); ed.up()
        assertSame(m, ed.picked)
    }

    @Test fun aSecondAfterWritingTheHoldIsNormalAgain() {
        letter(300.0, 1000.0, 0)
        clock.advance(1001); ed.down(p(312.0, 1036.0), pen = true); clock.advance(310); ed.up()
        assertSame(ed.objs.single(), ed.picked)
    }

    @Test fun aBigStrokeIsNotWriting() {
        stroke(line(200.0, 1000.0, 900.0, 1000.0, 20), holdAtEnd = false)
        clock.advance(100); ed.down(p(500.0, 1000.0), pen = true); clock.advance(310); ed.up()
        assertSame(ed.objs.single(), ed.picked)
    }

    @Test fun aQuickTouchOnAMarkShowsNoRing() {
        seed()
        ed.down(Pt(366 / 732.0, 1112 / 1568.0)); clock.advance(140); ed.up(); clock.advance(500)
        assertEquals(0, ui.rings)
    }

    @Test fun smallPenStrokesDrawButSmallFingerWobbleDoesNot() {
        val end = p(500.0 + 5 * 2.625, 900.0)
        ed.down(p(500.0, 900.0)); ed.move(end); ed.up(); assertEquals(0, ed.objs.size)
        ed.down(p(500.0, 900.0), pen = true); ed.move(end); ed.up(); assertEquals(1, ed.objs.size)
    }
}
