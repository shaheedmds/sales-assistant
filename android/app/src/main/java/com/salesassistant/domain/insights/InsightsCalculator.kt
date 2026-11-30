package com.salesassistant.domain.insights

import com.salesassistant.domain.model.ActionStatus
import com.salesassistant.domain.model.CallAnalysis
import com.salesassistant.domain.model.CallType
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class InsightsSnapshot(
    val totalCalls: Int,
    val connectedCalls: Int,
    val missedCalls: Int,
    val totalTalkSec: Long,
    val avgCallSec: Long,
    val customersContacted: Int,
    val followUpsCompleted: Int,
    val followUpsOverdue: Int,
    val followUpsOpen: Int,
    val highIntentCustomers: Int,
    val topObjections: List<Pair<String, Int>>,
    val callsPerDay: List<Pair<LocalDate, Int>>,
)

/** Computed only from stored data — no projections or predictions. */
object InsightsCalculator {
    data class CallRow(val startTime: Long, val type: CallType, val durationSec: Long?, val customerId: String?)
    data class ActionRow(val status: ActionStatus, val dueDate: String?, val completedAt: Long?, val customerId: String)
    data class AnalysisRow(val customerId: String?, val analysis: CallAnalysis)

    fun compute(calls: List<CallRow>, actions: List<ActionRow>, analyses: List<AnalysisRow>, from: Long, today: LocalDate, zone: ZoneId, days: Int): InsightsSnapshot {
        val inRange = calls.filter { it.startTime >= from }
        val connected = inRange.filter { (it.durationSec ?: 0) > 0 }
        val talk = connected.sumOf { it.durationSec ?: 0 }
        val objections = analyses.flatMap { a -> a.analysis.objections.mapNotNull { it.value?.trim()?.lowercase() } }
            .groupingBy { it }.eachCount().entries.sortedByDescending { it.value }.take(5).map { it.key to it.value }
        val perDay = (0 until days).map { today.minusDays((days - 1 - it).toLong()) }.map { d ->
            d to inRange.count { Instant.ofEpochMilli(it.startTime).atZone(zone).toLocalDate() == d }
        }
        return InsightsSnapshot(
            totalCalls = inRange.size,
            connectedCalls = connected.size,
            missedCalls = inRange.count { it.type == CallType.MISSED || it.type == CallType.REJECTED },
            totalTalkSec = talk,
            avgCallSec = if (connected.isEmpty()) 0 else talk / connected.size,
            customersContacted = inRange.mapNotNull { it.customerId }.toSet().size,
            followUpsCompleted = actions.count { it.status == ActionStatus.COMPLETED && (it.completedAt ?: 0) >= from },
            followUpsOverdue = actions.count { it.status.isOpen && it.dueDate != null && LocalDate.parse(it.dueDate).isBefore(today) },
            followUpsOpen = actions.count { it.status.isOpen },
            highIntentCustomers = analyses.filter { it.analysis.buyingIntent == "high" }.mapNotNull { it.customerId }.toSet().size,
            topObjections = objections,
            callsPerDay = perDay,
        )
    }
}
