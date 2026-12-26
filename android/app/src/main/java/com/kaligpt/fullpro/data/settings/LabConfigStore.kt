package com.kaligpt.fullpro.data.settings

import android.content.Context
import com.kaligpt.fullpro.util.LabConfig
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/** Serializable wire form of LabConfig for the encrypted store. */
@Serializable
data class LabConfigDto(
    val id: String,
    val name: String,
    val targets: List<String>,
    val authorizationNote: String,
    val userConfirmedAuthorization: Boolean
)

fun LabConfigDto.toLabConfig(): LabConfig = LabConfig(
    id = id,
    name = name,
    targets = targets,
    authorizationNote = authorizationNote,
    userConfirmedAuthorization = userConfirmedAuthorization
)

/**
 * Encrypted persistence for authorized labs. Same storage pattern as chat
 * history and reports cache: EncryptedSharedPreferences, no plaintext
 * fallback, corrupt-data quarantine by decode-to-default.
 */
class LabConfigStore private constructor(appContext: Context) {
    private val context = appContext.applicationContext
    private val store = SettingsStore.get(context)
    private var prefs: PrefStore? = null
    private var failed = false
    var storageError: String? = null
        private set

    private fun p(): PrefStore? {
        if (failed) return null
        prefs?.let { return it }
        return try {
            val opened = SecurePrefs.open(context, SecurePrefs.LAB_CONFIG_NAME)
            prefs = opened
            storageError = null
            opened
        } catch (e: Exception) {
            failed = true
            storageError = e.message ?: "Encrypted lab storage unavailable."
            null
        }
    }

    fun load(): List<LabConfigDto> {
        val raw = p()?.getString(KEY_LABS, null) ?: return emptyList()
        return try {
            json.decodeFromString<List<LabConfigDto>>(raw)
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun active(): LabConfigDto? = load().firstOrNull { it.userConfirmedAuthorization }

    fun save(labs: List<LabConfigDto>) {
        val store = p() ?: return
        try {
            store.putString(KEY_LABS, json.encodeToString(labs))
            store.apply()
            storageError = null
        } catch (e: Exception) {
            storageError = "Could not save lab config: ${e.message}"
        }
    }

    companion object {
        private const val KEY_LABS = "authorized_labs"
        private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

        @Volatile private var INSTANCE: LabConfigStore? = null
        fun get(context: Context): LabConfigStore = INSTANCE ?: synchronized(this) {
            INSTANCE ?: LabConfigStore(context.applicationContext).also { INSTANCE = it }
        }
    }
}
