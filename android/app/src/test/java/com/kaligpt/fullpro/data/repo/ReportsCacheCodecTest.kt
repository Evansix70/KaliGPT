package com.kaligpt.fullpro.data.repo

import com.kaligpt.fullpro.data.model.ReportDto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReportsCacheCodecTest {

    private fun report(id: String, type: String = "scan") = ReportDto(
        id = id,
        type = type,
        createdAt = "2026-12-25T00:00:00Z",
        target = "https://example.com",
        summary = "$id summary",
        payload = null
    )

    @Test
    fun encodesAndDecodesReportsRoundTrip() {
        val original = listOf(report("r1"), report("r2", "analyze"), report("r3"))
        val encoded = KaliGptRepository.encodeReports(original)
        assertEquals(original, KaliGptRepository.decodeReports(encoded))
    }

    @Test
    fun invalidJsonReturnsEmptyList() {
        assertTrue(KaliGptRepository.decodeReports("{invalid").isEmpty())
    }

    @Test
    fun capsCacheAt100NewestFirstReports() {
        val many = (1..150).map { report("r$it") }
        val cached = KaliGptRepository.trimReports(many)
        assertEquals(100, cached.size)
        // Reports are stored newest-first (list order preserved from backend).
        assertEquals("r1", cached.first().id)
        assertEquals("r100", cached.last().id)
    }

    @Test
    fun encodeDecodeKeepsPayloadFields() {
        val withPayload = ReportDto(
            id = "p1",
            type = "scan",
            createdAt = "t",
            target = "x",
            summary = "s",
            payload = kotlinx.serialization.json.Json.parseToJsonElement(
                """{"score": 90, "findings": []}"""
            ) as kotlinx.serialization.json.JsonObject
        )
        val decoded = KaliGptRepository.decodeReports(KaliGptRepository.encodeReports(listOf(withPayload)))
        assertEquals(withPayload, decoded.first())
    }
}
