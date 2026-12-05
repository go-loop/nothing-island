package com.nothingisland.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Settings

/**
 * Optional "start when the phone boots". Does nothing unless the user switched it on and the
 * overlay permission is still granted. Uses the same explicit START command as the app does.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Intent.ACTION_BOOT_COMPLETED) return
        val prefs = context.getSharedPreferences(IslandConstants.PREFS_NAME, Context.MODE_PRIVATE)
        if (!prefs.getBoolean(IslandConstants.KEY_START_ON_BOOT, false)) return
        if (!Settings.canDrawOverlays(context)) return
        try {
            context.startForegroundService(
                Intent(context, IslandService::class.java).setAction(IslandService.ACTION_START)
            )
        } catch (ignored: RuntimeException) {
            // Android refused a background start; the user can start the island from the app.
        }
    }
}
