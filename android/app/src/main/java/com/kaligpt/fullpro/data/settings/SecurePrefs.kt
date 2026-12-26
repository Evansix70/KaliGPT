package com.kaligpt.fullpro.data.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/** Raised when encrypted storage cannot be initialized or accessed.
 * The app must NEVER fall back to plaintext storage for secrets. */
class SecureStorageException(message: String, cause: Throwable? = null) : Exception(message, cause)

/** Minimal SharedPreferences contract, injectable for pure-JVM tests. */
interface PrefStore {
    fun getAll(): Map<String, *>
    fun getString(key: String, default: String?): String?
    fun getBoolean(key: String, default: Boolean): Boolean
    fun putString(key: String, value: String?)
    fun putBoolean(key: String, value: Boolean)
    fun remove(key: String)
    fun apply()
}

fun SharedPreferences.asPrefStore(): PrefStore = object : PrefStore {
    override fun getAll(): Map<String, *> = this@asPrefStore.all
    override fun getString(key: String, default: String?): String? = this@asPrefStore.getString(key, default)
    override fun getBoolean(key: String, default: Boolean): Boolean = this@asPrefStore.getBoolean(key, default)
    override fun putString(key: String, value: String?) { this@asPrefStore.edit().putString(key, value).apply() }
    override fun putBoolean(key: String, value: Boolean) { this@asPrefStore.edit().putBoolean(key, value).apply() }
    override fun remove(key: String) { this@asPrefStore.edit().remove(key).apply() }
    override fun apply() { /* each mutation is applied immediately */ }
}

object SecurePrefs {
    const val SETTINGS_NAME = "kaligpt_secure_prefs"
    const val HISTORY_NAME = "kaligpt_encrypted_history"
    const val REPORTS_CACHE_NAME = "kaligpt_reports_cache"
    const val LAB_CONFIG_NAME = "kaligpt_lab_config"
    const val SSH_LAB_NAME = "kaligpt_ssh_lab"
    const val LEGACY_SETTINGS_NAME = "kaligpt_prefs_fallback"
    const val LEGACY_HISTORY_NAME = "kaligpt_history"

    fun open(context: Context, name: String): PrefStore = try {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            name,
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        ).asPrefStore()
    } catch (e: Exception) {
        throw SecureStorageException(
            "Encrypted storage is unavailable ($name). Secrets are NOT stored in plaintext.",
            e
        )
    }

    /**
     * One-time migration from legacy plaintext SharedPreferences into the encrypted store.
     * Copies only keys that are not already present in the encrypted store, then deletes
     * the plaintext copy. Never writes new plaintext data.
     */
    fun migrateLegacy(
        context: Context,
        secure: PrefStore,
        legacyName: String,
        stringKeys: List<String>,
        booleanKeys: List<String> = emptyList()
    ): Boolean {
        val legacy = try {
            context.getSharedPreferences(legacyName, Context.MODE_PRIVATE)
        } catch (_: Exception) {
            return false
        }
        val legacyData = legacy.all
        if (legacyData.isEmpty()) {
            context.deleteSharedPreferences(legacyName)
            return false
        }
        val changed = migrateFromMap(secure, legacyData, stringKeys, booleanKeys)
        val editor = legacy.edit()
        for (key in stringKeys + booleanKeys) editor.remove(key)
        editor.apply()
        context.deleteSharedPreferences(legacyName)
        return changed
    }

    /** Pure migration logic: copies only absent keys into the encrypted store. */
    fun migrateFromMap(
        secure: PrefStore,
        legacyData: Map<String, *>,
        stringKeys: List<String>,
        booleanKeys: List<String> = emptyList()
    ): Boolean {
        var changed = false
        val existing = secure.getAll()
        for (key in stringKeys) {
            val value = legacyData[key] as? String
            if (value != null && !existing.containsKey(key)) {
                secure.putString(key, value)
                changed = true
            }
        }
        for (key in booleanKeys) {
            val value = legacyData[key] as? Boolean
            if (value != null && !existing.containsKey(key)) {
                secure.putBoolean(key, value)
                changed = true
            }
        }
        if (changed) secure.apply()
        return changed
    }
}
