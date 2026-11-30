package com.salesassistant.domain

import com.salesassistant.domain.model.WorkingHours
import com.salesassistant.domain.reminder.ReminderTimes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

class ReminderTimesTest {
    private val hours = WorkingHours(startMinutes = 9 * 60 + 30, endMinutes = 18 * 60, days = setOf(1, 2, 3, 4, 5))

    @Test fun `all-day uses working start, never an invented time`() {
        val l = ReminderTimes.localFor(LocalDate.of(2026, 12, 4), null, allDay = false, hours = hours)
        assertEquals(LocalDateTime.of(2026, 12, 4, 9, 30), l)
    }

    @Test fun `explicit time is kept`() {
        assertEquals(LocalDateTime.of(2026, 12, 4, 15, 0), ReminderTimes.localFor(LocalDate.of(2026, 12, 4), LocalTime.of(15, 0), false, hours))
    }

    @Test fun `dst gap shifts forward instead of failing`() {
        // 2026-03-08 02:30 does not exist in New York.
        val ny = ZoneId.of("America/New_York")
        val i = ReminderTimes.toInstant(LocalDateTime.of(2026, 3, 8, 2, 30), ny)
        assertEquals(3, ZonedDateTime.ofInstant(i, ny).hour)
    }

    @Test fun `same wall time differs by zone`() {
        val l = LocalDateTime.of(2026, 12, 4, 15, 0)
        val diff = ReminderTimes.toInstant(l, ZoneId.of("Asia/Kolkata")).toEpochMilli() - ReminderTimes.toInstant(l, ZoneId.of("Asia/Dubai")).toEpochMilli()
        assertEquals(-90 * 60_000L, diff)
    }

    @Test fun `next working start skips weekend`() {
        val sat = LocalDateTime.of(2026, 12, 5, 11, 0) // Saturday
        assertEquals(LocalDateTime.of(2026, 12, 7, 9, 30), ReminderTimes.nextWorkingStart(sat, hours))
        val friMorning = LocalDateTime.of(2026, 12, 4, 7, 0)
        assertEquals(LocalDateTime.of(2026, 12, 4, 9, 30), ReminderTimes.nextWorkingStart(friMorning, hours))
    }

    @Test fun `working time check`() {
        assertTrue(ReminderTimes.isWorkingTime(LocalDateTime.of(2026, 12, 4, 10, 0), hours))
        assertFalse(ReminderTimes.isWorkingTime(LocalDateTime.of(2026, 12, 5, 10, 0), hours))
    }

    @Test fun `invalid local string is rejected`() { assertEquals(null, ReminderTimes.parseLocal("tomorrow")) }
}
