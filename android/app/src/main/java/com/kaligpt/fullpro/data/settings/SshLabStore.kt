package com.kaligpt.fullpro.data.settings

import android.content.Context
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json

/**
 * A configured external SSH lab (Tier C). SECURITY MODEL:
 *  - Only an ssh HOST ALIAS is stored — the alias must already exist in the
 *    user's ~/.ssh/config INSIDE Termux, where authentication (key, port,
 *    user, jump host) is configured by the user. KaliGPT never sees or stores
 *    credentials, keys, passwords, or IP:port pairs.
 *  - The alias is validated against a strict character class ([A-Za-z0-9._-],
 *    no @, no whitespace) because it is passed through the RUN_COMMAND
 *    intent to the runner, which enforces its own allowlist too.
 */
@Serializable
data class SshLabDto(
    val id: String,
    val alias: String,          // ~/.ssh/config Host alias inside Termux
    val note: String,           // free text: why this lab is authorized
    val userConfirmedAuthorization: Boolean
) {
    val isValid: Boolean
        get() = id.isNotBlank() && alias.isNotBlank() && userConfirmedAuthorization
}

/**
 * Encrypted persistence for SSH lab aliases (same pattern as LabConfigStore:
 * EncryptedSharedPreferences, no plaintext fallback, corrupt-data quarantine
 * by decode-to-default).
 */
class SshLabStore private constructor(appContext: Context) {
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
            val opened = SecurePrefs.open(context, SecurePrefs.SSH_LAB_NAME)
            prefs = opened
            storageError = null
            opened
        } catch (e: Exception) {
            failed = true
            storageError = e.message ?: "Encrypted SSH lab storage unavailable."
            null
        }
    }

    fun load(): List<SshLabDto> {
        val raw = p()?.getString(KEY_SSH_LABS, null) ?: return emptyList()
        return try {
            json.decodeFromString<List<SshLabDto>>(raw)
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun active(): SshLabDto? = load().firstOrNull { it.userConfirmedAuthorization }

    fun save(labs: List<SshLabDto>) {
        val store = p() ?: return
        try {
            store.putString(KEY_SSH_LABS, json.encodeToString(labs))
            store.apply()
            storageError = null
        } catch (e: Exception) {
            storageError = "Could not save SSH lab config: ${e.message}"
        }
    }

    companion object {
        const val ALIAS_RE = "^[A-Za-z0-9][A-Za-z0-9._-]*$"

        private const val KEY_SSH_LABS = "ssh_labs"
        private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }

        @Volatile private var INSTANCE: SshLabStore? = null
        fun get(context: Context): SshLabStore = INSTANCE ?: synchronized(this) {
            INSTANCE ?: SshLabStore(context.applicationContext).also { INSTANCE = it }
        }

        /** Strict alias allowlist: single token, no user@host, no metacharacters. */
        fun validAlias(alias: String): Boolean =
            alias.length in 1..63 && Regex(ALIAS_RE).matches(alias)
    }
}
