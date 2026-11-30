package com.salesassistant.data.repository

import android.net.Uri
import androidx.room.withTransaction
import com.salesassistant.core.common.AppLog
import com.salesassistant.core.common.Ids
import com.salesassistant.core.common.PhoneNumbers
import com.salesassistant.core.common.TimeProvider
import com.salesassistant.core.database.AppDatabase
import com.salesassistant.core.database.CallEntity
import com.salesassistant.core.database.InteractionEntity
import com.salesassistant.core.database.RecordingEntity
import com.salesassistant.core.database.ScanStateEntity
import com.salesassistant.core.database.toDomain
import com.salesassistant.data.local.contacts.ContactsDataSource
import com.salesassistant.data.local.prefs.UserPreferencesRepository
import com.salesassistant.data.local.recordings.AudioMetadataReader
import com.salesassistant.data.local.recordings.DocumentAccess
import com.salesassistant.domain.model.Call
import com.salesassistant.domain.model.CallSource
import com.salesassistant.domain.model.CallStatus
import com.salesassistant.domain.model.CallType
import com.salesassistant.domain.model.InteractionType
import com.salesassistant.domain.model.ProcessingStatus
import com.salesassistant.domain.model.Recording
import com.salesassistant.domain.model.RecordingMatchStatus
import com.salesassistant.domain.model.RecordingOrigin
import com.salesassistant.domain.model.RecordingStatus
import com.salesassistant.domain.recording.RecordingFormats
import com.salesassistant.domain.recording.RecordingMatcher
import com.salesassistant.domain.recording.SamsungRecordingNameParser
import com.salesassistant.domain.repository.AssociationTarget
import com.salesassistant.domain.repository.BackgroundScheduler
import com.salesassistant.domain.repository.CallListItem
import com.salesassistant.domain.repository.ContactSuggestion
import com.salesassistant.domain.repository.ImportOutcome
import com.salesassistant.domain.repository.MatchSuggestions
import com.salesassistant.domain.repository.RecordingRepository
import com.salesassistant.domain.repository.ScanOutcome
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class RecordingRepositoryImpl @Inject constructor(
    private val db: AppDatabase,
    private val docs: DocumentAccess,
    private val metadata: AudioMetadataReader,
    private val contacts: ContactsDataSource,
    private val prefs: UserPreferencesRepository,
    private val time: TimeProvider,
    private val scheduler: BackgroundScheduler,
) : RecordingRepository {

    private val matcher = RecordingMatcher()
    /** Serialises imports so two scans can't race on the same file / checksum. */
    private val importLock = Mutex()

    override fun observeAll(): Flow<List<Recording>> = db.recordingDao().observeAll().map { l -> l.map { it.toDomain() } }
    override fun observe(id: String): Flow<Recording?> = db.recordingDao().observe(id).map { it?.toDomain() }
    override suspend fun get(id: String): Recording? = db.recordingDao().get(id)?.toDomain()
    override suspend fun forCall(callId: String): Recording? = db.recordingDao().forCall(callId)?.toDomain()
    override fun countNeedingReview(): Flow<Int> = db.recordingDao().countNeedingReview()

    override suspend fun connectFolder(treeUri: String): Boolean {
        val uri = Uri.parse(treeUri)
        if (!docs.takePersistable(uri)) return false
        val old = prefs.current().recordingTreeUri
        if (old != null && old != treeUri) docs.releasePersistable(Uri.parse(old))
        prefs.update { it.copy(recordingTreeUri = treeUri) }
        scheduler.schedulePeriodicScan(prefs.current().autoDiscoveryEnabled)
        return true
    }

    override suspend fun disconnectFolder() {
        prefs.current().recordingTreeUri?.let { docs.releasePersistable(Uri.parse(it)) }
        prefs.update { it.copy(recordingTreeUri = null) }
        scheduler.schedulePeriodicScan(false)
    }

    override suspend fun scanFolder(fullRescan: Boolean): ScanOutcome {
        val p = prefs.current()
        val tree = p.recordingTreeUri ?: return ScanOutcome.NotConfigured
        val treeUri = Uri.parse(tree)
        if (!docs.hasPersistedRead(treeUri)) return ScanOutcome.PermissionLost

        val now = time.nowMillis()
        val state = db.scanStateDao().get(tree)
        val cutoff = when {
            fullRescan -> 0L
            state == null -> now - p.importLookbackDays * DAY
            // Files can be finalised a while after the call; re-check a 2-day window.
            else -> state.lastScanAt - 2 * DAY
        }

        return try {
            val files = docs.listAudioInTree(treeUri)
            val known = db.recordingDao().allUris().toHashSet()
            val candidates = files
                .filter { RecordingFormats.isSupported(it.displayName, it.mimeType) }
                .filter { it.uri.toString() !in known }
                .filter { (it.lastModified ?: now) >= cutoff }
                .sortedBy { it.lastModified ?: 0 }
                .take(MAX_PER_SCAN)

            var imported = 0; var dup = 0; var failed = 0
            for (f in candidates) {
                when (import(f.uri.toString(), RecordingOrigin.FOLDER_SCAN)) {
                    is ImportOutcome.Imported -> imported++
                    is ImportOutcome.Duplicate -> dup++
                    else -> failed++
                }
            }
            db.scanStateDao().upsert(ScanStateEntity(tree, now, imported, null))
            AppLog.i(TAG, "Scan: ${files.size} files, ${candidates.size} new, $imported imported, $dup dup, $failed failed")
            ScanOutcome.Completed(files.size, imported, dup, failed)
        } catch (e: SecurityException) {
            db.scanStateDao().upsert(ScanStateEntity(tree, state?.lastScanAt ?: 0, 0, "permission"))
            ScanOutcome.PermissionLost
        } catch (e: Exception) {
            AppLog.e(TAG, "Scan failed", e)
            db.scanStateDao().upsert(ScanStateEntity(tree, state?.lastScanAt ?: 0, 0, e.javaClass.simpleName))
            ScanOutcome.Failed("Could not read the recordings folder")
        }
    }

    override suspend fun import(uri: String, origin: RecordingOrigin): ImportOutcome = importLock.withLock {
        val source = Uri.parse(uri)
        val info = docs.query(source) ?: return ImportOutcome.Failed("The file could not be opened. It may have been moved or deleted.")
        if (!RecordingFormats.isSupported(info.displayName, info.mimeType)) {
            return ImportOutcome.Unsupported(info.displayName, "Supported formats: ${RecordingFormats.supportedExtensions.sorted().joinToString()}")
        }
        if (info.size > MAX_FILE_BYTES) return ImportOutcome.Unsupported(info.displayName, "File is larger than 200 MB")

        db.recordingDao().byUri(uri)?.let { return ImportOutcome.Duplicate(it.id, info.displayName) }
        val checksum = docs.sha256(source) ?: return ImportOutcome.Failed("The file could not be read.")
        db.recordingDao().byChecksum(checksum)?.let { return ImportOutcome.Duplicate(it.id, info.displayName) }

        val id = Ids.newId()
        val ext = RecordingFormats.extensionOf(info.displayName).ifEmpty { "audio" }

        // Shared files come with a temporary grant → copy. Picked files get a persistable grant if possible.
        val (localUri, isCopy) = when (origin) {
            RecordingOrigin.SHARE -> (docs.copyToPrivate(source, "$id.$ext") ?: return ImportOutcome.Failed("Could not copy the shared file.")) to true
            RecordingOrigin.MANUAL_PICK -> if (docs.takePersistable(source)) source to false else
                (docs.copyToPrivate(source, "$id.$ext") ?: return ImportOutcome.Failed("Could not copy the file.")) to true
            RecordingOrigin.FOLDER_SCAN -> source to false
        }

        val zone = runCatching { ZoneId.of(prefs.current().timezone) }.getOrDefault(time.zone())
        val parsed = SamsungRecordingNameParser.parse(info.displayName, zone)
        val meta = metadata.read(localUri)
        val now = time.nowMillis()

        val base = RecordingEntity(
            id = id, callId = null, localUri = localUri.toString(), isAppCopy = isCopy,
            fileName = info.displayName, format = RecordingFormats.formatLabel(info.displayName, info.mimeType),
            mimeType = RecordingFormats.mimeFor(info.displayName, meta?.mimeType ?: info.mimeType),
            durationMs = meta?.durationMs, fileSize = info.size, checksum = checksum,
            parsedName = parsed.contactName, parsedNumber = parsed.phoneNumber, parsedTimestamp = parsed.timestamp,
            lastModified = info.lastModified, origin = origin, matchStatus = RecordingMatchStatus.UNMATCHED,
            matchConfidence = 0.0, status = RecordingStatus.IMPORTED, errorMessage = null, cloudStorageKey = null, createdAt = now,
        )

        if (meta == null || (meta.durationMs ?: 0) <= 0) {
            val corrupt = base.copy(status = RecordingStatus.UNSUPPORTED, errorMessage = "The audio could not be decoded. The file may be corrupted or use an unsupported codec.")
            db.recordingDao().insert(corrupt)
            return ImportOutcome.Corrupt(corrupt.toDomain())
        }

        db.recordingDao().insert(base)
        val summary = autoMatch(base)
        val stored = db.recordingDao().get(id)!!.toDomain()

        if (stored.callId != null) maybeAutoProcess(stored.callId)
        ImportOutcome.Imported(stored, summary)
    }

    /** Runs the matcher and applies only safe decisions. Returns a human-readable summary. */
    private suspend fun autoMatch(rec: RecordingEntity): String {
        val anchor = rec.parsedTimestamp ?: rec.lastModified ?: rec.createdAt
        val calls = db.callDao().between(anchor - 12 * HOUR, anchor + 12 * HOUR)
        val customersById = db.customerDao().all().associateBy { it.id }
        val decision = matcher.decide(
            RecordingMatcher.RecordingFacts(rec.parsedName, rec.parsedNumber, rec.parsedTimestamp, rec.lastModified, rec.durationMs),
            calls.map { c ->
                RecordingMatcher.CallCandidate(c.id, c.phoneNumber, c.customerId?.let { customersById[it]?.name }, c.startTime, c.durationSec, c.recordingId != null)
            },
            customersById.values.map { RecordingMatcher.CustomerCandidate(it.id, it.name, it.phoneNumber) },
        )
        return when (decision) {
            is RecordingMatcher.Decision.AutoCall -> {
                linkToCall(rec.id, decision.callId, RecordingMatchStatus.AUTO, decision.score)
                "Matched to call (${decision.reasons.joinToString()})"
            }
            is RecordingMatcher.Decision.AutoCustomer -> {
                val call = createCallFromRecording(rec, decision.customerId)
                linkToCall(rec.id, call.id, RecordingMatchStatus.AUTO, decision.score)
                "Matched to ${customersById[decision.customerId]?.name}: ${decision.reason}"
            }
            is RecordingMatcher.Decision.NeedsReview -> {
                db.recordingDao().setMatch(rec.id, null, RecordingMatchStatus.NEEDS_REVIEW, decision.callCandidates.firstOrNull()?.score ?: 0.0)
                "Please confirm who this call was with"
            }
            RecordingMatcher.Decision.NoMatch -> {
                db.recordingDao().setMatch(rec.id, null, RecordingMatchStatus.UNMATCHED, 0.0)
                "No matching call or customer found"
            }
        }
    }

    private suspend fun linkToCall(recordingId: String, callId: String, status: RecordingMatchStatus, score: Double) {
        db.withTransaction {
            val call = db.callDao().get(callId) ?: return@withTransaction
            // Never steal a call that already has another recording.
            if (call.recordingId != null && call.recordingId != recordingId) return@withTransaction
            val rec = db.recordingDao().get(recordingId) ?: return@withTransaction
            rec.callId?.takeIf { it != callId }?.let { db.callDao().setRecording(it, null) }
            db.recordingDao().setMatch(recordingId, callId, status, score)
            db.callDao().setRecording(callId, recordingId)
            if (call.durationSec == null && rec.durationMs != null) db.callDao().upsert(call.copy(recordingId = recordingId, durationSec = rec.durationMs / 1000))
            call.customerId?.let { cid ->
                db.interactionDao().upsert(
                    InteractionEntity(Ids.newId(), cid, callId, InteractionType.RECORDING_IMPORTED, "Recording “${rec.fileName}” attached", time.nowMillis(), "recording")
                )
                db.customerDao().touchInteraction(cid, call.startTime, time.nowMillis())
            }
        }
    }

    private suspend fun createCallFromRecording(rec: RecordingEntity, customerId: String): CallEntity {
        val customer = db.customerDao().get(customerId)
        val durationSec = rec.durationMs?.div(1000)
        val start = rec.parsedTimestamp ?: ((rec.lastModified ?: rec.createdAt) - (rec.durationMs ?: 0))
        val call = CallEntity(
            id = Ids.newId(), customerId = customerId,
            phoneNumber = rec.parsedNumber ?: customer?.phoneNumber, phoneNormalized = PhoneNumbers.normalize(rec.parsedNumber ?: customer?.phoneNumber),
            // Direction is not encoded in Samsung file names — be honest about it.
            callType = CallType.UNKNOWN, callStatus = CallStatus.ANSWERED,
            startTime = start, endTime = durationSec?.let { start + it * 1000 }, durationSec = durationSec,
            source = CallSource.RECORDING, recordingId = null, processingStatus = ProcessingStatus.NONE,
            isDemo = false, createdAt = time.nowMillis(),
        )
        db.callDao().upsert(call)
        return call
    }

    private suspend fun maybeAutoProcess(callId: String) {
        val p = prefs.current()
        val call = db.callDao().get(callId) ?: return
        if (p.cloudProcessingEnabled && p.autoProcessRecordings && call.customerId != null) {
            scheduler.enqueueAnalysis(callId)
        }
    }

    override suspend fun suggestions(recordingId: String): MatchSuggestions {
        val rec = db.recordingDao().get(recordingId) ?: return MatchSuggestions(emptyList(), emptyList(), null)
        val anchor = rec.parsedTimestamp ?: rec.lastModified ?: rec.createdAt
        val customers = db.customerDao().all().associateBy { it.id }
        val calls = db.callDao().between(anchor - 24 * HOUR, anchor + 24 * HOUR).filter { it.recordingId == null || it.recordingId == recordingId }
        val facts = RecordingMatcher.RecordingFacts(rec.parsedName, rec.parsedNumber, rec.parsedTimestamp, rec.lastModified, rec.durationMs)
        val scored = calls.map { c ->
            val s = matcher.scoreCall(facts, RecordingMatcher.CallCandidate(c.id, c.phoneNumber, c.customerId?.let { customers[it]?.name }, c.startTime, c.durationSec, false))
            CallListItem(c.toDomain(), c.customerId?.let { customers[it]?.toDomain() }, null) to s.score
        }.sortedByDescending { it.second }.take(8)

        val customerMatches = customers.values.filter { c ->
            (rec.parsedNumber != null && PhoneNumbers.sameNumber(c.phoneNumber, rec.parsedNumber)) ||
                (rec.parsedName != null && RecordingMatcher.nameKey(c.name) == RecordingMatcher.nameKey(rec.parsedName))
        }.map { it.toDomain() }

        val contact = when {
            customerMatches.isNotEmpty() -> null
            rec.parsedNumber != null -> contacts.lookup(rec.parsedNumber)
            rec.parsedName != null -> contacts.findByName(rec.parsedName).singleOrNull()
            else -> null
        }?.let { ContactSuggestion(it.displayName, it.phoneNumber, it.company, it.postalAddress, it.email) }

        return MatchSuggestions(scored, customerMatches, contact)
    }

    override suspend fun associate(recordingId: String, target: AssociationTarget): Call {
        val rec = requireNotNull(db.recordingDao().get(recordingId)) { "Recording not found" }
        val callId = when (target) {
            is AssociationTarget.ExistingCall -> {
                val call = requireNotNull(db.callDao().get(target.callId)) { "Call not found" }
                require(call.recordingId == null || call.recordingId == recordingId) { "That call already has a recording" }
                call.id
            }
            is AssociationTarget.ForCustomer -> {
                // Re-use the recording's current call if it already belongs to this customer.
                val existing = rec.callId?.let { db.callDao().get(it) }
                if (existing != null && existing.customerId == target.customerId) existing.id
                else createCallFromRecording(rec, target.customerId).id
            }
        }
        linkToCall(recordingId, callId, RecordingMatchStatus.MANUAL, 1.0)
        maybeAutoProcess(callId)
        return db.callDao().get(callId)!!.toDomain()
    }

    override suspend fun unlink(recordingId: String) {
        db.withTransaction {
            val rec = db.recordingDao().get(recordingId) ?: return@withTransaction
            rec.callId?.let { cid ->
                val call = db.callDao().get(cid)
                db.callDao().setRecording(cid, null)
                // A call that only existed because of this recording is removed with the link.
                if (call?.source == CallSource.RECORDING) db.callDao().delete(cid)
            }
            db.recordingDao().setMatch(recordingId, null, RecordingMatchStatus.NEEDS_REVIEW, 0.0)
        }
    }

    override suspend fun delete(recordingId: String) {
        val rec = db.recordingDao().get(recordingId) ?: return
        db.withTransaction {
            rec.callId?.let { db.callDao().setRecording(it, null) }
            db.recordingDao().delete(recordingId)
        }
        if (rec.isAppCopy) docs.deletePrivateCopy(Uri.parse(rec.localUri))
    }

    private companion object {
        const val TAG = "Recordings"
        const val HOUR = 3_600_000L
        const val DAY = 24 * HOUR
        const val MAX_PER_SCAN = 200
        const val MAX_FILE_BYTES = 200L * 1024 * 1024
    }
}
