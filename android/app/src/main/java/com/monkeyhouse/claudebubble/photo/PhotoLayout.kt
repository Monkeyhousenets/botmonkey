package com.monkeyhouse.claudebubble.photo

import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min

/**
 * Where photo mode's pieces go: the camera window, the tucked tab and the Close drag target. Every number
 * is copied from the approved demo (the design demo, its lay(), up() and CSS); positions are
 * fractions of the screen, so 1 CSS px of the demo is 1 dp here.
 *
 * No Android imports, so PhotoLayoutTest can check it on the server without a phone.
 * All positions are in screen pixels; (bx, by) is the CENTRE of the bubble's disc, bw its width.
 */
object PhotoLayout {
    /** The camera window: 36% of the screen wide, 3:4 (taller than wide). */
    const val WINDOW_W = 0.36f
    const val WINDOW_ASPECT = 4f / 3f
    /** The bubble overlaps the window's outer corner by 0.3 of the bubble's width, both ways. */
    const val OVERLAP = 0.3f
    /** No room above when the window's top would be under 4% of the screen height: it hangs below. */
    const val ROOM_ABOVE = 0.04f
    const val ROOM_BELOW = 0.96f
    /**
     * Pinch on the window resizes it.
     * The size is a multiple of the demo's 36%: 0.9x (about 32% wide) up to 2.4x, and never wider than
     * 92% of the screen or taller than 70% of it. 1 = the demo's size.
     * The smallest was 0.6x until 0.6.4. At 0.9x two fingers fit, and the bubble no
     * longer covers the flash chip.
     */
    const val SIZE_MIN = 0.9f
    const val SIZE_MAX = 2.4f
    const val SIZE_DEFAULT = 1f
    const val MAX_W = 0.92f
    const val MAX_H = 0.70f

    /** The tucked tab: 5.6% of the screen wide, 8% tall, flat against the edge. */
    const val TAB_W = 0.056f
    const val TAB_H = 0.08f
    /** The bubble covers the tab's end by 0.12 of the bubble's width. */
    const val TAB_OVERLAP = 0.12f
    const val TAB_ROOM_ABOVE = 0.02f

    /** Let go with the bubble's centre within 7% of the screen width of an edge = tuck. */
    const val TUCK_EDGE = 0.07f
    /** Dragging a tucked bubble back past 12% from the edge brings the window back. */
    const val UNTUCK_EDGE = 0.12f
    /** Where a tucked bubble rests, and where it goes when the tab is tapped (centre, share of width). */
    const val TUCKED_X = 0.93f
    const val SHOWN_X = 0.86f

    /** How far the bubble may go in photo mode (the demo's clamp on its centre). */
    const val MIN_X = 0.02f
    const val MAX_X = 0.98f
    const val MIN_Y = 0.08f
    const val MAX_Y = 0.84f

    /** The Close target: its circle and label's bottom 6% up from the screen's bottom, centred. */
    const val TARGETS_BOTTOM = 0.06f
    const val TARGET_DP = 52f
    const val TARGET_LABEL_GAP_DP = 4f
    /** A target is "under the finger" within 44 dp of its centre. */
    const val TARGET_HIT_DP = 44f

    /**
     * The lens chip: 0.6x, 1x, 3x, 10x. Starts at 1x. 10x came in 0.6.3. It stays last so a remembered lens keeps its place.
     */
    val LENS_LABELS = listOf("0.6×", "1×", "3×", "10×")
    val LENS_RATIOS = listOf(0.6f, 1f, 3f, 10f)
    const val LENS_DEFAULT = 1
    /** The plain-text lens for the inbox and see_screen ("Lens 1x."). */
    val LENS_PLAIN = listOf("0.6x", "1x", "3x", "10x")

    fun nextLens(i: Int) = (i + 1) % LENS_LABELS.size

    data class Box(val x: Float, val y: Float, val w: Float, val h: Float) {
        val right get() = x + w
        val bottom get() = y + h
    }

