package com.kaligpt.fullpro.ui.screens

import androidx.compose.foundation.layout.Column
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
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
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
fun AnalyzerScreen() {
    val context = LocalContext.current
    val repo = remember { KaliGptRepository(context) }
    val scope = rememberCoroutineScope()
    var code by remember { mutableStateOf("") }
    var language by remember { mutableStateOf("python") }
    var result by remember { mutableStateOf("Paste code and run a defensive static analysis. No code is executed.") }
    var aiResult by remember { mutableStateOf<String?>(null) }
    var aiBusy by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        Text("Code Analyzer", style = MaterialTheme.typography.titleLarge, color = AccentOrange)
        Text("Defensive static checks • no code execution", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Spacer(Modifier.height(12.dp))
        OutlinedTextField(value = language, onValueChange = { language = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Language (php/python/javascript/html/css)") }, singleLine = true)
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = code,
            onValueChange = { code = it },
            modifier = Modifier.fillMaxWidth().height(220.dp),
            placeholder = { Text("Paste code here...") }
        )
        Spacer(Modifier.height(12.dp))
        Button(
            onClick = {
                if (code.isBlank()) { result = "Please paste some code to analyze."; return@Button }
                val lang = ClientInputPolicy.normalizeAnalyzerLanguage(language)
                    .getOrElse { e ->
                        result = e.message ?: "Unsupported language."
                        return@Button
                    }
                busy = true
                result = "Analyzing..."
                scope.launch {
                    val settings = repo.loadSettings()
                    val r = repo.analyze(settings, code, lang, null)
                    result = r.fold(onSuccess = { resp ->
                        buildString {
                            appendLine(resp.summary)
                            appendLine("Report ID: ${resp.reportId ?: "-"}")
                            appendLine()
                            if (resp.findings.isEmpty()) appendLine("No findings.")
                            resp.findings.forEach { f ->
                                appendLine("[${f.severity.uppercase()}] ${f.ruleId} ${f.line?.let { "(line $it)" } ?: ""}")
                                appendLine("  ${f.message}")
                                appendLine("  Fix: ${f.recommendation}")
                                if (!f.snippet.isNullOrBlank()) appendLine("  Snippet: ${f.snippet}")
                                appendLine()
                            }
                        }
                    }, onFailure = { e -> "Error: ${e.message}\nCheck backend URL/API key in Settings." })
                    busy = false
                }
            },
            enabled = !busy && !aiBusy,
            colors = ButtonDefaults.buttonColors(containerColor = AccentOrange, contentColor = Color.Black)
        ) { Text(if (busy) "Analyzing..." else "Analyze") }
        Spacer(Modifier.height(8.dp))
        Button(
            onClick = {
                if (code.isBlank()) { aiResult = "Please paste some code first."; return@Button }
                val lang = ClientInputPolicy.normalizeAnalyzerLanguage(language)
                    .getOrElse { e ->
                        aiResult = e.message ?: "Unsupported language."
                        return@Button
                    }
                aiBusy = true
                aiResult = "AI review in progress (uses your configured AI provider)..."
                scope.launch {
                    val settings = repo.loadSettings()
                    val r = repo.analyzeAi(settings, code, lang, null)
                    aiResult = r.fold(onSuccess = { resp ->
                        "${resp.aiSummary}\n\n— AI review by ${resp.provider}/${resp.model} • Report ID: ${resp.reportId ?: "-"}"
                    }, onFailure = { e -> "AI review failed: ${e.message}\nCheck backend URL/API key/provider in Settings." })
                    aiBusy = false
                }
            },
            enabled = !busy && !aiBusy,
            colors = ButtonDefaults.buttonColors(containerColor = AccentGreen, contentColor = Color.Black)
        ) { Text(if (aiBusy) "AI reviewing..." else "AI Review (add-on)") }
        Spacer(Modifier.height(16.dp))
        Text("Result", style = MaterialTheme.typography.titleMedium, color = AccentGreen)
        Spacer(Modifier.height(8.dp))
        Text(result, style = MaterialTheme.typography.bodyMedium)
        aiResult?.let {
            Spacer(Modifier.height(16.dp))
            Text("AI Review", style = MaterialTheme.typography.titleMedium, color = AccentGreen)
            Spacer(Modifier.height(8.dp))
            Text(it, style = MaterialTheme.typography.bodyMedium)
        }
    }
}
