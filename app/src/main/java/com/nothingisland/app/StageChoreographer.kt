package com.nothingisland.app

/**
 * What the choreographer asks of the real window system. [IslandService] implements it with
 * WindowManager calls; the unit tests implement it with a fake that checks the rules below.
 */
internal interface StagePort {
    /** Shows or hides the stage window. After showing, the port must call [StageChoreographer.onStageDrawn]. */
    fun setStageVisible(visible: Boolean)

    fun setStageTouchable(touchable: Boolean)

    /** Only ever called with a hidden stage, or to make a visible stage taller. */
    fun resizeStage(widthDp: Int, heightDp: Int)

    /** Shows or hides the rest window. After showing, the port must call [StageChoreographer.onRestDrawn]. */
    fun setRestVisible(visible: Boolean)

    /** Only ever called while the rest window is hidden. */
    fun resizeRest(widthDp: Int, heightDp: Int)

    /** Starts (or re-aims) the stage's spring. [velocity] is in progress units per second. */
    fun startMotion(expanded: Boolean, velocity: Float)

    /** Animates the collapsed pill to its new width inside the stage. */
    fun startWingTween()

    /** Makes the stage's pill match the (just resized) rest pill instantly, when no animation is wanted. */
    fun snapStageWings()
}

/**
 * Why the island has two windows
 * ------------------------------
 * Android does not change a window's size and its pixels in one atomic step on every device.
 * For a frame or two the old picture can be shown in the new frame, anchored to the wrong edge.
 * For a window that is centred on the screen that shows up as the island jumping sideways and
 * snapping back, exactly the bug the single-window version had when it shrank its window at the
 * end of the collapse animation.
 *
 * So the island is split in two:
 *
 *  - the REST window is the small collapsed pill. It is always visible. It is the touch target.
 *  - the STAGE window is wide and temporary. Every motion (expand, collapse, drag, the wings
 *    growing) is drawn there. While it is up, it completely covers the rest pill, so whatever
 *    the rest window is doing underneath cannot be seen.
 *
 * The rules this class enforces, and that the tests check on every step:
 *
 *  1. A visible window never changes width. A window that has to change width is hidden first.
 *  2. The stage's width never changes while it is visible. It may grow taller (anchored at the
 *     top, so nothing moves); it shrinks only while hidden.
 *  3. The rest window is hidden only while the stage is visible AND has drawn a frame, so the
 *     pill is never absent from the screen.
 *  4. The stage is hidden only when the rest window is visible AND has drawn a frame again.
 *  5. A spring only starts once the stage has drawn its first frame, so the first presented
 *     frame is the pill at rest rather than a frame that has already moved on.
 *
 * Everything is one idempotent [pump] that looks at what is wanted and what is true, and takes
 * the next safe step. Events from the window system just call [pump] again.
 */
internal class StageChoreographer(private val port: StagePort) {
    // What is wanted.
    private var expanded = false
    private var dragging = false
    private var wantRestW = 0
    private var wantRestH = 0
    private var wantStageW = 0
    private var wantStageH = 0
    private var wingTweenWanted = false
    private var launchVelocity = 0f
    private var forceMotion = false

    // What is true.
    private var stageVisible = false
    private var stageReady = false
    private var restVisible = true
    private var restReady = true
    private var restW = 0
    private var restH = 0
    private var stageW = 0
    private var stageH = 0
    private var motionRunning = false
    private var motionTarget = false
    private var wingTweenRunning = false
    private var restResizePending = false
    private var released = false
    private var touchableSent: Boolean? = null

    val isStageVisible: Boolean get() = stageVisible
    val isExpanded: Boolean get() = expanded

    /** Sizes the windows start with. Call once, before anything is shown. */
    fun initialise(restWidthDp: Int, restHeightDp: Int, stageWidthDp: Int, stageHeightDp: Int) {
        restW = restWidthDp
        restH = restHeightDp
        wantRestW = restWidthDp
        wantRestH = restHeightDp
        stageW = stageWidthDp
        stageH = stageHeightDp
        wantStageW = stageWidthDp
        wantStageH = stageHeightDp
    }

    fun setExpanded(value: Boolean, velocity: Float = 0f) {
        if (released) return
        expanded = value
        launchVelocity = velocity
        pump()
    }

    /** The finger is on the rest pill and may be about to drag: get the stage ready now. */
    fun prewarm() {
        if (released) return
        dragging = true
        pump()
    }

