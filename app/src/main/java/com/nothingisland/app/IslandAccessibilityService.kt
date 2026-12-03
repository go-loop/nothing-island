package com.nothingisland.app

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.view.accessibility.AccessibilityEvent

/**
 * Optional "cover the status bar" mode. Android draws the status bar above every normal
 * overlay, so a normal overlay can neither hide the status icons nor receive touches in that
 * strip. An accessibility service may add a window above the status bar, which fixes both.
 *
 * This service is used for that single purpose. It declares no event types, cannot read window
 * content, does not touch any other app and never reacts to events: [onAccessibilityEvent] is
 * empty on purpose. The island's service asks it for a window manager and nothing else.
 */
class IslandAccessibilityService : AccessibilityService() {

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        IslandBus.notifyCoverChanged()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Intentionally empty: this service does not observe anything.
    }

    override fun onInterrupt() {
        // Nothing to interrupt.
    }

    override fun onUnbind(intent: Intent?): Boolean {
        instance = null
        IslandBus.notifyCoverChanged()
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        IslandBus.notifyCoverChanged()
        super.onDestroy()
    }

    companion object {
        /** Set only while Android has this service switched on. */
        @Volatile
        var instance: IslandAccessibilityService? = null
            private set
    }
}
