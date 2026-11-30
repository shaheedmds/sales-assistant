package com.salesassistant.domain

import com.salesassistant.domain.insights.InsightsCalculator
import com.salesassistant.domain.model.ActionStatus
import com.salesassistant.domain.model.CallAnalysis
import com.salesassistant.domain.model.CallType
import com.salesassistant.domain.model.EvidenceItem
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class InsightsCalculatorTest {
    @Test fun `metrics come only from stored rows`() {
        val zone = ZoneId.of("UTC"); val today = LocalDate.of(2026, 11, 29)
        val day = 86_400_000L; val from = today.minusDays(6).atStartOfDay(zone).toInstant().toEpochMilli()
        val t = today.atStartOfDay(zone).toInstant().toEpochMilli()
        val calls = listOf(
            InsightsCalculator.CallRow(t + 1000, CallType.INCOMING, 120, "a"),
            InsightsCalculator.CallRow(t - day, CallType.OUTGOING, 60, "b"),
            InsightsCalculator.CallRow(t - 2 * day, CallType.MISSED, 0, "a"),
            InsightsCalculator.CallRow(t - 30 * day, CallType.INCOMING, 999, "c"), // out of range
        )
        val actions = listOf(
            InsightsCalculator.ActionRow(ActionStatus.COMPLETED, null, t, "a"),
            InsightsCalculator.ActionRow(ActionStatus.ACCEPTED, "2026-11-20", null, "a"),
            InsightsCalculator.ActionRow(ActionStatus.SUGGESTED, "2026-12-20", null, "b"),
        )
        val analyses = listOf(
            InsightsCalculator.AnalysisRow("a", CallAnalysis("x", "s", objections = listOf(EvidenceItem("Price too high"), EvidenceItem("price too high ")), buyingIntent = "high")),
            InsightsCalculator.AnalysisRow("b", CallAnalysis("y", "s", buyingIntent = "low")),
        )
        val s = InsightsCalculator.compute(calls, actions, analyses, from, today, zone, 7)
        assertEquals(3, s.totalCalls); assertEquals(2, s.connectedCalls); assertEquals(1, s.missedCalls)
        assertEquals(180, s.totalTalkSec); assertEquals(90, s.avgCallSec); assertEquals(2, s.customersContacted)
        assertEquals(1, s.followUpsCompleted); assertEquals(1, s.followUpsOverdue); assertEquals(2, s.followUpsOpen)
        assertEquals(1, s.highIntentCustomers)
        assertEquals("price too high" to 2, s.topObjections.first())
        assertEquals(7, s.callsPerDay.size); assertEquals(1, s.callsPerDay.last().second)
    }
}
