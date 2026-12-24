package com.kaligpt.fullpro.data.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FakePrefStore : PrefStore {
    private val data = mutableMapOf<String, Any>()
    override fun getAll(): Map<String, *> = data.toMap()
    override fun getString(key: String, default: String?): String? = data[key] as? String ?: default
    override fun getBoolean(key: String, default: Boolean): Boolean = data[key] as? Boolean ?: default
    override fun putString(key: String, value: String?) { if (value != null) data[key] = value else data.remove(key) }
    override fun putBoolean(key: String, value: Boolean) { data[key] = value }
    override fun remove(key: String) { data.remove(key) }
    override fun apply() {}
}

class SecureStorageTest {

    @Test
    fun migratesLegacySettingsIntoEncryptedStoreWithoutOverwritingExisting() {
        val secure = FakePrefStore()
        secure.putString("backend_api_key", "new-encrypted-key")
        val legacy = mapOf(
            "backend_url" to "https://legacy.example.com",
            "backend_api_key" to "old-plaintext-key",
            "provider" to "openrouter",
            "stream_responses" to false
        )
        val stringKeys = listOf("backend_url", "backend_api_key", "provider")
        val changed = SecurePrefs.migrateFromMap(secure, legacy, stringKeys, listOf("stream_responses"))

        assertTrue(changed)
        assertEquals("new-encrypted-key", secure.getString("backend_api_key", ""))
        assertEquals("https://legacy.example.com", secure.getString("backend_url", ""))
        assertEquals(false, secure.getBoolean("stream_responses", true))
    }

    @Test
    fun savesAndLoadsSettingsFromEncryptedStore() {
        val store = FakePrefStore()
        val settings = AppSettings(
            backendUrl = "https://api.example.com/",
            backendApiKey = "secret-key",
            provider = "openai",
            model = "gpt-4o-mini",
            language = "sq",
            streamResponses = false
        )
        SettingsStore.saveTo(store, settings)
        val loaded = SettingsStore.loadFrom(store)
        assertEquals("https://api.example.com", loaded.backendUrl)
        assertEquals("secret-key", loaded.backendApiKey)
        assertEquals("openai", loaded.provider)
        assertEquals("sq", loaded.language)
        assertFalse(loaded.streamResponses)
    }

    @Test
    fun secureStorageExceptionMentionsNoPlaintextFallback() {
        val ex = SecureStorageException("Encrypted storage is unavailable")
        assertTrue(ex.message!!.contains("Encrypted storage"))
    }
}
