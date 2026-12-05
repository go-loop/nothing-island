package com.nothingisland.app

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A damped spring described the way Apple describes them: how quickly it responds, and how much
 * it overshoots. Unlike an easing curve it has no fixed duration, so it can be pointed at a new
 * target at any moment and carries its current velocity with it. That is what lets a tap, a drag
 * and a fling all feel like one continuous physical object.
 *
 * Stepping uses the exact analytic solution of the oscillator, not numerical integration, so the
 * result does not depend on the frame rate (60, 90 and 120 Hz screens animate identically) and
 * cannot blow up after a long frame.
 *
 * Pure Kotlin on purpose: no Android imports, so the maths is unit-tested on the JVM.
 */
internal class Spring(
    var value: Float = 0f,
    var target: Float = 0f,
    var velocity: Float = 0f,
    response: Float = 0.42f,
    dampingFraction: Float = 0.82f,
    /** Distance (in the spring's own units) under which it counts as arrived. Use a larger value for dp-valued springs. */
    private val restDelta: Float = 0.0005f
) {
    /** Seconds for one natural period. Smaller is snappier. */
    var response: Float = response
        private set

    /** 1 = critically damped (no overshoot), below 1 overshoots, above 1 creeps in. */
    var dampingFraction: Float = dampingFraction
        private set

    val settled: Boolean
        get() = abs(value - target) <= restDelta && abs(velocity) <= restDelta * 10f

    fun configure(response: Float, dampingFraction: Float) {
        this.response = response.coerceAtLeast(0.05f)
        this.dampingFraction = dampingFraction.coerceAtLeast(0.05f)
    }

    /** Points the spring somewhere new. Position and velocity are kept, so nothing jumps. */
    fun retarget(newTarget: Float, initialVelocity: Float? = null) {
        target = newTarget
        if (initialVelocity != null) velocity = initialVelocity
    }

    /** Jumps straight to a value and stops. */
    fun snapTo(newValue: Float) {
        value = newValue
        target = newValue
        velocity = 0f
    }

    fun step(dtSeconds: Float) {
        if (dtSeconds <= 0f) return
        val w0 = 2.0 * PI / response
        val z = dampingFraction.toDouble()
        val d0 = (value - target).toDouble()
        val v0 = velocity.toDouble()
        val t = dtSeconds.toDouble()
        val d: Double
        val v: Double
        when {
            z < 1.0 - EPS -> {
                val wd = w0 * sqrt(1.0 - z * z)
                val decay = exp(-z * w0 * t)
                val a = d0
                val b = (v0 + z * w0 * d0) / wd
                val c = cos(wd * t)
                val s = sin(wd * t)
                d = decay * (a * c + b * s)
                v = decay * ((-z * w0 * a + wd * b) * c + (-z * w0 * b - wd * a) * s)
            }
            z > 1.0 + EPS -> {
                val r = w0 * sqrt(z * z - 1.0)
                val r1 = -z * w0 + r
                val r2 = -z * w0 - r
                val c2 = (v0 - r1 * d0) / (r2 - r1)
                val c1 = d0 - c2
                val e1 = exp(r1 * t)
                val e2 = exp(r2 * t)
                d = c1 * e1 + c2 * e2
                v = c1 * r1 * e1 + c2 * r2 * e2
            }
            else -> {
                val decay = exp(-w0 * t)
                d = decay * (d0 + (v0 + w0 * d0) * t)
                v = decay * (v0 - w0 * (v0 + w0 * d0) * t)
            }
        }
        value = (target + d).toFloat()
        velocity = v.toFloat()
        if (settled) {
            value = target
            velocity = 0f
        }
    }

    companion object {
        private const val EPS = 1e-6
    }
}

/**
 * Rubber-band resistance for a drag that goes past its limit: the further the finger travels,
 * the less the island follows. Same curve family iOS scroll views use.
 */
internal fun rubberBand(offset: Float, limit: Float, coefficient: Float = 0.55f): Float {
    if (limit <= 0f) return 0f
    if (offset < 0f) return -rubberBand(-offset, limit, coefficient)
    if (offset <= limit) return offset
    val over = offset - limit
    return limit + (1f - 1f / (over * coefficient / limit + 1f)) * limit
}

/**
 * Where a fling will come to rest if left alone: the distance a scroll view would still travel
 * at [velocity] (units per second) with the given per-millisecond deceleration [rate]. Used to
 * decide whether letting go of a drag should open or close the island, so a quick flick wins
 * over a slow, short drag.
 */
internal fun projectedTravel(velocity: Float, rate: Float = 0.998f): Float =
    (velocity / 1000f) * rate / (1f - rate)
