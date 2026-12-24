package com.kaligpt.fullpro.data.api

import okhttp3.Interceptor
import okhttp3.Request
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException

/** Recovers read-only requests after short internet interruptions.
 * POST requests are never auto-retried to avoid duplicating AI/scan operations. */
object RetryPolicy {
    const val MAX_RETRIES = 1
    private const val BACKOFF_MS = 300L

    fun shouldRetry(method: String, attemptsUsed: Int, error: Exception): Boolean =
        attemptsUsed < MAX_RETRIES &&
            method.equals("GET", ignoreCase = true) &&
            error is IOException &&
            (error is ConnectException || error is SocketTimeoutException)

    private fun methodOf(request: Request): String = request.method

    fun interceptor(): Interceptor = Interceptor { chain ->
        var attemptsUsed = 0
        var lastError: IOException? = null
        while (attemptsUsed <= MAX_RETRIES) {
            val request = chain.request()
            try {
                return@Interceptor chain.proceed(request)
            } catch (e: IOException) {
                if (!shouldRetry(methodOf(request), attemptsUsed, e)) throw e
                lastError = e
                attemptsUsed++
                try {
                    Thread.sleep(BACKOFF_MS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw e
                }
            }
        }
        throw lastError ?: IOException("Retry loop exited unexpectedly")
    }
}
