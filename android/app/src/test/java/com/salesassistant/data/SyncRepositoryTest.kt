package com.salesassistant.data

import com.salesassistant.core.common.AppError
import com.salesassistant.core.common.AppResult
import com.salesassistant.core.database.AppDatabase
import com.salesassistant.core.database.RecordingEntity
import com.salesassistant.core.security.AuthTokens
import com.salesassistant.data.local.prefs.UserPreferencesRepository
import com.salesassistant.data.remote.ApiClientProvider
import com.salesassistant.data.repository.PollResult
import com.salesassistant.data.repository.RemoteDeletionQueue
import com.salesassistant.data.repository.SyncRepository
import com.salesassistant.domain.model.ProcessingStatus
import com.salesassistant.domain.model.RecordingMatchStatus
import com.salesassistant.domain.model.RecordingOrigin
import com.salesassistant.domain.model.RecordingStatus
import kotlinx.coroutines.test.runTest
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class SyncRepositoryTest {
    private lateinit var db: AppDatabase
    private lateinit var server: MockWebServer
    private lateinit var prefs: UserPreferencesRepository
    private val tokens = FakeTokenStore(AuthTokens("access", "refresh", "me@example.com"))
    private lateinit var sync: SyncRepository

    @Before fun setUp() = runTest {
        db = TestDb.create(); server = MockWebServer().also { it.start() }
        prefs = TestDb.prefs().also { p -> p.update { it.copy(apiBaseUrl = "http://127.0.0.1:${server.port}/", cloudProcessingEnabled = true) } }
        sync = SyncRepository(TestDb.context, db, ApiClientProvider(prefs, tokens), prefs, TestDb.time(), RemoteDeletionQueue(TestDb.context))
    }
    @After fun tearDown() { server.shutdown(); db.close() }

    private suspend fun seedCall(): String {
        val c = TestDb.customer("Priya", "9000000001", id = "cust"); db.customerDao().upsert(c)
        val call = TestDb.call(c.id, c.phoneNumber, 1_700_000_000_000, 120, id = "call"); db.callDao().upsert(call)
        val f = File(TestDb.context.cacheDir, "r.m4a").apply { writeBytes(ByteArray(2048) { 1 }) }
        db.recordingDao().insert(RecordingEntity("rec", "call", android.net.Uri.fromFile(f).toString(), true, "r.m4a", "m4a", "audio/mp4", 120_000, 2048, "abc", null, null, null, null,
            RecordingOrigin.SHARE, RecordingMatchStatus.MANUAL, 1.0, RecordingStatus.IMPORTED, null, null, 0))
        db.callDao().setRecording("call", "rec")
        return "call"
    }

    @Test fun `refuses to upload when cloud processing is off`() = runTest {
        prefs.update { it.copy(cloudProcessingEnabled = false) }
        val r = sync.uploadAndProcess(seedCall(), null)
        assertTrue(r is AppResult.Failure && r.error is AppError.Validation)
        assertEquals(0, server.requestCount)
    }

    @Test fun `upload, duplicate on server is reused, then processing starts`() = runTest {
        val callId = seedCall()
        server.enqueue(MockResponse().setBody("""{"id":"cust","name":"Priya"}"""))
        server.enqueue(MockResponse().setBody("""{"id":"call","call_type":"incoming","call_status":"answered","start_time":"2023-11-14T22:13:20Z","source":"call_log"}"""))
        server.enqueue(MockResponse().setResponseCode(409).setBody("""{"error":{"code":"duplicate_recording","message":"dup","details":{"recording_id":"server-rec"}}}"""))
        server.enqueue(MockResponse().setResponseCode(202).setBody("""{"call_id":"call","status":"queued"}"""))
        val r = sync.uploadAndProcess(callId, null)
        assertTrue("$r", r is AppResult.Success)
        server.takeRequest(); server.takeRequest()
        val upload = server.takeRequest()
        assertEquals("/api/v1/recordings/upload", upload.path); assertEquals("Bearer access", upload.getHeader("Authorization"))
        assertTrue(upload.getHeader("Content-Type")!!.startsWith("multipart/form-data"))
        assertEquals("/api/v1/recordings/server-rec/process", server.takeRequest().path)
        assertEquals(ProcessingStatus.PROCESSING, db.callDao().get(callId)!!.processingStatus)
    }

    @Test fun `completed pipeline pulls transcript, analysis and actions`() = runTest {
        val callId = seedCall()
        server.enqueue(MockResponse().setBody("""{"call_id":"call","processing_status":"completed","stages":[]}"""))
        server.enqueue(MockResponse().setBody("""{"call_id":"call","full_text":"Hello","language":"en-IN","segments":[{"id":0,"speaker":"speaker_1","start":0.0,"end":1.5,"text":"Hello"}]}"""))
        server.enqueue(MockResponse().setBody("""{"call_id":"call","summary":"Wants a quote","sentiment":"positive","buying_intent":"high","budget":{"value":"₹5 lakh","segment_ids":[0],"start_sec":0.0,"confidence":0.9}}"""))
        server.enqueue(MockResponse().setBody("""[{"id":"a1","customer_id":"cust","call_id":"call","title":"Send quotation","priority":"critical","action_type":"send_quote","source_type":"salesperson_commitment","status":"suggested","dedupe_key":"send_quote:quotation-send"}]"""))
        server.enqueue(MockResponse().setBody("""[{"id":"m1","customer_id":"cust","fact":"Budget ₹5 lakh","category":"budget","validity_status":"active"}]"""))
        server.enqueue(MockResponse().setBody("""[]"""))
        val r = sync.poll(callId)
        assertEquals(AppResult.Success(PollResult.Completed), r)
        assertEquals("Hello", db.transcriptDao().forCall(callId)!!.fullText)
        assertEquals("high", db.analysisDao().forCall(callId)!!.buyingIntent)
        assertEquals("Send quotation", db.actionDao().get("a1")!!.title)
        assertEquals(ProcessingStatus.COMPLETED, db.callDao().get(callId)!!.processingStatus)
    }

    @Test fun `failed stage is surfaced, not reported as success`() = runTest {
        val callId = seedCall()
        server.enqueue(MockResponse().setBody("""{"call_id":"call","processing_status":"failed","stages":[{"stage":"transcribe","status":"failed","error_code":"stt_error","error_message":"Audio too noisy"}]}"""))
        val r = sync.poll(callId) as AppResult.Success
        assertTrue(r.value is PollResult.Failed)
        assertEquals(ProcessingStatus.FAILED, db.callDao().get(callId)!!.processingStatus)
        assertEquals("Audio too noisy", db.recordingDao().get("rec")!!.errorMessage)
    }

    @Test fun `network failure maps to a network error`() = runTest {
        val callId = seedCall()
        server.shutdown()
        val r = sync.poll(callId)
        assertTrue(r is AppResult.Failure && r.error is AppError.Network)
    }

    @Test fun `https is required for non-local servers`() {
        assertTrue(runCatching { ApiClientProvider.normalizeBaseUrl("http://example.com") }.isFailure)
        assertEquals("https://api.example.com/", ApiClientProvider.normalizeBaseUrl("https://api.example.com"))
    }
}
