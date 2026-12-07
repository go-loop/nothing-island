package com.nothingisland.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import java.awt.Color
import java.awt.GradientPaint
import java.awt.RenderingHints
import java.io.File
import javax.imageio.ImageIO

/**
 * Renders the island's real drawing code (the same IslandPillView.onDraw that ships) to PNGs on a
 * laptop, through a Java2D stand-in for android.graphics. Fonts are the nearest installed
 * equivalents, so spacing is representative, not pixel-identical to a phone.
 *
 *   usage: Preview <outDir> [scenario...]
 */
private const val DENSITY = 2.8f

private fun art(seed: Int): Bitmap {
    val bmp = Bitmap.createBitmap(160, 160, Bitmap.Config.ARGB_8888)
    val g = bmp.image.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    val c1 = Color.getHSBColor((seed * 0.17f) % 1f, 0.75f, 0.85f)
    val c2 = Color.getHSBColor(((seed * 0.17f) + 0.12f) % 1f, 0.9f, 0.35f)
    g.paint = GradientPaint(0f, 0f, c1, 160f, 160f, c2)
    g.fillRect(0, 0, 160, 160)
    g.color = Color(255, 255, 255, 70); g.fillOval(30, 30, 100, 100)
    g.color = Color(0, 0, 0, 90); g.fillOval(60, 60, 40, 40)
    return bmp
}

private fun glyph(): Bitmap {   // a white one-colour app glyph, like a notification small icon
    val bmp = Bitmap.createBitmap(48, 48, Bitmap.Config.ARGB_8888)
    val g = bmp.image.createGraphics()
    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON)
    g.color = Color.WHITE; g.fillRoundRect(8, 10, 32, 24, 8, 8); g.fillPolygon(intArrayOf(14, 14, 24), intArrayOf(32, 42, 32), 3)
    return bmp
}

private fun media(playing: Boolean = true, slots: List<MediaSlotInfo> = emptyList(), long: Boolean = false) = MediaInfo(
    title = if (long) "Blinding Lights (Extended Club Mix) [Remastered 2024]" else "Blinding Lights",
    artist = if (long) "The Weeknd, Daft Punk, Calvin Harris & friends" else "The Weeknd",
    playing = playing, positionMs = 83_000, durationMs = 200_000,
    updatedAtMs = android.os.SystemClock.elapsedRealtime(), speed = 1f, appName = "Spotify",
    art = art(3), canSeek = true, packageName = "com.spotify.music", slots = slots
)

private val SLOTS = listOf(
    MediaSlotInfo(MediaSlot.SHUFFLE, "x", "Shuffle", SlotHint.OFF, null, true),
    MediaSlotInfo(MediaSlot.REPEAT, "y", "Repeat", SlotHint.ON, null, true)
)

private class Scenario(val name: String, val cover: Boolean = true, val build: (IslandPillView) -> Unit)

private fun ev(kind: IslandKind, app: String, title: String, body: String) =
    IslandEvent(kind, app, title, body, icon = glyph())

private val hist = listOf(
    ev(IslandKind.NOTIFICATION, "Messages", "Aarav", "Are we still on for tonight? I booked the table"),
    ev(IslandKind.NOTIFICATION, "Gmail", "GitHub", "[nothing-island] Run failed: build-apk"),
    ev(IslandKind.NOTIFICATION, "Slack", "#design", "Maya: updated the glyph spec, take a look")
)

