package com.kaligpt.fullpro.data.api

import okhttp3.Call
import okhttp3.Connection
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit

class RetryPolicyTest {

    /** Minimal OkHttp 4.12 Interceptor.Chain for JVM unit tests (includes timeout members). */
    private fun fakeChain(request: Request, proceed: (Request) -> Response): Interceptor.Chain =
        object : Interceptor.Chain {
            override fun request(): Request = request
            override fun proceed(request: Request): Response = proceed(request)
            override fun connection(): Connection? = null
            override fun call(): Call = throw UnsupportedOperationException()
            override fun connectTimeoutMillis(): Int = 15_000
            override fun withConnectTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
            override fun readTimeoutMillis(): Int = 90_000
            override fun withReadTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
            override fun writeTimeoutMillis(): Int = 30_000
            override fun withWriteTimeout(timeout: Int, unit: TimeUnit): Interceptor.Chain = this
        }

    @Test
    fun retriesGetOnConnectExceptionOnce() {
        var attempts = 0
        val request = Request.Builder().url("https://example.com/health").build()
        val chain = fakeChain(request) {
            attempts++
            throw ConnectException("refused")
        }
        try {
            RetryPolicy.interceptor().intercept(chain)
        } catch (_: IOException) {
        }
        assertEquals(2, attempts) // 1 original + 1 retry
    }

    @Test
    fun succeedsOnSecondAttemptAfterFailure() {
        var attempts = 0
        val request = Request.Builder().url("https://example.com/health").build()
        val chain = fakeChain(request) { r ->
            attempts++
            if (attempts == 1) throw SocketTimeoutException("timeout")
            Response.Builder()
                .request(r)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .build()
        }
        val resp = RetryPolicy.interceptor().intercept(chain)
        assertEquals(200, resp.code)
        assertEquals(2, attempts)
    }

    @Test
    fun doesNotRetryPostRequests() {
        var attempts = 0
        val request = Request.Builder()
            .url("https://example.com/api/v1/chat")
            .post("{}".toRequestBody("application/json".toMediaType()))
            .build()
        val chain = fakeChain(request) {
            attempts++
            throw ConnectException("refused")
        }
        try {
            RetryPolicy.interceptor().intercept(chain)
        } catch (_: IOException) {
        }
        assertEquals(1, attempts)
    }

    @Test
    fun shouldRetryOnlyForGetWithRetryableIOException() {
        assertTrue(RetryPolicy.shouldRetry("GET", 0, ConnectException()))
        assertTrue(RetryPolicy.shouldRetry("get", 0, SocketTimeoutException()))
        assertFalse(RetryPolicy.shouldRetry("GET", 1, ConnectException())) // attempts exhausted
        assertFalse(RetryPolicy.shouldRetry("POST", 0, ConnectException()))
        assertFalse(RetryPolicy.shouldRetry("GET", 0, IOException())) // non-retryable IO type
        assertFalse(RetryPolicy.shouldRetry("GET", 0, RuntimeException()))
    }
}
