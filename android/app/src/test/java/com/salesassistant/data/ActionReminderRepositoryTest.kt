package com.salesassistant.data

import com.salesassistant.core.common.FixedTimeProvider
import com.salesassistant.core.common.Ids
import com.salesassistant.core.database.ActionEntity
import com.salesassistant.core.database.AppDatabase
import com.salesassistant.data.local.prefs.UserPreferencesRepository
import com.salesassistant.data.repository.ActionRepositoryImpl
import com.salesassistant.data.repository.ReminderRepositoryImpl
import com.salesassistant.domain.model.ActionPriority
import com.salesassistant.domain.model.ActionSourceType
import com.salesassistant.domain.model.ActionStatus
import com.salesassistant.domain.model.ActionType
import com.salesassistant.domain.model.FeedbackType
import com.salesassistant.domain.model.ReminderStatus
import com.salesassistant.domain.repository.ScheduleOutcome
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
class ActionReminderRepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var prefs: UserPreferencesRepository
    private val alarms = FakeAlarms()
    private val calendar = FakeCalendar()
    private val time: FixedTimeProvider = TestDb.time("2026-11-29T04:30:00Z") // 10:00 IST
    private lateinit var reminders: ReminderRepositoryImpl
    private lateinit var actions: ActionRepositoryImpl
    private val customerId = "cust-1"

    @Before fun setUp() = runTest {
        db = TestDb.create(); prefs = TestDb.prefs()
        reminders = ReminderRepositoryImpl(db, alarms, calendar, prefs, time)
        actions = ActionRepositoryImpl(db, reminders, time, FakeScheduler())
        db.customerDao().upsert(TestDb.customer("Priya", "9000000001", id = customerId))
    }
    @After fun tearDown() = db.close()

    private suspend fun suggested(title: String = "Send quotation", type: ActionType = ActionType.SEND_QUOTE): String {
        val id = Ids.newId()
        db.actionDao().upsert(ActionEntity(id, customerId, null, title, null, "Promised on call", ActionPriority.HIGH, type, ActionSourceType.SALESPERSON_COMMITMENT,
            "2026-11-29", null, "this evening", false, null, null, 0.9, ActionStatus.SUGGESTED, true, ActionRepositoryImpl.dedupeKey(type, title), listOf(3), null, null, false, false, 0, 0))
        return id
    }

    @Test fun `scheduling arms an alarm at the right instant and updates the customer`() = runTest {
        val id = suggested()
        val r = reminders.schedule(id, "2026-11-29T15:00", allDay = false)
        assertTrue(r is ScheduleOutcome.Scheduled)
        val rem = (r as ScheduleOutcome.Scheduled).reminder
        val expected = LocalDateTime.of(2026, 11, 29, 15, 0).atZone(ZoneId.of("Asia/Kolkata")).toInstant().toEpochMilli()
        assertEquals(expected, rem.reminderTime); assertEquals(expected, alarms.scheduled[rem.id])
        assertEquals(ActionStatus.SCHEDULED, db.actionDao().get(id)!!.status)
        assertEquals(expected, db.customerDao().get(customerId)!!.nextFollowUpAt)
    }

    @Test fun `no duplicate reminders for the same action`() = runTest {
        val id = suggested()
        reminders.schedule(id, "2026-11-29T15:00", false)
        assertTrue(reminders.schedule(id, "2026-11-29T16:00", false) is ScheduleOutcome.AlreadyScheduled)
        assertEquals(1, alarms.scheduled.size)
        // Rescheduling replaces, still one active
        reminders.schedule(id, "2026-11-29T16:00", false, replaceExisting = true)
        assertEquals(1, db.reminderDao().active().size); assertEquals(1, alarms.scheduled.size)
    }

    @Test fun `times in the past are refused`() = runTest {
        assertTrue(reminders.schedule(suggested(), "2026-11-29T08:00", false) is ScheduleOutcome.InPast)
        assertTrue(alarms.scheduled.isEmpty())
    }

    @Test fun `calendar event is created when a calendar is chosen`() = runTest {
        prefs.update { it.copy(calendarId = 1) }
        val r = reminders.schedule(suggested(), "2026-11-30T09:30", allDay = true) as ScheduleOutcome.Scheduled
        assertTrue(r.calendarSynced); assertNotNull(r.reminder.calendarEventId)
        assertEquals(1, calendar.events.size)
    }

    @Test fun `inexact fallback is reported`() = runTest {
        alarms.exact = false
        val r = reminders.schedule(suggested(), "2026-11-29T15:00", false) as ScheduleOutcome.Scheduled
        assertEquals(false, r.exact)
    }

    @Test fun `completing cancels the reminder, logs timeline and feedback`() = runTest {
        val id = suggested()
        reminders.schedule(id, "2026-11-29T15:00", false)
        actions.complete(id)
        assertEquals(ActionStatus.COMPLETED, db.actionDao().get(id)!!.status)
        assertTrue(alarms.scheduled.isEmpty())
        assertNull(db.reminderDao().activeForAction(id))
        assertTrue(db.interactionDao().forCustomer(customerId).first().any { it.type.name == "TASK_COMPLETED" })
        assertTrue(db.feedbackDao().unsynced().any { it.feedbackType == FeedbackType.COMPLETED })
    }

    @Test fun `dismiss records rejection feedback with comment`() = runTest {
        val id = suggested()
        actions.dismiss(id, "Already sent")
        val f = db.feedbackDao().unsynced().single()
        assertEquals(FeedbackType.REJECTED, f.feedbackType); assertEquals("Already sent", f.userComment)
    }

    @Test fun `manual task duplicates are rejected`() = runTest {
        assertNotNull(actions.createManual(customerId, null, "Call back about pricing", ActionType.CALL, ActionPriority.MEDIUM, null, null))
        assertNull(actions.createManual(customerId, null, "call back about the PRICING", ActionType.CALL, ActionPriority.LOW, null, null))
    }

    @Test fun `snooze moves the alarm`() = runTest {
        val id = suggested()
        val rem = (reminders.schedule(id, "2026-11-29T15:00", false) as ScheduleOutcome.Scheduled).reminder
        reminders.snooze(rem.id, 60)
        assertEquals(time.nowMillis() + 3_600_000, alarms.scheduled[rem.id])
        assertEquals(ReminderStatus.SNOOZED, db.reminderDao().get(rem.id)!!.status)
    }

    @Test fun `reschedule after reboot re-arms and fires missed ones soon`() = runTest {
        val a = suggested("A"); val b = suggested("B", ActionType.CALL)
        reminders.schedule(a, "2026-11-29T15:00", false); reminders.schedule(b, "2026-11-29T11:00", false)
        alarms.scheduled.clear()
        time.instant = Instant.parse("2026-11-29T06:00:00Z") // 11:30 IST: B was missed
        reminders.rescheduleAll()
        assertEquals(2, alarms.scheduled.size)
        assertTrue(alarms.scheduled.values.any { it == time.nowMillis() + 5_000 })
    }
}
