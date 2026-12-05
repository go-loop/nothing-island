package com.nothingisland.app

import android.content.Context
import android.graphics.Path
import android.provider.Settings
import android.view.Choreographer

/**
 * Drives animation from the display's own vsync (Choreographer), so a frame is advanced exactly
 * once per refresh whatever the refresh rate is. [onFrame] receives the real time since the last
 * frame and returns true while it still has something to animate; the loop stops itself the
 * moment it returns false, so an idle island costs nothing.
 */
internal class MotionLoop(private val onFrame: (dtSeconds: Float) -> Boolean) : Choreographer.FrameCallback {
    private val choreographer: Choreographer = Choreographer.getInstance()
    private var running = false
    private var lastFrameNanos = 0L

    val isRunning: Boolean
        get() = running

    fun start() {
        if (running) return
        running = true
        lastFrameNanos = 0L
        choreographer.postFrameCallback(this)
    }

    fun stop() {
        if (!running) return
        running = false
        choreographer.removeFrameCallback(this)
    }

    override fun doFrame(frameTimeNanos: Long) {
        if (!running) return
        val dt = if (lastFrameNanos == 0L) {
            // First frame of a run: assume one refresh so the spring starts moving right away.
            1f / 60f
        } else {
            ((frameTimeNanos - lastFrameNanos) / 1_000_000_000f).coerceIn(0.001f, MAX_DT)
        }
        lastFrameNanos = frameTimeNanos
        val more = onFrame(dt)
        if (more && running) {
            choreographer.postFrameCallback(this)
        } else {
            running = false
        }
    }

    private companion object {
        // A long stall (GC, a busy main thread) must not make the animation lurch ahead.
        const val MAX_DT = 0.05f
    }
}

/**
 * Builds the island's outline: a rounded rectangle whose corners are superellipses instead of
 * circular arcs. With [exponent] 2 it is an ordinary circular corner (a perfect capsule when the
 * radius is half the height); towards 2.6 the curve eases into the straight edge the way Apple's
 * "continuous" corners do, which is what makes the expanded card look machined rather than drawn.
 *
 * Writes into [path] and allocates nothing, so it can run every frame.
 */
internal object SmoothShape {
    private val points = FloatArray(SuperellipseOutline.POINT_COUNT * 2)

    fun build(
        path: Path,
        left: Float,
        top: Float,
        right: Float,
        bottom: Float,
        radius: Float,
        exponent: Float
    ) {
        path.rewind()
        if (!SuperellipseOutline.fill(points, left, top, right, bottom, radius, exponent)) {
            path.addRect(left, top, right, bottom, Path.Direction.CW)
            return
        }
        val r = SuperellipseOutline.effectiveRadius(left, top, right, bottom, radius)
        path.moveTo(left + r, top)
        var i = 0
        while (i < points.size) {
            path.lineTo(points[i], points[i + 1])
            i += 2
        }
        path.close()
    }
}

/** Honours the system "Remove animations" / animator-duration-scale = 0 accessibility setting. */
internal object IslandMotionPrefs {
    fun reduceMotion(context: Context): Boolean = try {
        Settings.Global.getFloat(
            context.contentResolver,
            Settings.Global.ANIMATOR_DURATION_SCALE,
            1f
        ) == 0f
    } catch (ignored: RuntimeException) {
        false
    }
}
