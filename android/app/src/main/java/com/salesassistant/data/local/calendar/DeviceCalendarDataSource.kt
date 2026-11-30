package com.salesassistant.data.local.calendar

import android.Manifest
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import androidx.core.content.ContextCompat
import com.salesassistant.core.common.AppLog
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class DeviceCalendar(val id: Long, val displayName: String, val accountName: String, val isGoogle: Boolean)

/**
 * Writes follow-ups into a calendar that already syncs on the device (e.g. the user's Google
 * calendar), via CalendarContract. This avoids a server-side Google OAuth integration for v1.
 */
interface CalendarDataSource {
    fun hasPermission(): Boolean
    suspend fun calendars(): List<DeviceCalendar>
    suspend fun upsertEvent(calendarId: Long, eventId: Long?, title: String, description: String, startMillis: Long, endMillis: Long, allDay: Boolean, zoneId: String): Long?
    suspend fun deleteEvent(eventId: Long): Boolean
}

@Singleton
class AndroidCalendarDataSource @Inject constructor(
    @ApplicationContext private val context: Context,
) : CalendarDataSource {
    override fun hasPermission(): Boolean =
        ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_CALENDAR) == PackageManager.PERMISSION_GRANTED &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED

    override suspend fun calendars(): List<DeviceCalendar> = withContext(Dispatchers.IO) {
        if (!hasPermission()) return@withContext emptyList()
        val out = mutableListOf<DeviceCalendar>()
        runCatching {
            context.contentResolver.query(
                CalendarContract.Calendars.CONTENT_URI,
                arrayOf(CalendarContract.Calendars._ID, CalendarContract.Calendars.CALENDAR_DISPLAY_NAME, CalendarContract.Calendars.ACCOUNT_NAME, CalendarContract.Calendars.ACCOUNT_TYPE, CalendarContract.Calendars.CALENDAR_ACCESS_LEVEL),
                null, null, null,
            )?.use { c ->
                while (c.moveToNext()) {
                    if (c.getInt(4) < CalendarContract.Calendars.CAL_ACCESS_CONTRIBUTOR) continue
                    out += DeviceCalendar(c.getLong(0), c.getString(1) ?: "Calendar", c.getString(2) ?: "", c.getString(3) == "com.google")
                }
            }
        }.onFailure { AppLog.w(TAG, "calendar list failed", it) }
        out
    }

    override suspend fun upsertEvent(calendarId: Long, eventId: Long?, title: String, description: String, startMillis: Long, endMillis: Long, allDay: Boolean, zoneId: String): Long? =
        withContext(Dispatchers.IO) {
            if (!hasPermission()) return@withContext null
            runCatching {
                val values = ContentValues().apply {
                    put(CalendarContract.Events.CALENDAR_ID, calendarId)
                    put(CalendarContract.Events.TITLE, title)
                    put(CalendarContract.Events.DESCRIPTION, description)
                    put(CalendarContract.Events.DTSTART, startMillis)
                    put(CalendarContract.Events.DTEND, endMillis)
                    put(CalendarContract.Events.ALL_DAY, if (allDay) 1 else 0)
                    put(CalendarContract.Events.EVENT_TIMEZONE, if (allDay) "UTC" else zoneId)
                }
                if (eventId != null) {
                    val uri = android.content.ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
                    val n = context.contentResolver.update(uri, values, null, null)
                    if (n > 0) return@runCatching eventId
                }
                context.contentResolver.insert(CalendarContract.Events.CONTENT_URI, values)?.lastPathSegment?.toLongOrNull()
            }.onFailure { AppLog.w(TAG, "event upsert failed", it) }.getOrNull()
        }

    override suspend fun deleteEvent(eventId: Long): Boolean = withContext(Dispatchers.IO) {
        if (!hasPermission()) return@withContext false
        runCatching {
            val uri = android.content.ContentUris.withAppendedId(CalendarContract.Events.CONTENT_URI, eventId)
            context.contentResolver.delete(uri, null, null) > 0
        }.getOrDefault(false)
    }

    private companion object { const val TAG = "Calendar" }
}
