package com.salesassistant.data.repository

import androidx.room.withTransaction
import com.salesassistant.core.common.Ids
import com.salesassistant.core.common.PhoneNumbers
import com.salesassistant.core.common.TimeProvider
import com.salesassistant.core.database.ActionEntity
import com.salesassistant.core.database.AppDatabase
import com.salesassistant.core.database.CallAnalysisEntity
import com.salesassistant.core.database.CallEntity
import com.salesassistant.core.database.CustomerEntity
import com.salesassistant.core.database.CustomerMemoryEntity
import com.salesassistant.core.database.InteractionEntity
import com.salesassistant.core.database.TranscriptEntity
import com.salesassistant.data.remote.ApiJson
import com.salesassistant.domain.model.ActionPriority
import com.salesassistant.domain.model.ActionSourceType
import com.salesassistant.domain.model.ActionStatus
import com.salesassistant.domain.model.ActionType
import com.salesassistant.domain.model.CallAnalysis
import com.salesassistant.domain.model.CallSource
import com.salesassistant.domain.model.CallStatus
import com.salesassistant.domain.model.CallType
import com.salesassistant.domain.model.Commitment
import com.salesassistant.domain.model.CustomerSource
import com.salesassistant.domain.model.CustomerStatus
import com.salesassistant.domain.model.EvidenceItem
import com.salesassistant.domain.model.InteractionType
import com.salesassistant.domain.model.MemoryValidity
import com.salesassistant.domain.model.ProcessingStatus
import com.salesassistant.domain.model.TranscriptSegment
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Sample data for exploring the UI. Every row is flagged `isDemo` and shown with a DEMO badge;
 * it is never uploaded and can be removed in one tap from Settings or the dashboard.
 */
