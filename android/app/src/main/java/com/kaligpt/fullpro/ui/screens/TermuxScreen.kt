package com.kaligpt.fullpro.ui.screens

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.kaligpt.fullpro.ui.theme.AccentGreen
import com.kaligpt.fullpro.ui.theme.AccentOrange
import com.kaligpt.fullpro.ui.theme.BgTertiary
import com.kaligpt.fullpro.ui.theme.Danger
import com.kaligpt.fullpro.ui.theme.MonoFamily
import com.kaligpt.fullpro.ui.theme.TextSecondary
import com.kaligpt.fullpro.termux.ToolProcessManager
import com.kaligpt.fullpro.util.TermuxCommandPolicy

private enum class TermuxLaunchResult { SENT, OPENED_MANUALLY, FAILED }

@Composable
fun TermuxScreen() {
    val context = LocalContext.current
    var command by remember { mutableStateOf("pkg update") }
    var approved by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("No command sent.") }

    val check = remember(command) { TermuxCommandPolicy.evaluate(command) }
    val canRun = check.decision == TermuxCommandPolicy.Decision.ALLOWED && approved

    Column(modifier = Modifier.fillMaxSize().padding(16.dp).verticalScroll(rememberScrollState())) {
        Text("Termux Integration", style = MaterialTheme.typography.titleLarge, color = AccentOrange)
        Text("No root required. Commands are NEVER executed automatically.", style = MaterialTheme.typography.bodySmall, color = TextSecondary)
        Spacer(Modifier.height(12.dp))

        Text("Command preview (review carefully):", style = MaterialTheme.typography.labelLarge, color = AccentGreen)
        Spacer(Modifier.height(6.dp))
        OutlinedTextField(
            value = command,
            onValueChange = { command = it; approved = false },
            modifier = Modifier.fillMaxWidth(),
            placeholder = { Text("Enter a command to run in Termux...") },
            textStyle = MaterialTheme.typography.bodyMedium.copy(fontFamily = MonoFamily),
            minLines = 3
        )

        Spacer(Modifier.height(10.dp))
        Text("Preview:", style = MaterialTheme.typography.labelMedium, color = TextSecondary)
        Text(
            text = command.ifBlank { "(empty)" },
            modifier = Modifier.fillMaxWidth().background(BgTertiary).padding(12.dp),
            style = MaterialTheme.typography.bodyMedium.copy(fontFamily = MonoFamily),
            color = AccentGreen
        )

        Spacer(Modifier.height(8.dp))
        Text(
            text = when (check.decision) {
                TermuxCommandPolicy.Decision.ALLOWED -> "Policy: ALLOWED (${check.category}) — ${check.reason}"
                TermuxCommandPolicy.Decision.EMPTY -> "Policy: ${check.reason}"
                else -> "Policy: BLOCKED — ${check.reason}"
            },
            style = MaterialTheme.typography.bodySmall,
            color = if (check.decision == TermuxCommandPolicy.Decision.ALLOWED) AccentGreen else Danger
        )
        Spacer(Modifier.height(6.dp))
        Text(
            "Allowed examples: pkg update, pkg install python, pwd, ls -la, uname -a, ip addr, ping -c 2 1.1.1.1, curl -I https://example.com. Shell chaining, redirects, root escalation, scripting and destructive commands are blocked.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary
        )

        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = approved, onCheckedChange = { approved = it })
            Text("I understand this command and explicitly approve running it in Termux.", style = MaterialTheme.typography.bodySmall)
        }

        Spacer(Modifier.height(8.dp))
        Button(
            onClick = {
                val cmd = command.trim()
                val decision = TermuxCommandPolicy.evaluate(cmd)
                when {
                    decision.decision == TermuxCommandPolicy.Decision.EMPTY -> {
                        status = "Command is empty."
                    }
                    decision.decision != TermuxCommandPolicy.Decision.ALLOWED -> {
                        status = "Blocked by command policy: ${decision.reason}"
                    }
                    !approved -> {
                        status = "Blocked: explicit approval is required before running any command."
                    }
                    else -> {
                        when (launchTermuxCommand(context = context, command = cmd)) {
                            TermuxLaunchResult.SENT -> {
                                status = "Command sent to Termux after approval and allowlist check: $cmd"
                                Toast.makeText(context, "Sent to Termux (approved)", Toast.LENGTH_SHORT).show()
                            }
                            TermuxLaunchResult.OPENED_MANUALLY -> {
                                status = "Termux was opened, but automatic dispatch failed. Run it manually only if you approve: $cmd"
                            }
                            TermuxLaunchResult.FAILED -> {
                                status = "Could not send command. Install Termux and enable 'Allow external apps to request commands' (RUN_COMMAND)."
                            }
                        }
                    }
                }
            },
            enabled = canRun,
            colors = ButtonDefaults.buttonColors(containerColor = AccentOrange, contentColor = Color.Black)
        ) { Text("Run in Termux (requires approval)") }

        Spacer(Modifier.height(16.dp))
        Text("Status", style = MaterialTheme.typography.titleMedium, color = AccentGreen)
        Spacer(Modifier.height(6.dp))
        Text(status, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(12.dp))

        // ---- KaliGPT runner installation (F5) ----
        Text("KaliGPT Runner (required for Toolkit tool execution)", style = MaterialTheme.typography.titleMedium, color = AccentGreen)
        Spacer(Modifier.height(6.dp))
        Text(
            "Installs kaligpt-runner.sh into ~/kaligpt/bin. Live logs/status are exchanged via /sdcard/Documents/KaliGPT/runs (run 'termux-setup-storage' in Termux first). The runner executes ONLY validated tool argv (never shell strings) and enforces a 1MB log cap.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary
        )
        Spacer(Modifier.height(6.dp))
        Button(
            onClick = { status = installRunner(context) },
            colors = ButtonDefaults.buttonColors(containerColor = AccentOrange, contentColor = Color.Black)
        ) { Text("Install KaliGPT Runner") }
        Spacer(Modifier.height(12.dp))

        Text(
            "Safety note: KaliGPT never runs commands by itself. Only allowlisted, non-destructive commands can be handed to Termux after your explicit confirmation. Use only commands you understand. NetHunter Rootless tools can be used inside Termux without requiring device root.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary
        )
    }
}

