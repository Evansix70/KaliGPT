package com.kaligpt.fullpro.termux

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import com.kaligpt.fullpro.data.tools.ToolTier
import java.io.File
import java.nio.file.Files

/** Pure-JVM tests of the runner file protocol (no Android runtime needed). */
class ToolProcessManagerTest {

    private lateinit var tempDir: File

    @Before
    fun setUp() {
        tempDir = Files.createTempDirectory("kaligpt-runs-").toFile()
        ToolProcessManager.runsDirOverride = tempDir
    }

    @After
    fun tearDown() {
        ToolProcessManager.runsDirOverride = null
        tempDir.deleteRecursively()
    }

    @Test
    fun prepareRunCreatesDispatchedStatusAndMeta() {
        assertNull(ToolProcessManager.prepareRun("r1", "nmap"))
        assertTrue(ToolProcessManager.logFileFor("r1").exists())
        assertTrue(ToolProcessManager.readStatus("r1") is ToolProcessManager.RunState.Dispatched)
        assertEquals("nmap", ToolProcessManager.readMeta("r1")["tool"])
        assertTrue(ToolProcessManager.readMeta("r1")["started_at"]!!.isNotBlank())
    }

    @Test
    fun prepareRunRejectsUnsafeRunId() {
        assertTrue(ToolProcessManager.prepareRun("../escape", "nmap") != null)
        assertEquals(emptyList<File>(), tempDir.listFiles()?.toList())
    }

    @Test
    fun readStatusParsesAllRunnerStates() {
        val dir = ToolProcessManager.runsDirOverride!!
        File(dir, "r1.status").writeText("RUNNING\n")
        assertTrue(ToolProcessManager.readStatus("r1") is ToolProcessManager.RunState.Running)

        File(dir, "r1.status").writeText("DONE 0\n")
        assertEquals(0, (ToolProcessManager.readStatus("r1") as ToolProcessManager.RunState.Done).exitCode)

        File(dir, "r1.status").writeText("STOPPED 143\n")
        assertEquals(143, (ToolProcessManager.readStatus("r1") as ToolProcessManager.RunState.Stopped).exitCode)

        File(dir, "r1.status").writeText("FAILED 127\n")
        assertEquals(127, (ToolProcessManager.readStatus("r1") as ToolProcessManager.RunState.Failed).exitCode)

        assertTrue(ToolProcessManager.readStatus("missing") is ToolProcessManager.RunState.Unknown)
    }

    @Test
    fun readLogTailReadsRealOutputAndBoundsTail() {
        assertNull(ToolProcessManager.prepareRun("r1", "nmap"))
        ToolProcessManager.logFileFor("r1").writeText("line1\nline2\nline3\n")
        assertEquals("line1\nline2\nline3\n", ToolProcessManager.readLogTail("r1"))
        assertEquals("line3\n", ToolProcessManager.readLogTail("r1", maxBytes = 6))
    }

    @Test
    fun listRunsShowsRealStateAndDeleteRemovesArtifacts() {
        assertNull(ToolProcessManager.prepareRun("r1", "nmap"))
        assertNull(ToolProcessManager.prepareRun("r2", "whatweb"))
        File(tempDir, "r1.status").writeText("DONE 0\n")
        File(tempDir, "r2.status").writeText("FAILED 1\n")
        File(tempDir, "r1.log").writeText("Starting Nmap\n")
        File(tempDir, "r2.log").writeText("error\n")

        val runs = ToolProcessManager.listRuns()
        assertEquals(2, runs.size)
        val r1 = runs.first { it.id == "r1" }
        assertEquals("nmap", r1.tool)
        assertTrue(r1.state is ToolProcessManager.RunState.Done)
        // "Starting Nmap\n" is 13 chars + newline = 14 bytes.
        assertEquals(14L, r1.logBytes)
        // Runs without an explicit via are local (Tier A/B).
        assertEquals("local", r1.via)

        assertTrue(ToolProcessManager.deleteRunFiles("r1"))
        assertEquals(1, ToolProcessManager.listRuns().size)
        assertTrue(ToolProcessManager.readStatus("r1") is ToolProcessManager.RunState.Unknown)
    }

    @Test
    fun listRunsShowsSshProvenanceFromMeta() {
        assertNull(ToolProcessManager.prepareRun("s1", "sqlmap"))
        // The runner writes via=ssh:<alias> into meta for Tier C runs.
        File(tempDir, "s1.meta").writeText(
            File(tempDir, "s1.meta").readText() + "via=ssh:my-lab\n"
        )
        val run = ToolProcessManager.listRuns().first { it.id == "s1" }
        assertEquals("ssh:my-lab", run.via)
    }

    @Test
    fun deleteRunFilesRefusesUnsafeId() {
        File(tempDir, "r1.status").writeText("DONE 0\n")
        assertTrue(!ToolProcessManager.deleteRunFiles("../r1"))
        assertTrue(File(tempDir, "r1.status").exists())
    }

    @Test
    fun runnerArgsBuildTierSpecificDispatchArgv() {
        // Tier A: plain local run.
        assertEquals(
            listOf("run", "r1", "nmap", "-sT", "10.10.10.5"),
            ToolProcessManager.runnerArgs("r1", "nmap", listOf("-sT", "10.10.10.5"), ToolTier.A)
        )
        // Tier B: proot-distro Kali rootless.
        assertEquals(
            listOf("run", "r1", "--proot", "kali", "nikto", "-h", "https://lab.local"),
            ToolProcessManager.runnerArgs("r1", "nikto", listOf("-h", "https://lab.local"), ToolTier.B)
        )
        // Tier C: external SSH lab alias.
        assertEquals(
            listOf("run", "r1", "--ssh", "my-lab", "sqlmap", "--url", "https://lab.local/?id=1"),
            ToolProcessManager.runnerArgs("r1", "sqlmap", listOf("--url", "https://lab.local/?id=1"), ToolTier.C, "my-lab")
        )
        // sshAlias is only legal for Tier C.
        try {
            ToolProcessManager.runnerArgs("r1", "nmap", listOf("10.10.10.5"), ToolTier.A, "my-lab")
            assertTrue("ssh dispatch must be rejected for non-Tier C", false)
        } catch (_: IllegalArgumentException) {
        }
    }
}
