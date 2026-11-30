package com.salesassistant.data

import com.salesassistant.data.remote.ActionDto
import com.salesassistant.data.remote.ApiJson
import com.salesassistant.data.remote.CallDto
import com.salesassistant.data.remote.CustomerDto
import com.salesassistant.data.remote.DraftDto
import com.salesassistant.data.remote.ErrorEnvelope
import com.salesassistant.data.remote.MemoryDto
import com.salesassistant.data.remote.PipelineDto
import com.salesassistant.data.remote.ProcessResponse
import com.salesassistant.data.remote.RecordingDto
import com.salesassistant.data.remote.TokenPairDto
import com.salesassistant.data.remote.TranscriptDto
import com.salesassistant.data.remote.UserDto
import com.salesassistant.data.repository.ActionRepositoryImpl
import com.salesassistant.data.repository.SyncRepository
import com.salesassistant.domain.model.ActionPriority
import com.salesassistant.domain.model.ActionType
import com.salesassistant.domain.model.CallAnalysis
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Decodes REAL backend responses (written by backend/tests/test_contract_fixtures.py after a full
 * pipeline run) with the app's DTOs. Pure JVM — no Robolectric needed.
 */
class ApiContractTest {
    private fun fixture(name: String): String =
        requireNotNull(javaClass.classLoader!!.getResource("contract/$name.json")) { "missing fixture $name" }.readText()

    @Test fun `auth, user, customer, call, recording`() {
        assertTrue(ApiJson.decodeFromString(TokenPairDto.serializer(), fixture("token_pair")).accessToken.isNotBlank())
        assertTrue(ApiJson.decodeFromString(UserDto.serializer(), fixture("user")).cloudProcessingEnabled)
        assertEquals("Priya Raman", ApiJson.decodeFromString(CustomerDto.serializer(), fixture("customer")).name)
        assertEquals("incoming", ApiJson.decodeFromString(CallDto.serializer(), fixture("call")).callType)
        assertNotNull(ApiJson.decodeFromString(RecordingDto.serializer(), fixture("recording")).cloudStorageKey)
        assertEquals("queued", ApiJson.decodeFromString(ProcessResponse.serializer(), fixture("process")).status)
    }

    @Test fun `duplicate upload error carries the existing recording id`() {
        val env = ApiJson.decodeFromString(ErrorEnvelope.serializer(), fixture("duplicate_error"))
        assertEquals("duplicate_recording", env.error.code)
        assertEquals(ApiJson.decodeFromString(RecordingDto.serializer(), fixture("recording")).id, env.error.details!!["recording_id"]!!.jsonPrimitive.content)
    }

    @Test fun `pipeline, transcript, memory, drafts`() {
        val p = ApiJson.decodeFromString(PipelineDto.serializer(), fixture("pipeline"))
        assertEquals("completed", p.processingStatus); assertEquals(9, p.stages.size)
        val t = ApiJson.decodeFromString(TranscriptDto.serializer(), fixture("transcript"))
        assertEquals(7, t.segments.size); assertEquals("speaker_1", t.segments[0].speaker)
        val mem = ApiJson.decodeFromString(ListSerializer(MemoryDto.serializer()), fixture("memory"))
        assertTrue(mem.any { it.category == "budget" && it.validityStatus == "active" })
        assertEquals(2, ApiJson.decodeFromString(ListSerializer(DraftDto.serializer()), fixture("drafts")).size)
    }

    @Test fun `analysis decodes into the domain model the UI renders`() {
        val a = ApiJson.decodeFromString(CallAnalysis.serializer(), fixture("analysis"))
        assertEquals("high", a.buyingIntent)
        assertEquals("₹5 lakh", a.budget!!.value); assertEquals(16.0, a.budget!!.startSec!!, 0.0)
        assertTrue(a.competitors.any { !it.grounded })      // unverified fact is visible to the UI as such
        assertEquals(setOf("salesperson", "customer"), a.commitments.map { it.owner }.toSet())
    }

    @Test fun `actions map onto local enums and share the dedupe algorithm`() {
        val actions = ApiJson.decodeFromString(ListSerializer(ActionDto.serializer()), fixture("actions"))
        assertEquals(3, actions.size)
        val quote = actions.first { it.actionType == "send_quote" }
        assertEquals(ActionPriority.CRITICAL, SyncRepository.enumOr(quote.priority, ActionPriority.LOW))
        assertEquals(ActionType.SEND_QUOTE, SyncRepository.enumOr(quote.actionType, ActionType.OTHER))
        assertEquals(null, quote.dueTime)                   // "this evening" → no invented time
        for (a in actions) {
            assertEquals("server and app compute the same dedupe key", a.dedupeKey,
                ActionRepositoryImpl.dedupeKey(SyncRepository.enumOr(a.actionType, ActionType.OTHER), a.title))
        }
    }
}
