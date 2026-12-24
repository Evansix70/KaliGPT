package com.kaligpt.fullpro.data.api

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject

/** Typed failure carrying the backend's structured error code, if present. */
class ApiFailure(
    override val message: String,
    val code: String? = null,
    val retryAfter: Int? = null,
    cause: Throwable? = null
) : RuntimeException(message, cause)

/** Turns HTTP error bodies, SSE errors and exceptions into short, actionable UI
 * messages without leaking raw JSON, stack traces, or credentials. */
object ApiErrorParser {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    private val SECRET_PATTERNS = listOf(
        Regex("(?i)sk-[A-Za-z0-9_\\-]{8,}"),
        Regex("(?i)Bearer\\s+[A-Za-z0-9._\\-+/=]{8,}"),
        Regex("(?i)(api[_-]?key\\s*[:=]\\s*)[A-Za-z0-9._\\-+/=]{8,}")
    )

    fun friendlyMessage(code: Int, rawBody: String?, retryAfterSeconds: String? = null): String =
        parse(code, rawBody, retryAfterSeconds).message.orEmpty()

    fun parse(code: Int, rawBody: String?, retryAfterSeconds: String? = null): ApiFailure {
        val retryAfter = retryAfterSeconds?.toIntOrNull()?.takeIf { it > 0 }
            ?: extractRetryAfter(rawBody)
        val (errCode, rawDetail) = extractError(rawBody)
        val detail = redact(rawDetail)
        return ApiFailure(messageForCode(errCode, code, retryAfter, detail), code = errCode, retryAfter = retryAfter)
    }

    /** Parses SSE `error` payloads (string for legacy servers or structured object). */
    fun parseSseError(raw: String?, type: String? = null): ApiFailure {
        var code: String? = null
        var detail: String? = raw
        var retryAfter: Int? = null
        if (!raw.isNullOrBlank() && raw.trimStart().startsWith("{")) {
            try {
                val obj = json.parseToJsonElement(raw).jsonObject
                code = (obj["code"] as? JsonPrimitive)?.contentOrNull
                detail = (obj["message"] as? JsonPrimitive)?.contentOrNull ?: raw
                retryAfter = (obj["retry_after"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()?.takeIf { it > 0 }
            } catch (_: Exception) {
                // fall through to raw string
            }
        }
        code = code ?: type?.uppercase()
        val message = messageForCode(code, null, retryAfter, redact(detail))
        return ApiFailure(message, code = code, retryAfter = retryAfter)
    }

    fun exceptionMessage(error: Throwable): String {
        val raw = error.message ?: error.javaClass.simpleName
        val unwrapped = extractError(raw).second ?: raw
        return redact(unwrapped).orEmpty().replace('\n', ' ').replace('\r', ' ').take(300)
    }

    fun redact(text: String?): String? {
        if (text.isNullOrBlank()) return null
        var clean = text.replace('\n', ' ').replace('\r', ' ')
        for (pattern in SECRET_PATTERNS) clean = pattern.replace(clean, "[REDACTED]")
        return clean.trim()
    }

    private fun rateLimitMessage(retryAfter: Int?): String =
        if (retryAfter != null && retryAfter > 0) "Rate limit exceeded. Try again in $retryAfter s."
        else "Rate limit exceeded. Try again later."

    private fun messageForCode(
        errCode: String?,
        httpCode: Int?,
        retryAfter: Int?,
        detail: String?
    ): String = when (errCode) {
        "PROVIDER_KEY_MISSING" -> "AI provider API key is missing on the server. Configure OPENAI_API_KEY or OPENROUTER_API_KEY in backend env."
        "MODEL_UNAVAILABLE" -> "Selected model is unavailable. Refresh the model catalog in Settings."
        "UPSTREAM_RATE_LIMIT" -> "AI provider rate limit reached. Try again in ${retryAfter ?: 1} s."
        "UPSTREAM_TIMEOUT" -> "AI provider timed out. Try again."
        "CONTEXT_TOO_LONG" -> "Conversation context is too long. Clear chat history and retry."
        "INVALID_MODEL", "UNSUPPORTED_PROVIDER" -> "Invalid provider or model. Choose one from Settings."
        "AUTH_NOT_CONFIGURED" -> "Backend auth is not configured: set APP_API_KEY when APP_ENV=production."
        "RATE_LIMIT_EXCEEDED" -> rateLimitMessage(retryAfter)
        else -> when {
            httpCode == 429 -> rateLimitMessage(retryAfter)
            httpCode == 401 || httpCode == 403 -> "Unauthorized: check backend X-API-Key in Settings."
            httpCode == 422 -> "Invalid request data. Check target URL, language, provider and model."
            !detail.isNullOrBlank() -> detail.take(300)
            httpCode != null -> "HTTP $httpCode. Check backend URL, network, and Settings."
            else -> "AI request failed. Check backend and provider configuration."
        }
    }

    private fun extractRetryAfter(rawBody: String?): Int? {
        if (rawBody.isNullOrBlank()) return null
        return try {
            val root = json.parseToJsonElement(rawBody).jsonObject
            val obj = (root["error"] as? JsonObject) ?: (root["detail"] as? JsonObject) ?: root
            (obj["retry_after"] as? JsonPrimitive)?.contentOrNull?.toIntOrNull()?.takeIf { it > 0 }
        } catch (_: Exception) {
            null
        }
    }

    /** Returns (structured error code, message/detail) from error/detail payloads. */
    private fun extractError(text: String?): Pair<String?, String?> {
        if (text.isNullOrBlank()) return null to null
        return try {
            val root = json.parseToJsonElement(text).jsonObject
            val errorObj = root["error"] as? JsonObject
            val detailObj = root["detail"] as? JsonObject
            val obj = errorObj ?: detailObj
            if (obj != null) {
                val code = (obj["code"] as? JsonPrimitive)?.contentOrNull
                val message = (obj["message"] as? JsonPrimitive)?.contentOrNull
                    ?: (obj["detail"] as? JsonPrimitive)?.contentOrNull
                code to message
            } else {
                val detail = (root["detail"] as? JsonPrimitive)?.contentOrNull
                    ?: (root["message"] as? JsonPrimitive)?.contentOrNull
                null to detail
            }
        } catch (_: Exception) {
            null to null
        }
    }
}
