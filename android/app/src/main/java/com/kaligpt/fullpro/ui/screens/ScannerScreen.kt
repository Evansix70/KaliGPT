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
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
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
import androidx.compose.ui.unit.dp
import com.kaligpt.fullpro.data.repo.KaliGptRepository
import com.kaligpt.fullpro.ui.theme.AccentGreen
import com.kaligpt.fullpro.ui.theme.AccentOrange
import com.kaligpt.fullpro.ui.theme.TextSecondary
import com.kaligpt.fullpro.util.ClientInputPolicy
import kotlinx.coroutines.launch

@Composable
fun ScannerScreen() {
    val context = LocalContext.current
    val repo = remember { KaliGptRepository(context) }
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf("https://") }
    var authorized by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("Enter a URL you own or have explicit permission to test. Only non-intrusive, defensive checks are performed.") }
    var busy by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        Text("Web Security Scanner", style = MaterialTheme.typography.titleLarge, color = AccentOrange)
        Text("Authorized, non-intrusive checks only", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(
            value = url,
            onValueChange = { url = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Target URL (https://...)") },
            singleLine = true
        )
        Spacer(Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = authorized, onCheckedChange = { authorized = it })
            Text("I confirm I own this target or have explicit permission to test it.", style = MaterialTheme.typography.bodySmall)
        }
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = {
                when {
                    !authorized -> { result = "Scan blocked: you must confirm authorization before scanning."; return@Button }
                    url.isBlank() || url == "https://" -> { result = "Enter a valid URL."; return@Button }
                }
                val normalized = ClientInputPolicy.normalizeScanUrl(url.trim())
                    .getOrElse { e ->
                        result = "Invalid target: ${e.message}"
                        return@Button
                    }
                busy = true
                result = "Scanning (authorized)..."
                scope.launch {
                    val settings = repo.loadSettings()
                    val r = repo.scan(settings, normalized)
                    result = r.fold(onSuccess = { resp ->
                        buildString {
                            appendLine(resp.summary)
                            appendLine("Score: ${resp.score}/100")
                            appendLine("Report ID: ${resp.reportId ?: "-"}")
                            appendLine()
                            resp.findings.forEach { f ->
                                appendLine("[${f.severity.uppercase()}] ${f.ruleId}")
                                appendLine("  ${f.message}")
                                appendLine("  Fix: ${f.recommendation}")
                                appendLine()
                            }
                        }
                    }, onFailure = { e -> "Error: ${e.message}\nCheck backend URL/API key in Settings." })
                    busy = false
                }
            },
            enabled = !busy,
            colors = ButtonDefaults.buttonColors(containerColor = AccentOrange, contentColor = Color.Black)
        ) { Text(if (busy) "Scanning..." else "Run authorized scan") }
        Spacer(Modifier.height(16.dp))
        Text("Result", style = MaterialTheme.typography.titleMedium, color = AccentGreen)
        Spacer(Modifier.height(8.dp))
        Text(result, style = MaterialTheme.typography.bodyMedium)
    }
}
