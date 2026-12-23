package com.kaligpt.fullpro.data.api

import com.jakewharton.retrofit2.converter.kotlinx.serialization.asConverterFactory
import com.kaligpt.fullpro.data.settings.AppSettings
import kotlinx.serialization.json.Json
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.logging.HttpLoggingInterceptor
import retrofit2.Retrofit
import java.util.concurrent.TimeUnit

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
        val baseUrl = normalizeBaseUrl(settings.backendUrl)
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
            chain.proceed(reqBuilder.build())
        }
        val logging = HttpLoggingInterceptor().apply {
            level = HttpLoggingInterceptor.Level.BASIC
        }
        val client = OkHttpClient.Builder()
            .addInterceptor(authInterceptor)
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

    private fun normalizeBaseUrl(url: String): String {
        var u = url.trim()
        if (u.isEmpty()) u = "http://10.0.2.2:8000"
        if (!u.startsWith("http://") && !u.startsWith("https://")) {
            u = "http://$u"
        }
        if (!u.endsWith("/")) u = "$u/"
        return u
    }
}
