package com.salesassistant.data.repository

import com.salesassistant.core.common.AppError
import com.salesassistant.core.common.AppResult
import com.salesassistant.core.database.AppDatabase
import com.salesassistant.core.security.AuthTokens
import com.salesassistant.core.security.TokenStore
import com.salesassistant.data.local.prefs.UserPreferencesRepository
import com.salesassistant.data.remote.ApiClientProvider
import com.salesassistant.data.remote.ApiJson
import com.salesassistant.data.remote.ErrorEnvelope
import com.salesassistant.data.remote.LoginRequest
import com.salesassistant.data.remote.RefreshRequest
import com.salesassistant.data.remote.RegisterRequest
import com.salesassistant.data.remote.UserUpdateDto
import com.salesassistant.data.remote.WorkingHoursDto
import kotlinx.coroutines.flow.StateFlow
import retrofit2.HttpException
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AuthRepository @Inject constructor(
    private val api: ApiClientProvider,
    private val tokens: TokenStore,
    private val prefs: UserPreferencesRepository,
    private val db: AppDatabase,
    private val deletions: RemoteDeletionQueue,
) {
    val session: StateFlow<AuthTokens?> = tokens.tokens

    suspend fun login(email: String, password: String): AppResult<Unit> = call {
        val t = api.api().login(LoginRequest(email.trim(), password))
        tokens.save(AuthTokens(t.accessToken, t.refreshToken, email.trim()))
        pushSettings()
    }

    suspend fun register(email: String, password: String, name: String): AppResult<Unit> = call {
        val p = prefs.current()
        val t = api.api().register(RegisterRequest(email.trim(), password, name.trim(), p.timezone))
        tokens.save(AuthTokens(t.accessToken, t.refreshToken, email.trim()))
        pushSettings()
    }

    /** Mirrors privacy-relevant settings to the server (the server enforces cloud consent too). */
    suspend fun pushSettings(): AppResult<Unit> = call {
        if (tokens.tokens.value == null) return@call
        val p = prefs.current()
        fun hhmm(m: Int) = "%02d:%02d".format(m / 60, m % 60)
        api.api().updateMe(
            UserUpdateDto(
                name = p.userName.ifBlank { null }, timezone = p.timezone,
                workingHours = WorkingHoursDto(hhmm(p.workingHours.startMinutes), hhmm(p.workingHours.endMinutes), p.workingHours.days.sorted()),
                cloudProcessingEnabled = p.cloudProcessingEnabled, recordingRetentionDays = p.recordingRetentionDays, aiLanguage = p.aiLanguage,
            )
        )
    }

    suspend fun logout() {
        tokens.tokens.value?.let { t -> runCatching { api.api().logout(RefreshRequest(t.refreshToken)) } }
        tokens.clear()
    }

    /** Deletes the server account and every uploaded recording/transcript/derived record. */
    suspend fun deleteAccount(alsoDeleteLocal: Boolean): AppResult<Unit> {
        if (tokens.tokens.value != null) {
            val r = call { val resp = api.api().deleteAccount(); if (!resp.isSuccessful) throw HttpException(resp) }
            if (r is AppResult.Failure) return r
        }
        tokens.clear()
        if (alsoDeleteLocal) {
            db.clearAllTables()
            deletions.clear()
            prefs.clearAll()
        }
        return AppResult.Success(Unit)
    }

    suspend fun exportJson(): AppResult<String> = try {
        AppResult.Success(api.api().export().toString())
    } catch (e: Exception) {
        AppResult.Failure(AppError.Network("Export from server failed"))
    }

    private inline fun call(block: () -> Unit): AppResult<Unit> = try {
        block(); AppResult.Success(Unit)
    } catch (e: HttpException) {
        val msg = e.response()?.errorBody()?.string()?.let { runCatching { ApiJson.decodeFromString(ErrorEnvelope.serializer(), it).error.message }.getOrNull() }
        AppResult.Failure(if (e.code() == 401) AppError.Unauthorized(msg ?: "Wrong email or password") else AppError.Server(e.code().toString(), msg ?: "Server error"))
    } catch (e: IOException) {
        AppResult.Failure(AppError.Network("Could not reach the server"))
    } catch (e: IllegalArgumentException) {
        AppResult.Failure(AppError.Validation(e.message ?: "Invalid server address"))
    }
}
