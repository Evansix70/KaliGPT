package com.kaligpt.fullpro.data.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException

class RetryPolicyTest {

    @Test
    fun retriesGetOnConnectExceptionOnce() {
        var attempts = 0
        val chain = object : okhttp3.Interceptor.Chain {
            override fun request() = okhttp3.Request.Builder().url("https://example.com/health").build()
            override fun proceed(request: okhttp3.Request): okhttp3.Response {
                attempts++
                throw ConnectException("refused")
            }
            override fun connection() = null
            override fun call() = throw UnsupportedOperationException()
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
        val chain = object : okhttp3.Interceptor.Chain {
            override fun request() = okhttp3.Request.Builder().url("https://example.com/health").build()
            override fun proceed(request: okhttp3.Request): okhttp3.Response {
                attempts++
                if (attempts == 1) throw SocketTimeoutException("timeout")
                return okhttp3.Response.Builder()
                    .request(request)
                    .protocol(okhttp3.Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .build()
            }
            override fun connection() = null
            override fun call() = throw UnsupportedOperationException()
        }
        val resp = RetryPolicy.interceptor().intercept(chain)
        assertEquals(200, resp.code)
        assertEquals(2, attempts)
    }

    @Test
    fun doesNotRetryPostRequests() {
        var attempts = 0
        val chain = object : okhttp3.Interceptor.Chain {
            override fun request() = okhttp3.Request.Builder()
                .url("https://example.com/api/v1/chat")
                .post(okhttp3.RequestBody.create(null, "{}"))
                .build()
            override fun proceed(request: okhttp3.Request): okhttp3.Response {
                attempts++
                throw ConnectException("refused")
            }
            override fun connection() = null
            override fun call() = throw UnsupportedOperationException()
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

