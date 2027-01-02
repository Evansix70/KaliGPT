package com.kaligpt.fullpro.ui.screens

import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kaligpt.fullpro.data.settings.LabConfigDto
import com.kaligpt.fullpro.data.settings.LabConfigStore
import com.kaligpt.fullpro.data.settings.SshLabStore
import com.kaligpt.fullpro.data.tools.ToolRegistry
import com.kaligpt.fullpro.data.tools.ToolTier
import com.kaligpt.fullpro.termux.ToolProcessManager
import com.kaligpt.fullpro.tools.ToolIntegrationManager
import com.kaligpt.fullpro.ui.theme.AccentGreen
import com.kaligpt.fullpro.ui.theme.AccentOrange
import com.kaligpt.fullpro.ui.theme.BgSecondary
import com.kaligpt.fullpro.ui.theme.Danger
import com.kaligpt.fullpro.ui.theme.TextSecondary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Toolkit panel: categorized tools with tier/availability info, plus the
 * authorized-lab configuration that gates every real execution.
 */
@Composable
fun ToolkitScreen(onOpenTerminal: (String) -> Unit) {
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val labStore = remember { LabConfigStore.get(context) }
    val sshStore = remember { SshLabStore.get(context) }
    var labs by remember { mutableStateOf(labStore.load()) }
    var sshLabs by remember { mutableStateOf(sshStore.load()) }
    var labName by remember { mutableStateOf("") }
    var labTargets by remember { mutableStateOf("") }
    var labNote by remember { mutableStateOf("") }
    var labConfirmed by remember { mutableStateOf(false) }
    var sshAlias by remember { mutableStateOf("") }
    var sshNote by remember { mutableStateOf("") }
    var sshConfirmed by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("Configure an authorized lab before running tools.") }

    fun refreshLabs() {
        labs = labStore.load()
        sshLabs = sshStore.load()
    }

    val activeLab = labs.firstOrNull { it.userConfirmedAuthorization }

    Column(modifier = Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        Text("Toolkit", style = MaterialTheme.typography.titleLarge, color = AccentOrange)
        Text("Real security tools via Termux • authorized labs only", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Spacer(Modifier.height(12.dp))

        // ---- Authorized Lab section (execution gate) ----
        Text("Authorized Lab", style = MaterialTheme.typography.titleMedium, color = AccentGreen)
        if (activeLab != null) {
            Card(colors = CardDefaults.cardColors(containerColor = BgSecondary), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text("Active: ${activeLab.name}", style = MaterialTheme.typography.titleMedium, color = AccentGreen)
                    Text("Targets: ${activeLab.targets.joinToString(", ")}", style = MaterialTheme.typography.bodySmall)
                    Text("Authorization: ${activeLab.authorizationNote}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    TextButton(onClick = {
                        labStore.save(labs.map { it.copy(userConfirmedAuthorization = false) })
                        refreshLabs()
                        status = "Lab deactivated. Tool execution is blocked."
                    }) { Text("Deactivate lab", color = Danger) }
                }
            }
        } else {
            Text("No active lab — tool execution is BLOCKED until a lab is confirmed.", style = MaterialTheme.typography.bodySmall, color = Danger)
        }

        Spacer(Modifier.height(6.dp))
        OutlinedTextField(value = labName, onValueChange = { labName = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Lab name (e.g. Home Lab)") }, singleLine = true)
        Spacer(Modifier.height(4.dp))
        OutlinedTextField(value = labTargets, onValueChange = { labTargets = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Targets (comma-separated hosts/CIDRs/domains)") }, singleLine = true)
        Spacer(Modifier.height(4.dp))
        OutlinedTextField(value = labNote, onValueChange = { labNote = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Authorization note (why you are allowed to test)") }, singleLine = true)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = labConfirmed, onCheckedChange = { labConfirmed = it })
            Text("I confirm I own or have written authorization for these targets.", style = MaterialTheme.typography.bodySmall)
        }
        Button(
            onClick = {
                if (labName.isBlank() || labTargets.isBlank() || labNote.isBlank() || !labConfirmed) {
                    status = "Lab requires name, targets, note and explicit confirmation."
                    return@Button
                }
                val targets = labTargets.split(",").map { it.trim() }.filter { it.isNotBlank() }
                val lab = LabConfigDto(
                    id = "lab-" + System.currentTimeMillis().toString(36),
                    name = labName.trim(),
                    targets = targets,
                    authorizationNote = labNote.trim(),
                    userConfirmedAuthorization = true
                )
                labStore.save(labs.map { it.copy(userConfirmedAuthorization = false) } + lab)
                refreshLabs()
                labName = ""; labTargets = ""; labNote = ""; labConfirmed = false
                status = "Lab '${lab.name}' activated with ${lab.targets.size} target(s)."
            },
            colors = ButtonDefaults.buttonColors(containerColor = AccentGreen, contentColor = Color.Black),
            enabled = labConfirmed && labName.isNotBlank() && labTargets.isNotBlank()
        ) { Text("Save & Activate Lab") }

        Spacer(Modifier.height(12.dp))
        Text(status, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Spacer(Modifier.height(12.dp))

        // ---- SSH Lab section (Tier C execution gate) ----
        Text("SSH Lab (Tier C: SQLMap)", style = MaterialTheme.typography.titleMedium, color = AccentGreen)
        Text(
            "SQLMap runs on an EXTERNAL Linux lab over SSH. Only an alias from your Termux ~/.ssh/config is stored — never credentials.",
            style = MaterialTheme.typography.bodySmall, color = TextSecondary
        )
        val activeSsh = sshLabs.firstOrNull { it.userConfirmedAuthorization }
        if (activeSsh != null) {
            Card(colors = CardDefaults.cardColors(containerColor = BgSecondary), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                Column(Modifier.padding(12.dp)) {
                    Text("Active SSH lab: ${activeSsh.alias}", style = MaterialTheme.typography.titleMedium, color = AccentGreen)
                    Text("Authorization: ${activeSsh.note}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                    TextButton(onClick = {
                        sshStore.save(sshLabs.map { it.copy(userConfirmedAuthorization = false) })
                        refreshLabs()
                        status = "SSH lab deactivated. Tier C execution is blocked."
                    }) { Text("Deactivate SSH lab", color = Danger) }
                }
            }
        }
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(value = sshAlias, onValueChange = { sshAlias = it }, modifier = Modifier.fillMaxWidth(), label = { Text("SSH alias (from Termux ~/.ssh/config)") }, singleLine = true)
        Spacer(Modifier.height(4.dp))
        OutlinedTextField(value = sshNote, onValueChange = { sshNote = it }, modifier = Modifier.fillMaxWidth(), label = { Text("Authorization note (why you may test this lab)") }, singleLine = true)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = sshConfirmed, onCheckedChange = { sshConfirmed = it })
            Text("I confirm I own or have written authorization for this external lab.", style = MaterialTheme.typography.bodySmall)
        }
        Button(
            onClick = {
                val alias = sshAlias.trim()
                if (!SshLabStore.validAlias(alias)) {
                    status = "SSH alias must be a single token (letters, digits, dot, underscore, dash) defined in Termux ~/.ssh/config."
                    return@Button
                }
                if (sshNote.isBlank() || !sshConfirmed) {
                    status = "SSH lab requires an alias, an authorization note and explicit confirmation."
                    return@Button
                }
                val lab = com.kaligpt.fullpro.data.settings.SshLabDto(
                    id = "sshlab-" + System.currentTimeMillis().toString(36),
                    alias = alias,
                    note = sshNote.trim(),
                    userConfirmedAuthorization = true
                )
                sshStore.save(sshLabs.map { it.copy(userConfirmedAuthorization = false) } + lab)
                refreshLabs()
                sshAlias = ""; sshNote = ""; sshConfirmed = false
                status = "SSH lab '${lab.alias}' activated. SQLMap runs will be dispatched to it."
            },
            colors = ButtonDefaults.buttonColors(containerColor = AccentGreen, contentColor = Color.Black),
            enabled = sshConfirmed && sshAlias.isNotBlank() && sshNote.isNotBlank()
        ) { Text("Save & Activate SSH Lab") }

        Spacer(Modifier.height(12.dp))

        // ---- Runner check ----
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                when (ToolProcessManager.ping(context)) {
                    is ToolProcessManager.Dispatch.Failed ->
                        status = "Termux runner not reachable. Install Termux (F-Droid/GitHub), enable Allow-external-apps + RUN_COMMAND permission, then use Termux screen > Install Runner."
                    else -> status = "Runner ping sent to Termux (check Termux notifications)."
                }
            }) { Text("Check Runner") }
            Text("First use: install the runner from the Termux screen.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        }

        Spacer(Modifier.height(16.dp))
        Text("Tools", style = MaterialTheme.typography.titleLarge, color = AccentOrange)
        Text(
            "Tool Integration Manager: install status (probe via runner), dependency requirements, real execution in Terminal.",
            style = MaterialTheme.typography.bodySmall, color = TextSecondary
        )
        Spacer(Modifier.height(8.dp))

        // Per-tool install state from ToolIntegrationManager probes.
        var installStates by remember { mutableStateOf<Map<String, String>>(emptyMap()) }
        var probing by remember { mutableStateOf<Set<String>>(emptySet()) }

        fun probe(context: android.content.Context, toolId: String) {
            if (toolId in probing) return
            probing = probing + toolId
            val res = ToolIntegrationManager.probeInstall(context, toolId)
            res.fold(
                onSuccess = { probeId ->
                    if (probeId.isBlank()) {
                        // Tier C: presence == SSH lab configured.
                        installStates = installStates + (toolId to "ready (SSH lab)")
                        probing = probing - toolId
                    } else {
                        scope.launch {
                            // Poll the probe run a few times (version probe is fast).
                            var mapped = "probing…"
                            repeat(6) {
                                delay(1000)
                                val st = withContext(Dispatchers.IO) { ToolProcessManager.readStatus(probeId) }
                                mapped = when (st) {
                                    is ToolProcessManager.RunState.Done -> "installed ✓"
                                    is ToolProcessManager.RunState.Failed -> "not installed"
                                    else -> "probing…"
                                }
                                if (mapped != "probing…") return@repeat
                            }
                            installStates = installStates + (toolId to mapped)
                            probing = probing - toolId
                            withContext(Dispatchers.IO) { ToolProcessManager.deleteRunFiles(probeId) }
                        }
                    }
                },
                onFailure = { e ->
                    installStates = installStates + (toolId to "unavailable: ${e.message}")
                    probing = probing - toolId
                }
            )
        }

        for ((category, tools) in ToolRegistry.byCategory()) {
            Text(category, style = MaterialTheme.typography.titleMedium, color = AccentGreen)
            Spacer(Modifier.height(6.dp))
            for (t in tools) {
                Card(colors = CardDefaults.cardColors(containerColor = BgSecondary), modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
                    Column(Modifier.padding(12.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(t.displayName, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                            FilterChip(
                                selected = false,
                                onClick = {},
                                label = {
                                    Text(
                                        when (t.tier) {
                                            ToolTier.A -> "Termux"
                                            ToolTier.B -> "proot Kali"
                                            ToolTier.C -> "SSH Lab"
                                        }
                                    )
                                }
                            )
                        }
                        Text(t.description, style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        Text("Install: ${t.installCommand}", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
                        Text(
                            "Args: " + t.args.joinToString(", ") { it.name },
                            style = MaterialTheme.typography.bodySmall,
                            color = TextSecondary
                        )
                        val stateLabel = installStates[t.id] ?: "unknown"
                        val stateColor = when {
                            stateLabel.contains("installed ✓") -> AccentGreen
                            stateLabel.contains("not installed") -> Danger
                            else -> TextSecondary
                        }
                        Text(
                            "Status: $stateLabel",
                            style = MaterialTheme.typography.bodySmall,
                            color = stateColor
                        )
                        Row {
                            TextButton(onClick = { probe(context, t.id) }) { Text("Check install", color = TextSecondary) }
                            TextButton(onClick = { onOpenTerminal(t.id) }) { Text("Open in Terminal", color = AccentOrange) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }

        Spacer(Modifier.height(8.dp))
        Text(
            "Tier A: native Termux packages. Tier B: run inside proot-distro Kali (rootless). Tier C: external Linux lab over SSH (required for SQLMap). " +
                "Every run is validated against the tool's argument allowlist; lab-scoped tools additionally require an active confirmed lab.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary
        )
    }
}
