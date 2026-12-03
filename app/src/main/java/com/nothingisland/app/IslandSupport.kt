package com.nothingisland.app

import android.app.ActivityOptions
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.os.Build
import android.provider.Settings
import android.util.DisplayMetrics
import android.view.WindowInsets
import kotlin.math.roundToInt

/** The camera cut-out as Android reports it, converted to dp. */
internal data class CutoutDp(val centerY: Float, val width: Float, val height: Float)

/**
 * One place for the sizing rules, so the app screen (which measures and aligns) and the overlay
 * service (which draws) can never disagree about how big the idle pill is.
 */
internal object IslandGeometry {
    /**
     * Without cover mode the pill may only be as wide as the camera: Android draws the status
     * icons above it, so any extra width would sit under a half-hidden icon. In cover mode the
     * island is drawn above the status bar, so it can be a little wider than the camera.
     */
    fun pillWidthDp(cutoutWidthDp: Float, cover: Boolean): Float =
        if (cover) (cutoutWidthDp + 14f).coerceIn(44f, 90f) else (cutoutWidthDp + 4f).coerceIn(32f, 90f)

    fun pillHeightDp(cutoutHeightDp: Float): Float = (cutoutHeightDp + 10f).coerceIn(28f, 40f)

    /** Window top offset that puts the middle of the pill on the middle of the camera. */
    fun topOffsetDp(centerYDp: Float, pillHeightDp: Float): Int =
        (centerYDp - pillHeightDp / 2f).roundToInt().coerceIn(0, IslandConstants.MAX_TOP_OFFSET_DP)

    /** Reads the top cut-out from insets of a full-screen window. Null when there is none. */
    fun measure(insets: WindowInsets?, metrics: DisplayMetrics): CutoutDp? {
        if (Build.VERSION.SDK_INT < 28 || insets == null) return null
        val cutout = insets.displayCutout ?: return null
        val rect = cutout.boundingRects
            .filter { it.top < metrics.heightPixels / 4 && it.width() < metrics.widthPixels / 2 }
            .minByOrNull { it.top } ?: return null
        val density = metrics.density
        return CutoutDp(
            centerY = (rect.top + rect.bottom) / 2f / density,
            width = rect.width() / density,
            height = rect.height() / density
        )
    }
}

internal object IslandLaunch {
    /**
     * Sends a PendingIntent that another app attached to its own notification (open it, answer,
     * decline, hang up). Returns false when the intent is missing or the other app cancelled it.
     */
    @Suppress("DEPRECATION")
    fun fire(context: Context, intent: PendingIntent?): Boolean {
        if (intent == null) return false
        return try {
            if (Build.VERSION.SDK_INT >= 34) {
                // The user just tapped our visible overlay, so allow the target to open its screen.
                val options = ActivityOptions.makeBasic()
                options.setPendingIntentBackgroundActivityStartMode(
                    ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                )
                intent.send(context, 0, null, null, null, null, options.toBundle())
            } else {
                intent.send()
            }
            true
        } catch (ignored: PendingIntent.CanceledException) {
            false
        } catch (ignored: RuntimeException) {
            false
        }
    }

    fun hasNotificationAccess(context: Context): Boolean {
        val component = ComponentName(context, IslandNotificationListener::class.java)
        if (Build.VERSION.SDK_INT >= 27) {
            val manager = context.getSystemService(NotificationManager::class.java)
            if (manager != null) return manager.isNotificationListenerAccessGranted(component)
        }
        val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
            ?: return false
        val flattened = component.flattenToString()
        return enabled.split(':').any { it.equals(flattened, ignoreCase = true) }
    }
}
