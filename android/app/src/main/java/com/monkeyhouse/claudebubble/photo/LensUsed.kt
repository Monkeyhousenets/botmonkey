package com.monkeyhouse.claudebubble.photo

import java.util.Locale

/**
 * Which lens the phone really used. We only ask for a zoom (10x); the phone picks the lens, and in dim
 * light or up close it may crop a shorter lens instead. This short text goes beside each photo in the
 * inbox, so a cropped 10x can be told from a real one: "lens 7, 10.0x glass, zoom 10.0".
 *
 * No Android imports, so LensUsedTest can check it without a phone.
 */
object LensUsed {
    /**
     * How much closer a lens sees than the main (1x) one, from the glass itself: focal length over sensor
     * width, compared with the main lens. Null when the phone doesn't say.
     */
    fun glass(focalMm: Float?, sensorMm: Float?, mainFocalMm: Float?, mainSensorMm: Float?): Float? {
        val parts = listOf(focalMm, sensorMm, mainFocalMm, mainSensorMm)
        if (parts.any { it == null || !it.isFinite() || it <= 0f }) return null
        return (focalMm!! / sensorMm!!) / (mainFocalMm!! / mainSensorMm!!)
    }

    /** Only letters, digits, spaces, commas and points: it travels in an HTTP header. Null = nothing known. */
    fun text(id: String?, glass: Float?, zoom: Float?): String? {
        val parts = listOfNotNull(
            id?.filter { it.isLetterOrDigit() && it.code < 128 }?.takeIf { it.isNotEmpty() }?.let { "lens $it" },
            glass?.let { String.format(Locale.US, "%.1fx glass", it) },
            zoom?.let { String.format(Locale.US, "zoom %.1f", it) },
        )
        return parts.joinToString(", ").ifEmpty { null }
    }
}
