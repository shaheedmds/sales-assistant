package com.salesassistant.data.repository

import com.salesassistant.core.common.Ids
import com.salesassistant.core.common.TimeProvider
import com.salesassistant.core.database.ActionEntity
import com.salesassistant.core.database.AiFeedbackEntity
import com.salesassistant.core.database.AppDatabase
import com.salesassistant.core.database.InteractionEntity
import com.salesassistant.core.database.toDomain
import com.salesassistant.domain.model.ActionPriority
import com.salesassistant.domain.model.ActionSourceType
import com.salesassistant.domain.model.ActionStatus
import com.salesassistant.domain.model.ActionType
import com.salesassistant.domain.model.FeedbackType
import com.salesassistant.domain.model.InteractionType
import com.salesassistant.domain.model.SalesAction
import com.salesassistant.domain.repository.ActionEdit
import com.salesassistant.domain.repository.ActionRepository
import com.salesassistant.domain.repository.BackgroundScheduler
import com.salesassistant.domain.repository.ReminderRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class ActionRepositoryImpl @Inject constructor(
    private val db: AppDatabase,
    private val reminders: ReminderRepository,
    private val time: TimeProvider,
    private val scheduler: BackgroundScheduler,
) : ActionRepository {

    private val openStatuses = ActionStatus.entries.filter { it.isOpen }

    override fun observeOpen(): Flow<List<SalesAction>> = db.actionDao().observeByStatus(openStatuses).map { l -> l.map { it.toDomain() } }
    override fun observeAll(): Flow<List<SalesAction>> = db.actionDao().observeByStatus(ActionStatus.entries).map { l -> l.map { it.toDomain() } }
    override fun observe(id: String): Flow<SalesAction?> = db.actionDao().observe(id).map { it?.toDomain() }
    override fun forCustomer(customerId: String): Flow<List<SalesAction>> = db.actionDao().forCustomer(customerId).map { l -> l.map { it.toDomain() } }
    override fun forCall(callId: String): Flow<List<SalesAction>> = db.actionDao().forCall(callId).map { l -> l.map { it.toDomain() } }
    override suspend fun get(id: String): SalesAction? = db.actionDao().get(id)?.toDomain()

    override suspend fun createManual(customerId: String, callId: String?, title: String, type: ActionType, priority: ActionPriority, dueDate: String?, dueTime: String?): SalesAction? {
        require(title.isNotBlank()) { "Title is required" }
        val key = dedupeKey(type, title)
        if (db.actionDao().findOpenDuplicate(customerId, key) != null) return null
        val now = time.nowMillis()
        val e = ActionEntity(
            id = Ids.newId(), customerId = customerId, callId = callId, title = title.trim(), description = null, reason = null,
            priority = priority, actionType = type, sourceType = ActionSourceType.MANUAL, dueDate = dueDate, dueTime = dueTime,
            datePhrase = null, dateAmbiguous = false, suggestedTime = null, expectedOutcome = null, confidence = 1.0,
            status = ActionStatus.ACCEPTED, requiresApproval = false, dedupeKey = key, evidenceSegmentIds = emptyList(),
            snoozedUntil = null, completedAt = null, isDemo = false, pendingSync = true, createdAt = now, updatedAt = now,
        )
        db.actionDao().upsert(e)
        db.interactionDao().upsert(InteractionEntity(Ids.newId(), customerId, callId, InteractionType.TASK_CREATED, "Task: ${e.title}", now, "user"))
        scheduler.enqueueSync()
        return e.toDomain()
    }

    override suspend fun accept(id: String) = transition(id, FeedbackType.ACCEPTED) { it.copy(status = if (it.status == ActionStatus.SCHEDULED) it.status else ActionStatus.ACCEPTED) }

    override suspend fun edit(id: String, edit: ActionEdit) = transition(id, FeedbackType.EDITED) {
        it.copy(
            title = edit.title.trim().ifEmpty { it.title }, description = edit.description, priority = edit.priority,
            dueDate = edit.dueDate, dueTime = edit.dueTime, dateAmbiguous = if (edit.dueDate != null) false else it.dateAmbiguous,
            status = if (it.status == ActionStatus.SUGGESTED) ActionStatus.ACCEPTED else it.status,
        )
    }

    override suspend fun dismiss(id: String, comment: String?) {
        reminders.cancelForAction(id)
        transition(id, FeedbackType.REJECTED, comment) { it.copy(status = ActionStatus.DISMISSED) }
    }

    override suspend fun snooze(id: String, untilMillis: Long) = transition(id, FeedbackType.SNOOZED) {
        it.copy(status = ActionStatus.SNOOZED, snoozedUntil = untilMillis)
    }

    override suspend fun complete(id: String) {
        val action = db.actionDao().get(id) ?: return
        if (action.status == ActionStatus.COMPLETED) return
        reminders.cancelForAction(id)
        db.reminderDao().closeForAction(id, com.salesassistant.domain.model.ReminderStatus.COMPLETED)
        val now = time.nowMillis()
        transition(id, FeedbackType.COMPLETED) { it.copy(status = ActionStatus.COMPLETED, completedAt = now) }
        db.interactionDao().upsert(InteractionEntity(Ids.newId(), action.customerId, action.callId, InteractionType.TASK_COMPLETED, "Completed: ${action.title}", now, "user"))
        db.customerDao().touchInteraction(action.customerId, now, now)
    }

    private suspend fun transition(id: String, feedback: FeedbackType, comment: String? = null, change: (ActionEntity) -> ActionEntity) {
        val a = db.actionDao().get(id) ?: return
        val now = time.nowMillis()
        db.actionDao().upsert(change(a).copy(pendingSync = true, updatedAt = now))
        // Only AI-suggested actions produce recommendation feedback.
        if (a.sourceType != ActionSourceType.MANUAL) {
            db.feedbackDao().insert(AiFeedbackEntity(Ids.newId(), id, feedback, comment, synced = false, createdAt = now))
        }
        scheduler.enqueueSync()
    }

    companion object {
        /** Same normalisation as the backend (`app.ai.nba.dedupe_key`). */
        fun dedupeKey(type: ActionType, title: String): String =
            type.name.lowercase() + ":" + title.lowercase().replace(Regex("[^a-z0-9 ]"), "").split(" ").filter { it.length > 2 }.sorted().take(6).joinToString("-")
    }
}
