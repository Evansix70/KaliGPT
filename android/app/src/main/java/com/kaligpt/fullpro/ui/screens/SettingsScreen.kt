package com.kaligpt.fullpro.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.kaligpt.fullpro.data.repo.KaliGptRepository
import com.kaligpt.fullpro.data.settings.SecureStorageException
import com.kaligpt.fullpro.ui.theme.AccentGreen
import com.kaligpt.fullpro.ui.theme.AccentOrange
import com.kaligpt.fullpro.ui.theme.TextSecondary
import kotlinx.coroutines.launch

@Composable
fun SettingsScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    val repo = remember { KaliGptRepository(context) }
    val scope = rememberCoroutineScope()
    val initial = remember { repo.loadSettings() }

    var backendUrl by remember { mutableStateOf(initial.backendUrl) }
    var backendApiKey by remember { mutableStateOf(initial.backendApiKey) }
    var provider by remember { mutableStateOf(initial.provider) }
    var model by remember { mutableStateOf(initial.model) }
    var language by remember { mutableStateOf(initial.language) }
    var streaming by remember { mutableStateOf(initial.streamResponses) }
    var status by remember {
        mutableStateOf(
            repo.storageError?.let { "Secure storage error: $it" }
                ?: "Not tested. Settings and chat history are stored encrypted on-device."
        )
    }
    var busy by remember { mutableStateOf(false) }

    fun current() = initial.copy(
        backendUrl = backendUrl.trim(),
        backendApiKey = backendApiKey.trim(),
        provider = provider.trim().ifBlank { "openrouter" },
        model = model.trim().ifBlank { "openrouter/free" },
        language = language.trim().ifBlank { "en" },
        streamResponses = streaming
    )

    Column(modifier = Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Settings", style = MaterialTheme.typography.titleLarge, color = AccentOrange, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("Back", color = AccentGreen) }
        }
        Text("Secure configuration (no root). API keys stay on backend; app stores backend settings encrypted.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Spacer(Modifier.height(12.dp))

        OutlinedTextField(value = backendUrl, onValueChange = { backendUrl = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Backend URL (e.g. https://your-app.onrender.com)") }, singleLine = true)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = backendApiKey,
            onValueChange = { backendApiKey = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Backend X-API-Key (optional, from server env)") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = provider, onValueChange = { provider = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Provider (openrouter / openai)") }, singleLine = true)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = model, onValueChange = { model = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Model (default: openrouter/free)") }, singleLine = true)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(value = language, onValueChange = { language = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Language (en / sq)") }, singleLine = true)
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = streaming, onCheckedChange = { streaming = it })
            Spacer(Modifier.padding(start = 8.dp))
            Text("Streaming AI responses", style = MaterialTheme.typography.bodyMedium)
        }

        Spacer(Modifier.height(12.dp))
        Row {
            Button(onClick = {
                status = try {
                    repo.saveSettings(current())
                    "Saved securely on device."
                } catch (e: SecureStorageException) {
                    "Secure storage error: ${e.message}"
                } catch (e: IllegalArgumentException) {
                    "Invalid backend URL: ${e.message}"
                }
            }, colors = ButtonDefaults.buttonColors(containerColor = AccentOrange, contentColor = Color.Black), enabled = !busy) { Text("Save") }
            Spacer(Modifier.padding(start = 8.dp))
            Button(onClick = {
                val s = current()
                try {
                    repo.saveSettings(s)
                } catch (e: SecureStorageException) {
                    status = "Secure storage error: ${e.message}"
                    return@Button
                } catch (e: IllegalArgumentException) {
                    status = "Invalid backend URL: ${e.message}"
                    return@Button
                }
                busy = true
                status = "Testing connection..."
                scope.launch {
                    val health = repo.health(s)
                    health.onSuccess { h ->
                        // also try config
                        val cfg = repo.config(s)
                        status = if (cfg.isSuccess) {
                            val c = cfg.getOrNull()!!
                            val prov = c.providers.joinToString { "${it.id}${if (it.configured) "(ok)" else "(no key)"}" }
                            "Connected: ${h.app} (${h.env}). Providers: $prov. Default: ${c.defaultProvider}/${c.defaultModel}."
                        } else {
                            "Health OK: ${h.app} (${h.env}). Config check failed: ${cfg.exceptionOrNull()?.message}"
                        }
                    }.onFailure { e ->
                        status = "Connection failed: ${e.message}. Check URL, network, and backend API key."
                    }
                    busy = false
                }
            }, colors = ButtonDefaults.buttonColors(containerColor = AccentGreen, contentColor = Color.Black), enabled = !busy) { Text("Save & Test") }
        }

        Spacer(Modifier.height(12.dp))
        Text("Status", style = MaterialTheme.typography.titleMedium, color = AccentGreen)
        Text(status, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Spacer(Modifier.height(12.dp))
        Text("Notes: OpenAI/OpenRouter API keys are configured on the backend (Render env vars), not in the APK. HTTPS is required for all remote backends; cleartext HTTP is allowed only for local development (10.0.2.2, 127.0.0.1, localhost). Settings and chat history are encrypted on-device; no plaintext fallback. No root required.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
    }
}
