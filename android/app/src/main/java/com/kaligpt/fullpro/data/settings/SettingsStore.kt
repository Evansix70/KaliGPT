package com.kaligpt.fullpro.data.settings

import android.content.Context

data class AppSettings(
    // Local emulator host is the only cleartext exception; all other hosts require HTTPS.
    val backendUrl: String = "http://10.0.2.2:8000",
    val backendApiKey: String = "",
    val provider: String = "openrouter",
    val model: String = "openrouter/free",
    val language: String = "en",
    val streamResponses: Boolean = true
)

class SettingsStore private constructor(private val context: Context) {
    private var prefs: PrefStore? = null
    private var failed = false

    /** Non-null when encrypted storage is unavailable; secrets are never written in plaintext. */
    var storageError: String? = null
        private set

    private fun store(): PrefStore? {
        if (failed) return null
        prefs?.let { return it }
        return try {
            val opened = SecurePrefs.open(context, SecurePrefs.SETTINGS_NAME)
            SecurePrefs.migrateLegacy(
                context,
                opened,
                SecurePrefs.LEGACY_SETTINGS_NAME,
                STRING_KEYS,
                BOOLEAN_KEYS
            )
            prefs = opened
            storageError = null
            opened
        } catch (e: SecureStorageException) {
            failed = true
            storageError = e.message
            null
        }
    }

    fun load(): AppSettings {
        val p = store() ?: return AppSettings()
        return loadFrom(p)
    }

    @Throws(SecureStorageException::class)
    fun save(settings: AppSettings) {
        val p = store() ?: throw SecureStorageException(storageError ?: "Encrypted storage unavailable")
        try {
            saveTo(p, settings)
            storageError = null
        } catch (e: SecureStorageException) {
            throw e
        } catch (e: Exception) {
            throw SecureStorageException("Could not save encrypted settings: ${e.message}", e)
        }
    }

    companion object {
        private const val KEY_BACKEND_URL = "backend_url"
        private const val KEY_BACKEND_API_KEY = "backend_api_key"
        private const val KEY_PROVIDER = "provider"
        private const val KEY_MODEL = "model"
        private const val KEY_LANGUAGE = "language"
        private const val KEY_STREAM = "stream_responses"

        private val STRING_KEYS = listOf(
            KEY_BACKEND_URL, KEY_BACKEND_API_KEY, KEY_PROVIDER, KEY_MODEL, KEY_LANGUAGE
        )
        private val BOOLEAN_KEYS = listOf(KEY_STREAM)

        fun loadFrom(p: PrefStore): AppSettings = AppSettings(
            backendUrl = p.getString(KEY_BACKEND_URL, AppSettings().backendUrl) ?: AppSettings().backendUrl,
            backendApiKey = p.getString(KEY_BACKEND_API_KEY, "") ?: "",
            provider = p.getString(KEY_PROVIDER, AppSettings().provider) ?: AppSettings().provider,
            model = p.getString(KEY_MODEL, AppSettings().model) ?: AppSettings().model,
            language = p.getString(KEY_LANGUAGE, "en") ?: "en",
            streamResponses = p.getBoolean(KEY_STREAM, true)
        )

        fun saveTo(p: PrefStore, settings: AppSettings) {
            p.putString(KEY_BACKEND_URL, settings.backendUrl.trim().trimEnd('/'))
            p.putString(KEY_BACKEND_API_KEY, settings.backendApiKey.trim())
            p.putString(KEY_PROVIDER, settings.provider.trim().ifBlank { "openrouter" })
            p.putString(KEY_MODEL, settings.model.trim().ifBlank { "openrouter/free" })
            p.putString(KEY_LANGUAGE, settings.language)
            p.putBoolean(KEY_STREAM, settings.streamResponses)
            p.apply()
        }

        @Volatile private var INSTANCE: SettingsStore? = null
        fun get(context: Context): SettingsStore = INSTANCE ?: synchronized(this) {
            INSTANCE ?: SettingsStore(context.applicationContext).also { INSTANCE = it }
        }
    }
}
