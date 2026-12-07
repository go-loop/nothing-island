package com.nothingisland.app

import com.nothingisland.app.MiniTest.check
import com.nothingisland.app.MiniTest.test

internal fun appearanceTests() {
    println("Appearance")
    val A = IslandAppearance

    test("an unknown or missing stored style is the Nothing dot look") {
        check(IslandStyle.fromId(null) == IslandStyle.DOT) { "null" }
        check(IslandStyle.fromId("") == IslandStyle.DOT) { "empty" }
        check(IslandStyle.fromId("neon") == IslandStyle.DOT) { "unknown" }
        check(IslandStyle.fromId("dot") == IslandStyle.DOT) { "dot" }
        check(IslandStyle.fromId("clean") == IslandStyle.CLEAN) { "clean" }
    }

    test("every style round-trips through its stored id") {
        for (style in IslandStyle.values()) check(IslandStyle.fromId(style.id) == style) { "round trip ${style.id}" }
    }

    test("clamps keep every setting inside its slider") {
        check(A.clampWidthPercent(10) == A.WIDTH_MIN_PERCENT && A.clampWidthPercent(500) == A.WIDTH_MAX_PERCENT) { "width" }
        check(A.clampCornerDp(-5) == A.CORNER_MIN_DP && A.clampCornerDp(999) == A.CORNER_MAX_DP) { "corner" }
        check(A.clampCollapseSeconds(0) == A.COLLAPSE_MIN_S && A.clampCollapseSeconds(600) == A.COLLAPSE_MAX_S) { "collapse" }
        check(A.clampAlertSeconds(0) == A.ALERT_MIN_S && A.clampAlertSeconds(600) == A.ALERT_MAX_S) { "alert" }
    }

    test("defaults sit inside their own ranges") {
        check(A.WIDTH_DEFAULT_PERCENT in A.WIDTH_MIN_PERCENT..A.WIDTH_MAX_PERCENT) { "width default" }
        check(A.CORNER_DEFAULT_DP in A.CORNER_MIN_DP..A.CORNER_MAX_DP) { "corner default" }
        check(A.COLLAPSE_DEFAULT_S in A.COLLAPSE_MIN_S..A.COLLAPSE_MAX_S) { "collapse default" }
        check(A.ALERT_DEFAULT_S in A.ALERT_MIN_S..A.ALERT_MAX_S) { "alert default" }
        check(A.CORNER_DEFAULT_DP.toFloat() == IslandLayout.CARD_RADIUS) { "corner default must equal the old card radius" }
    }

    test("the widest card still fits its window margins on a narrow phone") {
        // The stage window is the card plus a margin each side; it must not be wider than the screen
        // by more than the spring's overshoot is allowed to be clipped.
        val screen = 360f
        val card = screen * A.WIDTH_MAX_PERCENT / 100f
        check(card + 2 * IslandLayout.STAGE_MARGIN_X - screen <= 24f) { "stage overhangs the screen by too much" }
    }

    test("slider positions convert both ways without drift") {
        for (value in A.COLLAPSE_MIN_S..A.COLLAPSE_MAX_S) {
            val pos = A.toSlider(value, A.COLLAPSE_MIN_S, A.COLLAPSE_MAX_S)
            check(pos in 0..(A.COLLAPSE_MAX_S - A.COLLAPSE_MIN_S)) { "position $pos out of range" }
            check(A.fromSlider(pos, A.COLLAPSE_MIN_S, A.COLLAPSE_MAX_S) == value) { "drift at $value" }
        }
        check(A.fromSlider(10_000, 3, 20) == 20 && A.toSlider(-4, 3, 20) == 0) { "out-of-range input is clamped" }
    }

    test("presets are distinct, visible on black, and found by colour") {
        val colours = A.PRESETS.map { it.color and 0xFFFFFF }
        check(colours.toSet().size == colours.size) { "duplicate preset colour" }
        check(A.PRESETS.map { it.name }.toSet().size == A.PRESETS.size) { "duplicate preset name" }
        for ((i, preset) in A.PRESETS.withIndex()) {
            check(A.readableOnBlack(preset.color)) { "${preset.name} would vanish on black" }
            check(A.presetIndexOf(preset.color) == i) { "lookup of ${preset.name}" }
            check(A.presetIndexOf(preset.color and 0xFFFFFF) == i) { "lookup ignores alpha for ${preset.name}" }
        }
        check(A.presetIndexOf(0xFF123456.toInt()) == -1) { "a custom colour is not a preset" }
        check(A.PRESETS.first().color == A.DEFAULT_ACCENT) { "the default accent is the first preset" }
    }

    test("a colour too dark for black is rejected, so signals can never disappear") {
        check(!A.readableOnBlack(0xFF000000.toInt())) { "black" }
        check(!A.readableOnBlack(0xFF101820.toInt())) { "near black" }
        check(A.readableOnBlack(0xFFFFFFFF.toInt())) { "white" }
    }

    test("danger and answer colours are fixed and not offered as accents that hide them") {
        check(A.DANGER != A.SUCCESS) { "danger must differ from answer" }
        check(A.readableOnBlack(A.DANGER) && A.readableOnBlack(A.SUCCESS)) { "fixed colours must be visible" }
    }
}
