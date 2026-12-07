package com.nothingisland.app

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * The maths behind the island's outline, kept free of Android classes so it can be unit-tested.
 *
 * It produces the corner points of a rectangle whose corners are superellipses, clockwise from
 * the top edge. [SmoothShape] turns them into an android.graphics.Path.
 */
internal object SuperellipseOutline {
    const val SEGMENTS = 14

    /** Number of (x, y) points [fill] writes. */
    const val POINT_COUNT = 4 * (SEGMENTS + 1)

    private val cosTable = DoubleArray(SEGMENTS + 1) { cos(it * (PI / 2.0 / SEGMENTS)) }
    private val sinTable = DoubleArray(SEGMENTS + 1) { sin(it * (PI / 2.0 / SEGMENTS)) }

    // Scratch tables; the island is only ever drawn on the main thread.
    private val cosPow = FloatArray(SEGMENTS + 1)
    private val sinPow = FloatArray(SEGMENTS + 1)

    /** The effective corner radius: never more than half the shorter side. */
    fun effectiveRadius(left: Float, top: Float, right: Float, bottom: Float, radius: Float): Float =
        min(radius, min(right - left, bottom - top) / 2f).coerceAtLeast(0f)

    /**
     * Writes [POINT_COUNT] points into [out] (x0, y0, x1, y1, ...). The outline starts at
     * (left + r, top), which is where the path should `moveTo`, and the last point lands back on
     * it. Returns false when the radius is too small to bother, so the caller can draw a plain rect.
     */
    fun fill(
        out: FloatArray,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        radius: Float,
        exponent: Float
    ): Boolean {
        val r = effectiveRadius(left, top, right, bottom, radius)
        if (r <= 0.5f) return false
        val power = (2f / exponent.coerceIn(2f, 4f)).toDouble()
        for (i in 0..SEGMENTS) {
            cosPow[i] = cosTable[i].pow(power).toFloat()
            sinPow[i] = sinTable[i].pow(power).toFloat()
        }
        val cxL = left + r
        val cxR = right - r
        val cyT = top + r
        val cyB = bottom - r
        var n = 0
        // Each corner sweeps its own quarter turn, angle 0 -> 90 degrees, starting where the
        // previous straight edge ends, so the outline never doubles back on itself.
        for (i in 0..SEGMENTS) { out[n++] = cxR + r * sinPow[i]; out[n++] = cyT - r * cosPow[i] } // top-right
        for (i in 0..SEGMENTS) { out[n++] = cxR + r * cosPow[i]; out[n++] = cyB + r * sinPow[i] } // bottom-right
        for (i in 0..SEGMENTS) { out[n++] = cxL - r * sinPow[i]; out[n++] = cyB + r * cosPow[i] } // bottom-left
        for (i in 0..SEGMENTS) { out[n++] = cxL - r * cosPow[i]; out[n++] = cyT - r * sinPow[i] } // top-left
        return true
    }
}
