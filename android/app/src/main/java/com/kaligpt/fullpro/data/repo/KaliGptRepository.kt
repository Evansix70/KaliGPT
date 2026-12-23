package com.kaligpt.fullpro.data.repo

import android.content.Context
import com.kaligpt.fullpro.data.api.ApiClient
import com.kaligpt.fullpro.data.model.AnalyzeRequestDto
import com.kaligpt.fullpro.data.model.AnalyzeResponseDto
import com.kaligpt.fullpro.data.model.ChatMessageDto
import com.kaligpt.fullpro.data.model.ChatRequestDto
import com.kaligpt.fullpro.data.model.ChatResponseDto
import com.kaligpt.fullpro.data.model.ConfigResponseDto
import com.kaligpt.fullpro.data.model.HealthResponseDto
import com.kaligpt.fullpro.data.model.ReportDto
import com.kaligpt.fullpro.data.model.ScanRequestDto
import com.kaligpt.fullpro.data.model.ScanResponseDto
import com.kaligpt.fullpro.data.settings.AppSettings
import com.kaligpt.fullpro.data.settings.PrefStore
import com.kaligpt.fullpro.data.settings.SecurePrefs
import com.kaligpt.fullpro.data.settings.SecureStorageException
import com.kaligpt.fullpro.data.settings.SettingsStore
import com.kaligpt.fullpro.util.EndpointPolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.encodeToString
import kotlinx.serialization.decodeFromString
import okhttp3.ResponseBody
import java.io.BufferedReader

class KaliGptRepository(private val context: Context) {
    private val store = SettingsStore.get(context)
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    private var historyStore: PrefStore? = null
    private var historyError: String? = null

    /** Non-null when encrypted storage is unavailable; no secrets are stored in plaintext. */
    val storageError: String? get() = store.storageError ?: historyError

    fun loadSettings(): AppSettings = store.load()

    @Throws(SecureStorageException::class, IllegalArgumentException::class)
    fun saveSettings(settings: AppSettings) {
        val validUrl = EndpointPolicy.validate(settings.backendUrl).getOrThrow()
        store.save(settings.copy(backendUrl = validUrl.trimEnd('/')))
        ApiClient.invalidate()
    }

    private fun history(): PrefStore? {
        historyStore?.let { return it }
        return try {
            val opened = SecurePrefs.open(context, SecurePrefs.HISTORY_NAME)
            SecurePrefs.migrateLegacy(
                context,
                opened,
                SecurePrefs.LEGACY_HISTORY_NAME,
                listOf(KEY_CHAT)
            )
            historyStore = opened
            historyError = null
            opened
        } catch (e: SecureStorageException) {
            historyError = e.message
            null
        }
    }

    fun loadChatHistory(): List<ChatMessageDto> {
        val raw = history()?.getString(KEY_CHAT, null) ?: return emptyList()
        return decodeHistory(raw)
    }

    fun saveChatHistory(messages: List<ChatMessageDto>) {
        val p = history() ?: return
        try {
            p.putString(KEY_CHAT, encodeHistory(messages))
            p.apply()
            historyError = null
        } catch (e: Exception) {
            historyError = "Could not save encrypted chat history: ${e.message}"
        }
    }

    fun clearChatHistory() {
        val p = history() ?: return
        try {
            p.remove(KEY_CHAT)
            p.apply()
            historyError = null
        } catch (e: Exception) {
            historyError = "Could not clear encrypted chat history: ${e.message}"
        }
    }

