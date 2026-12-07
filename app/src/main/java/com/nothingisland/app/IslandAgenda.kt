package com.nothingisland.app

/** The next calendar event. It is kept in memory only and is never written anywhere. */
data class AgendaInfo(val title: String, val startMs: Long, val endMs: Long)

/** What the home card shows about the calendar. Pure Kotlin, so the JVM tests cover it. */
internal object IslandAgenda {
    /** Events further away than this are not worth a line on the card. */
    const val HORIZON_MS = 12L * 60L * 60L * 1000L

    /** The service looks again this often while it runs, and whenever the card opens. */
    const val REFRESH_MS = 5L * 60L * 1000L

    /** Still running, or starting within the horizon. */
    fun isRelevant(info: AgendaInfo, nowMs: Long): Boolean =
        info.endMs > nowMs && info.startMs - nowMs <= HORIZON_MS

    /** "NOW", "IN 5M", "IN 2H", "IN 1H 20M". Rounds up, so it never reads "IN 0M". */
    fun relative(info: AgendaInfo, nowMs: Long): String {
        val untilMs = info.startMs - nowMs
        if (untilMs <= 0L) return "NOW"
        val minutes = (untilMs + 59_999L) / 60_000L
        return when {
            minutes < 60L -> "IN " + minutes + "M"
            minutes % 60L == 0L -> "IN " + (minutes / 60L) + "H"
            else -> "IN " + (minutes / 60L) + "H " + (minutes % 60L) + "M"
        }
    }

    /** The first relevant event of [events], which must be sorted by start time. */
    fun pick(events: List<AgendaInfo>, nowMs: Long): AgendaInfo? = events.firstOrNull { isRelevant(it, nowMs) }
}
