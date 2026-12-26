package com.kaligpt.fullpro.ui.screens

import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kaligpt.fullpro.data.api.RateLimitState
import com.kaligpt.fullpro.data.model.ChatMessageDto
import com.kaligpt.fullpro.data.repo.KaliGptRepository
import com.kaligpt.fullpro.data.settings.AppSettings
import com.kaligpt.fullpro.ui.theme.AccentGreen
import com.kaligpt.fullpro.ui.theme.AccentOrange
import com.kaligpt.fullpro.ui.theme.TextSecondary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** local=true marks welcome/error notices that must never be persisted or sent to the AI. */
data class UiMessage(val role: String, val content: String, val local: Boolean = false)

@Composable
fun ChatScreen(onOpenSettings: () -> Unit) {
    val context = LocalContext.current
    val repo = remember { KaliGptRepository(context) }
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()
    var settings by remember { mutableStateOf(repo.loadSettings()) }
    var lang by remember { mutableStateOf(settings.language) }
    var input by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var activeJob by remember { mutableStateOf<Job?>(null) }
    var lastPrompt by remember { mutableStateOf("") }
    fun modelLabel(s: AppSettings) = s.model.ifBlank { "backend default" }
    fun quotaSuffix() = RateLimitState.remaining?.let { " • Quota: $it left" } ?: ""
    fun readyStatus(s: AppSettings) = "Provider: ${s.provider} • Model: ${modelLabel(s)}${quotaSuffix()}"
    var status by remember { mutableStateOf(readyStatus(settings)) }
    val messages = remember {
        val loaded = repo.loadChatHistory().map { UiMessage(it.role, it.content) }
        mutableStateListOf<UiMessage>().apply {
            if (loaded.isEmpty()) {
                add(UiMessage("assistant", "Përshëndetje! I am KaliGPT FULL PRO (defensive mode). Ask about secure coding, authorized security checks, or code analysis. / Më pyet për siguri kibernetike mbrojtëse.", local = true))
            } else addAll(loaded)
        }
    }

    fun persist() {
        try {
            repo.saveChatHistory(
                messages.filter { !it.local && (it.role == "user" || it.role == "assistant") }
                    .map { ChatMessageDto(it.role, it.content) }
            )
        } catch (_: Exception) {
            status = "Warning: encrypted chat history could not be saved."
        }
    }

    fun send(text: String) {
        lastPrompt = text
        input = ""
        messages.add(UiMessage("user", text))
        messages.add(UiMessage("assistant", ""))
        val assistantIndex = messages.lastIndex
        busy = true
        status = "Connecting..."
        activeJob = scope.launch {
            val history = KaliGptRepository.requestHistory(
                messages.filter { !it.local }.map { ChatMessageDto(it.role, it.content) }
            )
            val s = repo.loadSettings()
            val useStream = s.streamResponses
            var acc = ""
            try {
                val result = if (useStream) {
                    repo.chatStream(s, history, lang,
                        onDelta = { delta ->
                            acc += delta
                            messages[assistantIndex] = UiMessage("assistant", acc)
                        },
                        onDone = { p, m ->
                            status = "OK • $p/${m.ifBlank { "backend default" }}${quotaSuffix()}"
                        }
                    ).map { acc }
                } else {
                    repo.chat(s, history, lang).map {
                        status = "OK • ${it.provider}/${it.model.ifBlank { "backend default" }}${quotaSuffix()}"
                        it.reply
                    }
                }
                result.onSuccess { reply ->
                    if (reply.isNotBlank()) messages[assistantIndex] = UiMessage("assistant", reply)
                    else if (acc.isBlank()) messages[assistantIndex] = UiMessage("assistant", "(empty response)", local = true)
                    status = "OK • ${s.provider}/${modelLabel(s)}${quotaSuffix()}"
                    persist()
                }.onFailure { e ->
                    val msg = e.message ?: "Connection error"
                    if (acc.isNotBlank()) {
                        // Preserve partially streamed answer and add a separate local error notice.
                        messages.add(UiMessage("assistant", "Error: $msg\n\nCheck Settings (backend URL/API key/provider).", local = true))
                    } else {
                        messages[assistantIndex] = UiMessage("assistant", "Error: $msg\n\nCheck Settings (backend URL/API key/provider).", local = true)
                    }
                    status = "Error • Retry available"
                    persist()
                }
            } catch (_: CancellationException) {
                if (acc.isBlank() && messages.getOrNull(assistantIndex)?.content.isNullOrBlank()) {
                    messages.removeAt(assistantIndex)
                }
                status = "Stopped${quotaSuffix()}"
                persist()
            }
            busy = false
            activeJob = null
        }
    }

    fun retry() {
        if (busy || lastPrompt.isBlank()) return
        while (messages.isNotEmpty() && messages.last().local) messages.removeAt(messages.lastIndex)
        if (messages.isNotEmpty() && messages.last().role == "assistant") messages.removeAt(messages.lastIndex)
        if (messages.isNotEmpty() && messages.last().role == "user") messages.removeAt(messages.lastIndex)
        send(lastPrompt)
    }

    // Settings may change while the user is on the Settings tab; refresh on resume.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
        val updated = repo.loadSettings()
        settings = updated
        lang = updated.language
        status = readyStatus(updated)
    }

    LaunchedEffect(messages.size) {
        if (messages.isNotEmpty()) listState.scrollToItem(messages.size - 1)
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(modifier = Modifier.weight(1f)) {
                Text("Defensive AI • ${settings.provider}/${modelLabel(settings)}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
            }
            IconButton(onClick = {
                messages.clear()
                messages.add(UiMessage("assistant", "Chat history cleared. / Historiku u pastrua.", local = true))
                repo.clearChatHistory()
                status = "History cleared."
            }) { Icon(Icons.Filled.Delete, contentDescription = "Clear", tint = TextSecondary) }
            IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, contentDescription = "Settings", tint = AccentGreen) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            AssistChip(
                onClick = {
                    lang = "en"
                    runCatching { repo.saveSettings(repo.loadSettings().copy(language = "en")) }
                },
                label = { Text("EN") },
                leadingIcon = { if (lang == "en") Text("•", color = AccentGreen) }
            )
            AssistChip(
                onClick = {
                    lang = "sq"
                    runCatching { repo.saveSettings(repo.loadSettings().copy(language = "sq")) }
                },
                label = { Text("SQ") },
                leadingIcon = { if (lang == "sq") Text("•", color = AccentGreen) }
            )
            if (busy) {
                TextButton(onClick = { activeJob?.cancel() }) { Text("Stop", color = AccentOrange) }
            } else if (messages.lastOrNull()?.local == true && messages.lastOrNull()?.content?.startsWith("Error:") == true) {
                TextButton(onClick = { retry() }) { Text("Retry", color = AccentOrange) }
            }
        }
        Text(status, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Spacer(Modifier.height(8.dp))
        LazyColumn(state = listState, modifier = Modifier.weight(1f).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            itemsIndexed(messages) { _, msg ->
                val isUser = msg.role == "user"
                Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = if (isUser) Alignment.End else Alignment.Start) {
                    Text(if (isUser) "You" else "KaliGPT", color = if (isUser) AccentOrange else AccentGreen, style = MaterialTheme.typography.labelMedium)
                    Text(msg.content, style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(
                value = input,
                onValueChange = { value ->
                    if (value.length <= KaliGptRepository.MAX_MESSAGE_CHARS) input = value
                    else status = "Message limit: ${KaliGptRepository.MAX_MESSAGE_CHARS} characters."
                },
                modifier = Modifier.weight(1f),
                placeholder = { Text(if (lang == "sq") "Shkruaj pyetjen..." else "Ask in English or Shqip...") },
                maxLines = 4,
                enabled = !busy
            )
            Spacer(Modifier.width(8.dp))
            IconButton(enabled = !busy, onClick = {
                val text = input.trim()
                if (text.isEmpty()) return@IconButton
                send(text)
            }) {
                Icon(Icons.Filled.Send, contentDescription = "Send", tint = AccentOrange)
            }
        }
    }
}
