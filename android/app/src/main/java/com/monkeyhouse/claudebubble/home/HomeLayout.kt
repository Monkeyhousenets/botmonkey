package com.monkeyhouse.claudebubble.home

import java.util.Locale
import kotlin.math.floor

/**
 * The app's own screen:
 * the five gesture rows of the Bubble card and the numbers behind the Speech card's tiles and bar.
 * No Android imports, so HomeLayoutTest can check it.
 */
object HomeLayout {

    enum class Icon { TAP, HOLD, DOUBLE_TAP, DRAG, CAMERA }

    /** One row: the icon, the verb (bold), the result, and the longer line shown when it is tapped (the demo's G[i][3]). */
    data class Gesture(val icon: Icon, val verb: String, val result: String, val more: String)

    val gestures = listOf(
        Gesture(Icon.TAP, "Tap", "Send screen",
            "Sends your screen to Claude. In Photo mode it takes a photo; in Talk mode it starts listening, and the next tap sends your words."),
        Gesture(Icon.HOLD, "Hold", "Mark up", "Opens the shot so you can draw, crop, zoom in and talk before you send. In Talk mode it listens while you hold, and letting go sends your words."),
        Gesture(Icon.DOUBLE_TAP, "Double tap", "Switch mode", "Goes Screenshot, then Photo, then Talk, then back."),
        Gesture(Icon.DRAG, "Drag to ✕", "Close", "Drag the bubble onto the ✕ at the bottom to put it away."),
        Gesture(Icon.CAMERA, "Camera", "Pinch, ⚡", "Pinch the camera window to resize it. Tap the lightning bolt for the light."),
    )

    /**
     * What the phone has measured (voice/Stats.kt). The wait after the user stops talking is the pause the
     * detector needs plus the model's time for the phrase, so average and slowest are both on that one scale.
     */
    data class Speech(
        val mb: Long,
        val loadS: Float,
        val phrases: Int,
        val pauseS: Float,
        val avgDecodeS: Float,
        val maxDecodeS: Float,
    ) {
        val avgWaitS get() = pauseS + avgDecodeS
        val slowestS get() = pauseS + maxOf(maxDecodeS, avgDecodeS)
    }

    /** Tiles and bar only once the model is on the phone and at least one phrase was written. */
    fun showStats(mb: Long, phrases: Int) = mb > 0 && phrases > 0

    data class Tile(val value: String, val label: String)

    fun tiles(s: Speech) = listOf(
        Tile("${s.mb} MB", "on this phone"),
        Tile(oneDecimal(s.loadS) + " s", "to load"),
        Tile("${s.phrases}", if (s.phrases == 1) "phrase so far" else "phrases so far"),
    )

    /** An axis label at [frac] of the bar's width (0 = left, 1 = right). */
    data class Tick(val frac: Float, val label: String)

    /**
     * The bar runs 0 to the slowest wait. [pauseFrac] is the striped pause segment, [writeFrac] the orange
     * segment after it (the rest of the average), the slowest marker sits at the right end. Ticks are the
     * whole seconds at their true places, plus the slowest at the end; a whole second closer than
     * [MIN_TICK_GAP] to the end is left out so the labels don't run into each other.
     */
    data class Bar(
        val pauseFrac: Float,
        val writeFrac: Float,
        val pauseLabel: String,
        val writeLabel: String,
        val waitLabel: String,
        val slowestLabel: String,
        val ticks: List<Tick>,
    )

    const val MIN_TICK_GAP = 0.12f

    fun bar(s: Speech): Bar {
        val end = s.slowestS.coerceAtLeast(0.1f)
        val pause = (s.pauseS / end).coerceIn(0f, 1f)
        val write = (s.avgDecodeS / end).coerceIn(0f, 1f - pause)
        val ticks = mutableListOf<Tick>()
        var sec = 0
        while (sec < end) {
            val f = sec / end
            if (1f - f >= MIN_TICK_GAP) ticks += Tick(f, "$sec s")
            sec++
        }
        ticks += Tick(1f, oneDecimal(end) + " s")
        return Bar(pause, write, oneDecimal(s.pauseS), oneDecimal(s.avgDecodeS), oneDecimal(s.avgWaitS) + " s",
            "slowest " + oneDecimal(end) + " s", ticks)
    }

    /**
     * The Speech engine picker: one row
     * per engine with a check mark on the picked one (a shape, not a color), its name, download size, a
     * one-line note and where it stands.
     */
    enum class EngineState { ON_PHONE, MISSING, DOWNLOADING, WAITING_WIFI, FAILED }

    data class EngineRow(
        val id: String,
        val name: String,
        val size: String,
        val note: String,
        val status: String,
        val selected: Boolean,
    ) {
        /** What TalkBack reads for the row. */
        val description get() = "$name, $size. $note. $status. " + if (selected) "Selected." else "Not selected."
    }

    /**
     * [keepsWorking] is the working engine's name when this row is the picked engine still downloading
     * (0.6.2): the status then says that engine keeps writing until this one is on the phone.
     */
    fun engineStatus(state: EngineState, percent: Int, selected: Boolean, keepsWorking: String? = null): String =
        if (keepsWorking != null) when (state) {
            EngineState.DOWNLOADING -> "Downloading, $percent%. $keepsWorking keeps working until then."
            EngineState.WAITING_WIFI -> "Downloads when you're on Wi-Fi. $keepsWorking keeps working until then."
            EngineState.MISSING -> "Downloads the next time you talk. $keepsWorking keeps working until then."
            EngineState.ON_PHONE -> "On this phone. $keepsWorking keeps working until you stop talking."
            EngineState.FAILED -> engineStatus(state, percent, false)
        } else when (state) {
        EngineState.ON_PHONE -> "On this phone"
        EngineState.DOWNLOADING -> "Downloading, $percent%"
        EngineState.WAITING_WIFI -> "Downloads when you're on Wi-Fi"
        EngineState.FAILED -> if (selected) "Couldn't download. It tries again next time you talk." else "Couldn't download. Tap to try again."
        EngineState.MISSING -> if (selected) "Downloads the next time you talk" else "Tap to download"
    }

    fun engineRow(id: String, name: String, mb: Int, note: String, state: EngineState, percent: Int, selected: Boolean,
                  keepsWorking: String? = null) =
        EngineRow(id, name, "$mb MB", note, engineStatus(state, percent, selected, keepsWorking), selected)

    /** The heading over the tiles: whose numbers they are. */
    fun speedFor(name: String) = "Speed with $name"

    /** 2.1, 4.2, 4 (not 4.0), the way the demo writes seconds. */
    fun oneDecimal(v: Float): String {
        val r = Math.round(v * 10f) / 10f
        return if (r == floor(r)) r.toInt().toString() else String.format(Locale.US, "%.1f", r)
    }
}
