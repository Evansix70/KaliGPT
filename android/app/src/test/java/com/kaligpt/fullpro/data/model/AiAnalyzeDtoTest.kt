package com.kaligpt.fullpro.data.model

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AiAnalyzeDtoTest {

    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

    @Test
    fun parsesFullBackendResponse() {
        val raw = """
            {
              "language": "python",
              "summary": "Found 1 finding(s) in python code: 1 high.",
              "findings": [
                {"rule_id": "PY-EVAL", "severity": "high", "line": 1,
                 "message": "Use of eval/exec can lead to code injection.",
                 "recommendation": "Avoid eval/exec.", "snippet": "eval('x')"}
              ],
              "ai_summary": "1) Remove eval 2) Fix input validation. Verdict: fix needed.",
              "provider": "openrouter",
              "model": "openrouter/free",
              "report_id": "abc-123",
              "future_field": "ignored"
            }
        """.trimIndent()
        val dto = json.decodeFromString<AiAnalyzeResponseDto>(raw)
        assertEquals("python", dto.language)
        assertEquals(1, dto.findings.size)
        assertEquals("PY-EVAL", dto.findings.first().ruleId)
        assertTrue(dto.aiSummary.startsWith("1)"))
        assertEquals("openrouter", dto.provider)
        assertEquals("abc-123", dto.reportId)
    }

    @Test
    fun missingOptionalFieldsFallBackToDefaults() {
        val raw = """{"language": "css", "summary": "clean"}"""
        val dto = json.decodeFromString<AiAnalyzeResponseDto>(raw)
        assertEquals("css", dto.language)
        assertEquals("", dto.aiSummary)
        assertEquals("", dto.provider)
        assertEquals(null, dto.reportId)
        assertTrue(dto.findings.isEmpty())
    }
}
