package com.salesassistant.data.repository

import com.salesassistant.core.common.AppLog
import com.salesassistant.core.common.Ids
import com.salesassistant.core.common.TimeProvider
import com.salesassistant.core.database.AppDatabase
import com.salesassistant.core.database.InteractionEntity
import com.salesassistant.core.database.ReminderEntity
import com.salesassistant.core.database.toDomain
import com.salesassistant.data.local.calendar.CalendarDataSource
import com.salesassistant.data.local.prefs.UserPreferencesRepository
import com.salesassistant.domain.model.ActionStatus
import com.salesassistant.domain.model.ActionType
import com.salesassistant.domain.model.InteractionType
import com.salesassistant.domain.model.Reminder
import com.salesassistant.domain.model.ReminderStatus
import com.salesassistant.domain.reminder.ReminderTimes
import com.salesassistant.domain.repository.ReminderRepository
import com.salesassistant.domain.repository.ScheduleOutcome
import com.salesassistant.reminders.AlarmScheduler
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ReminderRepositoryImpl @Inject constructor(
    private val db: AppDatabase,
    private val alarms: AlarmScheduler,
    private val calendar: CalendarDataSource,
    private val prefs: UserPreferencesRepository,
    private val time: TimeProvider,
) : ReminderRepository {

    private val lock = Mutex()

    override fun observeActive(): Flow<List<Reminder>> = db.reminderDao().observeActive().map { l -> l.map { it.toDomain() } }
    override suspend fun forAction(actionId: String): Reminder? = db.reminderDao().activeForAction(actionId)?.toDomain()

    override suspend fun schedule(actionId: String, localDateTime: String, allDay: Boolean, replaceExisting: Boolean): ScheduleOutcome = lock.withLock {
        val action = db.actionDao().get(actionId) ?: return ScheduleOutcome.Failed("Action not found")
        val existing = db.reminderDao().activeForAction(actionId)
        if (existing != null && !replaceExisting) return ScheduleOutcome.AlreadyScheduled(existing.toDomain())

        val p = prefs.current()
        val local = ReminderTimes.parseLocal(localDateTime) ?: return ScheduleOutcome.Failed("Invalid date/time")
        val zone = runCatching { ZoneId.of(p.timezone) }.getOrDefault(time.zone())
        val at = ReminderTimes.toInstant(local, zone).toEpochMilli()
        if (at < time.nowMillis() - 60_000) return ScheduleOutcome.InPast(localDateTime)

        if (existing != null) {
            alarms.cancel(existing.id)
            db.reminderDao().setStatus(existing.id, ReminderStatus.CANCELLED)
        }

        var eventId = existing?.calendarEventId
        val calendarId = p.calendarId
        var calendarSynced = false
        if (calendarId != null && calendar.hasPermission()) {
            val customer = db.customerDao().get(action.customerId)
            val (start, end) = if (allDay) {
                val utcMidnight = local.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
                utcMidnight to utcMidnight + 24 * 3_600_000L
            } else at to at + 30 * 60_000L
            eventId = calendar.upsertEvent(
                calendarId, eventId, action.title + (customer?.let { " · ${it.name}" } ?: ""),
                listOfNotNull(action.description, action.reason?.let { "Why: $it" }, "Created by Sales Assistant").joinToString("\n"),
                start, end, allDay, zone.id,
            )
            calendarSynced = eventId != null
        }

        val reminder = ReminderEntity(
            id = Ids.newId(), actionId = actionId, calendarEventId = eventId, reminderTime = at,
            localDateTime = local.toString(), zoneId = zone.id, allDay = allDay, status = ReminderStatus.SCHEDULED,
            createdAt = time.nowMillis(),
        )
        db.reminderDao().insert(reminder)
        val exact = alarms.schedule(reminder.id, at)

        db.actionDao().upsert(action.copy(status = ActionStatus.SCHEDULED, pendingSync = true, updatedAt = time.nowMillis()))
        val type = if (action.actionType == ActionType.MEETING || action.actionType == ActionType.DEMO) InteractionType.MEETING_SCHEDULED else InteractionType.TASK_CREATED
        db.interactionDao().upsert(InteractionEntity(Ids.newId(), action.customerId, action.callId, type, "Reminder set: ${action.title}", time.nowMillis(), "reminder"))
        refreshNextFollowUp(action.customerId)
        ScheduleOutcome.Scheduled(reminder.toDomain(), exact, calendarSynced)
    }

    override suspend fun snooze(reminderId: String, minutes: Long): ScheduleOutcome = lock.withLock {
        val r = db.reminderDao().get(reminderId) ?: return ScheduleOutcome.Failed("Reminder not found")
        val zone = ZoneId.of(r.zoneId)
        val at = time.nowMillis() + minutes * 60_000
        val local = Instant.ofEpochMilli(at).atZone(zone).toLocalDateTime().withSecond(0).withNano(0)
        alarms.cancel(r.id)
        val updated = r.copy(reminderTime = at, localDateTime = local.toString(), allDay = false, status = ReminderStatus.SNOOZED)
        db.reminderDao().upsert(updated)
        val exact = alarms.schedule(r.id, at)
        refreshNextFollowUp(db.actionDao().get(r.actionId)?.customerId)
        ScheduleOutcome.Scheduled(updated.toDomain(), exact, calendarSynced = false)
    }

    override suspend fun cancelForAction(actionId: String): Unit = lock.withLock {
        val r = db.reminderDao().activeForAction(actionId)
        if (r != null) {
            alarms.cancel(r.id)
            r.calendarEventId?.let { calendar.deleteEvent(it) }
        }
        db.reminderDao().closeForAction(actionId, ReminderStatus.CANCELLED)
        refreshNextFollowUp(db.actionDao().get(actionId)?.customerId)
    }

    override suspend fun onFired(reminderId: String) {
        db.reminderDao().setStatus(reminderId, ReminderStatus.FIRED)
    }

    override suspend fun rescheduleAll(): Unit = lock.withLock {
        val now = time.nowMillis()
        for (r in db.reminderDao().active()) {
            val local = ReminderTimes.parseLocal(r.localDateTime) ?: continue
            val zone = runCatching { ZoneId.of(r.zoneId) }.getOrDefault(time.zone())
            var at = ReminderTimes.toInstant(local, zone).toEpochMilli()
            // Missed while the device was off: notify shortly rather than silently dropping it.
            if (at < now) at = now + 5_000
            if (at != r.reminderTime) db.reminderDao().upsert(r.copy(reminderTime = at))
            alarms.schedule(r.id, at)
        }
        AppLog.i("Reminders", "Re-armed active reminders")
    }

    private suspend fun refreshNextFollowUp(customerId: String?) {
        customerId ?: return
        val customer = db.customerDao().get(customerId) ?: return
        val next = db.actionDao().openForCustomer(customerId)
            .mapNotNull { db.reminderDao().activeForAction(it.id)?.reminderTime }
            .minOrNull()
        db.customerDao().upsert(customer.copy(nextFollowUpAt = next, updatedAt = time.nowMillis()))
    }
}