private val scenarios = listOf(
    Scenario("01-idle") { it.setIslandState(null, null, null, 72, false) },
    Scenario("02-music") { it.setIslandState(null, media(), null, 72, false) },
    Scenario("03-music-loop") { it.setIslandState(null, media(slots = SLOTS), null, 72, false) },
    Scenario("04-music-long") { it.setIslandState(null, media(long = true, slots = SLOTS), null, 72, false) },
    Scenario("05-charging") { it.setIslandState(null, null, null, 82, true, chargeRemainingMs = 42 * 60_000L) },
    Scenario("06-charging-low") { it.setIslandState(null, null, null, 9, true) },
    Scenario("07-notification") { it.setIslandState(ev(IslandKind.NOTIFICATION, "Messages", "Aarav", "Are we still on for tonight? I booked the table"), null, null, 72, false) },
    Scenario("08-low-battery") { it.setIslandState(ev(IslandKind.LOW_BATTERY, "BATTERY", "Battery low", "15% remaining"), null, null, 15, false) },
    Scenario("09-call-incoming") { it.setIslandState(null, null, CallInfo("k", CallState.INCOMING, "Maya Chen", "Phone", 0, android.app.PendingIntent(), android.app.PendingIntent(), null, android.app.PendingIntent()), 72, false) },
    Scenario("10-ready-history") { it.setIslandState(null, null, null, 72, false, history = hist) },
    Scenario("11-music-history") { it.setIslandState(null, media(slots = SLOTS), null, 72, false, history = hist) },
    Scenario("12-headphones") { it.setIslandState(ev(IslandKind.HEADPHONES, "HEADPHONES", "WH-CH720N", "Connected  ·  80% battery"), null, null, 72, false) },
    Scenario("13-music-headphones") {
        it.setIslandState(null, media(slots = SLOTS), null, 72, false, headphones = HeadphoneInfo("WH-CH720N", 80, null, "SOUND CONNECT"))
    },
    Scenario("14-timer") {
        it.setIslandState(null, null, null, 72, false, live = LiveInfo("t", LiveKind.TIMER, "Clock", "Pasta", "Timer", System.currentTimeMillis() + 252_000, true, icon = glyph()))
    },
    Scenario("16-ringer-silent") { it.setIslandState(IslandEvent(IslandKind.RINGER, "RINGER", "Silent", "Ringer and alerts are off", glyph = EventGlyph.BELL_OFF), null, null, 72, false) },
    Scenario("17-ringer-vibrate") { it.setIslandState(IslandEvent(IslandKind.RINGER, "RINGER", "Vibrate", "Ringer off, vibration on", glyph = EventGlyph.VIBRATE), null, null, 72, false) },
    Scenario("18-ringer-on") { it.setIslandState(IslandEvent(IslandKind.RINGER, "RINGER", "Ringer on", "Calls and alerts will ring", glyph = EventGlyph.BELL), null, null, 72, false) },
    Scenario("19-focus") { it.setIslandState(IslandEvent(IslandKind.FOCUS, "FOCUS", "Do Not Disturb", "Priority interruptions only", glyph = EventGlyph.MOON), null, null, 72, false) },
    Scenario("20-live-update") {
        it.setIslandState(null, null, null, 72, false, live = LiveInfo("u", LiveKind.STATUS, "Uber", "Arriving in 3 min", "Maya  ·  Toyota Prius", shortText = "3 min", icon = glyph(), promoted = true))
    },
    Scenario("21-music-ringer-wings") { it.setIslandState(null, media(slots = SLOTS), null, 72, false, history = hist.take(2), headphones = HeadphoneInfo("WH-CH720N", 80, android.app.PendingIntent(), "SOUND CONNECT", "SOUND CONNECT")) },
    Scenario("15-collapsed-music", cover = true) { it.setIslandState(null, media(), null, 72, false) },
    Scenario("22-collapsed-call", cover = true) { it.setIslandState(null, null, CallInfo("k", CallState.ONGOING, "Maya Chen", "Phone", System.currentTimeMillis() - 83_000, null, null, android.app.PendingIntent(), null), 72, false) },
    Scenario("23-collapsed-charging", cover = true) { it.setIslandState(null, null, null, 82, true) },
    Scenario("24-collapsed-timer", cover = true) { it.setIslandState(null, null, null, 72, false, live = LiveInfo("t", LiveKind.TIMER, "Clock", "Pasta", "Timer", System.currentTimeMillis() + 252_000, true, icon = glyph())) },
    Scenario("25-collapsed-update", cover = true) { it.setIslandState(null, null, null, 72, false, live = LiveInfo("u", LiveKind.STATUS, "Uber", "x", "y", shortText = "3 min", icon = glyph(), promoted = true)) }
)

