package com.kaligpt.fullpro.ui.screens

import com.kaligpt.fullpro.data.model.ReportDto
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportDetailFormatTest {

    private fun payload(raw: String): JsonObject =
        Json.parseToJsonElement(raw).let { it as JsonObject }

    @Test
    fun formatsFindingsWithSeverityLineAndRule() {
        val report = ReportDto(
            id = "r1",
            type = "scan",
            createdAt = "2026-12-24T00:00:00Z",
            target = "https://example.com",
            summary = "2 finding(s).",
            payload = payload(
                """
                {
                  "findings": [
                    {"severity": "high", "line": 3, "message": "Missing CSP header.", "rule_id": "WEB-HEADER-CSP"},
                    {"severity": "info", "message": "Server header hidden.", "rule_id": "WEB-INFO"}
                  ],
                  "score": 78
                }
                """.trimIndent()
            )
        )
        val text = formatReportDetail(report)
        assertTrue(text.contains("[high line 3] Missing CSP header. (WEB-HEADER-CSP)"))
        assertTrue(text.contains("[info] Server header hidden. (WEB-INFO)"))
        assertTrue(text.contains("Score: 78"))
        assertFalse(text.contains("{"))
    }

    @Test
    fun analyzeReportWithoutScoreOrFindingsOmitsSections() {
        val report = ReportDto(
            id = "r2",
            type = "analyze",
            createdAt = "2026-12-24T00:00:00Z",
            target = "python snippet",
            summary = "Clean code.",
            payload = payload("""{"language": "python", "findings": []}""")
        )
        val text = formatReportDetail(report)
        assertTrue(text.contains("Type: ANALYZE"))
        assertFalse(text.contains("Findings:"))
        assertFalse(text.contains("Score:"))
    }

    @Test
    fun nullPayloadStillRendersHeader() {
        val report = ReportDto(id = "r3", type = "scan", createdAt = "t", target = "x", summary = "s", payload = null)
        val text = formatReportDetail(report)
        assertTrue(text.contains("ID: r3"))
        assertTrue(text.contains("Target: x"))
    }
}
