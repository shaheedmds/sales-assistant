package com.salesassistant.data.remote

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject

@Serializable data class RegisterRequest(val email: String, val password: String, val name: String, val timezone: String)
@Serializable data class LoginRequest(val email: String, val password: String)
@Serializable data class RefreshRequest(@SerialName("refresh_token") val refreshToken: String)
@Serializable data class TokenPairDto(
    @SerialName("access_token") val accessToken: String,
    @SerialName("refresh_token") val refreshToken: String,
    @SerialName("expires_in") val expiresIn: Int = 900,
)

@Serializable data class WorkingHoursDto(val start: String, val end: String, val days: List<Int>)
@Serializable data class UserUpdateDto(
    val name: String? = null,
    val timezone: String? = null,
    @SerialName("working_hours") val workingHours: WorkingHoursDto? = null,
    @SerialName("cloud_processing_enabled") val cloudProcessingEnabled: Boolean? = null,
    @SerialName("recording_retention_days") val recordingRetentionDays: Int? = null,
    @SerialName("ai_language") val aiLanguage: String? = null,
)
@Serializable data class UserDto(
    val id: String, val email: String, val name: String, val timezone: String,
    @SerialName("cloud_processing_enabled") val cloudProcessingEnabled: Boolean,
)

@Serializable data class CustomerDto(
    val id: String,
    val name: String,
    @SerialName("phone_number") val phoneNumber: String? = null,
    val email: String? = null,
    val company: String? = null,
    val address: String? = null,
    val location: String? = null,
    @SerialName("customer_type") val customerType: String? = null,
    val status: String = "new",
    @SerialName("products_of_interest") val productsOfInterest: List<String> = emptyList(),
    val budget: String? = null,
    @SerialName("purchase_timeline") val purchaseTimeline: String? = null,
    val notes: String? = null,
)

@Serializable data class CallDto(
    val id: String,
    @SerialName("customer_id") val customerId: String? = null,
    @SerialName("phone_number") val phoneNumber: String? = null,
    @SerialName("call_type") val callType: String,
    @SerialName("call_status") val callStatus: String,
    @SerialName("start_time") val startTime: String,
    @SerialName("end_time") val endTime: String? = null,
    @SerialName("duration_sec") val durationSec: Long? = null,
    val source: String,
    @SerialName("processing_status") val processingStatus: String? = null,
)

@Serializable data class RecordingDto(
    val id: String,
    @SerialName("call_id") val callId: String? = null,
    @SerialName("file_name") val fileName: String,
    @SerialName("processing_status") val processingStatus: String,
    @SerialName("cloud_storage_key") val cloudStorageKey: String? = null,
)

@Serializable data class ProcessRequest(@SerialName("from_stage") val fromStage: String? = null)
@Serializable data class ProcessResponse(@SerialName("call_id") val callId: String, val status: String)

@Serializable data class StageDto(
    val stage: String,
    val status: String,
    val attempts: Int = 0,
    @SerialName("error_code") val errorCode: String? = null,
    @SerialName("error_message") val errorMessage: String? = null,
)
@Serializable data class PipelineDto(
    @SerialName("call_id") val callId: String,
    @SerialName("processing_status") val processingStatus: String,
    val stages: List<StageDto> = emptyList(),
)

@Serializable data class SegmentDto(val id: Int, val speaker: String, val start: Double, val end: Double, val text: String)
@Serializable data class TranscriptDto(
    @SerialName("call_id") val callId: String,
    @SerialName("full_text") val fullText: String,
    val language: String? = null,
    val segments: List<SegmentDto>,
    @SerialName("speaker_labels") val speakerLabels: Map<String, String> = emptyMap(),
    @SerialName("edited_by_user") val editedByUser: Boolean = false,
)
@Serializable data class TranscriptUpdateDto(
    val segments: List<SegmentDto>,
    @SerialName("speaker_labels") val speakerLabels: Map<String, String>,
)

@Serializable data class ActionDto(
    val id: String,
    @SerialName("customer_id") val customerId: String,
    @SerialName("call_id") val callId: String? = null,
    val title: String,
    val description: String? = null,
    val reason: String? = null,
    val priority: String,
    @SerialName("action_type") val actionType: String,
    @SerialName("source_type") val sourceType: String,
    @SerialName("due_date") val dueDate: String? = null,
    @SerialName("due_time") val dueTime: String? = null,
    @SerialName("date_phrase") val datePhrase: String? = null,
    @SerialName("date_ambiguous") val dateAmbiguous: Boolean = false,
    @SerialName("suggested_time") val suggestedTime: String? = null,
    @SerialName("expected_outcome") val expectedOutcome: String? = null,
    val confidence: Double = 0.0,
    val status: String,
    @SerialName("requires_approval") val requiresApproval: Boolean = true,
    @SerialName("dedupe_key") val dedupeKey: String,
    @SerialName("evidence_segment_ids") val evidenceSegmentIds: List<Int> = emptyList(),
)

@Serializable data class ActionUpdateDto(
    val title: String? = null,
    val description: String? = null,
    val priority: String? = null,
    @SerialName("due_date") val dueDate: String? = null,
    @SerialName("due_time") val dueTime: String? = null,
    val status: String? = null,
)

@Serializable data class FeedbackDto(
    @SerialName("feedback_type") val feedbackType: String,
    @SerialName("user_comment") val userComment: String? = null,
)

@Serializable data class MemoryDto(
    val id: String,
    @SerialName("customer_id") val customerId: String,
    val fact: String,
    val category: String,
    @SerialName("value_key") val valueKey: String? = null,
    @SerialName("source_call_id") val sourceCallId: String? = null,
    val confidence: Double = 0.0,
    @SerialName("validity_status") val validityStatus: String,
    @SerialName("conflicts_with_id") val conflictsWithId: String? = null,
)

@Serializable data class DraftDto(
    val id: String,
    @SerialName("call_id") val callId: String,
    @SerialName("customer_id") val customerId: String? = null,
    val kind: String,
    val subject: String? = null,
    val body: String,
)

@Serializable data class ErrorEnvelope(val error: ErrorBody)
@Serializable data class ErrorBody(val code: String, val message: String, val details: JsonObject? = null)
