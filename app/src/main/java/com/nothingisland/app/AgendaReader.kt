package com.nothingisland.app

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract

/**
 * Reads the next calendar event from the phone's own calendar provider. Read-only, on this device,
 * and the result is only ever held in memory by the service.
 */
internal object AgendaReader {
    fun hasPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    fun next(context: Context, nowMs: Long): AgendaInfo? {
        if (!hasPermission(context)) return null
        val range = CalendarContract.Instances.CONTENT_URI.buildUpon()
        ContentUris.appendId(range, nowMs)
        ContentUris.appendId(range, nowMs + IslandAgenda.HORIZON_MS)
        val projection = arrayOf(
            CalendarContract.Instances.TITLE,
            CalendarContract.Instances.BEGIN,
            CalendarContract.Instances.END
        )
        val events = ArrayList<AgendaInfo>()
        try {
            context.contentResolver.query(
                range.build(),
                projection,
                CalendarContract.Instances.ALL_DAY + " = 0",
                null,
                CalendarContract.Instances.BEGIN + " ASC"
            )?.use { cursor ->
                while (cursor.moveToNext() && events.size < 8) {
                    events.add(AgendaInfo(cursor.getString(0).orEmpty(), cursor.getLong(1), cursor.getLong(2)))
                }
            }
        } catch (ignored: SecurityException) {
            return null
        } catch (ignored: RuntimeException) {
            return null
        }
        return IslandAgenda.pick(events, nowMs)
    }
}
