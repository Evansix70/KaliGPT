package com.kaligpt.fullpro.ui.screens

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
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

@Composable
fun ReportsScreen() {
    val context = LocalContext.current
    val repo = remember { KaliGptRepository(context) }
    val scope = rememberCoroutineScope()
    var items by remember { mutableStateOf<List<ReportDto>>(emptyList()) }
    var status by remember { mutableStateOf("Loading...") }
    var busy by remember { mutableStateOf(false) }

    fun load() {
        busy = true
        status = "Loading reports..."
        scope.launch {
            val s = repo.loadSettings()
            val r = repo.reports(s)
            r.onSuccess {
                items = it
                status = if (it.isEmpty()) "No reports yet." else "${it.size} report(s) loaded."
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
                Card(colors = CardDefaults.cardColors(containerColor = BgSecondary), modifier = Modifier.fillMaxWidth().padding(bottom = 10.dp)) {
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
}
