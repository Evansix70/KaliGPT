package com.kaligpt.fullpro.ui.screens

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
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
import com.kaligpt.fullpro.ui.theme.Danger
import com.kaligpt.fullpro.ui.theme.TextSecondary
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull

@Composable
fun ReportsScreen() {
    val context = LocalContext.current
    val repo = remember { KaliGptRepository(context) }
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<ReportDto>>(emptyList()) }
    var status by remember { mutableStateOf("Loading...") }
    var busy by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<ReportDto?>(null) }
    var confirmWipe by remember { mutableStateOf(false) }

    fun load() {
        busy = true
        status = "Loading reports..."
        scope.launch {
            val s = repo.loadSettings()
            val r = repo.reports(s)
            r.onSuccess {
                items = it
                repo.saveCachedReports(it)
                status = if (it.isEmpty()) "No reports yet." else "${it.size} report(s) loaded. Tap a report for details."
            }.onFailure { e ->
                // Offline fallback: show the last successfully fetched list.
                val cached = repo.loadCachedReports()
                if (cached.isNotEmpty()) {
                    items = cached
                    status = "Offline: showing cached reports. ${e.message}"
                } else {
                    status = "Error: ${e.message}"
                }
            }
            busy = false
        }
    }

    fun deleteOne(id: String) {
        busy = true
        scope.launch {
            val s = repo.loadSettings()
            repo.deleteReport(s, id)
                .onSuccess {
                    items = items.filterNot { it.id == id }
                    status = "Report deleted."
                }
                .onFailure { e -> status = "Delete failed: ${e.message}" }
            busy = false
            selected = null
        }
    }

    fun wipeAll() {
        busy = true
        scope.launch {
            val s = repo.loadSettings()
            repo.deleteAllReports(s)
                .onSuccess { n ->
                    items = emptyList()
                    status = "History cleared ($n report(s) deleted)."
                }
                .onFailure { e -> status = "Wipe failed: ${e.message}" }
            busy = false
            confirmWipe = false
        }
    }

    LaunchedEffect(Unit) { load() }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text("Reports & History", style = MaterialTheme.typography.titleLarge, color = AccentOrange)
        Text("Scan and analysis reports from backend", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Spacer(Modifier.height(8.dp))
        Row {
            Button(onClick = { load() }, enabled = !busy, colors = ButtonDefaults.buttonColors(containerColor = AccentOrange, contentColor = Color.Black)) {
                Text(if (busy) "Refreshing..." else "Refresh")
            }
            Spacer(Modifier.padding(start = 8.dp))
            Button(
                onClick = { confirmWipe = true },
                enabled = !busy && items.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(containerColor = Danger, contentColor = Color.Black)
            ) {
                Text("Delete all")
            }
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
        val detailText = formatReportDetail(report)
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
                Row {
                    TextButton(onClick = {
                        if (!shareReport(context, detailText)) {
                            status = "No share/export app is available on this device."
                            selected = null
                        }
                    }) {
                        Text("Share / Export", color = AccentGreen)
                    }
                    TextButton(onClick = { deleteOne(report.id) }) {
                        Text("Delete", color = Danger)
                    }
                }
            },
            dismissButton = {
                TextButton(onClick = { selected = null }) { Text("Close", color = TextSecondary) }
            }
        )
    }

    if (confirmWipe) {
        AlertDialog(
            onDismissRequest = { confirmWipe = false },
            title = { Text("Delete all reports?", color = AccentOrange) },
            text = { Text("This permanently removes every scan and analysis report from the backend. This cannot be undone.") },
            confirmButton = {
                TextButton(onClick = { wipeAll() }) { Text("Delete all", color = Danger) }
            },
            dismissButton = {
                TextButton(onClick = { confirmWipe = false }) { Text("Cancel", color = TextSecondary) }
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

/** Human-readable report summary: findings with severity/line instead of raw JSON. */
internal fun formatReportDetail(report: ReportDto): String = buildString {
    appendLine("ID: ${report.id}")
    appendLine("Type: ${report.type.uppercase()}")
    appendLine("Created: ${report.createdAt}")
    appendLine("Target: ${report.target}")
    appendLine("Summary: ${report.summary}")
    val findings = report.payload?.get("findings")
    if (findings is JsonArray && findings.size > 0) {
        appendLine()
        appendLine("Findings:")
        findings.forEach { f ->
            if (f is JsonObject) {
                val sev = (f["severity"] as? JsonPrimitive)?.contentOrNull ?: "info"
                val line = (f["line"] as? JsonPrimitive)?.contentOrNull
                val msg = (f["message"] as? JsonPrimitive)?.contentOrNull ?: ""
                val rule = (f["rule_id"] as? JsonPrimitive)?.contentOrNull ?: ""
                appendLine(" • [$sev${line?.let { " line $it" } ?: ""}] $msg ($rule)")
            }
        }
    }
    val score = report.payload?.get("score")
    if (score is JsonPrimitive) appendLine("Score: ${score.content}")
}
