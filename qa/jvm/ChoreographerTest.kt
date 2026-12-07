package com.nothingisland.app

import com.nothingisland.app.MiniTest.check
import com.nothingisland.app.MiniTest.test
import java.util.Random

/**
 * A fake window system that checks the choreographer's rules on every call it receives.
 * Frames are delivered by the test (step()), so any interleaving of events can be produced.
 */
private class FakeWindows : StagePort {
    var restUp = true
    var restDrawn = true
    var restW = 64
    var restH = 40
    var stageUp = false
    var stageDrawn = false
    var stageW = 380
    var stageH = 120
    var stageTouch = false
    var motionTarget = false
    var motionRunning = false
    var tweenRunning = false
    val violations = ArrayList<String>()
    val log = ArrayList<String>()
    lateinit var c: StageChoreographer

    private fun note(s: String) { log.add(s) }
    private fun fail(s: String) { violations.add(s + "  [log tail: " + log.takeLast(4) + "]") }
    private fun pillOnScreen() { if (!restUp && !stageUp) fail("no window visible: the pill vanished") }

    override fun setStageVisible(visible: Boolean) {
        note("stage visible=$visible")
        if (!visible && !(restUp && restDrawn)) fail("stage hidden before the rest pill had drawn")
        stageUp = visible
        stageDrawn = false
        if (!visible) { stageTouch = false }
        pillOnScreen()
    }
    override fun setStageTouchable(touchable: Boolean) { note("stage touchable=$touchable"); stageTouch = touchable }
    override fun resizeStage(widthDp: Int, heightDp: Int) {
        note("stage resize ${widthDp}x$heightDp")
        if (stageUp) {
            if (widthDp != stageW) fail("visible stage changed width $stageW -> $widthDp")
            if (heightDp < stageH) fail("visible stage shrank $stageH -> $heightDp")
        }
        stageW = widthDp; stageH = heightDp
    }
    override fun setRestVisible(visible: Boolean) {
        note("rest visible=$visible")
        if (!visible && !(stageUp && stageDrawn)) fail("rest hidden before the stage had drawn")
        restUp = visible
        restDrawn = false
        pillOnScreen()
    }
    override fun resizeRest(widthDp: Int, heightDp: Int) {
        note("rest resize ${widthDp}x$heightDp")
        if (restUp && widthDp != restW) fail("visible rest window changed width $restW -> $widthDp")
        restW = widthDp; restH = heightDp
    }
    override fun startMotion(expanded: Boolean, velocity: Float) {
        note("motion -> $expanded")
        if (!(stageUp && stageDrawn)) fail("motion started before the stage had drawn a frame")
        motionTarget = expanded; motionRunning = true
    }
    var stageWingsSnapped = 0
    override fun snapStageWings() { note("snap stage wings"); stageWingsSnapped++ }
    override fun startWingTween() {
        note("wing tween")
        if (!(stageUp && stageDrawn)) fail("wing tween without a drawn stage")
        tweenRunning = true
    }

    /** Delivers one pending frame/settle event. Returns false when nothing was pending. */
    fun step(): Boolean {
        if (stageUp && !stageDrawn) { stageDrawn = true; c.onStageDrawn(); return true }
        if (restUp && !restDrawn) { restDrawn = true; c.onRestDrawn(); return true }
        if (motionRunning) { motionRunning = false; c.onMotionSettled(motionTarget); return true }
        if (tweenRunning) { tweenRunning = false; c.onWingTweenSettled(); return true }
        return false
    }
    fun settle() { var guard = 0; while (step()) { check(++guard < 200) { "did not settle" } } }
}

private fun rig(): Pair<FakeWindows, StageChoreographer> {
    val w = FakeWindows()
    val c = StageChoreographer(w)
    w.c = c
    c.initialise(64, 40, 380, 120)
    return w to c
}

private fun assertClean(w: FakeWindows) {
    check(w.violations.isEmpty()) { w.violations.first() }
}

