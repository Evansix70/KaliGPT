package com.kaligpt.fullpro.data.api

import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import com.kaligpt.fullpro.data.settings.AppSettings
import com.kaligpt.fullpro.util.EndpointPolicy
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import java.util.concurrent.TimeUnit

/** Last observed quota headers from the backend (informational only). */
object RateLimitState {
    @Volatile var remaining: Int? = null
    @Volatile var resetSeconds: Int? = null
}

object ApiClient {
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    @Volatile private var cachedBaseUrl: String? = null
    @Volatile private var cachedKey: String? = null
    @Volatile private var cachedApi: KaliGptApi? = null

    fun get(settings: AppSettings): KaliGptApi {
        val baseUrl = normalizeBaseUrl(settings.backendUrl).getOrThrow()
        val key = settings.backendApiKey.trim()
        val existing = cachedApi
        if (existing != null && cachedBaseUrl == baseUrl && cachedKey == key) return existing
        synchronized(this) {
            val again = cachedApi
            if (again != null && cachedBaseUrl == baseUrl && cachedKey == key) return again
            val api = build(baseUrl, key)
            cachedApi = api
            cachedBaseUrl = baseUrl
            cachedKey = key
            return api
        }
    }

    fun invalidate() {
        synchronized(this) {
            cachedApi = null
            cachedBaseUrl = null
            cachedKey = null
        }
    }

    private fun build(baseUrl: String, apiKey: String): KaliGptApi {
        val authInterceptor = Interceptor { chain ->
            val reqBuilder = chain.request().newBuilder()
                .header("Accept", "application/json")
            if (apiKey.isNotBlank()) {
                reqBuilder.header("X-API-Key", apiKey)
            }
            val response = chain.proceed(reqBuilder.build())
            // Only chat responses update the chat quota displayed in ChatScreen.
            if (chain.request().url.encodedPath.contains("/chat")) {
                response.header("X-RateLimit-Remaining")?.toIntOrNull()?.let { RateLimitState.remaining = it }
                response.header("X-RateLimit-Reset")?.toIntOrNull()?.let { RateLimitState.resetSeconds = it }
            }
            response
        }
        val logging = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        }
        val client = OkHttpClient.Builder()
            .addInterceptor(authInterceptor)
            .addInterceptor(RetryPolicy.interceptor())
            .addInterceptor(logging)
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(90, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .build()

        return Retrofit.Builder()
            .baseUrl(baseUrl)
            .client(client)
            .addConverterFactory(json.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(KaliGptApi::class.java)
    }

    fun normalizeBaseUrl(url: String): Result<String> = EndpointPolicy.validate(url)
}
