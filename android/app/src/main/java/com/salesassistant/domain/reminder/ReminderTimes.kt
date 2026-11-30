package com.salesassistant.domain.reminder

import com.salesassistant.domain.model.WorkingHours
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeParseException

/**
 * Pure time logic for reminders. Reminders are stored as a wall-clock local date-time plus an
 * IANA zone and converted to an instant only when (re)arming, so DST transitions and zone
 * changes are handled by java.time:
 *  - DST gap (e.g. 02:30 that doesn't exist): shifted forward by the gap length.
 *  - DST overlap: earlier offset is used.
 */
object ReminderTimes {

    fun parseLocal(localDateTime: String): LocalDateTime? = try {
        LocalDateTime.parse(localDateTime)
    } catch (_: DateTimeParseException) {
        null
    }

    /** For an all-day task we notify at the start of the working day (never at an invented time). */
    fun allDayLocal(date: LocalDate, hours: WorkingHours): LocalDateTime =
        date.atTime(LocalTime.of(hours.startMinutes / 60, hours.startMinutes % 60))

    fun toInstant(local: LocalDateTime, zone: ZoneId): Instant = ZonedDateTime.of(local, zone).toInstant()

    /** Builds the local date-time string we persist, from a due date and optional time. */
    fun localFor(dueDate: LocalDate, dueTime: LocalTime?, allDay: Boolean, hours: WorkingHours): LocalDateTime =
        if (allDay || dueTime == null) allDayLocal(dueDate, hours) else dueDate.atTime(dueTime)

    fun isWorkingTime(local: LocalDateTime, hours: WorkingHours): Boolean {
        val m = local.hour * 60 + local.minute
        return local.dayOfWeek.value in hours.days && m >= hours.startMinutes && m < hours.endMinutes
    }

    /** Next working-hours slot at or after [from] — used for "snooze until tomorrow" style suggestions. */
    fun nextWorkingStart(from: LocalDateTime, hours: WorkingHours): LocalDateTime {
        if (hours.days.isEmpty()) return from
        var d = from.toLocalDate()
        repeat(8) {
            val start = allDayLocal(d, hours)
            val end = d.atTime(LocalTime.of(hours.endMinutes / 60, hours.endMinutes % 60))
            if (d.dayOfWeek.value in hours.days) {
                if (from.isBefore(start)) return start
                if (from.isBefore(end)) return from
            }
            d = d.plusDays(1)
        }
        return from
    }

    fun isDayOfWeek(d: LocalDate, day: DayOfWeek) = d.dayOfWeek == day
}
