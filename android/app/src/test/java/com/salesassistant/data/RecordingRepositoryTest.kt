package com.salesassistant.data

import com.salesassistant.core.database.AppDatabase
import com.salesassistant.data.repository.RecordingRepositoryImpl
import com.salesassistant.domain.model.CallSource
import com.salesassistant.domain.model.RecordingMatchStatus
import com.salesassistant.domain.model.RecordingOrigin
import com.salesassistant.domain.model.RecordingStatus
import com.salesassistant.domain.repository.AssociationTarget
import com.salesassistant.domain.repository.ImportOutcome
import com.salesassistant.domain.repository.ScanOutcome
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
import java.time.LocalDateTime
import java.time.ZoneId

@RunWith(RobolectricTestRunner::class)
class RecordingRepositoryTest {
    private lateinit var db: AppDatabase
    private val docs = FakeDocumentAccess()
    private val meta = FakeAudioMetadata()
    private val scheduler = FakeScheduler()
    private lateinit var repo: RecordingRepositoryImpl
    private val ist = ZoneId.of("Asia/Kolkata")
    private val callStart = LocalDateTime.of(2026, 11, 28, 14, 30, 12).atZone(ist).toInstant().toEpochMilli()

    @Before fun setUp() = runTest {
        db = TestDb.create()
        repo = RecordingRepositoryImpl(db, docs, meta, FakeContacts(), TestDb.prefs(), TestDb.time(), scheduler)
    }
    @After fun tearDown() = db.close()

    private fun file(name: String, bytes: String = name, uri: String = "content://docs/$name", tree: String? = null, modified: Long? = callStart + 300_000) =
        uri.also { docs.add(it, FakeDocumentAccess.FakeFile(name, bytes.toByteArray(), "audio/mp4", modified), tree) }

    @Test fun `import extracts metadata and parses samsung name`() = runTest {
        val u = file("Call recording +919845012345_261128_143012.m4a")
        meta.durations[u] = 301_000
        val r = repo.import(u, RecordingOrigin.MANUAL_PICK)
        assertTrue(r is ImportOutcome.Imported)
        val rec = (r as ImportOutcome.Imported).recording
        assertEquals(301_000L, rec.durationMs); assertEquals("m4a", rec.format)
        assertEquals("+919845012345", rec.parsedNumber); assertEquals(callStart, rec.parsedTimestamp)
        assertEquals(64, rec.checksum.length)
        assertTrue(u in docs.persisted) // picked files keep a persistable grant
    }

    @Test fun `same content under another name is a duplicate`() = runTest {
        val a = file("a.m4a", bytes = "same"); val b = file("b.m4a", bytes = "same")
        assertTrue(repo.import(a, RecordingOrigin.MANUAL_PICK) is ImportOutcome.Imported)
        val dup = repo.import(b, RecordingOrigin.MANUAL_PICK)
        assertTrue(dup is ImportOutcome.Duplicate)
        assertEquals(1, db.recordingDao().allUris().size)
    }

    @Test fun `unsupported extension is refused and nothing stored`() = runTest {
        docs.add("content://docs/notes.pdf", FakeDocumentAccess.FakeFile("notes.pdf", "x".toByteArray(), "application/pdf"))
        assertTrue(repo.import("content://docs/notes.pdf", RecordingOrigin.MANUAL_PICK) is ImportOutcome.Unsupported)
        assertTrue(db.recordingDao().allUris().isEmpty())
    }

    @Test fun `corrupt audio is kept as unsupported so the user can see it`() = runTest {
        val u = file("corrupt.m4a")
        val r = repo.import(u, RecordingOrigin.MANUAL_PICK)
        assertTrue(r is ImportOutcome.Corrupt)
        assertEquals(RecordingStatus.UNSUPPORTED, db.recordingDao().byUri(u)!!.status)
    }

    @Test fun `missing file fails cleanly`() = runTest {
        assertTrue(repo.import("content://docs/gone.m4a", RecordingOrigin.MANUAL_PICK) is ImportOutcome.Failed)
    }

    @Test fun `shared files are copied into private storage`() = runTest {
        val u = file("Call recording Asha_261128_143012.m4a")
        val r = repo.import(u, RecordingOrigin.SHARE) as ImportOutcome.Imported
        assertTrue(r.recording.isAppCopy); assertTrue(r.recording.localUri.startsWith("file:///data/app/recordings/"))
    }

    @Test fun `auto-matches the call with the same number and time`() = runTest {
        val cust = TestDb.customer("Ramesh", "9845012345"); db.customerDao().upsert(cust)
        val call = TestDb.call(cust.id, "+91 98450 12345", callStart, 300); db.callDao().upsert(call)
        db.callDao().upsert(TestDb.call(null, "9000000000", callStart + 120_000, 60))
        val u = file("Call recording +919845012345_261128_143012.m4a"); meta.durations[u] = 300_000
        val rec = (repo.import(u, RecordingOrigin.FOLDER_SCAN) as ImportOutcome.Imported).recording
        assertEquals(call.id, rec.callId); assertEquals(RecordingMatchStatus.AUTO, rec.matchStatus)
        assertEquals(rec.id, db.callDao().get(call.id)!!.recordingId)
        assertEquals(1, db.interactionDao().countFor(call.id, "RECORDING_IMPORTED"))
    }