    /** The finger came off without opening: let the stage go again. */
    fun cancelPrewarm() {
        if (released) return
        dragging = false
        pump()
    }

    /**
     * A drag was released. The stage is already showing the dragged shape, so it must be sent
     * to its destination even when that is where the choreographer already thought it was.
     */
    fun endDrag(expandedAfter: Boolean, velocity: Float) {
        if (released) return
        dragging = false
        expanded = expandedAfter
        launchVelocity = velocity
        forceMotion = true
        pump()
    }

    /** The collapsed pill has to change size (the wings appeared or went away). */
    fun requestRestSize(widthDp: Int, heightDp: Int, animate: Boolean) {
        if (released) return
        if (widthDp == restW && heightDp == restH) {
            // Nothing to do, or a request that changed its mind before it was carried out.
            wantRestW = widthDp
            wantRestH = heightDp
            if (restResizePending) {
                restResizePending = false
                wingTweenWanted = false
                pump()
            }
            return
        }
        wantRestW = widthDp
        wantRestH = heightDp
        restResizePending = true
        wingTweenWanted = animate
        pump()
    }

    /** The card needs a different size. Height only; the width is fixed for the stage's life. */
    fun requestStageSize(widthDp: Int, heightDp: Int) {
        if (released) return
        wantStageW = widthDp
        wantStageH = heightDp
        pump()
    }

    fun onStageDrawn() {
        if (released || !stageVisible) return
        stageReady = true
        pump()
    }

    fun onRestDrawn() {
        if (released || !restVisible) return
        restReady = true
        pump()
    }

    fun onMotionSettled(atExpanded: Boolean) {
        if (released) return
        if (atExpanded != motionTarget) return // a stale report from a motion that was re-aimed
        motionRunning = false
        pump()
    }

    fun onWingTweenSettled() {
        if (released) return
        wingTweenRunning = false
        pump()
    }

    fun release() {
        released = true
    }

    private fun needStage(): Boolean =
        expanded || dragging || motionRunning || wingTweenRunning || restResizePending ||
            !restVisible || !restReady

    private fun pump() {
        if (released) return

        // The stage must be up whenever anything is moving or the rest window is being changed.
        if (needStage()) {
            if (!stageVisible) {
                // Hidden, so it may change size freely, including width.
                if (stageW != wantStageW || stageH != wantStageH) {
                    stageW = wantStageW
                    stageH = wantStageH
                    port.resizeStage(stageW, stageH)
                }
                stageVisible = true
                stageReady = false
                port.setStageVisible(true)
                return
            }
            if (!stageReady) return // wait for onStageDrawn()

            // Taller content: grow at the top-anchored edge. Width is never touched while visible.
            if (wantStageH > stageH) {
                stageH = wantStageH
                port.resizeStage(stageW, stageH)
            }
        }

        // Touches go to the stage only while the card is open (or opening).
        val touchable = expanded && stageVisible
        if (touchableSent != touchable && stageVisible) {
            touchableSent = touchable
            port.setStageTouchable(touchable)
        }

        if (stageVisible && stageReady) {
            // Motion.
            if (forceMotion || (!dragging && expanded != motionTarget)) {
                forceMotion = false
                motionTarget = expanded
                motionRunning = true
                port.startMotion(expanded, launchVelocity)
                launchVelocity = 0f
            }
            if (motionRunning || dragging) return

            // Changing the rest window's size: hide it (the stage covers the spot), resize it,
            // bring it back after the stage has finished any wing animation.
            if (restResizePending) {
                if (restVisible) {
                    restVisible = false
                    restReady = false
                    port.setRestVisible(false)
                }
                restW = wantRestW
                restH = wantRestH
                restResizePending = false
                port.resizeRest(restW, restH)
                if (wingTweenWanted) {
                    wingTweenWanted = false
                    wingTweenRunning = true
                    port.startWingTween()
                    return
                }
                port.snapStageWings()
            }
            if (wingTweenRunning) return
        }

        if (!restVisible && stageVisible && stageReady && !motionRunning && !wingTweenRunning) {
            restVisible = true
            restReady = false
            port.setRestVisible(true)
            return
        }
        if (!restReady) return // wait for onRestDrawn()

        // Nothing needs the stage any more: put it away.
        if (stageVisible && !needStage()) {
            stageVisible = false
            stageReady = false
            touchableSent = null
            forceMotion = false
            port.setStageVisible(false)
        }
    }
}
