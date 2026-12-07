package com.nothingisland.app

import com.nothingisland.app.MiniTest.check
import com.nothingisland.app.MiniTest.near
import com.nothingisland.app.MiniTest.test
import kotlin.math.abs

private fun run(spring: Spring, seconds: Float, dt: Float): Float {
    var t = 0f
    var peak = spring.value
    while (t < seconds) {
        spring.step(dt)
        if (spring.value > peak) peak = spring.value
        t += dt
    }
    return peak
}

internal fun springTests() {
    println("Spring")
    test("settles exactly on its target") {
        val s = Spring(0f, 1f, 0f, 0.42f, 0.82f)
        run(s, 3f, 1f / 60f)
        check(s.settled) { "not settled: value=${s.value} velocity=${s.velocity}" }
        near(s.value, 1f, 0f, "final value")
    }

    test("under-damped spring overshoots; critically damped does not") {
        val bouncy = Spring(0f, 1f, 0f, 0.42f, 0.7f)
        val peakBouncy = run(bouncy, 2f, 1f / 120f)
        check(peakBouncy > 1.01f) { "expected overshoot, peak was $peakBouncy" }
        val critical = Spring(0f, 1f, 0f, 0.42f, 1.0f)
        val peakCritical = run(critical, 2f, 1f / 120f)
        check(peakCritical <= 1.0001f) { "critically damped overshot to $peakCritical" }
        val over = Spring(0f, 1f, 0f, 0.42f, 1.4f)
        val peakOver = run(over, 4f, 1f / 120f)
        check(peakOver <= 1.0001f) { "over-damped overshot to $peakOver" }
    }

    test("result does not depend on frame rate (exact analytic stepping)") {
        val a = Spring(0f, 1f, 0f, 0.4f, 0.8f)
        val b = Spring(0f, 1f, 0f, 0.4f, 0.8f)
        val c = Spring(0f, 1f, 0f, 0.4f, 0.8f)
        repeat(30) { a.step(1f / 60f) }       // 0.5 s at 60 Hz
        repeat(60) { b.step(1f / 120f) }      // 0.5 s at 120 Hz
        c.step(0.5f)                           // one giant frame
        near(a.value, b.value, 0.0005f, "60 vs 120 Hz")
        near(a.value, c.value, 0.0005f, "60 Hz vs single 0.5 s step")
        near(a.velocity, c.velocity, 0.005f, "velocity 60 Hz vs single step")
    }

    test("retargeting keeps velocity, so a reversal never jumps") {
        val s = Spring(0f, 1f, 0f, 0.4f, 0.85f)
        repeat(8) { s.step(1f / 60f) }
        val before = s.value
        val vBefore = s.velocity
        check(vBefore > 0f) { "should be moving towards 1" }
        s.retarget(0f)
        near(s.value, before, 0f, "position must not change on retarget")
        near(s.velocity, vBefore, 0f, "velocity must be kept on retarget")
        s.step(1f / 240f)
        check(abs(s.value - before) < 0.02f) { "jumped by ${abs(s.value - before)} after retarget" }
        run(s, 3f, 1f / 60f)
        near(s.value, 0f, 0f, "settles on the new target")
    }

    test("initial velocity (a fling) carries the spring past a slow start") {
        val still = Spring(0f, 1f, 0f, 0.4f, 0.9f)
        val flung = Spring(0f, 1f, 6f, 0.4f, 0.9f)
        repeat(6) { still.step(1f / 60f); flung.step(1f / 60f) }
        check(flung.value > still.value + 0.05f) { "fling ${flung.value} should lead still ${still.value}" }
    }

    test("stable over a long stalled frame") {
        val s = Spring(0f, 1f, 0f, 0.4f, 0.8f)
        s.step(5f)
        check(!s.value.isNaN() && abs(s.value - 1f) < 0.001f) { "value after 5 s step: ${s.value}" }
    }

    println("Rubber band and fling projection")
    test("rubber band is linear inside the limit and saturates beyond it") {
        near(rubberBand(40f, 100f), 40f, 0f, "inside limit")
        val far = rubberBand(1000f, 100f)
        check(far > 100f && far < 200f) { "expected a value just over the limit, got $far" }
        check(rubberBand(300f, 100f) < 300f) { "must resist" }
        check(rubberBand(300f, 100f) > rubberBand(150f, 100f)) { "must be monotonic" }
        near(rubberBand(-40f, 100f), -40f, 0f, "negative inside limit")
        near(rubberBand(0f, 100f), 0f, 0f, "zero")
    }
    test("a quick flick projects further than a slow drag") {
        check(projectedTravel(2000f) > projectedTravel(200f) * 5f) { "projection should scale with velocity" }
        check(projectedTravel(-1500f) < 0f) { "upward fling projects upward" }
    }
}
