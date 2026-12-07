package com.nothingisland.app

/**
 * The island's two looks.
 *
 * [DOT] is the Nothing look and the default: a dot-matrix clock, rings and bars made of dots,
 * monospaced capitals, one red signal, a hairline edge and a faint dot grid. [CLEAN] is the quieter
 * alternative: pure black that melts into the camera, the system font, smooth rings and bars.
 */
enum class IslandStyle(val id: String) {
    DOT("dot"),
    CLEAN("clean");

    companion object {
        /** Reads the stored id. Anything unknown (including nothing at all) is the Nothing dot look. */
        fun fromId(id: String?): IslandStyle = values().firstOrNull { it.id == id } ?: DOT
    }
}

/** A named accent colour offered in the app. */
internal class AccentPreset(val name: String, val color: Int)

/**
 * Everything about how the island can be customised that does not need Android: the presets,
 * the limits of each slider and the clamping rules. Pure Kotlin, so the JVM tests cover it.
 */
internal object IslandAppearance {
    /** Nothing's signal red. It is also the accent a fresh install starts with. */
    const val DEFAULT_ACCENT = 0xFFD71921.toInt()

    /** Low battery and Decline. Fixed, so a chosen accent can never make "danger" look harmless. */
    const val DANGER = 0xFFFF453A.toInt()

    /** Answer. Fixed for the same reason. */
    const val SUCCESS = 0xFF30D158.toInt()

    val PRESETS: List<AccentPreset> = listOf(
        AccentPreset("Signal", DEFAULT_ACCENT),
        AccentPreset("Ember", 0xFFFF6A00.toInt()),
        AccentPreset("Amber", 0xFFFFB300.toInt()),
        AccentPreset("Mint", SUCCESS),
        AccentPreset("Sky", 0xFF0A84FF.toInt()),
        AccentPreset("Violet", 0xFFBF5AF2.toInt()),
        AccentPreset("Rose", 0xFFFF375F.toInt()),
        AccentPreset("Snow", 0xFFFFFFFF.toInt())
    )

    // Width of the open card, as a percentage of the screen width.
    const val WIDTH_MIN_PERCENT = 80
    const val WIDTH_MAX_PERCENT = 96
    const val WIDTH_DEFAULT_PERCENT = 90

    // Corner radius of the open card when "match phone corners" is off, in dp.
    const val CORNER_MIN_DP = 16
    const val CORNER_MAX_DP = 56
    const val CORNER_DEFAULT_DP = 40

    // How long a manually opened card stays open when nothing touches it, in seconds.
    const val COLLAPSE_MIN_S = 3
    const val COLLAPSE_MAX_S = 20
    const val COLLAPSE_DEFAULT_S = 8

    // How long a notification card stays up, in seconds.
    const val ALERT_MIN_S = 2
    const val ALERT_MAX_S = 10
    const val ALERT_DEFAULT_S = 5

    fun clampWidthPercent(value: Int): Int = value.coerceIn(WIDTH_MIN_PERCENT, WIDTH_MAX_PERCENT)

    fun clampCornerDp(value: Int): Int = value.coerceIn(CORNER_MIN_DP, CORNER_MAX_DP)

    fun clampCollapseSeconds(value: Int): Int = value.coerceIn(COLLAPSE_MIN_S, COLLAPSE_MAX_S)

    fun clampAlertSeconds(value: Int): Int = value.coerceIn(ALERT_MIN_S, ALERT_MAX_S)

    /** Slider position (0-based) to value, for a slider whose lowest value is [min]. */
    fun fromSlider(progress: Int, min: Int, max: Int): Int = (min + progress).coerceIn(min, max)

    /** Value to slider position, so a stored value can be shown on a slider that starts at 0. */
    fun toSlider(value: Int, min: Int, max: Int): Int = value.coerceIn(min, max) - min

    /**
     * Index of the preset equal to [color] (ignoring transparency), or -1 for a colour that is
     * not one of them.
     */
    fun presetIndexOf(color: Int): Int =
        PRESETS.indexOfFirst { (it.color and 0xFFFFFF) == (color and 0xFFFFFF) }

    /**
     * A colour is only useful as an accent if it can be seen on black. Artwork colours already
     * come back bright; this is the guard for anything stored by hand or by an older version.
     */
    fun readableOnBlack(color: Int): Boolean {
        val r = (color shr 16) and 0xFF
        val g = (color shr 8) and 0xFF
        val b = color and 0xFF
        // Rec. 709 luma on a 0..255 scale; below 60 the colour all but vanishes on pure black.
        val luma = 0.2126f * r + 0.7152f * g + 0.0722f * b
        return luma >= 60f
    }
}
