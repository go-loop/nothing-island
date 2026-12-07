package com.nothingisland.app

import com.nothingisland.app.MiniTest.check
import com.nothingisland.app.MiniTest.test

internal fun agendaTests() {
    println("Agenda")
    val minute = 60_000L
    val hour = 60 * minute
    val now = 1_000_000_000L
    fun event(startIn: Long, lasts: Long = hour) = AgendaInfo("x", now + startIn, now + startIn + lasts)

    test("relative time rounds up and reads naturally") {
        check(IslandAgenda.relative(event(0), now) == "NOW") { "starting now" }
        check(IslandAgenda.relative(event(-10 * minute), now) == "NOW") { "already running" }
        check(IslandAgenda.relative(event(1), now) == "IN 1M") { "one millisecond away is not 0 minutes" }
        check(IslandAgenda.relative(event(5 * minute), now) == "IN 5M") { "five minutes" }
        check(IslandAgenda.relative(event(59 * minute + 1), now) == "IN 1H") { "just over 59 minutes rounds to an hour" }
        check(IslandAgenda.relative(event(2 * hour), now) == "IN 2H") { "whole hours" }
        check(IslandAgenda.relative(event(80 * minute), now) == "IN 1H 20M") { "hours and minutes" }
    }

    test("an event is relevant while it runs or inside the horizon") {
        check(IslandAgenda.isRelevant(event(-10 * minute), now)) { "running" }
        check(IslandAgenda.isRelevant(event(11 * hour), now)) { "within 12 hours" }
        check(!IslandAgenda.isRelevant(event(13 * hour), now)) { "too far away" }
        check(!IslandAgenda.isRelevant(event(-2 * hour, hour), now)) { "already over" }
    }

    test("pick returns the first relevant event and ignores finished ones") {
        val over = event(-3 * hour, hour)
        val soon = event(30 * minute)
        val later = event(4 * hour)
        check(IslandAgenda.pick(listOf(over, soon, later), now) == soon) { "skips the finished one" }
        check(IslandAgenda.pick(listOf(over), now) == null) { "nothing left" }
        check(IslandAgenda.pick(emptyList(), now) == null) { "empty" }
    }

    test("the refresh interval is shorter than the horizon, so the line is never badly stale") {
        check(IslandAgenda.REFRESH_MS < IslandAgenda.HORIZON_MS) { "refresh vs horizon" }
        check(IslandAgenda.REFRESH_MS <= 10 * minute) { "no more than ten minutes stale" }
    }
}
