package com.salesassistant.data.repository

import com.salesassistant.core.common.TimeProvider
import com.salesassistant.core.database.AppDatabase
import com.salesassistant.core.database.toDomain
import com.salesassistant.data.remote.ApiJson
import com.salesassistant.domain.model.CallAnalysis
import com.salesassistant.domain.model.Draft
import com.salesassistant.domain.model.Transcript
import com.salesassistant.domain.model.TranscriptSegment
import com.salesassistant.domain.repository.BackgroundScheduler
import com.salesassistant.domain.repository.InsightRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class InsightRepositoryImpl @Inject constructor(
    private val db: AppDatabase,
    private val time: TimeProvider,
    private val scheduler: BackgroundScheduler,
) : InsightRepository {
    override fun transcript(callId: String): Flow<Transcript?> = db.transcriptDao().observeForCall(callId).map { it?.toDomain() }

    override fun analysis(callId: String): Flow<CallAnalysis?> = db.analysisDao().observeForCall(callId).map { e ->
        e?.let { runCatching { ApiJson.decodeFromString(CallAnalysis.serializer(), it.structuredJson) }.getOrNull() }
    }

    override fun drafts(callId: String): Flow<List<Draft>> = db.draftDao().forCall(callId).map { l -> l.map { it.toDomain() } }

    override suspend fun saveTranscriptEdits(callId: String, segments: List<TranscriptSegment>, speakerLabels: Map<String, String>) {
        val t = db.transcriptDao().forCall(callId) ?: return
        db.transcriptDao().upsert(
            t.copy(segments = segments, speakerLabels = speakerLabels, fullText = segments.joinToString("\n") { it.text },
                editedByUser = true, pendingUpload = true, updatedAt = time.nowMillis())
        )
        scheduler.enqueueSync()
    }
}