/** Steps the real springs through CLEAR and reports what the card does, frame by frame. */
private fun clearSequence(outDir: File): Boolean {
    val ctx = Context(); ctx.resources.displayMetrics.density = DENSITY
    val view = IslandPillView(ctx, PillRole.STAGE)
    view.style = IslandStyle.DOT
    view.setCoverMode(true); view.setGeometry(52f, 36f); view.setStatusBarHeight(0f); view.cardCornerDp = 44f
    view.setIslandState(null, media(slots = SLOTS), null, 72, false, history = hist)
    view.animateTo(true)
    view.reduceMotion = false
    view.width = (view.stageWidthDp() * DENSITY).toInt(); view.height = (view.stageHeightDp() * DENSITY).toInt()
    repeat(120) { view.debugStep(1f / 60f) }          // let the card finish opening first
    check(view.expandProgress > 0.99f) { "card did not finish opening (${view.expandProgress})" }
    val startH = view.debugShownHeightDp()
    view.setIslandState(null, media(slots = SLOTS), null, 72, false, history = emptyList())   // CLEAR
    val frames = ArrayList<Triple<Float, Float, Float>>()   // time, height, swap
    var t = 0f
    val shots = listOf(0f, 0.08f, 0.16f, 0.26f, 0.4f, 0.8f)
    val shotImgs = ArrayList<Bitmap>()
    var next = 0
    while (t <= 1.3f) {
        if (next < shots.size && t >= shots[next] - 1e-4f) {
            val layer = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
            view.draw(Canvas(layer)); shotImgs.add(layer); next++
        }
        frames.add(Triple(t, view.debugShownHeightDp(), view.debugSwap()))
        view.debugStep(1f / 60f); t += 1f / 60f
    }
    val endH = view.debugShownHeightDp()
    var worstJump = 0f; var rises = 0; var minSwap = 1f; var movingFrames = 0
    for (i in 1 until frames.size) {
        if (kotlin.math.abs(frames[i].second - frames[i - 1].second) > 0.05f) movingFrames++
        worstJump = maxOf(worstJump, kotlin.math.abs(frames[i].second - frames[i - 1].second))
        if (frames[i].second > frames[i - 1].second + 0.01f) rises++
        minSwap = minOf(minSwap, frames[i].third)
    }
    println("clear: card ${"%.1f".format(startH)}dp -> ${"%.1f".format(endH)}dp, biggest single-frame change ${"%.1f".format(worstJump)}dp over $movingFrames animated frames, frames where it grew: $rises, lowest whole-card fade value: ${"%.2f".format(minSwap)}")
    // filmstrip
    val w = shotImgs[0].width / 2; val h = shotImgs[0].height / 2
    val strip = Bitmap.createBitmap(w * shotImgs.size + 8 * (shotImgs.size - 1), h, Bitmap.Config.ARGB_8888)
    val g = strip.image.createGraphics(); g.color = Color(0x20, 0x24, 0x30); g.fillRect(0, 0, strip.width, strip.height)
    shotImgs.forEachIndexed { i, b -> g.drawImage(b.image, i * (w + 8), 0, w, h, null) }
    ImageIO.write(strip.image, "png", File(outDir, "clear-filmstrip.png"))
    // pass: shrinks monotonically, never fades the whole card, no single frame lurches
    val expectedEnd = view.expandedHeightDp().toFloat()
    println("clear: settled at ${"%.1f".format(endH)}dp, expected ${"%.1f".format(expectedEnd)}dp")
    return kotlin.math.abs(endH - expectedEnd) < 1f && endH < startH - 100f && rises == 0 && minSwap > 0.99f && worstJump < 22f && movingFrames >= 25
}

fun main(args: Array<String>) {
    if (args.firstOrNull() == "clear") {
        val ok = clearSequence(File(args.getOrElse(1) { "/tmp/preview" }).also { it.mkdirs() })
        println(if (ok) "CLEAR ANIMATION OK" else "CLEAR ANIMATION FAILED")
        kotlin.system.exitProcess(if (ok) 0 else 1)
    }
    val outDir = File(args.getOrElse(0) { "/tmp/preview" }).also { it.mkdirs() }
    val only = args.drop(1).toSet()
    for (s in scenarios) {
        if (only.isNotEmpty() && s.name !in only && only.none { s.name.startsWith(it) }) continue
        val ctx = Context()
        ctx.resources.displayMetrics.density = DENSITY
        val view = IslandPillView(ctx, PillRole.STAGE)
        view.style = if (System.getProperty("preview.style") == "clean") IslandStyle.CLEAN else IslandStyle.DOT
        view.reduceMotion = true
        view.setCoverMode(s.cover)
        view.setGeometry(52f, 36f)
        view.setStatusBarHeight(if (s.cover) 0f else 28f)
        view.cardCornerDp = 44f   // what a phone reports through Display.getRoundedCorner
        s.build(view)
        val collapsed = s.name.contains("collapsed")
        view.animateTo(!collapsed)
        if (collapsed) view.snapWings(view.wingTargetDp())
        view.width = (view.stageWidthDp() * DENSITY).toInt()
        view.height = (view.stageHeightDp() * DENSITY).toInt()

        val screenW = ctx.resources.displayMetrics.widthPixels
        val screenH = view.height + (40 * DENSITY).toInt()
        val img = Bitmap.createBitmap(screenW, screenH, Bitmap.Config.ARGB_8888)
        val g = img.image.createGraphics()
        g.paint = GradientPaint(0f, 0f, Color(0x2b3a52), 0f, screenH.toFloat(), Color(0x6a5a78))
        g.fillRect(0, 0, screenW, screenH)
        // a hint of app content under the island, to judge the edge against something busy
        g.color = Color(255, 255, 255, 36)
        for (i in 0 until 6) g.fillRoundRect(40, 160 + i * 150, screenW - 80, 110, 40, 40)
        val layer = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(layer))
        g.drawImage(layer.image, (screenW - view.width) / 2, 0, null)
        g.dispose()
        val suffix = if (view.style == IslandStyle.CLEAN) "-clean" else ""
        ImageIO.write(img.image, "png", File(outDir, s.name + suffix + ".png"))
        println("rendered ${s.name}  (${view.width}x${view.height}px, card ${view.expandedHeightDp()}dp)")
    }
}
