package com.nothingisland.app

import com.nothingisland.app.MiniTest.check
import com.nothingisland.app.MiniTest.near
import com.nothingisland.app.MiniTest.test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.hypot

/** Shoelace area of the closed outline (points plus the start point), positive when clockwise on a y-down screen. */
private fun area(p: FloatArray, startX: Float, startY: Float): Double {
    var sum = 0.0
    var px = startX.toDouble(); var py = startY.toDouble()
    var i = 0
    while (i < p.size) {
        val x = p[i].toDouble(); val y = p[i + 1].toDouble()
        sum += px * y - x * py
        px = x; py = y
        i += 2
    }
    sum += px * startY - startX * py
    return sum / 2.0
}

internal fun outlineTests() {
    println("Island outline (superellipse corners)")
    val out = FloatArray(SuperellipseOutline.POINT_COUNT * 2)

    test("capsule (radius = half height, exponent 2) has the exact area of a stadium") {
        val w = 200f; val h = 40f; val r = h / 2f
        check(SuperellipseOutline.fill(out, 0f, 0f, w, h, r, 2f)) { "should build" }
        val expected = w * h - (4.0 - PI) * r * r
        val a = area(out, r, 0f)
        check(a > 0) { "outline should run clockwise, area=$a" }
        check(abs(a - expected) / expected < 0.004) { "area $a vs stadium $expected: a self-crossing outline would be far off" }
    }

    test("points stay inside the rectangle and the outline closes on its start") {
        for (exp in listOf(2f, 2.4f, 2.7f, 3.2f)) for ((w, h, r) in listOf(Triple(340f, 190f, 34f), Triple(52f, 36f, 18f), Triple(120f, 30f, 40f))) {
            check(SuperellipseOutline.fill(out, 10f, 5f, 10f + w, 5f + h, r, exp)) { "build" }
            var i = 0
            while (i < out.size) {
                check(out[i] >= 10f - 0.01f && out[i] <= 10f + w + 0.01f) { "x ${out[i]} outside for $w x $h exp $exp" }
                check(out[i + 1] >= 5f - 0.01f && out[i + 1] <= 5f + h + 0.01f) { "y ${out[i + 1]} outside for $w x $h exp $exp" }
                i += 2
            }
            val rr = SuperellipseOutline.effectiveRadius(10f, 5f, 10f + w, 5f + h, r)
            near(out[out.size - 2], 10f + rr, 0.01f, "last x meets start x")
            near(out[out.size - 1], 5f, 0.01f, "last y meets the top edge")
        }
    }

    test("the 14-segment polyline stays within 0.08 dp of the true curve (invisible at any density)") {
        val r = 34f; val exp = 2.7f
        check(SuperellipseOutline.fill(out, 0f, 0f, 340f, 190f, r, exp)) { "build" }
        // Dense reference of the top-right corner: centre (340 - r, r).
        val power = 2.0 / exp
        val dense = ArrayList<DoubleArray>()
        for (k in 0..4000) {
            val phi = k * (PI / 2) / 4000
            dense.add(doubleArrayOf(340 - r + r * Math.pow(Math.sin(phi), power), r - r * Math.pow(Math.cos(phi), power)))
        }
        var worst = 0.0
        for (i in 0 until SuperellipseOutline.SEGMENTS) {          // segments inside the first corner
            val mx = (out[i * 2] + out[i * 2 + 2]) / 2.0; val my = (out[i * 2 + 1] + out[i * 2 + 3]) / 2.0
            val d = dense.minOf { hypot(it[0] - mx, it[1] - my) }
            if (d > worst) worst = d
        }
        check(worst < 0.08) { "polyline deviates by $worst dp from the true curve" }
    }

    test("a higher exponent is squarer: more area than a circular corner, never more than the rectangle") {
        val w = 340f; val h = 190f; val r = 34f
        SuperellipseOutline.fill(out, 0f, 0f, w, h, r, 2f); val circular = area(out, r, 0f)
        SuperellipseOutline.fill(out, 0f, 0f, w, h, r, 2.7f); val squircle = area(out, r, 0f)
        check(squircle > circular) { "squircle $squircle should exceed circular $circular" }
        check(squircle < w * h) { "must stay inside the rectangle" }
    }

    test("radius is capped at half the short side, and a tiny radius falls back to a plain rectangle") {
        near(SuperellipseOutline.effectiveRadius(0f, 0f, 100f, 20f, 80f), 10f, 0f, "capped")
        check(!SuperellipseOutline.fill(out, 0f, 0f, 100f, 20f, 0.2f, 2f)) { "tiny radius should ask for a rect" }
    }
}
