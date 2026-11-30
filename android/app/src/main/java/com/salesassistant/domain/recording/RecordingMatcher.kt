package com.salesassistant.domain.recording

import com.salesassistant.core.common.PhoneNumbers
import kotlin.math.abs
import kotlin.math.max

/**
 * Decides which call (or customer) a recording belongs to. Pure function — fully unit tested.
 *
 * Safety rule: we only auto-associate when the evidence is strong AND unambiguous. Everything else
 * becomes NEEDS_REVIEW and the user decides. A wrong silent match is worse than no match.
 */
class RecordingMatcher(
    private val autoThreshold: Double = 0.80,
    private val minLead: Double = 0.15,
) {
    data class RecordingFacts(
        val parsedName: String?,
        val parsedNumber: String?,
        /** Call start from the file name, if parsed. */
        val parsedTimestamp: Long?,
        /** File last-modified (≈ call end). */
        val lastModified: Long?,
        val durationMs: Long?,
    )

    data class CallCandidate(
        val callId: String,
        val phoneNumber: String?,
        val customerName: String?,
        val startTime: Long,
        val durationSec: Long?,
        val hasRecording: Boolean,
    )

    data class CustomerCandidate(
        val customerId: String,
        val name: String,
        val phoneNumber: String?,
    )

    data class ScoredCall(val callId: String, val score: Double, val reasons: List<String>)

    sealed interface Decision {
        /** Attach to an existing call. */
        data class AutoCall(val callId: String, val score: Double, val reasons: List<String>) : Decision
        /** No call exists, but the customer is unambiguous: create a call for this customer from the recording. */
        data class AutoCustomer(val customerId: String, val score: Double, val reason: String) : Decision
        /** Evidence exists but is weak or ambiguous. */
        data class NeedsReview(val callCandidates: List<ScoredCall>, val customerCandidates: List<CustomerCandidate>) : Decision
        /** Nothing to go on. */
        data object NoMatch : Decision
    }

    fun decide(rec: RecordingFacts, calls: List<CallCandidate>, customers: List<CustomerCandidate>): Decision {
        val scored = calls.filterNot { it.hasRecording }
            .map { scoreCall(rec, it) }
            .filter { it.score > 0.0 }
            .sortedByDescending { it.score }

        val best = scored.firstOrNull()
        val runnerUp = scored.getOrNull(1)?.score ?: 0.0
        if (best != null && best.score >= autoThreshold && best.score - runnerUp >= minLead) {
            return Decision.AutoCall(best.callId, best.score, best.reasons)
        }

        val customerMatches = matchCustomers(rec, customers)
        if (scored.isEmpty()) {
            val byNumber = customerMatches.filter { it.second == MatchKind.NUMBER }
            if (byNumber.size == 1) return Decision.AutoCustomer(byNumber.single().first.customerId, 0.9, "Phone number in file name matches this customer")
            val byName = customerMatches.filter { it.second == MatchKind.NAME }
            // Name-only: auto only when exactly one customer has that exact name and no number conflict.
            if (byNumber.isEmpty() && byName.size == 1 && rec.parsedNumber == null) {
                return Decision.AutoCustomer(byName.single().first.customerId, 0.8, "Contact name in file name matches this customer")
            }
        }

        if (scored.isEmpty() && customerMatches.isEmpty()) return Decision.NoMatch
        return Decision.NeedsReview(scored.take(5), customerMatches.map { it.first }.distinctBy { it.customerId }.take(5))
    }

    private enum class MatchKind { NUMBER, NAME }

    private fun matchCustomers(rec: RecordingFacts, customers: List<CustomerCandidate>): List<Pair<CustomerCandidate, MatchKind>> {
        val out = mutableListOf<Pair<CustomerCandidate, MatchKind>>()
        if (rec.parsedNumber != null) {
            customers.filter { PhoneNumbers.sameNumber(it.phoneNumber, rec.parsedNumber) }.forEach { out += it to MatchKind.NUMBER }
        }
        if (rec.parsedName != null) {
            val key = nameKey(rec.parsedName)
            customers.filter { nameKey(it.name) == key }.forEach { out += it to MatchKind.NAME }
        }
        return out
    }

    fun scoreCall(rec: RecordingFacts, call: CallCandidate): ScoredCall {
        var score = 0.0
        val reasons = mutableListOf<String>()

        if (rec.parsedNumber != null && PhoneNumbers.sameNumber(rec.parsedNumber, call.phoneNumber)) {
            score += 0.45; reasons += "Same phone number"
        } else if (rec.parsedNumber != null && call.phoneNumber != null) {
            // Explicit contradiction: number in file name differs from the call's number.
            return ScoredCall(call.callId, 0.0, listOf("Different phone number"))
        }

        if (rec.parsedName != null && call.customerName != null && nameKey(rec.parsedName) == nameKey(call.customerName)) {
            score += 0.30; reasons += "Same contact name"
        }

        if (rec.parsedTimestamp != null) {
            val delta = abs(rec.parsedTimestamp - call.startTime)
            val s = linearDecay(delta, full = 90_000, zero = 600_000) * 0.35
            if (s > 0) { score += s; reasons += "Start time within ${delta / 1000}s" }
        } else if (rec.lastModified != null) {
            val expectedEnd = call.startTime + (call.durationSec ?: 0) * 1000
            val delta = abs(rec.lastModified - expectedEnd)
            val s = linearDecay(delta, full = 120_000, zero = 900_000) * 0.25
            if (s > 0) { score += s; reasons += "File time near call end" }
        }

        if (rec.durationMs != null && call.durationSec != null && call.durationSec > 0) {
            val delta = abs(rec.durationMs / 1000 - call.durationSec) * 1000
            val s = linearDecay(delta, full = 5_000, zero = 60_000) * 0.20
            if (s > 0) { score += s; reasons += "Similar duration" }
        }

        if (rec.lastModified != null && call.durationSec != null) {
            val end = call.startTime + call.durationSec * 1000
            if (rec.lastModified in (call.startTime - 30_000)..(end + 180_000)) { score += 0.10; reasons += "Saved during/just after call" }
        }

        // A timing-only match (no number/name evidence) is never strong enough to auto-associate.
        val hasIdentity = reasons.any { it.startsWith("Same") }
        if (!hasIdentity) score = minOf(score, autoThreshold - 0.01)

        return ScoredCall(call.callId, minOf(score, 1.0), reasons)
    }

    private fun linearDecay(delta: Long, full: Long, zero: Long): Double = when {
        delta <= full -> 1.0
        delta >= zero -> 0.0
        else -> max(0.0, 1.0 - (delta - full).toDouble() / (zero - full))
    }

    companion object {
        fun nameKey(name: String): String = name.lowercase().filter { it.isLetterOrDigit() }
    }
}
