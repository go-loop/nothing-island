package android.view

import android.content.Context
import android.graphics.Canvas
import android.view.accessibility.AccessibilityNodeProvider

open class View(val context: Context) {
    companion object {
        const val VISIBLE = 0
        const val INVISIBLE = 4
        const val IMPORTANT_FOR_ACCESSIBILITY_YES = 1
        const val IMPORTANT_FOR_ACCESSIBILITY_NO = 2
        const val IMPORTANT_FOR_ACCESSIBILITY_AUTO = 0
        const val IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS = 4
    }
    val resources get() = context.resources
    var width = 0
    var height = 0
    var visibility = VISIBLE
    var isClickable = false
    var isFocusable = false
    var contentDescription: CharSequence? = null
    var importantForAccessibility = 0
    val isAttachedToWindow: Boolean get() = false
    open fun invalidate() {}
    fun post(r: Runnable): Boolean = true
    fun postDelayed(r: Runnable, d: Long): Boolean = true
    fun postOnAnimation(r: Runnable) {}
    fun removeCallbacks(r: Runnable): Boolean = true
    fun performHapticFeedback(k: Int): Boolean = true
    fun getLocationOnScreen(out: IntArray) { out[0] = 0; out[1] = 0 }
    fun sendAccessibilityEvent(t: Int) {}
    fun performAccessibilityAction(a: Int, b: android.os.Bundle?): Boolean = false
    open fun performClick(): Boolean = true
    open fun onTouchEvent(e: MotionEvent): Boolean = false
    protected open fun onDraw(canvas: Canvas) {}
    fun draw(canvas: Canvas) = onDraw(canvas)
    protected open fun onAttachedToWindow() {}
    protected open fun onDetachedFromWindow() {}
    protected open fun onVisibilityChanged(changedView: View, visibility: Int) {}
    open fun getAccessibilityNodeProvider(): AccessibilityNodeProvider? = null
    open fun onInitializeAccessibilityNodeInfo(info: android.view.accessibility.AccessibilityNodeInfo) {}
}
class MotionEvent {
    companion object { const val ACTION_DOWN = 0; const val ACTION_UP = 1; const val ACTION_MOVE = 2; const val ACTION_CANCEL = 3 }
    val actionMasked = 0; val x = 0f; val y = 0f
}
class VelocityTracker {
    val yVelocity = 0f
    fun addMovement(e: MotionEvent) {}
    fun computeCurrentVelocity(u: Int) {}
    fun recycle() {}
    companion object { @JvmStatic fun obtain() = VelocityTracker() }
}
class ViewConfiguration { val scaledTouchSlop = 8
    companion object { @JvmStatic fun get(c: Context) = ViewConfiguration(); @JvmStatic fun getLongPressTimeout() = 400 } }
object HapticFeedbackConstants { const val CLOCK_TICK = 4; const val LONG_PRESS = 0; const val GESTURE_START = 12; const val CONFIRM = 16 }
class Choreographer {
    interface FrameCallback { fun doFrame(frameTimeNanos: Long) }
    fun postFrameCallback(cb: FrameCallback) {}
    fun removeFrameCallback(cb: FrameCallback) {}
    companion object { @JvmStatic fun getInstance() = Choreographer() }
}
