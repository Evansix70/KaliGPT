package com.kaligpt.fullpro.tools

import android.content.Context
import com.kaligpt.fullpro.data.tools.ToolRegistry
import com.kaligpt.fullpro.data.tools.ToolSpec
import com.kaligpt.fullpro.data.tools.ToolTier
import com.kaligpt.fullpro.data.settings.LabConfigStore
import com.kaligpt.fullpro.data.settings.SshLabStore
import com.kaligpt.fullpro.termux.ToolProcessManager
import com.kaligpt.fullpro.util.LabScope
import com.kaligpt.fullpro.util.ToolPolicy
import com.kaligpt.fullpro.data.settings.toLabConfig

/**
 * Tool Integration Manager — the modular execution core for every tool.
 *
 * One object per concern, one entry point per lifecycle phase:
 *   install status  -> checkInstall()      (version probe / presence check)
 *   dependencies    -> checkDependencies()  (tier prerequisites resolvable)
 *   real execution  -> execute()            (validated argv -> runner dispatch)
 *   monitoring      -> status()/output()    (live log + run state polling)
 *   results         -> same file protocol   (raw output, never fabricated)
 *   error handling  -> typed Result failures with actionable messages
 *
 * SECURITY: unchanged from F5..F9. Every run goes through LabScope (when the
 * tool is lab-scoped) and ToolPolicy (argv allowlist) BEFORE any dispatch;
 * the runner re-validates and executes only clean argv. Nothing here can
 * bypass the authorization boundary — this manager orchestrates, it does not
 * unlock.
 */
object ToolIntegrationManager {

    /** Per-tool installation state, refreshed on demand. */
    enum class InstallState { INSTALLED, MISSING, UNKNOWN }

    sealed class ToolError(message: String) : Exception(message) {
        class UnknownTool(val id: String) : ToolError("Unknown tool '$id'.")
        class NoLab : ToolError("No active authorized lab. Configure one in Toolkit first.")
        class NoSshLab : ToolError("No active SSH lab. Configure one in Toolkit > SSH Lab.")
        class OutOfScope(val reason: String) : ToolError("Blocked by lab scope: $reason")
        class Policy(val reason: String) : ToolError("Blocked by tool policy: $reason")
        class Transport(val reason: String) : ToolError(reason)
        class DispatchFailed(val reason: String) : ToolError(reason)
    }

    data class ExecOutcome(
        val runId: String,
        val dispatched: Boolean
    )

    // ---------------------------------------------------------------- status

    /**
     * Installation probe for a tool. Tier A/B tools are probed through the
     * runner's `check` subcommand (runs `--version`, reports via the status
     * file protocol — asynchronous by nature); Tier C tools are remote by
     * definition, so their status is tied to the SSH lab being configured.
     * Returns the probe run id (poll [status]) or a typed failure.
     */
    fun probeInstall(context: Context, toolId: String): Result<String> {
        val spec = ToolRegistry.byId(toolId)
            ?: return Result.failure(ToolError.UnknownTool(toolId))
        return when (spec.tier) {
            ToolTier.C -> when (SshLabStore.get(context).active()) {
                null -> Result.failure(ToolError.NoSshLab())
                else -> Result.success("") // remote: presence = lab configured
            }
            else -> when (val p = ToolProcessManager.checkTool(context, toolId)) {
                is ToolProcessManager.InstallProbeState.Sent -> Result.success(p.probeRunId)
                is ToolProcessManager.InstallProbeState.Failed ->
                    Result.failure(ToolError.Transport(p.reason))
            }
        }
    }

    /** Map a probe's terminal state to the install enum. */
    fun installStateFromProbe(state: ToolProcessManager.RunState): InstallState = when (state) {
        is ToolProcessManager.RunState.Done -> InstallState.INSTALLED
        is ToolProcessManager.RunState.Failed -> InstallState.MISSING
        else -> InstallState.UNKNOWN
    }

    /**
     * Static dependency description per tier (used by the UI before a probe
     * completes — never blocks, always explains what the tool needs):
     *   A  -> Termux + the tool package
     *   B  -> Termux + proot-distro + kali rootless + the tool inside it
     *   C  -> an active confirmed SSH lab (the tool lives on the lab host)
     */
    fun dependenciesDescription(toolId: String): String {
        val spec = toolById(toolId) ?: return "Unknown tool."
        return when (spec.tier) {
            ToolTier.A -> "Termux package required. Install: ${spec.installCommand}"
            ToolTier.B -> "proot-distro Kali rootless required. Install: pkg install proot-distro && proot-distro install kali — then ${spec.installCommand}"
            ToolTier.C -> "External SSH lab required (Toolkit > SSH Lab). On the lab host: ${spec.installCommand}"
        }
    }

