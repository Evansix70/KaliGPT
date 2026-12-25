package com.kaligpt.fullpro.termux

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import java.io.File

/**
 * Dispatches tool runs to Termux via the RUN_COMMAND intent and tracks them
 * through the kaligpt-runner.sh file protocol (log/pid/status under
 * $HOME/kaligpt/runs). This class NEVER builds shell strings: it sends the
 * runner an argv array only.
 *
 * Run lifecycle:
 *   start()  -> dispatch "run <id> <tool> <args...>", poll <id>.log
 *   stop()   -> dispatch "stop <id>" (TERM then KILL by runner)
 *   status() -> dispatch "status <id>" synchronously is not possible via
 *               intent, so we read <id>.status files directly instead.
 */
object ToolProcessManager {

    private const val TERMUX_PACKAGE = "com.termux"
    private const val TERMUX_RUN_COMMAND_SERVICE = "com.termux.app.RunCommandService"
    private const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"
    private const val EXTRA_COMMAND_PATH = "com.termux.RUN_COMMAND_PATH"
    private const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
    private const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
    private const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"

    // Termux paths (fixed, same UID so the app can read these files directly).
    private const val TERMUX_PREFIX = "/data/data/com.termux/files/usr"
    private const val TERMUX_HOME = "/data/data/com.termux/files/home"
    private const val RUNNER_PATH = "$TERMUX_HOME/kaligpt/bin/kaligpt-runner.sh"
    private const val RUNS_DIR = "$TERMUX_HOME/kaligpt/runs"

    sealed class RunState {
        object Dispatched : RunState()
        object Running : RunState()
        data class Done(val exitCode: Int) : RunState()
        data class Stopped(val exitCode: Int) : RunState()
        data class Failed(val exitCode: Int) : RunState()
        data class Unknown(val reason: String) : RunState()
    }

    /** Result of a dispatch attempt. */
    sealed class Dispatch {
        object Sent : Dispatch()
        data class Failed(val reason: String) : Dispatch()
    }

    fun newRunId(): String =
        "r" + System.currentTimeMillis().toString(36) + "-" + (0..999).random().toString(36)

    /**
     * Dispatch a validated tool run to Termux. [argv] comes from ToolPolicy —
     * it has already passed allowlist validation.
     */
    fun start(context: Context, runId: String, toolId: String, argv: List<String>): Dispatch {
        val args = mutableListOf("run", runId, toolId) + argv
        return dispatch(context, args)
    }

    /** Dispatch a stop request for [runId] (TERM then KILL inside the runner). */
    fun stop(context: Context, runId: String): Dispatch =
        dispatch(context, listOf("stop", runId))

    /** Liveness check for the runner installation. */
    fun ping(context: Context): Dispatch = dispatch(context, listOf("ping"))

    private fun dispatch(context: Context, args: List<String>): Dispatch {
        return try {
            val intent = Intent().apply {
                setClassName(TERMUX_PACKAGE, TERMUX_RUN_COMMAND_SERVICE)
                action = ACTION_RUN_COMMAND
                putExtra(EXTRA_COMMAND_PATH, "$TERMUX_PREFIX/bin/bash")
                putExtra(
                    EXTRA_ARGUMENTS,
                    arrayOf(RUNNER_PATH) + args.toTypedArray()
                )
                putExtra(EXTRA_WORKDIR, TERMUX_HOME)
                putExtra(EXTRA_BACKGROUND, true)
            }
            context.startForegroundService(intent)
            Dispatch.Sent
        } catch (e: Exception) {
            Dispatch.Failed(
                "Could not reach Termux: ${e.message ?: e.javaClass.simpleName}. " +
                    "Install Termux (F-Droid/GitHub), enable 'Allow external apps' and allow the RUN_COMMAND permission."
            )
        }
    }

    // ---- File-protocol side (readable because the app runs as the same UID
    //      only after Termux grants it; otherwise via SAF/ContentProvider is
    //      NOT used — these reads require RUN_COMMAND permission trust) ----

    fun logFileFor(runId: String): File = File("$RUNS_DIR/$runId.log")

    fun readStatus(runId: String): RunState {
        val statusFile = File("$RUNS_DIR/$runId.status")
        if (!statusFile.exists()) return RunState.Unknown("no status file")
        return try {
            val parts = statusFile.readText().trim().split(Regex("\\s+"))
            when (parts.firstOrNull()) {
                "RUNNING" -> RunState.Running
                "DONE" -> RunState.Done(parts.getOrNull(1)?.toIntOrNull() ?: 0)
                "STOPPED" -> RunState.Stopped(parts.getOrNull(1)?.toIntOrNull() ?: 143)
                "FAILED" -> RunState.Failed(parts.getOrNull(1)?.toIntOrNull() ?: 1)
                else -> RunState.Unknown("unrecognized: ${statusFile.readText().take(40)}")
            }
        } catch (e: Exception) {
            RunState.Unknown(e.message ?: "read error")
        }
    }

    fun readLogTail(runId: String, maxBytes: Int = 64 * 1024): String {
        val f = logFileFor(runId)
        if (!f.exists()) return ""
        return try {
            val len = f.length()
            if (len <= maxBytes) f.readText() else f.readText().takeLast(maxBytes)
        } catch (_: Exception) {
            ""
        }
    }
}