    suspend fun health(settings: AppSettings): Result<HealthResponseDto> = withContext(Dispatchers.IO) {
        try { Result.success(ApiClient.get(settings).health()) } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun config(settings: AppSettings): Result<ConfigResponseDto> = withContext(Dispatchers.IO) {
        try { Result.success(ApiClient.get(settings).config()) } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun chat(settings: AppSettings, messages: List<ChatMessageDto>, language: String): Result<ChatResponseDto> = withContext(Dispatchers.IO) {
        try {
            val req = ChatRequestDto(
                messages = messages,
                provider = settings.provider,
                model = settings.model,
                language = language,
                stream = false
            )
            Result.success(ApiClient.get(settings).chat(req))
        } catch (e: Exception) { Result.failure(e) }
    }

    suspend fun chatStream(
        settings: AppSettings,
        messages: List<ChatMessageDto>,
        language: String,
        onDelta: (String) -> Unit
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val req = ChatRequestDto(messages = messages, provider = settings.provider, model = settings.model, language = language, stream = true)
            val resp = ApiClient.get(settings).chatStream(req)
            if (!resp.isSuccessful) {
                val err = resp.errorBody()?.string()?.take(500) ?: "HTTP ${resp.code()}"
                return@withContext Result.failure(RuntimeException(err))
            }
            val body = resp.body() ?: return@withContext Result.failure(RuntimeException("Empty stream response"))
            parseSse(body, onDelta)
            Result.success(Unit)
        } catch (e: Exception) { Result.failure(e) }
    }

    private fun parseSse(body: ResponseBody, onDelta: (String) -> Unit) {
        body.byteStream().bufferedReader().use { reader: BufferedReader ->
            var line: String?
            while (reader.readLine().also { line = it } != null) {
                val l = line ?: continue
                if (!l.startsWith("data:")) continue
                val data = l.removePrefix("data:").trim()
                if (data.isBlank() || data == "[DONE]") continue
                try {
                    val obj = json.parseToJsonElement(data).jsonObject
                    val err = (obj["error"] as? JsonPrimitive)?.contentOrNull
                    if (!err.isNullOrBlank()) throw RuntimeException(err)
                    if (obj.containsKey("delta")) {
                        val text = (obj["delta"] as? JsonPrimitive)?.contentOrNull
                        if (!text.isNullOrEmpty()) onDelta(text)
                    }
                    val done = (obj["done"] as? JsonPrimitive)?.contentOrNull
                    if (done == "true") break
                } catch (e: RuntimeException) {
                    throw e
                } catch (_: Exception) {
                    // ignore malformed chunks
                }
            }
        }
    }

    suspend fun analyze(settings: AppSettings, code: String, language: String, filename: String?): Result<AnalyzeResponseDto> = withContext(Dispatchers.IO) {
        try { Result.success(ApiClient.get(settings).analyze(AnalyzeRequestDto(code = code, language = language, filename = filename))) }
        catch (e: Exception) { Result.failure(e) }
    }

    suspend fun scan(settings: AppSettings, url: String): Result<ScanResponseDto> = withContext(Dispatchers.IO) {
        try { Result.success(ApiClient.get(settings).scan(ScanRequestDto(url = url, authorized = true))) }
        catch (e: Exception) { Result.failure(e) }
    }

    suspend fun reports(settings: AppSettings): Result<List<ReportDto>> = withContext(Dispatchers.IO) {
        try { Result.success(ApiClient.get(settings).reports().items) }
        catch (e: Exception) { Result.failure(e) }
    }

    companion object {
        private const val KEY_CHAT = "chat_history"
        private const val MAX_HISTORY = 60
        private val HISTORY_JSON = Json { ignoreUnknownKeys = true; explicitNulls = false }

        fun trimHistory(messages: List<ChatMessageDto>): List<ChatMessageDto> =
            if (messages.size > MAX_HISTORY) messages.takeLast(MAX_HISTORY) else messages

        fun encodeHistory(messages: List<ChatMessageDto>): String =
            HISTORY_JSON.encodeToString(trimHistory(messages))

        fun decodeHistory(raw: String): List<ChatMessageDto> =
            try {
                HISTORY_JSON.decodeFromString<List<ChatMessageDto>>(raw)
            } catch (_: Exception) {
                emptyList()
            }
    }
}
