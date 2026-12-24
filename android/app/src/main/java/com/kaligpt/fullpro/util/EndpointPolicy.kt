package com.kaligpt.fullpro.util

import java.net.URI

/** Enforces HTTPS for all remote backends. Cleartext HTTP is allowed only for
 * explicitly justified local development hosts. */
object EndpointPolicy {
    const val DEFAULT_LOCAL_URL = "http://10.0.2.2:8000"

    private val LOCAL_HOSTS = setOf("10.0.2.2", "127.0.0.1", "localhost", "::1", "[::1]")

    fun isLocalHost(host: String): Boolean = host.trim().lowercase() in LOCAL_HOSTS

    fun validate(raw: String): Result<String> = runCatching {
        var u = raw.trim()
        if (u.isEmpty()) u = DEFAULT_LOCAL_URL
        if (!u.startsWith("http://", ignoreCase = true) && !u.startsWith("https://", ignoreCase = true)) {
            val authority = u.substringBefore('/').substringBefore('@')
            val bareHost = authority.substringBeforeLast(':').trim().trim('[', ']')
            u = (if (isLocalHost(bareHost)) "http://" else "https://") + u
        }
        val uri = try {
            URI.create(u)
        } catch (e: Exception) {
            throw IllegalArgumentException("Invalid backend URL", e)
        }
        val scheme = uri.scheme?.lowercase()
            ?: throw IllegalArgumentException("Backend URL must start with https://")
        if (scheme != "https" && scheme != "http") {
            throw IllegalArgumentException("Only HTTPS is allowed for remote backends.")
        }
        val host = uri.host ?: throw IllegalArgumentException("Backend URL has no valid host.")
        if (!uri.userInfo.isNullOrBlank()) {
            throw IllegalArgumentException("Credentials in backend URL are forbidden; use the X-API-Key field.")
        }
        if (!uri.query.isNullOrBlank() || !uri.fragment.isNullOrBlank()) {
            throw IllegalArgumentException("Query or fragment in backend URL is forbidden (may leak secrets in logs).")
        }
        if (scheme == "http" && !isLocalHost(host)) {
            throw IllegalArgumentException("Cleartext HTTP is blocked for '$host'. Use HTTPS.")
        }
        u.trimEnd('/') + "/"
    }
}
