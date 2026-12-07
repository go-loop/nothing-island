package android.view.accessibility

import android.view.View

class AccessibilityEvent { companion object { const val TYPE_WINDOW_CONTENT_CHANGED = 2048 } }
open class AccessibilityNodeProvider { companion object { const val HOST_VIEW_ID = -1 }
    open fun createAccessibilityNodeInfo(id: Int): AccessibilityNodeInfo? = null
    open fun performAction(id: Int, action: Int, args: android.os.Bundle?): Boolean = false }
class AccessibilityNodeInfo() {
    constructor(v: View) : this()
    constructor(v: View, id: Int) : this()
    class AccessibilityAction(val id: Int) { companion object { @JvmField val ACTION_SET_PROGRESS = AccessibilityAction(1); @JvmField val ACTION_CLICK = AccessibilityAction(2) } }
    class RangeInfo(t: Int, a: Float, b: Float, c: Float) { companion object { const val RANGE_TYPE_PERCENT = 2; @JvmStatic fun obtain(t: Int, a: Float, b: Float, c: Float) = RangeInfo(t, a, b, c) } }
    var packageName: CharSequence? = null; var className: CharSequence? = null; var contentDescription: CharSequence? = null
    var isEnabled = true; var isVisibleToUser = true; var isClickable = false; var isFocusable = false
    var isCheckable = false; var isChecked = false; var rangeInfo: RangeInfo? = null
    fun setParent(v: View) {}; fun addChild(v: View, id: Int) {}
    fun setBoundsInParent(r: android.graphics.Rect) {}; fun setBoundsInScreen(r: android.graphics.Rect) {}
    fun addAction(a: AccessibilityAction) {}
    companion object { const val ACTION_CLICK = 16; const val ACTION_ARGUMENT_PROGRESS_VALUE = "p"
        @JvmStatic fun obtain(v: View) = AccessibilityNodeInfo(); @JvmStatic fun obtain(v: View, id: Int) = AccessibilityNodeInfo() }
}