/**
 * Installs the KaliGPT runner into Termux using public shared storage as the
 * hand-off channel (the two apps have different Android UIDs, so Termux cannot
 * read the app's private filesDir).
 *
 * The script is staged to /sdcard/Documents/KaliGPT/kaligpt-runner.sh, then a
 * single FIXED install command (no user input) copies it into Termux home and
 * verifies it with `ping`. The runner itself executes validated tool argv.
 */
private fun installRunner(context: android.content.Context): String {
    val termuxHome = "/data/data/com.termux/files/home"
    val shared = ToolProcessManager.SHARED_ROOT
    return try {
        ToolProcessManager.transportHealth()?.let { return it }
        val staged = java.io.File(ToolProcessManager.SHARED_RUNNER_ASSET)
        context.assets.open("kaligpt-runner.sh").use { input ->
            staged.outputStream().use { output -> input.copyTo(output) }
        }
        val installScript = """
            mkdir -p "${'$'}HOME/kaligpt/bin" "$shared/runs" &&
            cp "$shared/kaligpt-runner.sh" "${'$'}HOME/kaligpt/bin/kaligpt-runner.sh" &&
            chmod 700 "${'$'}HOME/kaligpt/bin/kaligpt-runner.sh" &&
            "${'$'}HOME/kaligpt/bin/kaligpt-runner.sh" ping
        """.trimIndent()
        val intent = Intent().apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            action = "com.termux.RUN_COMMAND"
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-c", installScript))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", termuxHome)
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", true)
        }
        context.startForegroundService(intent)
        "Runner install dispatched. In Termux run 'termux-setup-storage' (grant storage access) once, then use Check Runner / Terminal."
    } catch (e: Exception) {
        "Runner install failed: ${e.message ?: e.javaClass.simpleName}. Grant the READ_EXTERNAL_STORAGE permission and allow 'Allow external apps' in Termux."
    }
}

private fun launchTermuxCommand(context: android.content.Context, command: String): TermuxLaunchResult {
    return try {
        // Termux RUN_COMMAND intent (no root). Requires Termux to be installed and configured.
        val intent = Intent().apply {
            setClassName("com.termux", "com.termux.app.RunCommandService")
            action = "com.termux.RUN_COMMAND"
            putExtra("com.termux.RUN_COMMAND_PATH", "/data/data/com.termux/files/usr/bin/bash")
            putExtra("com.termux.RUN_COMMAND_ARGUMENTS", arrayOf("-lc", command))
            putExtra("com.termux.RUN_COMMAND_WORKDIR", "/data/data/com.termux/files/home")
            putExtra("com.termux.RUN_COMMAND_BACKGROUND", false)
        }
        context.startForegroundService(intent)
        TermuxLaunchResult.SENT
    } catch (e: Exception) {
        try {
            val launch = context.packageManager.getLaunchIntentForPackage("com.termux")
            if (launch != null) {
                context.startActivity(launch)
                return TermuxLaunchResult.OPENED_MANUALLY
            }
        } catch (_: Exception) {
            // fall through
        }
        TermuxLaunchResult.FAILED
    }
}
