package com.kaligpt.fullpro.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ClientInputPolicyTest {

    // ---- Analyzer language validation ----

    @Test
    fun acceptsAllSupportedAnalyzerLanguages() {
        for (lang in ClientInputPolicy.ANALYZER_LANGUAGES) {
            val result = ClientInputPolicy.normalizeAnalyzerLanguage(lang.uppercase() + "  ")
            assertTrue("Expected success for $lang", result.isSuccess)
            assertEquals(lang, result.getOrThrow())
        }
    }

    @Test
    fun rejectsUnsupportedAnalyzerLanguageWithClearMessage() {
        val result = ClientInputPolicy.normalizeAnalyzerLanguage("java")
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("Unsupported language 'java'"))
        assertTrue(result.exceptionOrNull()!!.message!!.contains("python"))
    }

    @Test
    fun rejectsEmptyAnalyzerLanguage() {
        assertTrue(ClientInputPolicy.normalizeAnalyzerLanguage("   ").isFailure)
    }

    // ---- Scan URL normalization ----

    @Test
    fun addsHttpsSchemeWhenMissing() {
        assertEquals(
            "https://example.com",
            ClientInputPolicy.normalizeScanUrl("example.com").getOrThrow()
        )
    }

    @Test
    fun keepsExplicitHttpsUrl() {
        assertEquals(
            "https://example.com/scan",
            ClientInputPolicy.normalizeScanUrl("https://example.com/scan").getOrThrow()
        )
    }

    @Test
    fun keepsExplicitHttpUrl() {
        // Backend decides whether plain http targets are acceptable; client only normalizes.
        assertEquals(
            "http://example.com",
            ClientInputPolicy.normalizeScanUrl("http://example.com").getOrThrow()
        )
    }

    @Test
    fun rejectsUnsupportedScheme() {
        assertTrue(ClientInputPolicy.normalizeScanUrl("ftp://example.com").isFailure)
        assertTrue(ClientInputPolicy.normalizeScanUrl("ftp:example.com").isFailure)
        assertTrue(ClientInputPolicy.normalizeScanUrl("file:///etc/passwd").isFailure)
    }

    @Test
    fun rejectsUrlWithoutHost() {
        assertTrue(ClientInputPolicy.normalizeScanUrl("https://").isFailure)
        assertTrue(ClientInputPolicy.normalizeScanUrl("   ").isFailure)
    }

    @Test
    fun rejectsCredentialsInUrl() {
        val result = ClientInputPolicy.normalizeScanUrl("https://user:pass@example.com")
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("Credentials"))
    }

    @Test
    fun rejectsMalformedUrl() {
        assertTrue(ClientInputPolicy.normalizeScanUrl("https://exa mple.com").isFailure)
    }

    // ---- Chat settings validation ----

    @Test
    fun validatesChatLanguage() {
        assertEquals("en", ClientInputPolicy.normalizeChatLanguage(" EN ").getOrThrow())
        assertEquals("sq", ClientInputPolicy.normalizeChatLanguage("SQ").getOrThrow())
        assertTrue(ClientInputPolicy.normalizeChatLanguage("de").isFailure)
    }

    @Test
    fun validatesProvider() {
        assertEquals("openai", ClientInputPolicy.normalizeProvider(" OpenAI ").getOrThrow())
        assertTrue(ClientInputPolicy.normalizeProvider("evil").isFailure)
    }

    @Test
    fun validatesModelAndAllowsBlankForBackendDefault() {
        assertEquals("", ClientInputPolicy.normalizeModel("  ").getOrThrow())
        assertEquals("meta-llama/llama-3.1-8b-instruct:free", ClientInputPolicy.normalizeModel(" meta-llama/llama-3.1-8b-instruct:free ").getOrThrow())
        assertTrue(ClientInputPolicy.normalizeModel("bad\nmodel").isFailure)
        assertTrue(ClientInputPolicy.normalizeModel("x".repeat(121)).isFailure)
    }
}
