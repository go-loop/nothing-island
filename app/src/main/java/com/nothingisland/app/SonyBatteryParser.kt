package com.nothingisland.app

/**
 * Finds a battery percentage in the text of a headphone app's notification.
 *
 * Deliberately strict: a number counts only when it is directly followed by a percent sign and
 * lies between 0 and 100. Sony's app is the intended source, but this never claims to know its
 * wording, which is why the diagnostics panel shows the raw text next to the result.
 */
internal object SonyBatteryParser {
    private val PERCENT = Regex("(?<![\\d.])(\\d{1,3})\\s?%")

    /** The first valid percentage across the notification's text fields, or -1. */
    fun percentIn(texts: List<String>): Int {
        for (text in texts) {
            for (match in PERCENT.findAll(text)) {
                val value = match.groupValues[1].toInt()
                if (value in 0..100) return value
            }
        }
        return -1
    }
}
