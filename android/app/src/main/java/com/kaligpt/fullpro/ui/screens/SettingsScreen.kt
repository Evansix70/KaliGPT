package com.kaligpt.fullpro.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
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
import com.kaligpt.fullpro.data.model.ConfigResponseDto
import com.kaligpt.fullpro.data.model.ProviderInfoDto
import com.kaligpt.fullpro.data.repo.KaliGptRepository
import com.kaligpt.fullpro.data.settings.AppSettings
import com.kaligpt.fullpro.data.settings.SecureStorageException
import com.kaligpt.fullpro.ui.theme.AccentGreen
import com.kaligpt.fullpro.ui.theme.AccentOrange
import com.kaligpt.fullpro.ui.theme.TextSecondary
import com.kaligpt.fullpro.util.ClientInputPolicy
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
    var config by remember { mutableStateOf<ConfigResponseDto?>(null) }
    var catalogStatus by remember { mutableStateOf("Loading model catalog...") }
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
        provider = provider.trim().lowercase(),
        model = model.trim(),
        language = language.trim().lowercase(),
        streamResponses = streaming
    )

    fun validate(): String? {
        val s = current()
        EndpointCheck(s.backendUrl)?.let { return it }
        ClientInputPolicy.normalizeProvider(s.provider).onFailure { return it.message }
        ClientInputPolicy.normalizeModel(s.model).onFailure { return it.message }
        ClientInputPolicy.normalizeChatLanguage(s.language).onFailure { return it.message }
        return null
    }

    fun refreshCatalog(refreshServer: Boolean = false) {
        val s = current()
        if (ClientInputPolicy.normalizeProvider(s.provider).isFailure) return
        busy = true
        catalogStatus = "Refreshing model catalog..."
        scope.launch {
            val cfg = repo.config(s)
            val models = repo.models(s, s.provider, refresh = refreshServer)
            if (cfg.isSuccess) {
                val loaded = cfg.getOrNull()!!
                config = if (models.isSuccess) {
                    val m = models.getOrNull()!!
                    loaded.copy(providers = loaded.providers.map { p ->
                        if (p.id == m.provider) p.copy(
                            configured = m.configured,
                            models = m.models.map { it.id },
                            modelCatalog = m.models,
                            catalogSource = m.source
                        ) else p
                    })
                } else loaded
                val source = models.getOrNull()?.source ?: "static"
                val count = loaded.providers.firstOrNull { it.id == s.provider }?.modelCatalog?.size ?: 0
                catalogStatus = "Catalog: $count models for ${s.provider} (source: $source)."
            } else {
                catalogStatus = "Catalog unavailable: ${cfg.exceptionOrNull()?.message ?: "check connection"}"
            }
            busy = false
        }
    }

    LaunchedEffect(Unit) { refreshCatalog() }

    val selectedProvider: ProviderInfoDto? = config?.providers?.firstOrNull { it.id == provider }
    val modelChoices = selectedProvider?.modelCatalog?.take(40) ?: emptyList()

    Column(modifier = Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("Settings", style = MaterialTheme.typography.titleLarge, color = AccentOrange, modifier = Modifier.weight(1f))
            TextButton(onClick = onBack) { Text("Back", color = AccentGreen) }
        }
        Text("Secure configuration (no root). AI keys stay on backend; app stores backend settings encrypted.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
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
        Spacer(Modifier.height(12.dp))

        Text("AI Provider", style = MaterialTheme.typography.titleMedium, color = AccentGreen)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            (config?.providers?.map { it.id to it.configured }
                ?: ClientInputPolicy.PROVIDERS.map { it to false }).forEach { (id, configured) ->
                FilterChip(
                    selected = provider == id,
                    onClick = {
                        provider = id
                        model = "" // let backend resolve its default for this provider
                        refreshCatalog()
                    },
                    label = { Text("$id${if (configured) " ✓" else " (no key)"}") }
                )
            }
        }
        Text(catalogStatus, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        TextButton(onClick = { refreshCatalog(refreshServer = true) }, enabled = !busy) {
            Text("Refresh model catalog", color = AccentOrange)
        }
        Spacer(Modifier.height(4.dp))

        Text("Model (blank = backend default)", style = MaterialTheme.typography.titleMedium, color = AccentGreen)
        Column(modifier = Modifier.fillMaxWidth().height(150.dp).verticalScroll(rememberScrollState())) {
            FilterChip(
                selected = model.isBlank(),
                onClick = { model = "" },
                label = { Text("Backend default") }
            )
            modelChoices.forEach { m ->
                FilterChip(
                    selected = model == m.id,
                    onClick = { model = m.id },
                    label = { Text("${m.name}${if (m.isFree) " · free" else ""}") }
                )
            }
        }
        OutlinedTextField(
            value = model,
            onValueChange = { model = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Selected / custom model id") },
            singleLine = true
        )
        Spacer(Modifier.height(8.dp))

        Text("Chat language", style = MaterialTheme.typography.titleMedium, color = AccentGreen)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("en", "sq").forEach { code ->
                FilterChip(
                    selected = language == code,
                    onClick = { language = code },
                    label = { Text(code.uppercase()) }
                )
            }
        }
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Switch(checked = streaming, onCheckedChange = { streaming = it })
            Spacer(Modifier.padding(start = 8.dp))
            Text("Streaming AI responses", style = MaterialTheme.typography.bodyMedium)
        }

        Spacer(Modifier.height(12.dp))
        Row {
            Button(onClick = {
                val invalid = validate()
                status = if (invalid != null) {
                    invalid
                } else {
                    try {
                        repo.saveSettings(current())
                        "Saved securely on device."
                    } catch (e: SecureStorageException) {
                        "Secure storage error: ${e.message}"
                    } catch (e: IllegalArgumentException) {
                        "Invalid backend URL: ${e.message}"
                    }
                }
            }, colors = ButtonDefaults.buttonColors(containerColor = AccentOrange, contentColor = Color.Black), enabled = !busy) { Text("Save") }
            Spacer(Modifier.padding(start = 8.dp))
            Button(onClick = {
                val invalid = validate()
                if (invalid != null) {
                    status = invalid
                    return@Button
                }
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
                        val cfg = repo.config(s)
                        status = if (cfg.isSuccess) {
                            val c = cfg.getOrNull()!!
                            config = c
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

private fun EndpointCheck(url: String): String? =
    com.kaligpt.fullpro.util.EndpointPolicy.validate(url).exceptionOrNull()?.message