    @Test fun `ambiguous name never silently attaches`() = runTest {
        db.customerDao().upsert(TestDb.customer("Ramesh Kumar", "9845012345"))
        db.customerDao().upsert(TestDb.customer("Ramesh Kumar", "9845099999"))
        val u = file("Call recording Ramesh Kumar_261128_143012.m4a")
        val rec = (repo.import(u, RecordingOrigin.FOLDER_SCAN) as ImportOutcome.Imported).recording
        assertNull(rec.callId); assertEquals(RecordingMatchStatus.NEEDS_REVIEW, rec.matchStatus)
        assertEquals(2, repo.suggestions(rec.id).customers.size)
    }

    @Test fun `unique customer by number gets a call created from the recording`() = runTest {
        val cust = TestDb.customer("Priya", "+91 90000 00001"); db.customerDao().upsert(cust)
        val u = file("Call recording 9000000001_261128_143012.m4a"); meta.durations[u] = 125_000
        val rec = (repo.import(u, RecordingOrigin.FOLDER_SCAN) as ImportOutcome.Imported).recording
        val call = db.callDao().get(rec.callId!!)!!
        assertEquals(cust.id, call.customerId); assertEquals(CallSource.RECORDING, call.source)
        assertEquals(callStart, call.startTime); assertEquals(125L, call.durationSec)
    }

    @Test fun `manual association and unlink`() = runTest {
        val cust = TestDb.customer("Sana", null); db.customerDao().upsert(cust)
        val u = file("Voice 017.m4a")
        val rec = (repo.import(u, RecordingOrigin.MANUAL_PICK) as ImportOutcome.Imported).recording
        assertEquals(RecordingMatchStatus.UNMATCHED, rec.matchStatus)
        val call = repo.associate(rec.id, AssociationTarget.ForCustomer(cust.id))
        assertEquals(RecordingMatchStatus.MANUAL, db.recordingDao().get(rec.id)!!.matchStatus)
        assertEquals(rec.id, call.recordingId)
        repo.unlink(rec.id)
        assertNull(db.recordingDao().get(rec.id)!!.callId)
        assertNull("recording-derived call is removed", db.callDao().get(call.id))
    }

    @Test fun `cannot attach to a call that already has another recording`() = runTest {
        val call = TestDb.call(null, "9845012345", callStart, 60); db.callDao().upsert(call)
        val a = (repo.import(file("a.m4a", "a"), RecordingOrigin.MANUAL_PICK) as ImportOutcome.Imported).recording
        val b = (repo.import(file("b.m4a", "b"), RecordingOrigin.MANUAL_PICK) as ImportOutcome.Imported).recording
        repo.associate(a.id, AssociationTarget.ExistingCall(call.id))
        val err = runCatching { repo.associate(b.id, AssociationTarget.ExistingCall(call.id)) }.exceptionOrNull()
        assertNotNull(err)
    }

    @Test fun `auto-process only when cloud is enabled`() = runTest {
        val prefs = TestDb.prefs().also { p -> p.update { it.copy(cloudProcessingEnabled = true, autoProcessRecordings = true) } }
        val r2 = RecordingRepositoryImpl(db, docs, meta, FakeContacts(), prefs, TestDb.time(), scheduler)
        val cust = TestDb.customer("Priya", "9000000001"); db.customerDao().upsert(cust)
        r2.import(file("Call recording 9000000001_261128_143012.m4a"), RecordingOrigin.FOLDER_SCAN)
        assertEquals(1, scheduler.analyses.size)
    }

    @Test fun `folder scan imports new audio, skips old and non-audio, and detects lost permission`() = runTest {
        val tree = "content://tree/primary%3ARecordings%2FCall"
        assertEquals(ScanOutcome.NotConfigured, repo.scanFolder())
        assertTrue(repo.connectFolder(tree)); assertEquals(true, scheduler.periodic)
        val now = TestDb.time().nowMillis()
        file("new1.m4a", tree = tree, modified = now - 3_600_000)
        file("new2.amr", tree = tree, modified = now - 7_200_000)
        file("old.m4a", tree = tree, modified = now - 40L * 86_400_000)
        docs.add("content://docs/.nomedia", FakeDocumentAccess.FakeFile(".nomedia", ByteArray(0)), tree)
        val r = repo.scanFolder() as ScanOutcome.Completed
        assertEquals(2, r.imported)
        assertEquals(0, (repo.scanFolder() as ScanOutcome.Completed).imported) // idempotent
        assertEquals(1, (repo.scanFolder(fullRescan = true) as ScanOutcome.Completed).imported) // old one on full rescan
        docs.persisted.clear()
        assertEquals(ScanOutcome.PermissionLost, repo.scanFolder())
    }

    @Test fun `delete removes app copies but never originals`() = runTest {
        val shared = (repo.import(file("s.m4a", "s"), RecordingOrigin.SHARE) as ImportOutcome.Imported).recording
        val picked = (repo.import(file("p.m4a", "p"), RecordingOrigin.MANUAL_PICK) as ImportOutcome.Imported).recording
        repo.delete(shared.id); repo.delete(picked.id)
        assertTrue(docs.files.keys.none { it.startsWith("file:///data/app/recordings/") })
        assertTrue("original stays", "content://docs/p.m4a" in docs.files)
    }
}
