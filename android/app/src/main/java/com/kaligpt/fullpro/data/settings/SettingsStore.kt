package com.kaligpt.fullpro.data.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

data class AppSettings(
    val backendUrl: String = "http://10.0.2.2:8000",
    val backendApiKey: String = "",
    val provider: String = "openrouter",
    val model: String = "openrouter/free",
    val language: String = "en",
    val streamResponses: Boolean = true
)

class SettingsStore(context: Context) {
    private val prefs: SharedPreferences = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "kaligpt_secure_prefs",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    } catch (_: Exception) {
        // Fallback for environments where encrypted prefs cannot initialize.
        context.getSharedPreferences("kaligpt_prefs_fallback", Context.MODE_PRIVATE)
    }

    fun load(): AppSettings = AppSettings(
        backendUrl = prefs.getString(KEY_BACKEND_URL, AppSettings().backendUrl) ?: AppSettings().backendUrl,
        backendApiKey = prefs.getString(KEY_BACKEND_API_KEY, "") ?: "",
        provider = prefs.getString(KEY_PROVIDER, AppSettings().provider) ?: AppSettings().provider,
        model = prefs.getString(KEY_MODEL, AppSettings().model) ?: AppSettings().model,
        language = prefs.getString(KEY_LANGUAGE, "en") ?: "en",
        streamResponses = prefs.getBoolean(KEY_STREAM, true)
    )

    fun save(settings: AppSettings) {
        prefs.edit()
            .putString(KEY_BACKEND_URL, settings.backendUrl.trim().trimEnd('/'))
            .putString(KEY_BACKEND_API_KEY, settings.backendApiKey.trim())
            .putString(KEY_PROVIDER, settings.provider.trim().ifBlank { "openrouter" })
            .putString(KEY_MODEL, settings.model.trim().ifBlank { "openrouter/free" })
            .putString(KEY_LANGUAGE, settings.language)
            .putBoolean(KEY_STREAM, settings.streamResponses)
            .apply()
    }

    companion object {
        private const val KEY_BACKEND_URL = "backend_url"
        private const val KEY_BACKEND_API_KEY = "backend_api_key"
        private const val KEY_PROVIDER = "provider"
        private const val KEY_MODEL = "model"
        private const val KEY_LANGUAGE = "language"
        private const val KEY_STREAM = "stream_responses"

        @Volatile private var INSTANCE: SettingsStore? = null
        fun get(context: Context): SettingsStore = INSTANCE ?: synchronized(this) {
            INSTANCE ?: SettingsStore(context.applicationContext).also { INSTANCE = it }
        }
    }
}
