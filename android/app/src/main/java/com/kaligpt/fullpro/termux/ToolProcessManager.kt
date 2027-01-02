package com.kaligpt.fullpro.termux

import android.content.Context
import android.content.Intent
import com.kaligpt.fullpro.data.tools.ToolTier
import java.io.File

/**
 * Dispatches tool runs to Termux via the RUN_COMMAND intent and tracks them
 * through the kaligpt-runner.sh file protocol.
 *
 * The app and Termux run under DIFFERENT Android UIDs, so Termux private
 * storage (/data/data/com.termux/...) is not readable here. The live log,
 * status, meta and pid files therefore live in public shared storage
 * (/sdcard/Documents/KaliGPT/runs), created by this app and written by the
 * runner (which requires `termux-setup-storage`). This class NEVER builds
 * shell strings from user input: it sends the runner an argv array only.
 *
 * Run lifecycle:
 *   prepareRun() -> create <id>.status ("DISPATCHED") and empty <id>.log
 *   start()      -> dispatch "run <id> <tool> <args...>", poll <id>.log
 *   stop()       -> dispatch "stop <id>" (TERM then KILL by runner)
 *   status()     -> read <id>.status directly from shared storage
 */
object ToolProcessManager {

    private const val TERMUX_PACKAGE = "com.termux"
    private const val TERMUX_RUN_COMMAND_SERVICE = "com.termux.app.RunCommandService"
    private const val ACTION_RUN_COMMAND = "com.termux.RUN_COMMAND"
    private const val EXTRA_COMMAND_PATH = "com.termux.RUN_COMMAND_PATH"
    private const val EXTRA_ARGUMENTS = "com.termux.RUN_COMMAND_ARGUMENTS"
    private const val EXTRA_WORKDIR = "com.termux.RUN_COMMAND_WORKDIR"
    private const val EXTRA_BACKGROUND = "com.termux.RUN_COMMAND_BACKGROUND"

    private const val TERMUX_PREFIX = "/data/data/com.termux/files/usr"
    private const val TERMUX_HOME = "/data/data/com.termux/files/home"
    const val RUNNER_PATH = "$TERMUX_HOME/kaligpt/bin/kaligpt-runner.sh"
    const val DEFAULT_PROOT_DISTRO = "kali"

    // Public shared storage: readable by the app and writable by Termux.
    const val SHARED_ROOT = "/sdcard/Documents/KaliGPT"
    const val SHARED_RUNNER_ASSET = "$SHARED_ROOT/kaligpt-runner.sh"
    const val RUNS_DIR = "$SHARED_ROOT/runs"

    /** Injection point for pure-JVM unit tests; null in production. */
    @Volatile internal var runsDirOverride: File? = null
    private fun runsDir(): File = runsDirOverride ?: File(RUNS_DIR)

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

