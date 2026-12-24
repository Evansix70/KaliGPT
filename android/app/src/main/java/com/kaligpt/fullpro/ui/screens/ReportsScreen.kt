package com.kaligpt.fullpro.ui.screens

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kaligpt.fullpro.data.model.ReportDto
import com.kaligpt.fullpro.data.repo.KaliGptRepository
import com.kaligpt.fullpro.ui.theme.AccentGreen
import com.kaligpt.fullpro.ui.theme.AccentOrange
import com.kaligpt.fullpro.ui.theme.BgSecondary
import com.kaligpt.fullpro.ui.theme.TextSecondary
import kotlinx.coroutines.launch
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject

private val prettyJson = Json { prettyPrint = true; ignoreUnknownKeys = true }

@Composable
fun ReportsScreen() {
    val context = LocalContext.current
    val repo = remember { KaliGptRepository(context) }
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<ReportDto>>(emptyList()) }
    var status by remember { mutableStateOf("Loading...") }
    var busy by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<ReportDto?>(null) }

    fun load() {
        busy = true
        status = "Loading reports..."
        scope.launch {
            val s = repo.loadSettings()
            val r = repo.reports(s)
            r.onSuccess {
                items = it
                status = if (it.isEmpty()) "No reports yet." else "${it.size} report(s) loaded. Tap a report for details."
            }.onFailure { e -> status = "Error: ${e.message}" }
            busy = false
        }
    }

    LaunchedEffect(Unit) { load() }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text("Reports & History", style = MaterialTheme.typography.titleLarge, color = AccentOrange)
        Text("Scan and analysis reports from backend", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Spacer(Modifier.height(8.dp))
        Button(onClick = { load() }, enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = AccentOrange, contentColor = Color.Black)) {
            Text(if (busy) "Refreshing..." else "Refresh")
        }
        Spacer(Modifier.height(8.dp))
        Text(status, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Spacer(Modifier.height(8.dp))
        LazyColumn(modifier = Modifier.fillMaxWidth()) {
            items(items) { report ->
                Card(
                    colors = CardDefaults.cardColors(containerColor = BgSecondary),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp).clickable { selected = report }
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text("${report.type.uppercase()} • ${report.target}", style = MaterialTheme.typography.titleMedium, color = AccentGreen)
                        Text(report.createdAt, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        Spacer(Modifier.height(6.dp))
                        Text(report.summary, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }

    selected?.let { report ->
        val payloadText = report.payload?.let { prettyJson.encodeToString(JsonObject.serializer(), it) } ?: "{}"
        val detailText = buildString {
            appendLine("ID: ${report.id}")
            appendLine("Type: ${report.type}")
            appendLine("Created: ${report.createdAt}")
            appendLine("Target: ${report.target}")
            appendLine("Summary: ${report.summary}")
            appendLine()
            appendLine(payloadText)
        }
        AlertDialog(
            onDismissRequest = { selected = null },
            title = { Text("Report details", color = AccentOrange) },
            text = {
                Text(
                    detailText,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.verticalScroll(rememberScrollState())
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    if (!shareReport(context, detailText)) {
                        status = "No share/export app is available on this device."
                        selected = null
                    }
                }) {
                    Text("Share / Export", color = AccentGreen)
                }
            },
            dismissButton = {
                TextButton(onClick = { selected = null }) { Text("Close", color = TextSecondary) }
            }
        )
    }
}

private fun shareReport(context: Context, text: String): Boolean {
    return try {
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
        context.startActivity(Intent.createChooser(intent, "Share KaliGPT report"))
        true
    } catch (_: ActivityNotFoundException) {
        false
    }
}
