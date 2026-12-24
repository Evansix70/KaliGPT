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
}
