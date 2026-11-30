package com.salesassistant.core.security

import android.content.Context
import android.util.Base64
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import javax.inject.Inject
import javax.inject.Singleton

@Serializable
data class AuthTokens(val accessToken: String, val refreshToken: String, val email: String)

/** Stores API tokens encrypted with the Keystore. Never logs token values. */
interface TokenStore {
    val tokens: StateFlow<AuthTokens?>
    fun save(tokens: AuthTokens)
    fun clear()
}

@Singleton
class EncryptedTokenStore @Inject constructor(
    @ApplicationContext context: Context,
    private val cipher: SecretCipher,
) : TokenStore {
    private val file = File(context.noBackupFilesDir, "auth.bin")
    private val json = Json { ignoreUnknownKeys = true }
    private val state = MutableStateFlow(load())
    override val tokens: StateFlow<AuthTokens?> = state

    private fun load(): AuthTokens? = runCatching {
        if (!file.exists()) return null
        val plain = cipher.decrypt(Base64.decode(file.readText(), Base64.NO_WRAP))
        json.decodeFromString(AuthTokens.serializer(), plain.decodeToString())
    }.getOrNull()

    @Synchronized
    override fun save(tokens: AuthTokens) {
        val blob = cipher.encrypt(json.encodeToString(AuthTokens.serializer(), tokens).encodeToByteArray())
        file.writeText(Base64.encodeToString(blob, Base64.NO_WRAP))
        state.value = tokens
    }

    @Synchronized
    override fun clear() {
        file.delete()
        state.value = null
    }
}
