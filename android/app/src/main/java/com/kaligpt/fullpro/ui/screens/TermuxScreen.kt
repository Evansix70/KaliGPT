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
import com.kaligpt.fullpro.ui.theme.MonoFamily
import com.kaligpt.fullpro.ui.theme.TextSecondary

@Composable
fun TermuxScreen() {
    val context = LocalContext.current
    var command by remember { mutableStateOf("pkg update") }
    var approved by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("No command sent.") }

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

        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            Checkbox(checked = approved, onCheckedChange = { approved = it })
            Text("I understand this command and explicitly approve running it in Termux.", style = MaterialTheme.typography.bodySmall)
        }

        Spacer(Modifier.height(8.dp))
        Button(
            onClick = {
                val cmd = command.trim()
                when {
                    cmd.isEmpty() -> {
                        status = "Command is empty."
                    }
                    !approved -> {
                        status = "Blocked: explicit approval is required before running any command."
                    }
                    else -> {
                        val sent = launchTermuxCommand(context = context, command = cmd)
                        status = if (sent) {
                            "Command sent to Termux after explicit approval: $cmd"
                        } else {
                            "Could not send command. Make sure Termux is installed and allows external commands (RUN_COMMAND)."
                        }
                        if (sent) {
                            Toast.makeText(context, "Sent to Termux (approved)", Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            },
            colors = ButtonDefaults.buttonColors(containerColor = AccentOrange, contentColor = Color.Black)
        ) { Text("Run in Termux (requires approval)") }

        Spacer(Modifier.height(16.dp))
        Text("Status", style = MaterialTheme.typography.titleMedium, color = AccentGreen)
        Spacer(Modifier.height(6.dp))
        Text(status, style = MaterialTheme.typography.bodyMedium)
        Spacer(Modifier.height(12.dp))
        Text(
            "Safety note: KaliGPT never runs commands by itself. It only sends a command to Termux after your explicit confirmation. Use only commands you understand. NetHunter Rootless tools can be used inside Termux without requiring device root.",
            style = MaterialTheme.typography.bodySmall,
            color = TextSecondary
        )
    }
}

private fun launchTermuxCommand(context: android.content.Context, command: String): Boolean {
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
        true
    } catch (e: Exception) {
        // Fallback: try opening Termux so the user can run manually
        try {
            val launch = context.packageManager.getLaunchIntentForPackage("com.termux")
            if (launch != null) {
                context.startActivity(launch)
            }
            false
        } catch (_: Exception) {
            false
        }
    }
}
