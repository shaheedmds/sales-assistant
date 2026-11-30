package com.salesassistant.domain

import com.salesassistant.domain.recording.RecordingMatcher
import com.salesassistant.domain.recording.RecordingMatcher.CallCandidate
import com.salesassistant.domain.recording.RecordingMatcher.CustomerCandidate
import com.salesassistant.domain.recording.RecordingMatcher.Decision
import com.salesassistant.domain.recording.RecordingMatcher.RecordingFacts
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordingMatcherTest {
    private val m = RecordingMatcher()
    private val t0 = 1_710_000_000_000L

    @Test fun `exact number and time auto-matches the call`() {
        val d = m.decide(
            RecordingFacts(null, "+91 98450 12345", t0 + 20_000, t0 + 320_000, 300_000),
            listOf(CallCandidate("c1", "9845012345", null, t0, 300, false), CallCandidate("c2", "9000000000", null, t0 + 60_000, 120, false)),
            emptyList(),
        )
        assertTrue(d is Decision.AutoCall); assertEquals("c1", (d as Decision.AutoCall).callId)
    }

    @Test fun `timing alone never auto-matches`() {
        val d = m.decide(RecordingFacts(null, null, t0, t0 + 300_000, 300_000), listOf(CallCandidate("c1", "9845012345", null, t0, 300, false)), emptyList())
        assertTrue("got $d", d is Decision.NeedsReview)
    }

    @Test fun `contradicting number scores zero`() {
        val s = m.scoreCall(RecordingFacts(null, "9111111111", t0, null, null), CallCandidate("c1", "9845012345", null, t0, 300, false))
        assertEquals(0.0, s.score, 0.0)
    }

    @Test fun `two calls from same number close together need review`() {
        val d = m.decide(
            RecordingFacts(null, "9845012345", t0 + 200_000, null, 60_000),
            listOf(CallCandidate("a", "9845012345", null, t0, 60, false), CallCandidate("b", "9845012345", null, t0 + 240_000, 60, false)),
            emptyList(),
        )
        assertTrue("got $d", d is Decision.NeedsReview)
    }

    @Test fun `calls that already have a recording are skipped`() {
        val d = m.decide(RecordingFacts(null, "9845012345", t0, null, null), listOf(CallCandidate("a", "9845012345", null, t0, 60, true)), emptyList())
        assertEquals(Decision.NoMatch, d)
    }

    @Test fun `no calls but unique customer by number creates call for customer`() {
        val d = m.decide(RecordingFacts(null, "+919845012345", t0, null, null), emptyList(), listOf(CustomerCandidate("x", "Ramesh", "98450 12345"), CustomerCandidate("y", "Asha", "9000000000")))
        assertTrue(d is Decision.AutoCustomer); assertEquals("x", (d as Decision.AutoCustomer).customerId)
    }

    @Test fun `duplicate names never auto-match`() {
        val d = m.decide(RecordingFacts("Ramesh Kumar", null, t0, null, null), emptyList(), listOf(CustomerCandidate("x", "Ramesh Kumar", null), CustomerCandidate("y", "ramesh  kumar", null)))
        assertTrue("got $d", d is Decision.NeedsReview)
        assertEquals(2, (d as Decision.NeedsReview).customerCandidates.size)
    }

    @Test fun `unique name auto-matches customer`() {
        val d = m.decide(RecordingFacts("Priya Raman", null, t0, null, null), emptyList(), listOf(CustomerCandidate("x", "Priya Raman", null)))
        assertTrue(d is Decision.AutoCustomer)
    }

    @Test fun `nothing to go on`() {
        assertEquals(Decision.NoMatch, m.decide(RecordingFacts(null, null, null, null, null), emptyList(), listOf(CustomerCandidate("x", "A", "1234567"))))
    }
}
