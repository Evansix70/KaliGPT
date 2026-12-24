package com.kaligpt.fullpro.data.repo

import com.kaligpt.fullpro.data.model.ChatMessageDto
import com.kaligpt.fullpro.data.settings.SecurePrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ChatHistoryCodecTest {

    @Test
    fun encodesAndDecodesChatHistory() {
        val original = listOf(
            ChatMessageDto("user", "Përshëndetje"),
            ChatMessageDto("assistant", "Jam gati të ndihmoj.")
        )
        val encoded = KaliGptRepository.encodeHistory(original)
        assertEquals(original, KaliGptRepository.decodeHistory(encoded))
    }

    @Test
    fun trimsHistoryToLast60Messages() {
        val messages = (1..100).map { ChatMessageDto("user", "msg $it") }
        val encoded = KaliGptRepository.encodeHistory(messages)
        val decoded = KaliGptRepository.decodeHistory(encoded)
        assertEquals(60, decoded.size)
        assertEquals("msg 41", decoded.first().content)
        assertEquals("msg 100", decoded.last().content)
    }

    @Test
    fun invalidJsonReturnsEmptyHistory() {
        assertTrue(KaliGptRepository.decodeHistory("{invalid").isEmpty())
    }

    @Test
    fun historyMigrationCopiesLegacyKey() {
        val secure = com.kaligpt.fullpro.data.settings.FakePrefStore()
        val changed = SecurePrefs.migrateFromMap(
            secure,
            mapOf("chat_history" to KaliGptRepository.encodeHistory(listOf(ChatMessageDto("user", "hi")))),
            listOf("chat_history")
        )
        assertTrue(changed)
        assertEquals("hi", KaliGptRepository.decodeHistory(secure.getString("chat_history", "") ?: "").first().content)
    }

    // ---- F1 stability: sanitize + request window ----

    @Test
    fun sanitizeDropsErrorAndBlankMessages() {
        val messages = listOf(
            ChatMessageDto("user", "hi"),
            ChatMessageDto("assistant", ""),
            ChatMessageDto("assistant", "Error: connection failed"),
            ChatMessageDto("assistant", "real answer"),
            ChatMessageDto("system", "ignored role")
        )
        val sanitized = KaliGptRepository.sanitizeHistory(messages)
        assertEquals(listOf("hi", "real answer"), sanitized.map { it.content })
    }

    @Test
    fun sanitizeTruncatesOverlongMessages() {
        val long = "x".repeat(KaliGptRepository.MAX_MESSAGE_CHARS + 500)
        val sanitized = KaliGptRepository.sanitizeHistory(listOf(ChatMessageDto("user", long)))
        assertEquals(KaliGptRepository.MAX_MESSAGE_CHARS, sanitized.first().content.length)
    }

    @Test
    fun requestHistoryCapsAt20Messages() {
        val messages = (1..50).map { ChatMessageDto(if (it % 2 == 0) "assistant" else "user", "m$it") }
        val requested = KaliGptRepository.requestHistory(messages)
        assertEquals(20, requested.size)
        assertEquals("m31", requested.first().content)
        assertEquals("m50", requested.last().content)
    }

    @Test
    fun encodeDecodeRoundTripsSanitizedHistory() {
        val messages = listOf(
            ChatMessageDto("user", "Përshëndetje"),
            ChatMessageDto("assistant", "Error: dropped"),
            ChatMessageDto("assistant", "Përgjigje")
        )
        val encoded = KaliGptRepository.encodeHistory(KaliGptRepository.sanitizeHistory(messages))
        val decoded = KaliGptRepository.decodeHistory(encoded)
        assertEquals(listOf("Përshëndetje", "Përgjigje"), decoded.map { it.content })
    }
}
