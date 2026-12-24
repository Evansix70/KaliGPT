package com.kaligpt.fullpro.data.api

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ApiErrorParserTest {

    @Test
    fun parsesFastapiDetailFromErrorBody() {
        val body = """{"detail":"Blocked target: only public hosts may be scanned"}"""
        val msg = ApiErrorParser.friendlyMessage(400, body)
        assertTrue(msg.contains("Blocked target"))
        assertTrue(msg.contains("public hosts"))
    }

    @Test
    fun friendly401MentionsApiKey() {
        val msg = ApiErrorParser.friendlyMessage(401, """{"detail":"Invalid or missing X-API-Key"}""")
        assertTrue(msg.contains("X-API-Key"))
        assertTrue(msg.contains("Settings"))
    }

    @Test
    fun friendly429WithRetryAfter() {
        val msg = ApiErrorParser.friendlyMessage(429, null, retryAfterSeconds = "30")
        assertEquals("Rate limit exceeded. Try again in 30 s.", msg)
    }

    @Test
    fun friendly429WithoutRetryAfter() {
        val msg = ApiErrorParser.friendlyMessage(429, null)
        assertEquals("Rate limit exceeded. Try again later.", msg)
    }

    @Test
    fun friendly422ExplainsInvalidData() {
        val msg = ApiErrorParser.friendlyMessage(422, """[{"loc":["body"],"msg":"bad"}]""")
        assertTrue(msg.contains("Invalid request data"))
    }

    @Test
    fun genericHttpErrorIncludesCode() {
        val msg = ApiErrorParser.friendlyMessage(503, null)
        assertTrue(msg.contains("503"))
        assertTrue(msg.contains("Check backend URL"))
    }

    @Test
    fun exceptionMessageStripsNewlinesAndTruncates() {
        val raw = "Failed to connect to\nbackend/" + "x".repeat(400)
        val msg = ApiErrorParser.exceptionMessage(RuntimeException(raw))
        assertTrue(msg.length <= 300)
        assertTrue(!msg.contains("\n"))
    }

    @Test
    fun exceptionMessageWithoutMessageUsesClassName() {
        val msg = ApiErrorParser.exceptionMessage(IllegalStateException())
        assertTrue(msg.isNotBlank())
    }

    @Test
    fun exceptionMessageUnwrapsJsonDetail() {
        val e = RuntimeException("""{"detail":"Rate limit exceeded. Try again later."}""")
        assertEquals("Rate limit exceeded. Try again later.", ApiErrorParser.exceptionMessage(e))
    }

    @Test
    fun parsesStructuredProviderKeyMissing() {
        val body = """{"error":{"code":"PROVIDER_KEY_MISSING","message":"OPENAI_API_KEY is not configured"}}"""
        val failure = ApiErrorParser.parse(502, body)
        assertEquals("PROVIDER_KEY_MISSING", failure.code)
        assertTrue(failure.message.contains("OPENAI_API_KEY"))
        assertTrue(failure.message.contains("backend env"))
    }

    @Test
    fun parsesUpstreamRateLimitWithRetryAfter() {
        val body = """{"error":{"code":"UPSTREAM_RATE_LIMIT","message":"slow down","retry_after":12}}"""
        val failure = ApiErrorParser.parse(429, body, retryAfterSeconds = "12")
        assertEquals("UPSTREAM_RATE_LIMIT", failure.code)
        assertEquals(12, failure.retryAfter)
        assertTrue(failure.message.contains("12 s"))
    }

    @Test
    fun redactsSecretsInErrorMessages() {
        val body = """{"error":{"code":"UPSTREAM_ERROR","message":"bad key sk-abcdefgh123456 or Bearer tokentokentoken"}}"""
        val failure = ApiErrorParser.parse(502, body)
        assertTrue(!failure.message.contains("sk-abcdefgh123456"))
        assertTrue(!failure.message.contains("tokentokentoken"))
    }

    @Test
    fun parsesStructuredSseError() {
        val failure = ApiErrorParser.parseSseError(
            """{"code":"MODEL_UNAVAILABLE","message":"model not found"}""",
            type = "model_unavailable"
        )
        assertEquals("MODEL_UNAVAILABLE", failure.code)
        assertTrue(failure.message.contains("Refresh the model catalog"))
    }

    @Test
    fun parsesRetryAfterFromStructuredBodyWhenHeaderIsMissing() {
        val body = """{"error":{"code":"UPSTREAM_RATE_LIMIT","message":"slow down","retry_after":9}}"""
        val failure = ApiErrorParser.parse(429, body)
        assertEquals(9, failure.retryAfter)
        assertTrue(failure.message.contains("9 s"))
    }

    @Test
    fun sseErrorUsesSameGuidanceAsHttpErrorAndRedactsSecrets() {
        val body = """{"code":"INVALID_MODEL","message":"bad key sk-abcdefgh123456"}"""
        val failure = ApiErrorParser.parseSseError(body, type = "invalid_model")
        assertEquals("INVALID_MODEL", failure.code)
        assertTrue(failure.message.contains("Choose one from Settings"))
        assertTrue(!failure.message.contains("sk-abcdefgh123456"))
    }
}
