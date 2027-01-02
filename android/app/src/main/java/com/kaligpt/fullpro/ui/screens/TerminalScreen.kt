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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
    var wordlist by remember { mutableStateOf("wordlists/common.txt") }
    var nucleiSeverity by remember { mutableStateOf("info,low,medium,high") }
    var msfModule by remember { mutableStateOf("auxiliary/scanner/portscan/tcp") }
    var tsharkStat by remember { mutableStateOf("io,stat") }
    var digRecord by remember { mutableStateOf("A") }
    var hydraService by remember { mutableStateOf("ssh") }
    var hydraUsers by remember { mutableStateOf("wordlists/users.txt") }
    var hydraWordlist by remember { mutableStateOf("wordlists/passwords.txt") }
    var httpMethod by remember { mutableStateOf("GET") }
    var httpContentType by remember { mutableStateOf("json") }
    var httpBody by remember { mutableStateOf("") }
    var runId by remember { mutableStateOf<String?>(null) }
    var output by remember { mutableStateOf("") }
    var status by remember { mutableStateOf("Idle. Pick a tool, enter the authorized target, then Start.") }
    var running by remember { mutableStateOf(false) }
    var analysis by remember { mutableStateOf<String?>(null) }
    var analyzing by remember { mutableStateOf(false) }

    var runs by remember { mutableStateOf<List<ToolProcessManager.RunInfo>>(emptyList()) }

    LaunchedEffect(initialToolId) { toolId = initialToolId }

    val tool = remember(toolId) { com.kaligpt.fullpro.data.tools.ToolRegistry.byId(toolId) }

    fun refreshRuns() {
        scope.launch {
            val list = withContext(Dispatchers.IO) { ToolProcessManager.listRuns() }
            runs = list
        }
    }

    // Poll the run log + status while a run is active.
    LaunchedEffect(runId, running) {
        if (runId == null || !running) return@LaunchedEffect
        while (running) {
            withContext(Dispatchers.IO) {
                val text = ToolProcessManager.readLogTail(runId!!)
                val state = ToolProcessManager.readStatus(runId!!)
                val list = ToolProcessManager.listRuns()
                withContext(Dispatchers.Main) {
                    output = text
                    runs = list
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
        refreshRuns()
    }

    // Keep process list fresh even when idle.
    LaunchedEffect(running) {
        while (!running) {
            val list = withContext(Dispatchers.IO) { ToolProcessManager.listRuns() }
            runs = list
            delay(1500)
        }
    }

    DisposableEffect(Unit) {
        onDispose { running = false }
    }

    fun startRun() {
        analysis = null
        val spec = tool ?: return
        val target = targetInput.trim()
        if (target.isEmpty()) {
            status = "Enter the target."
            return
        }

        val lab = com.kaligpt.fullpro.data.settings.LabConfigStore.get(context).active()
        // Scope guard: active/confirmed lab is mandatory for lab-scoped tools.
        if (spec.requiresLabScope) {
            if (lab == null) {
                status = "No active authorized lab. Configure one first (Toolkit > Lab)."
                return
            }
            when (val scopeCheck = com.kaligpt.fullpro.util.LabScope.check(lab.toLabConfig(), target)) {
                is com.kaligpt.fullpro.util.LabScope.Check.Blocked -> {
                    status = "Blocked: ${scopeCheck.reason}"
                    return
                }
                else -> {}
            }
        }

        // Argument policy: build a validated argv from structured fields.
        val selections = buildMap {
            // Map the single target input to the tool's primary target argument.
            when (toolId) {
                "nmap" -> {
                    put("positional:target", target)
                    if (portRange.isNotBlank()) put("-p", portRange)
                }
                "whatweb" -> put("positional:target", target)
                "sslscan" -> put("positional:target", target)
                "dnsenum" -> put("positional:domain", target)
                "nikto" -> put("-h", target)
                "sqlmap" -> put("--url", target)
                "theHarvester" -> {
                    put("-d", target)
                    // -b has a default in spec; keep default unless user extends UI later.
                }
                "gobuster" -> {
                    // Minimal safe default: directory mode against a URL target.
                    put("positional:mode", "dir")
                    put("-u", target)
                    if (wordlist.isNotBlank()) put("-w", wordlist)
                }
                "nuclei" -> {
                    put("-u", target)
                    if (nucleiSeverity.isNotBlank()) put("-severity", nucleiSeverity)
                }
                "msfconsole" -> {
                    put("-m", msfModule)
                    put("-r", target)
                }
                "tshark" -> {
                    put("-r", target)  // target field carries the pcap file path
                    if (tsharkStat.isNotBlank()) put("-z", tsharkStat)
                }
                "dig" -> {
                    put("positional:domain", target)
                    if (digRecord.isNotBlank()) put("positional:record type", digRecord)
                }
                "whois" -> put("positional:domain", target)
                "traceroute" -> put("positional:host", target)
                "hydra" -> {
                    put("positional:host", target)
                    put("positional:service", hydraService)
                    put("-P", hydraWordlist)
                    if (hydraUsers.isNotBlank()) put("-L", hydraUsers)
                }
                "curl" -> {
                    put("positional:url", target)
                    put("-X", httpMethod)
                    if (httpBody.isNotBlank()) {
                        put("--data-raw", httpBody)
                        put("-H", httpContentType)
                    }
                }
                else -> {
                    val key = spec.args.firstOrNull { it.flag.isEmpty() }?.let { "positional:${it.name}" }
                    if (key != null) put(key, target)
                }
            }
        }
        val policy = com.kaligpt.fullpro.util.ToolPolicy.evaluate(spec, selections)
        if (!policy.allowed) {
            status = "Blocked by tool policy: ${policy.reason}"
            return
        }
        // Tier C runs go to the external SSH lab (alias configured + confirmed).
        val sshLab = if (spec.tier == com.kaligpt.fullpro.data.tools.ToolTier.C) {
            val sshLabActive = com.kaligpt.fullpro.data.settings.SshLabStore.get(context).active()
            if (sshLabActive == null) {
                status = "No active SSH lab. Configure one in Toolkit > SSH Lab (alias from your Termux ~/.ssh/config)."
                return
            }
            sshLabActive.alias
        } else null
        val id = ToolProcessManager.newRunId()
        ToolProcessManager.prepareRun(id, toolId)?.let {
            status = it
            return
        }
        when (val d = ToolProcessManager.start(context, id, toolId, policy.argv, spec.tier, sshLab)) {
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
        refreshRuns()
    }

    fun stopRun(targetRunId: String? = null) {
        val id = targetRunId ?: runId ?: return
        when (val d = ToolProcessManager.stop(context, id)) {
            is ToolProcessManager.Dispatch.Failed -> status = d.reason
            else -> {
                status = "Stop requested for $id..."
                if (id == runId) running = false
                refreshRuns()
            }
        }
    }

    fun openRun(id: String) {
        scope.launch {
            val (text, state) = withContext(Dispatchers.IO) {
                ToolProcessManager.readLogTail(id) to ToolProcessManager.readStatus(id)
            }
            runId = id
            output = text
            analysis = null
            running = state is ToolProcessManager.RunState.Running
            status = when (state) {
                is ToolProcessManager.RunState.Running -> "RUNNING • ${text.length} chars"
                is ToolProcessManager.RunState.Done -> "DONE (exit ${state.exitCode})"
                is ToolProcessManager.RunState.Stopped -> "STOPPED (exit ${state.exitCode})"
                is ToolProcessManager.RunState.Failed -> "FAILED (exit ${state.exitCode})"
                is ToolProcessManager.RunState.Unknown -> "UNKNOWN (${state.reason})"
                is ToolProcessManager.RunState.Dispatched -> "Dispatched..."
            }
        }
    }

    fun deleteRun(id: String) {
        scope.launch {
            val ok = withContext(Dispatchers.IO) { ToolProcessManager.deleteRunFiles(id) }
            if (!ok) {
                status = "Could not delete run $id."
            } else {
                if (runId == id) {
                    runId = null
                    output = ""
                    running = false
                    analysis = null
                    status = "Run $id deleted."
                } else {
                    status = "Run $id deleted."
                }
                refreshRuns()
            }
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
        Text("Real tool execution via Termux runner • authorized lab scope enforced", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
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

        val targetLabel = when (toolId) {
            "whatweb", "nikto", "sqlmap", "gobuster" -> "Authorized target URL (https://... from your lab)"
            "dnsenum" -> "Authorized domain (from your lab, e.g. example.lab)"
            "theHarvester" -> "Domain for OSINT (public sources; no exploitation)"
            "sslscan" -> "Host or host:port (e.g. 10.10.10.5 or 10.10.10.5:443)"
            "tshark" -> "Pcap file path (relative to Termux home, e.g. captures/lab.pcap)"
            "dig", "whois" -> "Domain (public passive lookup)"
            "traceroute" -> "Authorized lab host"
            "hydra" -> "Authorized lab host (your own service)"
            "curl" -> "Target URL (Burp Repeater style, within lab scope)"
            else -> "Authorized target (host/CIDR from your lab)"
        }
        androidx.compose.material3.OutlinedTextField(
            value = targetInput,
            onValueChange = { targetInput = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(targetLabel) },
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
        if (toolId == "gobuster") {
            Spacer(Modifier.height(4.dp))
            androidx.compose.material3.OutlinedTextField(
                value = wordlist,
                onValueChange = { wordlist = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Wordlist path (relative to Termux home)") },
                singleLine = true
            )
        }
        if (toolId == "nuclei") {
            Spacer(Modifier.height(4.dp))
            androidx.compose.material3.OutlinedTextField(
                value = nucleiSeverity,
                onValueChange = { nucleiSeverity = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Severity filter (e.g. low,medium,high)") },
                singleLine = true
            )
        }
        if (toolId == "msfconsole") {
            Spacer(Modifier.height(4.dp))
            androidx.compose.material3.OutlinedTextField(
                value = msfModule,
                onValueChange = { msfModule = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Module (auxiliary/scanner/... only)") },
                singleLine = true
            )
        }
        if (toolId == "tshark") {
            Spacer(Modifier.height(4.dp))
            androidx.compose.material3.OutlinedTextField(
                value = tsharkStat,
                onValueChange = { tsharkStat = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Statistics (io,stat | conv,ip | conv,tcp | endpoints,ip)") },
                singleLine = true
            )
        }
        if (toolId == "dig") {
            Spacer(Modifier.height(4.dp))
            androidx.compose.material3.OutlinedTextField(
                value = digRecord,
                onValueChange = { digRecord = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Record type (A | AAAA | MX | NS | TXT | SOA | CNAME | PTR)") },
                singleLine = true
            )
        }
        if (toolId == "hydra") {
            Spacer(Modifier.height(4.dp))
            androidx.compose.material3.OutlinedTextField(
                value = hydraService,
                onValueChange = { hydraService = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Service (ssh | ftp | http-get | http-post | smb)") },
                singleLine = true
            )
            Spacer(Modifier.height(4.dp))
            androidx.compose.material3.OutlinedTextField(
                value = hydraUsers,
                onValueChange = { hydraUsers = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Username file on lab host (optional)") },
                singleLine = true
            )
            Spacer(Modifier.height(4.dp))
            androidx.compose.material3.OutlinedTextField(
                value = hydraWordlist,
                onValueChange = { hydraWordlist = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Password wordlist on lab host (required)") },
                singleLine = true
            )
        }
        if (toolId == "curl") {
            Spacer(Modifier.height(4.dp))
            androidx.compose.material3.OutlinedTextField(
                value = httpMethod,
                onValueChange = { httpMethod = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Method (GET | HEAD | OPTIONS | POST | PUT | PATCH | DELETE)") },
                singleLine = true
            )
            Spacer(Modifier.height(4.dp))
            androidx.compose.material3.OutlinedTextField(
                value = httpContentType,
                onValueChange = { httpContentType = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Content type for body (json | form | text | xml)") },
                singleLine = true
            )
            Spacer(Modifier.height(4.dp))
            androidx.compose.material3.OutlinedTextField(
                value = httpBody,
                onValueChange = { httpBody = it },
                modifier = Modifier.fillMaxWidth(),
                label = { Text("Request body (optional, bounded allowlisted chars)") },
                singleLine = false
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
        Text(
            status + (runId?.let { "  • run=$it" } ?: ""),
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary
        )

        Spacer(Modifier.height(10.dp))
        Text("Process Manager (real Termux runs)", style = MaterialTheme.typography.titleMedium, color = AccentGreen)
        Text(
            "Real runner state from /sdcard/Documents/KaliGPT/runs (requires Termux storage access). No simulated processes.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary
        )
        ToolProcessManager.transportHealth()?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = Danger)
        }
        Spacer(Modifier.height(6.dp))
        if (runs.isEmpty()) {
            Text("No runs found yet.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                runs.take(8).forEach { run ->
                    val stateLabel = when (val st = run.state) {
                        is ToolProcessManager.RunState.Running -> "RUNNING"
                        is ToolProcessManager.RunState.Done -> "DONE(${st.exitCode})"
                        is ToolProcessManager.RunState.Stopped -> "STOPPED(${st.exitCode})"
                        is ToolProcessManager.RunState.Failed -> "FAILED(${st.exitCode})"
                        is ToolProcessManager.RunState.Dispatched -> "DISPATCHED"
                        is ToolProcessManager.RunState.Unknown -> "UNKNOWN"
                    }
                    val stateColor = when (run.state) {
                        is ToolProcessManager.RunState.Running -> AccentOrange
                        is ToolProcessManager.RunState.Done -> AccentGreen
                        is ToolProcessManager.RunState.Failed -> Danger
                        is ToolProcessManager.RunState.Stopped -> Danger
                        else -> TextSecondary
                    }
                    val viaLabel = if (run.via.startsWith("ssh:")) "SSH" else "LOCAL"
                    Card(colors = CardDefaults.cardColors(containerColor = BgTertiary), modifier = Modifier.fillMaxWidth()) {
                        Column(Modifier.padding(10.dp)) {
                            Text("${run.tool} • $stateLabel • $viaLabel", style = MaterialTheme.typography.bodyMedium, color = stateColor)
                            Text(
                                "id=${run.id}  ${run.startedAt.ifBlank { "time unknown" }}  ${run.logBytes}B  via=${run.via}",
                                style = MaterialTheme.typography.bodySmall,
                                color = TextSecondary
                            )
                            Row {
                                TextButton(onClick = { openRun(run.id) }) { Text("Open", color = AccentGreen) }
                                if (run.state is ToolProcessManager.RunState.Running) {
                                    TextButton(onClick = { stopRun(run.id) }) { Text("Stop", color = Danger) }
                                }
                                TextButton(onClick = { deleteRun(run.id) }) { Text("Delete", color = TextSecondary) }
                            }
                        }
                    }
                }
            }
        }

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
