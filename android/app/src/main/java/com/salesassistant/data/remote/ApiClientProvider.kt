package com.salesassistant.data.remote

import com.salesassistant.BuildConfig
import com.salesassistant.core.security.AuthTokens
import com.salesassistant.core.security.TokenStore
import com.salesassistant.data.local.prefs.UserPreferencesRepository
import retrofit2.converter.kotlinx.serialization.asConverterFactory
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import okhttp3.Authenticator
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

val ApiJson = Json { ignoreUnknownKeys = true; explicitNulls = false; encodeDefaults = true }

/**
 * Builds the Retrofit client for the base URL currently configured in Settings, and rebuilds it
 * when that URL changes. Enforces HTTPS for anything that isn't a local development host.
 */
@Singleton
class ApiClientProvider @Inject constructor(
    private val prefs: UserPreferencesRepository,
    private val tokens: TokenStore,
) {
    @Volatile private var cached: Pair<String, ApiService>? = null

    suspend fun api(): ApiService {
        val base = normalizeBaseUrl(prefs.current().apiBaseUrl)
        cached?.let { (url, svc) -> if (url == base) return svc }
        val svc = build(base)
        cached = base to svc
        return svc
    }

    fun isSignedIn(): Boolean = tokens.tokens.value != null

    private fun build(baseUrl: String): ApiService {
        val authInterceptor = Interceptor { chain ->
            val req = chain.request()
            val token = tokens.tokens.value?.accessToken
            if (token == null || req.url.encodedPath.contains("/auth/")) chain.proceed(req)
            else chain.proceed(req.newBuilder().header("Authorization", "Bearer $token").build())
        }
        val client = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(5, TimeUnit.MINUTES) // large recordings
            .addInterceptor(authInterceptor)
            .authenticator(RefreshAuthenticator(baseUrl))
            .apply {
                if (BuildConfig.DEBUG) addInterceptor(HttpLoggingInterceptor().apply {
                    // Headers/bodies may contain tokens or transcripts: log request lines only.
                    level = HttpLoggingInterceptor.Level.BASIC
                })
            }
            .build()
        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(ApiJson.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(ApiService::class.java)
    }

    /** On 401, exchanges the refresh token once (rotated by the server) and retries. */
    private inner class RefreshAuthenticator(private val baseUrl: String) : Authenticator {
        override fun authenticate(route: Route?, response: Response): Request? {
            if (response.request.url.encodedPath.contains("/auth/")) return null
            if (responseCount(response) >= 2) return null
            val current = tokens.tokens.value ?: return null
            synchronized(this) {
                val latest = tokens.tokens.value ?: return null
                // Another thread may already have refreshed.
                if (latest.accessToken != current.accessToken) {
                    return response.request.newBuilder().header("Authorization", "Bearer ${latest.accessToken}").build()
                }
                val refreshed = runCatching {
                    val plain = Retrofit.Builder().baseUrl(baseUrl).client(OkHttpClient())
                        .addConverterFactory(ApiJson.asConverterFactory("application/json".toMediaType())).build()
                        .create(ApiService::class.java)
                    runBlocking { plain.refresh(RefreshRequest(latest.refreshToken)) }
                }.getOrNull()
                if (refreshed == null) {
                    tokens.clear()
                    return null
                }
                tokens.save(AuthTokens(refreshed.accessToken, refreshed.refreshToken, latest.email))
                return response.request.newBuilder().header("Authorization", "Bearer ${refreshed.accessToken}").build()
            }
        }

        private fun responseCount(r: Response): Int {
            var n = 1; var p = r.priorResponse
            while (p != null) { n++; p = p.priorResponse }
            return n
        }
    }

    companion object {
        private val devHosts = setOf("10.0.2.2", "localhost", "127.0.0.1")

        fun normalizeBaseUrl(raw: String): String {
            val withSlash = if (raw.endsWith("/")) raw else "$raw/"
            val url = withSlash.toHttpUrl()
            require(url.isHttps || url.host in devHosts) { "The server address must use HTTPS" }
            return withSlash
        }
    }
}
