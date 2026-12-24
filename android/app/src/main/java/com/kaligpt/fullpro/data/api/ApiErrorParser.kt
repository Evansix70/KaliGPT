package com.kaligpt.fullpro.data.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** Turns HTTP error bodies and exceptions into short, actionable UI messages
 * without leaking raw JSON, stack traces, or credentials. */
object ApiErrorParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun friendlyMessage(code: Int, rawBody: String?, retryAfterSeconds: String? = null): String {
        if (code == 429) {
            val wait = retryAfterSeconds?.toIntOrNull()
            return if (wait != null && wait > 0) {
                "Rate limit exceeded. Try again in $wait s."
            } else {
                "Rate limit exceeded. Try again later."
            }
        }
        val detail = extractDetail(rawBody)
        return when {
            code == 401 -> "Unauthorized: check backend X-API-Key in Settings."
            code == 422 -> "Invalid request data. Check target URL, language, provider and model."
            !detail.isNullOrBlank() -> detail.replace('\n', ' ').take(300)
            else -> "HTTP $code. Check backend URL, network, and Settings."
        }
    }

    fun exceptionMessage(error: Throwable): String {
        val raw = error.message ?: error.javaClass.simpleName
        // Retrofit/OkHttp errors sometimes carry JSON detail; unwrap when possible.
        val unwrapped = extractDetail(raw) ?: raw
        return unwrapped.replace('\n', ' ').replace('\r', ' ').take(300)
    }

    private fun extractDetail(text: String?): String? {
        if (text.isNullOrBlank()) return null
        return try {
            val obj = json.parseToJsonElement(text).jsonObject
            (obj["detail"] as? JsonPrimitive)?.contentOrNull
        } catch (_: Exception) {
            null
        }
    }
}