internal fun choreographerTests() {
    println("Window choreography (the collapse-jump fix)")

    test("expand then collapse: no visible window is ever resized horizontally") {
        val (w, c) = rig()
        c.requestStageSize(380, 190)
        c.setExpanded(true); w.settle()
        check(w.stageUp && w.stageTouch && w.motionTarget) { "should be open and touchable" }
        check(w.restUp) { "rest pill stays visible underneath" }
        c.setExpanded(false); w.settle()
        check(!w.stageUp && w.restUp && w.restDrawn) { "should end collapsed with the rest pill showing" }
        assertClean(w)
    }

    test("collapse never touches window sizes at all (the original bug resized here)") {
        val (w, c) = rig()
        c.setExpanded(true); w.settle()
        val before = w.log.size
        c.setExpanded(false); w.settle()
        val after = w.log.drop(before)
        check(after.none { it.contains("resize") }) { "collapse resized a window: $after" }
        assertClean(w)
    }

    test("spring only starts after the stage has drawn its first frame") {
        val (w, c) = rig()
        c.setExpanded(true)
        check(w.stageUp && !w.motionRunning) { "motion must wait for the first frame" }
        w.step()
        check(w.motionRunning && w.motionTarget) { "motion should start once drawn" }
        w.settle(); assertClean(w)
    }

    test("tap, then tap again before the stage is ready, ends collapsed and clean") {
        val (w, c) = rig()
        c.setExpanded(true); c.setExpanded(false); w.settle()
        check(!w.stageUp && w.restUp) { "expected collapsed" }
        assertClean(w)
    }

    test("reversing mid-motion re-aims the spring without hiding anything") {
        val (w, c) = rig()
        c.setExpanded(true); w.step(); w.step()   // stage drawn, motion running
        c.setExpanded(false)
        check(w.motionTarget == false) { "spring should now head to collapsed" }
        w.settle(); check(!w.stageUp) { "stage should be away" }
        c.setExpanded(true); w.settle(); c.setExpanded(false); w.settle()
        assertClean(w)
    }

    test("wings appearing while idle: rest window resizes hidden, behind the stage") {
        val (w, c) = rig()
        c.requestRestSize(150, 40, animate = true)
        w.settle()
        check(w.restW == 150 && w.restUp && !w.stageUp) { "rest should be resized and back" }
        check(w.log.any { it == "wing tween" }) { "wings should animate" }
        val iHide = w.log.indexOf("rest visible=false"); val iResize = w.log.indexOf("rest resize 150x40")
        check(iHide in 0 until iResize) { "must hide before resizing: ${w.log}" }
        assertClean(w)
    }

    test("wings change while the card is open or collapsing") {
        val (w, c) = rig()
        c.setExpanded(true); w.settle()
        c.requestRestSize(110, 40, animate = false); w.settle()
        check(w.stageUp && w.restW == 110) { "open card stays; rest resized underneath" }
        c.setExpanded(false)
        c.requestRestSize(64, 40, animate = true)
        w.settle()
        check(!w.stageUp && w.restW == 64 && w.restUp) { "ends collapsed at the new size" }
        assertClean(w)
    }

    test("wings change while open: stage wings are snapped to match, so the collapse ends without a pop") {
        val (w, c) = rig()
        c.setExpanded(true); w.settle()
        c.requestRestSize(110, 40, animate = false); w.settle()
        check(w.stageWingsSnapped == 1) { "stage wings were not re-synced: ${w.log}" }
        assertClean(w)
    }

    test("a wing request that reverts before it is carried out causes no handoff at all") {
        val (w, c) = rig()
        c.setExpanded(true); w.settle()
        c.requestRestSize(110, 40, animate = false)
        // Not settled yet: the pill wants its old size back.
        c.requestRestSize(64, 40, animate = false)
        val before = w.log.size
        w.settle()
        check(w.log.drop(before).none { it.startsWith("rest resize") }) { "pointless resize: ${w.log.drop(before)}" }
        assertClean(w)
    }

    test("tap after prewarm: toggling before releasing keeps the stage up (no hide/show flicker)") {
        val (w, c) = rig()
        c.prewarm(); w.settle()
        val before = w.log.size
        c.setExpanded(true)        // the click
        c.cancelPrewarm()          // the finger lifting
        w.settle()
        check(w.log.drop(before).none { it == "stage visible=false" }) { "stage was hidden: ${w.log.drop(before)}" }
        check(w.motionTarget) { "should be opening" }
        assertClean(w)
    }

    test("drag to open: stage is warmed on touch-down and stays until release") {
        val (w, c) = rig()
        c.prewarm(); w.settle()
        check(w.stageUp && w.stageDrawn && !w.stageTouch) { "warm stage must not steal touches" }
        c.endDrag(true, 900f); w.settle()
        check(w.motionTarget && w.stageTouch) { "released open" }
        assertClean(w)
    }

    test("drag that is released closed springs back and puts the stage away") {
        val (w, c) = rig()
        c.prewarm(); w.settle()
        c.endDrag(false, -300f); w.settle()
        check(!w.stageUp && w.restUp) { "back to rest" }
        check(w.log.any { it == "motion -> false" }) { "must animate back from the dragged shape" }
        assertClean(w)
    }

    test("touch-down that turns out to be a plain tap or cancel releases the stage") {
        val (w, c) = rig()
        c.prewarm(); w.settle(); c.cancelPrewarm(); w.settle()
        check(!w.stageUp) { "stage should go away" }
        assertClean(w)
    }

    test("card grows taller while open: only a top-anchored vertical grow") {
        val (w, c) = rig()
        c.requestStageSize(380, 150); c.setExpanded(true); w.settle()
        c.requestStageSize(380, 260); w.settle()
        check(w.stageH == 260) { "stage should have grown" }
        c.requestStageSize(380, 150); w.settle()
        check(w.stageH == 260) { "a visible stage must not shrink" }
        c.setExpanded(false); w.settle()
        c.requestStageSize(380, 150); c.setExpanded(true); w.settle()
        check(w.stageH == 150) { "shrinks only while hidden, then" }
        assertClean(w)
    }

    test("random fuzz: 4000 interleaved events never break a rule and always converge") {
        val rnd = Random(20261203)
        repeat(40) { run ->
            val (w, c) = rig()
            var wantExpanded = false
            var wantRest = 64
            repeat(100) {
                when (rnd.nextInt(9)) {
                    0, 1 -> { wantExpanded = !wantExpanded; c.setExpanded(wantExpanded) }
                    2 -> { wantRest = if (wantRest == 64) 150 else 64; c.requestRestSize(wantRest, 40, rnd.nextBoolean()) }
                    3 -> c.requestStageSize(380, 120 + rnd.nextInt(200))
                    4 -> c.prewarm()
                    5 -> { c.cancelPrewarm() }
                    6 -> { wantExpanded = rnd.nextBoolean(); c.endDrag(wantExpanded, rnd.nextFloat() * 2000f - 1000f) }
                    else -> repeat(rnd.nextInt(4)) { w.step() }
                }
                assertClean(w)
            }
            c.cancelPrewarm()
            w.settle()
            assertClean(w)
            check(w.stageUp == wantExpanded) { "run $run: stage visible=${w.stageUp} but expanded=$wantExpanded" }
            check(w.restUp && w.restDrawn) { "run $run: rest pill must be visible at the end" }
            check(w.restW == wantRest) { "run $run: rest width ${w.restW} should be $wantRest" }
        }
    }

    test("the old single-window sequence WOULD be flagged (documents the bug)") {
        // Original IslandService: one visible window, resized to full width before the card
        // opens and back to pill width the instant the collapse animation ended.
        var visibleWidth = 64
        val violations = ArrayList<String>()
        fun resizeVisible(newWidth: Int) {
            if (newWidth != visibleWidth) violations.add("visible window width $visibleWidth -> $newWidth")
            visibleWidth = newWidth
        }
        resizeVisible(404)  // setExpanded(true): applyWindowSize(forExpanded = true)
        resizeVisible(64)   // collapse animation onAnimationEnd: applyWindowSize(forExpanded = false)
        check(violations.size == 2) { "the checker should have flagged both resizes" }
    }
}
