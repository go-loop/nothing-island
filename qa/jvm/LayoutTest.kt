package com.nothingisland.app

import com.nothingisland.app.MiniTest.check
import com.nothingisland.app.MiniTest.test

internal fun layoutTests() {
    println("Layout")
    val L = IslandLayout
    val cardWidth = 332f  // 90% of a 370 dp phone... and a narrow 360 dp phone below

    test("music card is slightly taller than v0.4.0 (+24..+44 dp), not a different size class") {
        val delta = L.mediaHeight() - L.LEGACY_MEDIA_CONTENT
        check(delta in 24f..44f) { "media card grew by $delta dp" }
    }

    test("music card blocks stack without overlapping and fit inside the card") {
        val artBottom = L.mediaArtTop() + L.ART
        val meterTop = L.mediaMeterCenter() - L.METER_H / 2f
        val controlsTop = L.mediaControlsCenter() - L.CONTROLS_H / 2f
        val controlsBottom = L.mediaControlsCenter() + L.CONTROLS_H / 2f
        check(meterTop >= artBottom + 12f) { "meter too close to artwork: ${meterTop - artBottom}" }
        check(controlsTop >= meterTop + L.METER_H + 8f) { "controls too close to meter" }
        check(controlsBottom + L.BOTTOM_PAD <= L.mediaHeight() + 0.001f) { "controls overflow the card" }
        check(L.PLAY_RADIUS * 2f <= L.CONTROLS_H) { "play button taller than its row" }
        check(L.NAV_RADIUS < L.PLAY_RADIUS && L.SECONDARY_RADIUS < L.NAV_RADIUS) { "button sizes should step down: play > skip > shuffle/repeat" }
    }

    test("transport and secondary buttons fit horizontally on a 340 dp wide card") {
        val half = 340f / 2f
        // The outermost control's touch area (44 dp wide) must stay inside the side padding.
        val outer = L.SECONDARY_OFFSET + L.SECONDARY_RADIUS
        check(outer <= half - L.PAD + 6f) { "secondary buttons reach $outer of $half" }
        check(L.TRANSPORT_OFFSET - L.NAV_RADIUS >= L.PLAY_RADIUS + 4f) { "prev/next crowd the play button" }
        check(L.SECONDARY_OFFSET - L.SECONDARY_RADIUS >= L.TRANSPORT_OFFSET + L.NAV_RADIUS + 4f) { "secondary crowds prev/next" }
    }

    test("every card type has a positive, ordered height") {
        check(L.chargeHeight() >= L.RING + 2 * 12f) { "ring needs breathing room" }
        check(L.callHeight(true) > L.callHeight(false)) { "call with buttons should be taller" }
        check(L.infoHeight(false, false) >= 2 * L.TOP_GAP + 64f) { "clock card needs room for its numerals" }
        check(L.infoHeight(true, false) > L.infoHeight(false, false)) { "quick actions should add height" }
        check(L.infoHeight(false, true) > L.infoHeight(false, false)) { "the agenda line should add height" }
        check(L.infoHeight(true, true) == L.infoHeight(true, false) + L.AGENDA_H) { "agenda and actions add up" }
        check(L.QUICK_H >= 44f) { "quick-action button below 44 dp" }
        check(L.liveHeight(true) > L.liveHeight(false)) { "progress strip should be taller" }
        check(L.inboxHeight(0) == 0f && L.inboxHeight(3) > L.inboxHeight(1)) { "inbox grows with rows" }
        check(L.eventHeight() >= L.TOP_GAP + L.EVENT_BADGE + 16f) { "event badge needs room" }
    }

    test("incoming-call buttons keep a 44 dp touch height and the card keeps padding below them") {
        check(L.CALL_BUTTON_H >= 44f) { "touch target below 44 dp" }
        val buttonsBottom = L.TOP_GAP + L.CALL_BADGE + 14f + L.CALL_BUTTON_H
        check(L.callHeight(true) - buttonsBottom >= 16f) { "no breathing room under buttons" }
    }

    test("stage margins leave room for the spring overshoot") {
        // 3% overshoot of the travel from a ~52 dp pill to a 340 dp card.
        val overshoot = (340f - 52f) * 0.03f / 2f
        check(L.STAGE_MARGIN_X >= overshoot) { "horizontal margin ${L.STAGE_MARGIN_X} < overshoot $overshoot" }
    }
}
