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
}