    /** Whether the tool can run right now given the configured labs. */
    fun readinessGate(context: Context, toolId: String): String? {
        val spec = toolById(toolId) ?: return "Unknown tool."
        if (spec.tier == ToolTier.C && SshLabStore.get(context).active() == null) {
            return "Requires an active SSH lab (Toolkit > SSH Lab)."
        }
        if (spec.requiresLabScope && LabConfigStore.get(context).active() == null) {
            return "Requires an active authorized lab."
        }
        return null
    }

    // -------------------------------------------------------------- execute

    /**
     * Full validated execution pipeline for one tool run.
     * Order of gates (fail-fast, typed errors):
     *   1. tool known            5. lab scope (if lab-scoped)
     *   2. dependencies          6. argv policy allowlist
     *   3. SSH lab (if Tier C)   7. runner dispatch (real exec)
     *   4. target present
     * The returned output log is the tool's REAL stdout/stderr via the
     * runner file protocol — this manager never fabricates results.
     */
    fun execute(
        context: Context,
        toolId: String,
        target: String,
        selections: Map<String, String>
    ): Result<ExecOutcome> {
        val spec = ToolRegistry.byId(toolId)
            ?: return Result.failure(ToolError.UnknownTool(toolId))

        // Readiness gates first: lab/SSH-lab presence with actionable text.
        readinessGate(context, toolId)?.let {
            return Result.failure(ToolError.Transport(it))
        }

        if (target.isBlank()) {
            return Result.failure(ToolError.Transport("Target is required."))
        }

        // Tier C needs the SSH lab alias at dispatch time.
        val sshAlias = if (spec.tier == ToolTier.C) {
            val lab = SshLabStore.get(context).active()
                ?: return Result.failure(ToolError.NoSshLab())
            lab.alias
        } else null

        // Lab scope for lab-scoped tools (passive tools are exempt).
        if (spec.requiresLabScope) {
            val active = LabConfigStore.get(context).active()
                ?: return Result.failure(ToolError.NoLab())
            when (val check = LabScope.check(active.toLabConfig(), target)) {
                is LabScope.Check.Blocked ->
                    return Result.failure(ToolError.OutOfScope(check.reason))
                else -> {}
            }
        }

        // argv allowlist — the only path from user input to the runner.
        val policy = ToolPolicy.evaluate(spec, selections)
        if (!policy.allowed) {
            return Result.failure(ToolError.Policy(policy.reason ?: "invalid arguments"))
        }

        // Dispatch through the hardened runner.
        val runId = ToolProcessManager.newRunId()
        ToolProcessManager.prepareRun(runId, toolId)?.let {
            return Result.failure(ToolError.Transport(it))
        }
        return when (
            val d = ToolProcessManager.start(context, runId, toolId, policy.argv, spec.tier, sshAlias)
        ) {
            is ToolProcessManager.Dispatch.Failed ->
                Result.failure(ToolError.DispatchFailed(d.reason))
            else -> Result.success(ExecOutcome(runId, dispatched = true))
        }
    }

    // ------------------------------------------------------------ monitoring

    /** Live run state from the runner's status file protocol. */
    fun status(runId: String): ToolProcessManager.RunState =
        ToolProcessManager.readStatus(runId)

    /** Real output tail from the shared log (the tool's actual stdout+stderr). */
    fun output(runId: String): String =
        ToolProcessManager.readLogTail(runId)

    fun meta(runId: String): Map<String, String> =
        ToolProcessManager.readMeta(runId)

    fun stop(context: Context, runId: String): Result<Unit> =
        when (val d = ToolProcessManager.stop(context, runId)) {
            is ToolProcessManager.Dispatch.Failed ->
                Result.failure(ToolError.DispatchFailed(d.reason))
            else -> Result.success(Unit)
        }

    /** Registry specs for the manager UI (categories, tiers, install commands). */
    fun allTools(): List<ToolSpec> = ToolRegistry.tools

    fun toolById(id: String): ToolSpec? = ToolRegistry.byId(id)
}
