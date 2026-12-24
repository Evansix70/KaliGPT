package com.kaligpt.fullpro.data.api

import okhttp3.Interceptor
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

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

    fun interceptor(): Interceptor = Interceptor { chain ->
        var attemptsUsed = 0
        while (true) {
            try {
                return@Interceptor chain.proceed(chain.request())
            } catch (e: IOException) {
                if (!shouldRetry(chain.request().method(), attemptsUsed, e)) throw e
                attemptsUsed++
                try {
                    Thread.sleep(BACKOFF_MS)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    throw e
                }
            }
        }
    }

    /** Streaming chat requests get a longer read timeout than ordinary calls. */
    val streamTimeoutInterceptor: Interceptor = Interceptor { chain ->
        val req = chain.request()
        val adjusted = if (req.url.encodedPath.endsWith("/chat/stream")) {
            req.newBuilder().readTimeout(90, TimeUnit.SECONDS).build()
        } else {
            req
        }
        chain.proceed(adjusted)
    }
}