    /** Verify the shared runs directory is creatable/writable by this app. */
    fun transportHealth(): String? {
        return try {
            val dir = runsDir()
            if (!dir.exists() && !dir.mkdirs()) return "Cannot create $RUNS_DIR (storage permission denied)."
            val probe = File(runsDir(), ".kaligpt-probe")
            if (!probe.exists() && !probe.createNewFile()) return "Cannot write to $RUNS_DIR."
            probe.delete()
            null
        } catch (e: Exception) {
            "Shared run storage unavailable: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    /**
     * Pre-create the run's status/log files in shared storage before dispatch.
     * This makes the status visible immediately (DISPATCHED) and ensures the
     * files are created by this app's UID so later reads work under scoped
     * storage; the runner then appends/writes real output to them.
     */
    fun prepareRun(runId: String, toolId: String): String? {
        if (!runId.matches(Regex("^[A-Za-z0-9._-]+$"))) return "Invalid run id."
        val problem = transportHealth()
        if (problem != null) return problem
        return try {
            File(runsDir(), "$runId.log").apply { if (!exists()) createNewFile() }
            val status = File(runsDir(), "$runId.status")
            if (!status.exists()) status.writeText("DISPATCHED\n")
            val meta = File(runsDir(), "$runId.meta")
            if (!meta.exists()) {
                meta.writeText("tool=$toolId\nstarted_at=${
                    java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
                        .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                        .format(java.util.Date())
                }\n")
            }
            null
        } catch (e: Exception) {
            "Cannot prepare run files: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    /**
     * Dispatch a validated tool run to Termux. [argv] comes from ToolPolicy —
     * it has already passed allowlist validation. Tier B tools are launched
     * inside proot-distro Kali rootless via the runner's --proot option.
     * Tier C tools are launched on the external SSH lab via the runner's
     * --ssh option (the alias lives in the user's Termux ~/.ssh/config).
     */
    fun start(
        context: Context,
        runId: String,
        toolId: String,
        argv: List<String>,
        tier: ToolTier = ToolTier.A,
        sshAlias: String? = null
    ): Dispatch {
        return dispatch(context, runnerArgs(runId, toolId, argv, tier, sshAlias))
    }

    /** Pure argv construction for the runner intent — unit-testable. */
    internal fun runnerArgs(
        runId: String,
        toolId: String,
        argv: List<String>,
        tier: ToolTier = ToolTier.A,
        sshAlias: String? = null
    ): List<String> {
        val args = mutableListOf("run", runId)
        when {
            sshAlias != null -> {
                require(tier == ToolTier.C) { "ssh dispatch is only valid for Tier C tools" }
                args.addAll(listOf("--ssh", sshAlias))
            }
            tier == ToolTier.B -> args.addAll(listOf("--proot", DEFAULT_PROOT_DISTRO))
        }
        args.add(toolId)
        args.addAll(composeToolArgs(toolId, argv))
        return args
    }

    /**
     * Metasploit is dispatched as a COMPOSED deterministic command:
     * ToolPolicy emits ["-m", module, "-r", rhosts] from structured fields,
     * and here it becomes ["-x", "use <module>; set RHOSTS <rhosts>; run; exit"].
     * The runner re-validates and rebuilds the string from parsed parts.
     * Any other tool passes argv through unchanged.
     */
    internal fun composeToolArgs(toolId: String, argv: List<String>): List<String> {
        when (toolId) {
            "msfconsole" -> return composeMsf(argv)
            "curl" -> return composeCurl(argv)
            // hydra: the ToolPolicy spec is authored in the exact CLI order
            // (-L/-P/-e flags, then host+service positionals), so argv passes
            // through unchanged — no composition needed, no reordering risk.
            else -> return argv
        }
    }

    /** Symbolic content-type names -> real HTTP Content-Type header values. */
    private val CURL_CONTENT_TYPES = mapOf(
        "json" to "Content-Type: application/json",
        "form" to "Content-Type: application/x-www-form-urlencoded",
        "text" to "Content-Type: text/plain",
        "xml" to "Content-Type: application/xml"
    )

    /**
     * curl (HTTP Repeater): ToolPolicy emits `-H <json|form|text|xml>` from
     * the structured content-type field; here the symbolic name becomes the
     * real header value `-H "Content-Type: ..."`. Everything else passes
     * through unchanged. Unknown tokens are refused defensively.
     */
    private fun composeCurl(argv: List<String>): List<String> {
        val out = mutableListOf<String>()
        var i = 0
        while (i < argv.size) {
            val tok = argv[i]
            if (tok == "-H") {
                val name = argv.getOrNull(i + 1)
                    ?: throw IllegalArgumentException("curl -H requires a content type")
                val header = CURL_CONTENT_TYPES[name]
                    ?: throw IllegalArgumentException("unsupported content type '$name'")
                out.add("-H")
                out.add(header)
                i += 2
            } else {
                out.add(tok)
                i += 1
            }
        }
        return out
    }

    private fun composeMsf(argv: List<String>): List<String> {
        // Both flags must be present as exact tokens; indexOf returns -1 when
        // absent, and getOrNull(-1 + 1) would wrongly read argv[0] — hence
        // the explicit index checks before use.
        val mIdx = argv.indexOf("-m")
        val rIdx = argv.indexOf("-r")
        if (mIdx < 0 || rIdx < 0) {
            throw IllegalArgumentException("msfconsole requires -m module and -r rhosts")
        }
        val module = argv.getOrNull(mIdx + 1)
        val rhosts = argv.getOrNull(rIdx + 1)
        if (module.isNullOrBlank() || rhosts.isNullOrBlank()) {
            throw IllegalArgumentException("msfconsole requires -m module and -r rhosts")
        }
        return listOf("-x", "use $module; set RHOSTS $rhosts; run; exit")
    }

    /** Dispatch a stop request for [runId] (TERM then KILL inside the runner). */
    fun stop(context: Context, runId: String): Dispatch =
        dispatch(context, listOf("stop", runId))

    /** Liveness check for the runner installation. */
    fun ping(context: Context): Dispatch = dispatch(context, listOf("ping"))

    /**
     * Install-status probe: dispatches `check <id> <tool>` — the runner runs
     * the tool's --version through the same gates as a real run and reports
     * via the status protocol. Callers poll [readStatus] (DONE 0 = installed,
     * FAILED 127 = missing); the result is asynchronous by nature (Termux
     * dispatch), so this returns the probe run id on success.
     */
    fun checkTool(context: Context, toolId: String): InstallProbeState {
        val probeId = "chk-" + newRunId()
        return try {
            prepareRun(probeId, toolId)?.let { return InstallProbeState.Failed(it) }
            when (val d = dispatch(context, listOf("check", probeId, toolId))) {
                is Dispatch.Failed -> InstallProbeState.Failed(d.reason)
                else -> InstallProbeState.Sent(probeId)
            }
        } catch (e: Exception) {
            InstallProbeState.Failed(e.message ?: e.javaClass.simpleName)
        }
    }

    sealed class InstallProbeState {
        data class Sent(val probeRunId: String) : InstallProbeState()
        data class Failed(val reason: String) : InstallProbeState()
    }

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

    // ---- File-protocol side: shared public storage, real runner state ----

    fun logFileFor(runId: String): File = File(runsDir(), "$runId.log")

    fun readStatus(runId: String): RunState {
        val statusFile = File(runsDir(), "$runId.status")
        if (!statusFile.exists()) return RunState.Unknown("no status file")
        return try {
            val parts = statusFile.readText().trim().split(Regex("\\s+"))
            when (parts.firstOrNull()) {
                "DISPATCHED" -> RunState.Dispatched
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

    data class RunInfo(
        val id: String,
        val tool: String,
        val startedAt: String,
        val state: RunState,
        val logBytes: Long,
        /** Provenance: "ssh:<alias>" for Tier C runs, "local" otherwise. */
        val via: String
    )

    fun readMeta(runId: String): Map<String, String> {
        val f = File(runsDir(), "$runId.meta")
        if (!f.exists()) return emptyMap()
        return try {
            f.readLines()
                .mapNotNull { line ->
                    val idx = line.indexOf('=')
                    if (idx <= 0) null else line.substring(0, idx).trim() to line.substring(idx + 1).trim()
                }
                .toMap()
        } catch (_: Exception) {
            emptyMap()
        }
    }

    /**
     * List known runs from the Termux runs directory, newest first.
     * This is the process-manager view: it exposes real run state from the
     * runner's file protocol (no fabricated/simulated processes).
     */
    fun listRuns(limit: Int = 20): List<RunInfo> {
        val dir = runsDir()
        if (!dir.exists() || !dir.isDirectory) return emptyList()
        return try {
            val ids = dir.listFiles()
                ?.mapNotNull { f ->
                    val name = f.name
                    when {
                        name.endsWith(".status") -> name.removeSuffix(".status")
                        name.endsWith(".log") -> name.removeSuffix(".log")
                        name.endsWith(".meta") -> name.removeSuffix(".meta")
                        name.endsWith(".pid") -> name.removeSuffix(".pid")
                        else -> null
                    }
                }
                ?.distinct()
                ?.filter { it.matches(Regex("^[A-Za-z0-9._-]+$")) }
                ?: emptyList()

            ids.map { id ->
                val meta = readMeta(id)
                val log = File(runsDir(), "$id.log")
                val startedAt = meta["started_at"] ?: run {
                    val mtime = when {
                        log.exists() -> log.lastModified()
                        File(runsDir(), "$id.status").exists() -> File(runsDir(), "$id.status").lastModified()
                        else -> 0L
                    }
                    if (mtime > 0L) java.text.SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", java.util.Locale.US)
                        .apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }
                        .format(java.util.Date(mtime)) else ""
                }
                RunInfo(
                    id = id,
                    tool = meta["tool"] ?: "unknown",
                    startedAt = startedAt,
                    state = readStatus(id),
                    logBytes = if (log.exists()) log.length() else 0L,
                    via = meta["via"] ?: "local"
                )
            }
                .sortedByDescending { it.startedAt.ifBlank { it.id } }
                .take(limit)
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun deleteRunFiles(runId: String): Boolean {
        val safe = runId.matches(Regex("^[A-Za-z0-9._-]+$"))
        if (!safe) return false
        return try {
            listOf("log", "status", "pid", "meta").all { ext ->
                val f = File(runsDir(), "$runId.$ext")
                !f.exists() || f.delete()
            }
        } catch (_: Exception) {
            false
        }
    }
}
