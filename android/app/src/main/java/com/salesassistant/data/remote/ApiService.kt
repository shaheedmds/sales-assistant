package com.salesassistant.data.remote

import kotlinx.serialization.json.JsonObject
import okhttp3.MultipartBody
import okhttp3.RequestBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.Multipart
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Part
import retrofit2.http.Path
import retrofit2.http.Query

interface ApiService {
    @POST("api/v1/auth/register") suspend fun register(@Body body: RegisterRequest): TokenPairDto
    @POST("api/v1/auth/login") suspend fun login(@Body body: LoginRequest): TokenPairDto
    @POST("api/v1/auth/refresh") suspend fun refresh(@Body body: RefreshRequest): TokenPairDto
    @POST("api/v1/auth/logout") suspend fun logout(@Body body: RefreshRequest): Response<Unit>

    @GET("api/v1/me") suspend fun me(): UserDto
    @PUT("api/v1/me") suspend fun updateMe(@Body body: UserUpdateDto): UserDto
    @DELETE("api/v1/me") suspend fun deleteAccount(): Response<Unit>
    @GET("api/v1/me/export") suspend fun export(): JsonObject

    @POST("api/v1/customers") suspend fun upsertCustomer(@Body body: CustomerDto): CustomerDto
    @DELETE("api/v1/customers/{id}") suspend fun deleteCustomer(@Path("id") id: String): Response<Unit>
    @GET("api/v1/customers/{id}/memory") suspend fun memory(@Path("id") customerId: String): List<MemoryDto>

    @POST("api/v1/calls") suspend fun upsertCall(@Body body: CallDto): CallDto
    @GET("api/v1/calls/{id}/pipeline") suspend fun pipeline(@Path("id") callId: String): PipelineDto
    @GET("api/v1/calls/{id}/transcript") suspend fun transcript(@Path("id") callId: String): TranscriptDto
    @PUT("api/v1/calls/{id}/transcript") suspend fun updateTranscript(@Path("id") callId: String, @Body body: TranscriptUpdateDto): TranscriptDto
    @GET("api/v1/calls/{id}/analysis") suspend fun analysis(@Path("id") callId: String): JsonObject
    @POST("api/v1/calls/{id}/analyze") suspend fun analyze(@Path("id") callId: String, @Body body: ProcessRequest): ProcessResponse
    @GET("api/v1/calls/{id}/drafts") suspend fun drafts(@Path("id") callId: String): List<DraftDto>

    @Multipart
    @POST("api/v1/recordings/upload")
    suspend fun uploadRecording(
        @Part file: MultipartBody.Part,
        @Part("recording_id") recordingId: RequestBody,
        @Part("call_id") callId: RequestBody,
        @Part("checksum_sha256") checksum: RequestBody,
        @Part("duration_ms") durationMs: RequestBody?,
    ): Response<RecordingDto>

    @POST("api/v1/recordings/{id}/process") suspend fun process(@Path("id") recordingId: String, @Body body: ProcessRequest): ProcessResponse

    @GET("api/v1/actions") suspend fun actions(@Query("call_id") callId: String? = null, @Query("customer_id") customerId: String? = null): List<ActionDto>
    @POST("api/v1/actions") suspend fun createAction(@Body body: ActionDto): Response<ActionDto>
    @PUT("api/v1/actions/{id}") suspend fun updateAction(@Path("id") id: String, @Body body: ActionUpdateDto): ActionDto
    @POST("api/v1/actions/{id}/feedback") suspend fun feedback(@Path("id") id: String, @Body body: FeedbackDto): Response<Unit>
}