@Singleton
class DemoDataSeeder @Inject constructor(
    private val db: AppDatabase,
    private val time: TimeProvider,
) {
    suspend fun hasDemoData(): Boolean = db.customerDao().all().any { it.isDemo }

    suspend fun remove() = db.withTransaction {
        db.actionDao().deleteDemo()
        db.callDao().deleteDemo()
        db.customerDao().deleteDemo()
    }

    suspend fun seed() = db.withTransaction {
        if (db.customerDao().all().any { it.isDemo }) return@withTransaction
        val now = time.nowMillis()
        val today = LocalDate.now(ZoneId.systemDefault())
        val hour = 3_600_000L

        val priya = customer("Priya Raman (Demo)", "+91 90000 00001", "Northwind Interiors", "Bengaluru", CustomerStatus.ACTIVE, listOf("Office furniture fit-out"), "₹5 lakh", "Within 2 weeks", now - 30 * 24 * hour)
        val arjun = customer("Arjun Mehta (Demo)", "+91 90000 00002", "Mehta Logistics", "Pune", CustomerStatus.FOLLOW_UP, listOf("Fleet insurance"), null, null, now - 10 * 24 * hour)
        val sana = customer("Sana Qureshi (Demo)", "+91 90000 00003", null, "Hyderabad", CustomerStatus.NEW, emptyList(), null, null, now - 2 * 24 * hour)
        listOf(priya, arjun, sana).forEach { db.customerDao().upsert(it) }

        val call1 = call(priya.id, priya.phoneNumber, CallType.INCOMING, now - 3 * hour, 412)
        val call2 = call(arjun.id, arjun.phoneNumber, CallType.OUTGOING, now - 26 * hour, 228)
        val call3 = call(sana.id, sana.phoneNumber, CallType.MISSED, now - 50 * hour, 0)
        listOf(call1, call2, call3).forEach { db.callDao().upsert(it) }

        val segs = listOf(
            TranscriptSegment(0, "speaker_1", 0.0, 6.2, "Hi Priya, thanks for calling back. Did you get a chance to look at the catalogue?"),
            TranscriptSegment(1, "speaker_2", 6.4, 15.8, "Yes, we liked the modular workstations. We need about forty seats for the new floor."),
            TranscriptSegment(2, "speaker_2", 16.0, 24.5, "Our budget is around five lakh, and we want to finalise within two weeks."),
            TranscriptSegment(3, "speaker_1", 24.7, 31.0, "Understood. I'll send you the quotation by this evening."),
            TranscriptSegment(4, "speaker_2", 31.2, 40.9, "Great. We're also looking at Contoso Office, so the pricing needs to be competitive."),
            TranscriptSegment(5, "speaker_2", 41.0, 47.5, "Can you come for a demo on Friday at 3 PM?"),
            TranscriptSegment(6, "speaker_1", 47.6, 51.0, "Friday at 3 works. See you then."),
        )
        db.transcriptDao().upsert(TranscriptEntity(Ids.newId(), call1.id, segs.joinToString("\n") { it.text }, "en-IN", segs, mapOf("speaker_1" to "salesperson", "speaker_2" to "customer"), false, false, now, now))

        val analysis = CallAnalysis(
            callId = call1.id,
            summary = "Priya wants modular workstations for ~40 seats on a new floor, with a budget of about ₹5 lakh and a decision within two weeks. She is comparing with Contoso Office. You promised a quotation this evening; she asked for a demo on Friday at 3 PM.",
            discussionPoints = listOf("Modular workstations for a new floor", "Seat count ~40", "Budget and decision timeline", "Competitive comparison", "Demo scheduling"),
            requirements = listOf(EvidenceItem("About 40 modular workstations", listOf(1), 6.4, 15.8, 0.92, true, "requirement")),
            products = listOf(EvidenceItem("Modular workstations", listOf(1), 6.4, 15.8, 0.9, true, "product")),
            budget = EvidenceItem("₹5 lakh (approx.)", listOf(2), 16.0, 24.5, 0.88, true, "budget"),
            purchaseTimeline = EvidenceItem("Within two weeks", listOf(2), 16.0, 24.5, 0.86, true, "timeline"),
            objections = listOf(EvidenceItem("Price must be competitive with Contoso Office", listOf(4), 31.2, 40.9, 0.8, true, "objection")),
            competitors = listOf(EvidenceItem("Contoso Office", listOf(4), 31.2, 40.9, 0.9, true, "competitor")),
            buyingSignals = listOf(EvidenceItem("Asked for an on-site demo", listOf(5), 41.0, 47.5, 0.85, true, "buying_signal")),
            commitments = listOf(
                Commitment("salesperson", "Send the quotation", "this evening", listOf(3), 0.93),
                Commitment("customer", "Attend a product demo", "Friday at 3 PM", listOf(5, 6), 0.9),
            ),
            sentiment = "positive", buyingIntent = "high", callOutcome = "Quotation and demo agreed", model = "demo",
        )
        db.analysisDao().upsert(CallAnalysisEntity(Ids.newId(), call1.id, analysis.summary, analysis.sentiment, analysis.buyingIntent, analysis.callOutcome, ApiJson.encodeToString(CallAnalysis.serializer(), analysis), now))

        val friday = generateSequence(today.plusDays(1)) { it.plusDays(1) }.first { it.dayOfWeek.value == 5 }
        db.actionDao().upsert(action(priya.id, call1.id, "Send quotation for 40 workstations", ActionType.SEND_QUOTE, ActionPriority.CRITICAL, ActionSourceType.SALESPERSON_COMMITMENT, today.toString(), null, "this evening", "You promised it on the call; she decides within two weeks.", listOf(3)))
        db.actionDao().upsert(action(priya.id, call1.id, "Product demo at Northwind", ActionType.DEMO, ActionPriority.HIGH, ActionSourceType.CUSTOMER_COMMITMENT, friday.toString(), "15:00", "Friday at 3 PM", "Customer asked for the demo.", listOf(5, 6)))
        db.actionDao().upsert(action(arjun.id, call2.id, "Check renewal decision", ActionType.CALL, ActionPriority.MEDIUM, ActionSourceType.AI_SUGGESTION, today.minusDays(1).toString(), null, "after the board meeting", "He said the board would decide this week.", emptyList()))
        db.actionDao().upsert(action(sana.id, call3.id, "Call back missed call", ActionType.CALL, ActionPriority.MEDIUM, ActionSourceType.AI_SUGGESTION, null, null, null, "Missed incoming call from a new lead.", emptyList()))

        db.memoryDao().upsertAll(listOf(
            CustomerMemoryEntity(Ids.newId(), priya.id, "Interested in modular workstations (~40 seats)", "requirement", "requirement", call1.id, 0.92, MemoryValidity.ACTIVE, null, now, now),
            CustomerMemoryEntity(Ids.newId(), priya.id, "Budget about ₹5 lakh", "budget", "budget", call1.id, 0.88, MemoryValidity.ACTIVE, null, now, now),
            CustomerMemoryEntity(Ids.newId(), priya.id, "Comparing with Contoso Office", "competitor", "competitor:contoso office", call1.id, 0.9, MemoryValidity.ACTIVE, null, now, now),
        ))
        listOf(
            InteractionEntity(Ids.newId(), priya.id, call1.id, InteractionType.INCOMING_CALL, "Incoming call", call1.startTime, "demo"),
            InteractionEntity(Ids.newId(), priya.id, call1.id, InteractionType.AI_SUMMARY, analysis.summary, call1.startTime + 1000, "demo"),
            InteractionEntity(Ids.newId(), arjun.id, call2.id, InteractionType.OUTGOING_CALL, "Outgoing call", call2.startTime, "demo"),
            InteractionEntity(Ids.newId(), sana.id, call3.id, InteractionType.MISSED_CALL, "Missed call", call3.startTime, "demo"),
        ).forEach { db.interactionDao().upsert(it) }
    }

    private fun customer(name: String, phone: String, company: String?, location: String, status: CustomerStatus, products: List<String>, budget: String?, timeline: String?, createdAt: Long) =
        CustomerEntity(Ids.newId(), name, phone, PhoneNumbers.normalize(phone), null, company, null, location, null, status, products, budget, timeline, null,
            CustomerSource.DEMO, true, createdAt, null, createdAt, createdAt, syncedAt = Long.MAX_VALUE)

    private fun call(customerId: String, phone: String?, type: CallType, start: Long, duration: Long) = CallEntity(
        Ids.newId(), customerId, phone, PhoneNumbers.normalize(phone), type, if (type == CallType.MISSED) CallStatus.MISSED else CallStatus.ANSWERED,
        start, start + duration * 1000, duration, CallSource.DEMO, null, if (duration > 300) ProcessingStatus.COMPLETED else ProcessingStatus.NONE, true, createdAt = start,
    )

    private fun action(customerId: String, callId: String, title: String, type: ActionType, priority: ActionPriority, source: ActionSourceType, due: String?, time: String?, phrase: String?, reason: String, evidence: List<Int>): ActionEntity {
        val now = this.time.nowMillis()
        return ActionEntity(Ids.newId(), customerId, callId, title, null, reason, priority, type, source, due, time, phrase, due == null && phrase != null, null, null, 0.85,
            ActionStatus.SUGGESTED, true, ActionRepositoryImpl.dedupeKey(type, title), evidence, null, null, true, false, now, now)
    }
}
