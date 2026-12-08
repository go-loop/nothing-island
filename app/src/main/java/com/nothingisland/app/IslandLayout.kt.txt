package com.nothingisland.app

/**
 * Every measurement of the expanded card, in dp, in one place.
 *
 * The card sits on a 4 dp grid: 20 dp side padding, 6 dp under the camera band, blocks separated
 * by 12 / 16 dp gaps. Each card has one hero (a dot-matrix number, a cover, a ring) and
 * everything else is subordinate to it. Pure Kotlin, so the unit tests check that nothing
 * overlaps or leaves the card.
 */
internal object IslandLayout {
    const val PAD = 20f
    const val TOP_GAP = 6f
    const val BOTTOM_PAD = 16f

    /**
     * Corner radius of the open card when the phone does not report its own. On Android 12+ the
     * island asks the display for its real corner radius and uses that, so the card's corners
     * run parallel to the phone's.
     */
    const val CARD_RADIUS = 40f

    // ---- Music card ------------------------------------------------------------------------
    const val ART = 52f
    const val ART_RADIUS = 15f
    const val METER_GAP = 16f
    const val METER_H = 12f
    const val CONTROLS_GAP = 12f
    const val CONTROLS_H = 52f
    const val PLAY_RADIUS = 24f
    const val NAV_RADIUS = 20f
    const val SECONDARY_RADIUS = 17f
    const val TRANSPORT_OFFSET = 74f      // play centre to prev / next centre
    const val SECONDARY_OFFSET = 128f     // play centre to shuffle / repeat centre
    const val LEGACY_MEDIA_CONTENT = 128f // what v0.4.0 used, kept for the "taller" test

    fun mediaHeight(): Float = TOP_GAP + ART + METER_GAP + METER_H + CONTROLS_GAP + CONTROLS_H + BOTTOM_PAD
    fun mediaArtTop(): Float = TOP_GAP
    fun mediaMeterCenter(): Float = TOP_GAP + ART + METER_GAP + METER_H / 2f
    fun mediaControlsCenter(): Float = TOP_GAP + ART + METER_GAP + METER_H + CONTROLS_GAP + CONTROLS_H / 2f

    // ---- Notification card -----------------------------------------------------------------
    const val EVENT_BADGE = 44f
    fun eventHeight(): Float = 86f

    // ---- Battery hero (charging, battery events) -----------------------------------------------
    const val RING = 68f
    fun chargeHeight(): Float = 96f

    // ---- Clock card ---------------------------------------------------------------------------
    // Under the clock the home card can grow an agenda line and a row of quick actions.
    const val QUICK_H = 44f
    const val AGENDA_H = 30f
    fun infoHeight(actions: Boolean, agenda: Boolean): Float {
        if (!actions && !agenda) return 92f
        return 86f + (if (agenda) AGENDA_H else 0f) + (if (actions) QUICK_H else 0f) + BOTTOM_PAD
    }

    // ---- Call card -----------------------------------------------------------------------------
    const val CALL_BADGE = 52f
    const val CALL_BUTTON_H = 48f
    fun callHeight(buttons: Boolean): Float =
        if (buttons) TOP_GAP + CALL_BADGE + 14f + CALL_BUTTON_H + BOTTOM_PAD else TOP_GAP + CALL_BADGE + 18f

    // ---- Strips under the main card ---------------------------------------------------------
    /** Centre line of the badge row in a strip, measured from the strip's top edge. */
    const val STRIP_CENTER = 32f
    fun liveHeight(progress: Boolean): Float = if (progress) 86f else 64f
    const val HEADPHONE_H = 84f
    const val INBOX_HEADER = 34f
    const val INBOX_ROW = 58f
    fun inboxHeight(rows: Int): Float = if (rows <= 0) 0f else INBOX_HEADER + rows * INBOX_ROW + 10f

    // ---- Window ------------------------------------------------------------------------------
    /** Transparent slack around the card so the spring's overshoot is not clipped. */
    const val STAGE_MARGIN_X = 14
    const val STAGE_MARGIN_BOTTOM = 14
}