    /** The bubble is on the right half: its window's bottom RIGHT corner is under it. */
    fun onRight(bx: Float, screenW: Float) = bx > screenW / 2f

    fun clampSize(size: Float) = size.coerceIn(SIZE_MIN, SIZE_MAX)

    /** The window's width for a pinch size, kept inside MAX_W and MAX_H of the screen. */
    fun windowW(screenW: Float, screenH: Float, size: Float = SIZE_DEFAULT): Float =
        min(screenW * WINDOW_W * clampSize(size), min(screenW * MAX_W, screenH * MAX_H / WINDOW_ASPECT))

    /**
     * The camera window (the demo's lay()). Resizing keeps the corner under the bubble where it is, so
     * the window grows and shrinks away from the bubble.
     */
    fun window(bx: Float, by: Float, bw: Float, screenW: Float, screenH: Float, size: Float = SIZE_DEFAULT): Box {
        val pw = windowW(screenW, screenH, size)
        val ph = pw * WINDOW_ASPECT
        val ov = bw * OVERLAP
        val above = by + ov - ph
        val px = (if (onRight(bx, screenW)) bx + ov - pw else bx - ov).coerceIn(0f, max(0f, screenW - pw))
        val py = if (above >= screenH * ROOM_ABOVE) above else min(by - ov, screenH * ROOM_BELOW - ph)
        return Box(px, py, pw, ph)
    }

    /** True when the window hangs below the bubble (no room above). */
    fun windowBelow(by: Float, bw: Float, screenW: Float, screenH: Float, size: Float = SIZE_DEFAULT): Boolean {
        val ph = windowW(screenW, screenH, size) * WINDOW_ASPECT
        return by + bw * OVERLAP - ph < screenH * ROOM_ABOVE
    }

    /** The lens chip sits on the window's bottom corner away from the bubble. */
    fun lensOnLeft(bx: Float, screenW: Float) = onRight(bx, screenW)

    /** The tucked tab, flat against the edge on the bubble's side. */
    fun tab(bx: Float, by: Float, bw: Float, screenW: Float, screenH: Float): Box {
        val tw = screenW * TAB_W
        val th = screenH * TAB_H
        val ov = bw * TAB_OVERLAP
        val above = by - bw / 2f - th + ov
        val y = if (above >= screenH * TAB_ROOM_ABOVE) above else by + bw / 2f - ov
        val x = if (onRight(bx, screenW)) screenW - tw else 0f
        return Box(x, y, tw, th)
    }

    fun shouldTuck(bx: Float, screenW: Float) = bx > screenW * (1 - TUCK_EDGE) || bx < screenW * TUCK_EDGE
    fun shouldUntuck(bx: Float, screenW: Float) = bx > screenW * UNTUCK_EDGE && bx < screenW * (1 - UNTUCK_EDGE)

    /** The tucked resting place, or where the bubble goes when the tab is tapped, on the same side. */
    fun tuckedX(bx: Float, screenW: Float) = screenW * if (onRight(bx, screenW)) TUCKED_X else 1 - TUCKED_X
    fun shownX(bx: Float, screenW: Float) = screenW * if (onRight(bx, screenW)) SHOWN_X else 1 - SHOWN_X

    fun clampX(x: Float, screenW: Float) = x.coerceIn(screenW * MIN_X, screenW * MAX_X)
    fun clampY(y: Float, screenH: Float) = y.coerceIn(screenH * MIN_Y, screenH * MAX_Y)

    /**
     * The Close target's circle centre, in the middle of the screen's width.
     */
    fun closeCenter(screenW: Float, screenH: Float, density: Float, labelH: Float): Pair<Float, Float> {
        val circle = TARGET_DP * density
        val itemH = circle + TARGET_LABEL_GAP_DP * density + labelH
        return screenW / 2f to screenH * (1 - TARGETS_BOTTOM) - itemH + circle / 2f
    }

    fun hit(fx: Float, fy: Float, center: Pair<Float, Float>, density: Float) =
        hypot(fx - center.first, fy - center.second) < TARGET_HIT_DP * density
}
