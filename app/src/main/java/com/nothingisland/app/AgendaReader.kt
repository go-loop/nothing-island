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
            // Hide events you declined, cancelled events and calendars you switched off. The extra
            // columns are standard but optional on some providers, so if the provider rejects the
            // query the plain one below still works and the line never disappears because of it.
            val filtered = CalendarContract.Instances.ALL_DAY + " = 0 AND " +
                "(" + CalendarContract.Instances.VISIBLE + " IS NULL OR " + CalendarContract.Instances.VISIBLE + " = 1) AND " +
                "(" + CalendarContract.Instances.STATUS + " IS NULL OR " +
                CalendarContract.Instances.STATUS + " != " + CalendarContract.Events.STATUS_CANCELED + ") AND " +
                "(" + CalendarContract.Instances.SELF_ATTENDEE_STATUS + " IS NULL OR " +
                CalendarContract.Instances.SELF_ATTENDEE_STATUS + " != " + CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED + ")"
            val plain = CalendarContract.Instances.ALL_DAY + " = 0"
            if (!query(context, range.build(), projection, filtered, events)) {
                events.clear()
                query(context, range.build(), projection, plain, events)
            }
        } catch (ignored: SecurityException) {
            return null
        }
        return IslandAgenda.pick(events, nowMs)
    }

    /** Runs one query. Returns false if the provider rejected it, so the caller can try a simpler one. */
    private fun query(
        context: Context,
        uri: android.net.Uri,
        projection: Array<String>,
        selection: String,
        out: MutableList<AgendaInfo>
    ): Boolean {
        return try {
            context.contentResolver.query(
                uri,
                projection,
                selection,
                null,
                CalendarContract.Instances.BEGIN + " ASC"
            )?.use { cursor ->
                while (cursor.moveToNext() && out.size < 8) {
                    out.add(AgendaInfo(cursor.getString(0).orEmpty(), cursor.getLong(1), cursor.getLong(2)))
                }
            }
            true
        } catch (ignored: SecurityException) {
            throw ignored
        } catch (ignored: RuntimeException) {
            false
        }
    }
}
