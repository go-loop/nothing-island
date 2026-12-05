package com.nothingisland.app

import com.nothingisland.app.MiniTest.check
import com.nothingisland.app.MiniTest.test

private fun a(i: Int, id: String, label: String) = ActionCandidate(i, id, label)

internal fun featureLogicTests() {
    println("Media action matching (fixtures are synthetic: real players name theirs freely)")
    test("finds repeat by id or by label, in any casing or separator style") {
        for ((id, label) in listOf(
            "TOGGLE_REPEAT" to "", "toggleRepeatMode" to "x", "com.example.action.REPEAT" to "Mode",
            "action_7" to "Repeat", "x" to "Loop", "a" to "Repeat one", "LOOP_TRACK" to "")
        ) {
            val m = MediaActionMatcher.match(listOf(a(0, id, label)))
            check(m[MediaSlot.REPEAT] != null) { "no repeat match for id=$id label=$label" }
        }
    }
    test("finds shuffle and like, and keeps all three apart") {
        val m = MediaActionMatcher.match(listOf(
            a(0, "ADD_TO_COLLECTION", "Add to Liked Songs"), a(1, "TOGGLE_SHUFFLE", "Shuffle"), a(2, "TOGGLE_REPEAT", "Repeat")))
        check(m.keys == setOf(MediaSlot.LIKE, MediaSlot.SHUFFLE, MediaSlot.REPEAT)) { "got ${m.keys}" }
        check(m[MediaSlot.REPEAT]!!.candidate.index == 2) { "wrong action bound to repeat" }
    }
    test("does not match look-alikes, dislike or unrelated actions") {
        for ((id, label) in listOf("DISLIKE" to "Thumbs down", "x" to "Unrepeatable", "REPLAY_10" to "Replay 10s",
            "FAST_FORWARD" to "Forward", "SLEEP_TIMER" to "Sleep timer", "a" to "Don't play this", "" to "")) {
            val m = MediaActionMatcher.match(listOf(a(0, id, label)))
            check(m.isEmpty()) { "unexpected match for id=$id label=$label: ${m.keys}" }
        }
    }
    test("state is claimed only when the wording is unambiguous") {
        check(MediaActionMatcher.hintOf(a(0, "x", "Enable repeat")) == SlotHint.OFF) { "enable => currently off" }
        check(MediaActionMatcher.hintOf(a(0, "x", "Turn off repeat")) == SlotHint.ON) { "turn off => currently on" }
        check(MediaActionMatcher.hintOf(a(0, "x", "Repeat")) == SlotHint.UNKNOWN) { "bare label must stay unknown" }
        check(MediaActionMatcher.hintOf(a(0, "x", "Repeat off")) == SlotHint.UNKNOWN) { "ambiguous must stay unknown" }
    }
    test("first advertised action per slot wins; empty list is empty") {
        val m = MediaActionMatcher.match(listOf(a(0, "R1", "Repeat"), a(1, "R2", "Loop")))
        check(m[MediaSlot.REPEAT]!!.candidate.id == "R1") { "first should win" }
        check(MediaActionMatcher.match(emptyList()).isEmpty()) { "empty in, empty out" }
    }

    println("Headphone battery parsing")
    test("+IPHONEACCEV battery key maps 0..9 to 10..100 %") {
        check(HeadphoneParsing.batteryFromIphoneAccev("+IPHONEACCEV", listOf(1, 1, 4)) == 50) { "4 => 50" }
        check(HeadphoneParsing.batteryFromIphoneAccev("+IPHONEACCEV", listOf(1, 1, 9)) == 100) { "9 => 100" }
        check(HeadphoneParsing.batteryFromIphoneAccev("+IPHONEACCEV", listOf(1, 1, 0)) == 10) { "0 => 10" }
    }
    test("finds the battery pair among others, accepts string args and any casing") {
        check(HeadphoneParsing.batteryFromIphoneAccev("+iphoneaccev", listOf("2", "2", "0", "1", "7")) == 80) { "pair order" }
        check(HeadphoneParsing.batteryFromIphoneAccev("+IPHONEACCEV", listOf(1L, 1L, 2L)) == 30) { "longs" }
    }
    test("rejects malformed, out-of-range, missing-key and foreign commands") {
        check(HeadphoneParsing.batteryFromIphoneAccev("+IPHONEACCEV", listOf(1, 1, 12)) == null) { "range" }
        check(HeadphoneParsing.batteryFromIphoneAccev("+IPHONEACCEV", listOf(2, 1, 4)) == null) { "truncated" }
        check(HeadphoneParsing.batteryFromIphoneAccev("+IPHONEACCEV", listOf(1, 2, 1)) == null) { "dock only" }
        check(HeadphoneParsing.batteryFromIphoneAccev("+IPHONEACCEV", listOf("x")) == null) { "garbage" }
        check(HeadphoneParsing.batteryFromIphoneAccev("+XEVENT", listOf(1, 1, 4)) == null) { "foreign command" }
        check(HeadphoneParsing.batteryFromIphoneAccev(null, null) == null) { "nulls" }
        check(HeadphoneParsing.batteryFromIphoneAccev("+IPHONEACCEV", emptyList()) == null) { "empty" }
        check(HeadphoneParsing.batteryFromIphoneAccev("+IPHONEACCEV", listOf(0)) == null) { "zero pairs" }
    }
    test("Sony naming is recognised for labelling only") {
        check(HeadphoneParsing.looksLikeSony("WH-CH720N")) { "CH720N" }
        check(HeadphoneParsing.looksLikeSony("LinkBuds S")) { "LinkBuds" }
        check(!HeadphoneParsing.looksLikeSony("Galaxy Buds")) { "not sony" }
    }

    println("Sound Connect battery parsing (fixtures are synthetic)")
    test("finds a percentage, with or without a space, first valid one wins") {
        check(SonyBatteryParser.percentIn(listOf("WH-CH720N", "Battery 80%")) == 80) { "80" }
        check(SonyBatteryParser.percentIn(listOf("Battery: 65 %")) == 65) { "65 with space" }
        check(SonyBatteryParser.percentIn(listOf("L 85%  R 80%")) == 85) { "first wins" }
        check(SonyBatteryParser.percentIn(listOf("Full 100%")) == 100) { "100" }
        check(SonyBatteryParser.percentIn(listOf("0%")) == 0) { "zero is a real reading" }
    }
    test("never invents a figure from text that has none, or an impossible one") {
        check(SonyBatteryParser.percentIn(listOf("Connected", "Noise cancelling on")) == -1) { "no percent" }
        check(SonyBatteryParser.percentIn(listOf("Volume level 12")) == -1) { "bare number" }
        check(SonyBatteryParser.percentIn(listOf("Battery 150%")) == -1) { "out of range" }
        check(SonyBatteryParser.percentIn(listOf("12.5% charged")) == -1) { "decimal is not guessed at" }
        check(SonyBatteryParser.percentIn(emptyList()) == -1) { "empty" }
        check(SonyBatteryParser.percentIn(listOf("Wi-Fi 1234%")) == -1) { "too many digits" }
    }
}
