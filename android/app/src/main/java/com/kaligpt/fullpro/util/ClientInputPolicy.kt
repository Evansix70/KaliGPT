package com.kaligpt.fullpro.util

import java.net.URI

/** Client-side validation matching the backend's Pydantic contracts so users
 * get clear, immediate feedback instead of raw HTTP 422 JSON errors. */
object ClientInputPolicy {
    val ANALYZER_LANGUAGES = listOf("php", "python", "javascript", "html", "css")
    val CHAT_LANGUAGES = listOf("en", "sq")
    val PROVIDERS = listOf("openrouter", "openai")
    private val SCHEME_PREFIX = Regex("^([A-Za-z][A-Za-z0-9+.-]*):")
    private val MODEL_PATTERN = Regex("^[A-Za-z0-9._:/-]{1,120}$")

    fun normalizeChatLanguage(raw: String): Result<String> = runCatching {
        val lang = raw.trim().lowercase()
        if (lang !in CHAT_LANGUAGES) {
            throw IllegalArgumentException("Unsupported chat language '$lang'. Choose: en, sq.")
        }
        lang
    }

    fun normalizeProvider(raw: String): Result<String> = runCatching {
        val provider = raw.trim().lowercase()
        if (provider !in PROVIDERS) {
            throw IllegalArgumentException("Unsupported provider '$provider'. Choose: ${PROVIDERS.joinToString(", ")}.")
        }
        provider
    }

    /** Blank means "use backend default"; otherwise matches the backend model regex. */
    fun normalizeModel(raw: String): Result<String> = runCatching {
        val model = raw.trim()
        if (model.isEmpty()) return@runCatching ""
        if (!MODEL_PATTERN.matches(model)) {
            throw IllegalArgumentException("Invalid model name. Use letters, digits, '.', '_', ':', '/' or '-' (max 120 chars).")
        }
        model
    }

    fun normalizeAnalyzerLanguage(raw: String): Result<String> = runCatching {
        val lang = raw.trim().lowercase()
        if (lang !in ANALYZER_LANGUAGES) {
            throw IllegalArgumentException(
                "Unsupported language '$lang'. Choose: ${ANALYZER_LANGUAGES.joinToString(", ")}."
            )
        }
        lang
    }

    /** Normalizes a user-entered scan target the same way the backend does
     * (missing scheme defaults to https) and rejects malformed/credential URLs. */
    fun normalizeScanUrl(raw: String): Result<String> = runCatching {
        var u = raw.trim()
        if (u.isEmpty()) throw IllegalArgumentException("Enter a target URL.")
        // Reject explicit non-http(s) schemes before prepending https://, otherwise
        // "ftp://example.com" would silently become "https://ftp://example.com".
        val explicitScheme = SCHEME_PREFIX.find(u)?.groupValues?.get(1)?.lowercase()
        if (explicitScheme != null) {
            if (explicitScheme != "http" && explicitScheme != "https") {
                throw IllegalArgumentException("Only http/https target URLs are supported.")
            }
        } else {
            u = "https://$u"
        }
        val uri = try {
            URI.create(u)
        } catch (e: Exception) {
            throw IllegalArgumentException("Invalid target URL.", e)
        }
        val scheme = uri.scheme?.lowercase()
            ?: throw IllegalArgumentException("Invalid target URL scheme.")
        if (scheme != "http" && scheme != "https") {
            throw IllegalArgumentException("Only http/https target URLs are supported.")
        }
        val host = uri.host
        if (host.isNullOrBlank() || host.any { it.isWhitespace() }) {
            throw IllegalArgumentException("Target URL has no valid host.")
        }
        if (!uri.userInfo.isNullOrBlank()) {
            throw IllegalArgumentException("Credentials in target URL are not allowed.")
        }
        u
    }
}
