package com.kaligpt.fullpro.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.kaligpt.fullpro.data.repo.KaliGptRepository
import com.kaligpt.fullpro.data.settings.toLabConfig
import com.kaligpt.fullpro.termux.ToolProcessManager
import com.kaligpt.fullpro.ui.theme.AccentGreen
import com.kaligpt.fullpro.ui.theme.AccentOrange
import com.kaligpt.fullpro.ui.theme.BgTertiary
import com.kaligpt.fullpro.ui.theme.Danger
import com.kaligpt.fullpro.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Live terminal for real tool runs dispatched through the Termux runner.
 * The output is read from the runner's log file (poll 500ms) — this is the
 * actual stdout+stderr of the running tool, never fabricated.
 */
@Composable
fun TerminalScreen(initialToolId: String = "nmap") {
    val context = LocalContext.current
    val repo = remember { KaliGptRepository(context) }
    val scope = rememberCoroutineScope()

    var toolId by remember { mutableStateOf(initialToolId) }
    var targetInput by remember { mutableStateOf("") }
    var portRange by remember { mutableStateOf("1-1000") }
    var runId by remember { mutableStateOf<String?>(null) }
    var output by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Idle. Pick a tool, enter the authorized target, then Start.") }
    var running by remember { mutableStateOf(false) }
    var analysis by remember { mutableStateOf<String?>(null) }
    var analyzing by remember { mutableStateOf(false) }

    LaunchedEffect(initialToolId) { toolId = initialToolId }

    val tool = remember(toolId) { com.kaligpt.fullpro.data.tools.ToolRegistry.byId(toolId) }

    // Poll the run log + status while a run is active.
    LaunchedEffect(runId, running) {
        if (runId == null || !running) return@LaunchedEffect
        while (running) {
            withContext(Dispatchers.IO) {
                val text = ToolProcessManager.readLogTail(runId!!)
                val state = ToolProcessManager.readStatus(runId!!)
                withContext(Dispatchers.Main) {
                    output = text
                    when (state) {
                        is ToolProcessManager.RunState.Running -> status = "RUNNING • ${output.length} chars"
                        is ToolProcessManager.RunState.Done -> {
                            status = "DONE (exit ${state.exitCode})"
                            running = false
                        }
                        is ToolProcessManager.RunState.Stopped -> {
                            status = "STOPPED (exit ${state.exitCode})"
                            running = false
                        }
                        is ToolProcessManager.RunState.Failed -> {
                            status = "FAILED (exit ${state.exitCode})"
                            running = false
                        }
                        else -> {}
                    }
                }
            }
            delay(500)
        }
    }

    DisposableEffect(Unit) {
        onDispose { running = false }
    }

    fun startRun() {
        analysis = null
        val spec = tool ?: return
        val lab = com.kaligpt.fullpro.data.settings.LabConfigStore.get(context).active()
        if (lab == null) {
            status = "No active authorized lab. Configure one first (Toolkit > Lab)."
            return
        }
        val target = targetInput.trim()
        if (target.isEmpty()) {
            status = "Enter the authorized target."
            return
        }
        // Scope guard: target must be inside the authorized lab.
        when (val scopeCheck = com.kaligpt.fullpro.util.LabScope.check(lab.toLabConfig(), target)) {
            is com.kaligpt.fullpro.util.LabScope.Check.Blocked -> {
                status = "Blocked: ${scopeCheck.reason}"
                return
            }
            else -> {}
        }
        // Argument policy: build a validated argv from structured fields.
        val selections = buildMap {
            put("positional:target", target)
            if (toolId == "nmap" && portRange.isNotBlank()) put("-p", portRange)
        }
        val policy = com.kaligpt.fullpro.util.ToolPolicy.evaluate(spec, selections)
        if (!policy.allowed) {
            status = "Blocked by tool policy: ${policy.reason}"
            return
        }
        val id = ToolProcessManager.newRunId()
        when (val d = ToolProcessManager.start(context, id, toolId, policy.argv)) {
            is ToolProcessManager.Dispatch.Failed -> {
                status = d.reason
                return
            }
            else -> {}
        }
        runId = id
        running = true
        output = ""
        status = "Dispatched to Termux..."
    }

    fun stopRun() {
        val id = runId ?: return
        when (val d = ToolProcessManager.stop(context, id)) {
            is ToolProcessManager.Dispatch.Failed -> status = d.reason
            else -> status = "Stop requested..."
        }
    }

    fun analyzeRun() {
        val id = runId ?: return
        val text = output
        if (text.isBlank()) {
            status = "Nothing to analyze yet."
            return
        }
        analyzing = true
        analysis = null
        scope.launch {
            val s = repo.loadSettings()
            val exit = when (val st = ToolProcessManager.readStatus(id)) {
                is ToolProcessManager.RunState.Done -> st.exitCode
                is ToolProcessManager.RunState.Failed -> st.exitCode
                is ToolProcessManager.RunState.Stopped -> st.exitCode
                else -> 0
            }
            val r = repo.analyzeToolRun(s, toolId, targetInput.trim(), exit, text)
            analysis = r.fold(
                onSuccess = { resp -> "${resp.aiSummary}\n\n— Analysis by ${resp.provider}/${resp.model} • Report: ${resp.reportId ?: "-"}" },
                onFailure = { e -> "AI analysis failed: ${e.message}" }
            )
            analyzing = false
        }
    }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Text("Terminal", style = MaterialTheme.typography.titleLarge, color = AccentOrange)
        Text("Real tool execution via Termux runner • authorized lab targets only", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Spacer(Modifier.height(12.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
        ) {
            com.kaligpt.fullpro.data.tools.ToolRegistry.tools.forEach { t ->
                androidx.compose.material3.FilterChip(
                    selected = toolId == t.id,
                    onClick = { toolId = t.id; analysis = null },
                    label = { Text(t.displayName) }
                )
            }
        }
        Spacer(Modifier.height(8.dp))

        androidx.compose.material3.OutlinedTextField(
            value = targetInput,
            onValueChange = { targetInput = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("Authorized target (host/CIDR/URL from your lab)") },
            singleLine = true
        )
        if (toolId == "nmap") {
            Spacer(Modifier.height(4.dp))
            androidx.compose.material3.OutlinedTextField(
                value = portRange,
                onValueChange = { portRange = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Port range (e.g. 1-1000)") },
                singleLine = true
            )
        }
        Spacer(Modifier.height(8.dp))

        Row {
            Button(
                onClick = { startRun() },
                enabled = !running,
                colors = ButtonDefaults.buttonColors(containerColor = AccentOrange, contentColor = Color.Black)
            ) { Text(if (running) "Running..." else "Start") }
            Spacer(Modifier.padding(start = 8.dp))
            Button(
                onClick = { stopRun() },
                enabled = running,
                colors = ButtonDefaults.buttonColors(containerColor = Danger, contentColor = Color.Black)
            ) { Text("Stop") }
            Spacer(Modifier.padding(start = 8.dp))
            Button(
                onClick = { analyzeRun() },
                enabled = !running && !analyzing && output.isNotBlank(),
                colors = ButtonDefaults.buttonColors(containerColor = AccentGreen, contentColor = Color.Black)
            ) { Text(if (analyzing) "Analyzing..." else "AI Analysis") }
        }
        Spacer(Modifier.height(8.dp))
        Text(status, style = MaterialTheme.typography.bodySmall, color = TextSecondary)

        Spacer(Modifier.height(8.dp))
        Text(
            text = output.ifBlank { "(no output yet)" },
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
                .background(BgTertiary)
                .padding(12.dp)
                .verticalScroll(rememberScrollState()),
            style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
            color = AccentGreen
        )

        analysis?.let {
            Spacer(Modifier.height(12.dp))
            Text("AI Analysis (real output only)", style = MaterialTheme.typography.titleMedium, color = AccentGreen)
            Spacer(Modifier.height(6.dp))
            Text(
                it,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(220.dp)
                    .background(BgTertiary)
                    .padding(12.dp)
                    .verticalScroll(rememberScrollState()),
                style = MaterialTheme.typography.bodySmall
            )
        }
    }
}
