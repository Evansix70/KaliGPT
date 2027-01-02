package com.kaligpt.fullpro.util

import com.kaligpt.fullpro.data.tools.ToolRegistry
import com.kaligpt.fullpro.data.tools.ToolTier
import com.kaligpt.fullpro.termux.ToolProcessManager
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolPolicyTest {

    @Test
    fun nmapValidArgsBuildDeterministicArgv() {
        val nmap = ToolRegistry.byId("nmap")!!
        val check = ToolPolicy.evaluate(
            nmap,
            mapOf(
                "positional:target" to "10.10.10.5",
                "-p" to "1-1000",
                "-sV" to "-sV",
                "-T" to "3"
            )
        )
        assertTrue(check.allowed)
        // argv contains no shell metacharacters ever
        assertTrue(check.argv.none { it.contains(Regex("[;|&$`><\\\\\"']")) })
        assertTrue(check.argv.contains("-p"))
        assertTrue(check.argv.contains("1-1000"))
        assertTrue(check.argv.contains("10.10.10.5"))
    }

    @Test
    fun unknownFlagIsRejected() {
        val nmap = ToolRegistry.byId("nmap")!!
        val check = ToolPolicy.evaluate(nmap, mapOf("--script" to "smb-vuln", "positional:target" to "10.10.10.5"))
        assertFalse(check.allowed)
        assertTrue(check.reason!!.contains("Unknown argument"))
    }

    @Test
    fun missingRequiredTargetIsRejected() {
        val nmap = ToolRegistry.byId("nmap")!!
        val check = ToolPolicy.evaluate(nmap, emptyMap())
        assertFalse(check.allowed)
        assertTrue(check.reason!!.contains("Missing required"))
    }

    @Test
    fun injectionAttemptInTargetIsRejected() {
        val nmap = ToolRegistry.byId("nmap")!!
        val check = ToolPolicy.evaluate(nmap, mapOf("positional:target" to "10.10.10.5; rm -rf /"))
        assertFalse(check.allowed)
    }

    @Test
    fun backtickAndPipeInjectionRejected() {
        val whatweb = ToolRegistry.byId("whatweb")!!
        val check = ToolPolicy.evaluate(whatweb, mapOf("positional:target" to "https://x`id`.local"))
        assertFalse(check.allowed)
        val check2 = ToolPolicy.evaluate(whatweb, mapOf("positional:target" to "https://a|nc evil"))
        assertFalse(check2.allowed)
    }

    @Test
    fun portRangeValidation() {
        val nmap = ToolRegistry.byId("nmap")!!
        assertTrue(ToolPolicy.evaluate(nmap, mapOf("-p" to "80", "positional:target" to "10.10.10.5")).allowed)
        assertTrue(ToolPolicy.evaluate(nmap, mapOf("-p" to "1-65535", "positional:target" to "10.10.10.5")).allowed)
        assertFalse(ToolPolicy.evaluate(nmap, mapOf("-p" to "99999", "positional:target" to "10.10.10.5")).allowed)
        assertFalse(ToolPolicy.evaluate(nmap, mapOf("-p" to "1;2", "positional:target" to "10.10.10.5")).allowed)
    }

    @Test
    fun nmapTimingAndWhatwebAggressionRanges() {
        val nmap = ToolRegistry.byId("nmap")!!
        assertTrue(ToolPolicy.evaluate(nmap, mapOf("-T" to "5", "positional:target" to "10.10.10.5")).allowed)
        assertFalse(ToolPolicy.evaluate(nmap, mapOf("-T" to "9", "positional:target" to "10.10.10.5")).allowed)
        val whatweb = ToolRegistry.byId("whatweb")!!
        assertTrue(ToolPolicy.evaluate(whatweb, mapOf("positional:target" to "https://lab.local")).allowed)
        assertFalse(ToolPolicy.evaluate(whatweb, mapOf("-a" to "9", "positional:target" to "https://lab.local")).allowed)
    }

    @Test
    fun gobusterModeEnumAndSqlmapCaps() {
        val gobuster = ToolRegistry.byId("gobuster")!!
        assertTrue(ToolPolicy.evaluate(
            gobuster,
            mapOf("positional:mode" to "dir", "-u" to "https://lab.local", "-w" to "wordlists/common.txt")
        ).allowed)
        assertFalse(ToolPolicy.evaluate(
            gobuster,
            mapOf("positional:mode" to "exploit", "-u" to "https://lab.local")
        ).allowed)

        val sqlmap = ToolRegistry.byId("sqlmap")!!
        val capped = ToolPolicy.evaluate(
            sqlmap,
            mapOf("--url" to "https://lab.local/page?id=1", "--level" to "3", "--risk" to "3")
        )
        assertTrue(capped.allowed)
        // level 5 is out of the 1-3 range: rejected
        assertFalse(ToolPolicy.evaluate(
            sqlmap,
            mapOf("--url" to "https://lab.local/page?id=1", "--level" to "5")
        ).allowed)
        // os-shell style flags are not in the spec: rejected
        assertFalse(ToolPolicy.evaluate(
            sqlmap,
            mapOf("--url" to "https://lab.local", "--os-shell" to "--os-shell")
        ).allowed)
    }

    @Test
    fun defaultsAreAppliedWhenArgsOmitted() {
        val sqlmap = ToolRegistry.byId("sqlmap")!!
        val check = ToolPolicy.evaluate(sqlmap, mapOf("--url" to "https://lab.local"))
        assertTrue(check.allowed)
        assertTrue(check.argv.contains("--batch"))
        assertTrue(check.argv.contains("--level"))
    }

    @Test
    fun registryCoversAllRequestedTools() {
        val ids = ToolRegistry.tools.map { it.id }
        listOf("nmap", "nikto", "gobuster", "whatweb", "dnsenum", "sslscan", "sqlmap").forEach {
            assertTrue("missing $it", ids.contains(it))
        }
        val categories = ToolRegistry.byCategory().keys
        assertTrue(categories.contains("Network Recon"))
        assertTrue(categories.contains("Web Server"))
    }

    @Test
    fun booleanSwitchFlagsAreEmittedOnlyOnce() {
        val nmap = ToolRegistry.byId("nmap")!!
        val check = ToolPolicy.evaluate(nmap, mapOf("positional:target" to "10.10.10.5"))
        assertTrue(check.allowed)
        assertEquals(1, check.argv.count { it == "-sT" })
        assertFalse(check.argv.contains("-Pn"))

        val sqlmap = ToolRegistry.byId("sqlmap")!!
        val sql = ToolPolicy.evaluate(sqlmap, mapOf("--url" to "https://lab.local/page?id=1"))
        assertTrue(sql.allowed)
        assertEquals(1, sql.argv.count { it == "--batch" })
    }

    @Test
    fun theHarvesterSourceUsesStrictAllowlist() {
        val harvester = ToolRegistry.byId("theHarvester")!!
        val ok = ToolPolicy.evaluate(harvester, mapOf("-d" to "lab.local"))
        assertTrue(ok.allowed)
        assertTrue(ok.argv.contains("-b"))
        assertTrue(ok.argv.contains("crtsh"))

        val allowed = ToolPolicy.evaluate(harvester, mapOf("-d" to "lab.local", "-b" to "bing"))
        assertTrue(allowed.allowed)

        val injected = ToolPolicy.evaluate(harvester, mapOf("-d" to "lab.local", "-b" to "crtsh; id"))
        assertFalse(injected.allowed)
        assertFalse(harvester.requiresLabScope)
    }

    @Test
    fun everyRegisteredToolCanBuildArgvFromStructuredFields() {
        // Mirrors TerminalScreen's structured-field mapping: no raw shell strings.
        val selectionsById = mapOf(
            "nmap" to mapOf("positional:target" to "10.10.10.5", "-p" to "1-1000"),
            "whatweb" to mapOf("positional:target" to "https://lab.local"),
            "nikto" to mapOf("-h" to "https://lab.local"),
            "gobuster" to mapOf("positional:mode" to "dir", "-u" to "https://lab.local", "-w" to "wordlists/common.txt"),
            "dnsenum" to mapOf("positional:domain" to "lab.local"),
            "sslscan" to mapOf("positional:target" to "10.10.10.5:443"),
            "sqlmap" to mapOf("--url" to "https://lab.local/page?id=1"),
            "theHarvester" to mapOf("-d" to "lab.local"),
            "nuclei" to mapOf("-u" to "https://lab.local", "-severity" to "low,medium,high"),
            "msfconsole" to mapOf("-m" to "auxiliary/scanner/portscan/tcp", "-r" to "10.10.10.5"),
            "tshark" to mapOf("-r" to "captures/lab.pcap", "-z" to "conv,tcp"),
            "dig" to mapOf("positional:domain" to "lab.local", "positional:record type" to "MX"),
            "whois" to mapOf("positional:domain" to "lab.local"),
            "traceroute" to mapOf("positional:host" to "10.10.10.5"),
            "hydra" to mapOf(
                "positional:host" to "10.10.10.5", "positional:service" to "ssh",
                "-P" to "wordlists/passwords.txt", "-L" to "wordlists/users.txt"
            ),
            "curl" to mapOf("-X" to "GET", "positional:url" to "https://lab.local/login")
        )
        for (spec in ToolRegistry.tools) {
            val inputs = selectionsById[spec.id] ?: error("No test selections for ${spec.id}")
            val check = ToolPolicy.evaluate(spec, inputs)
            assertTrue("${spec.id}: ${check.reason}", check.allowed)
            assertTrue("${spec.id}: empty argv", check.argv.isNotEmpty())
            assertTrue(
                "${spec.id}: shell metacharacter in argv",
                check.argv.none { it.contains(Regex("[;|&$`><\\\\\"']")) }
            )
        }
        // Lab scope: passive tools are exempt; traceroute is lab-scoped.
        assertTrue(ToolRegistry.byId("tshark")!!.requiresLabScope == false)
        assertTrue(ToolRegistry.byId("dig")!!.requiresLabScope == false)
        assertTrue(ToolRegistry.byId("whois")!!.requiresLabScope == false)
        assertTrue(ToolRegistry.byId("traceroute")!!.requiresLabScope == true)
    }

    @Test
    fun tsharkIsReadOnlyPcapAnalysisOnly() {
        val tshark = ToolRegistry.byId("tshark")!!
        // Valid statistics forms.
        assertTrue(ToolPolicy.evaluate(tshark, mapOf("-r" to "captures/lab.pcap", "-z" to "io,stat")).allowed)
        assertTrue(ToolPolicy.evaluate(tshark, mapOf("-r" to "captures/lab.pcap", "-z" to "conv,ip")).allowed)
        // Live capture interface (-i) is NOT in the spec: refused.
        assertFalse(ToolPolicy.evaluate(tshark, mapOf("-r" to "captures/lab.pcap", "-i" to "eth0")).allowed)
        // Write/capture forms (-w) refused.
        assertFalse(ToolPolicy.evaluate(tshark, mapOf("-r" to "captures/lab.pcap", "-w" to "/tmp/evil.pcap")).allowed)
        // Arbitrary -z value refused (injection via statistics name).
        assertFalse(ToolPolicy.evaluate(tshark, mapOf("-r" to "captures/lab.pcap", "-z" to "io,stat;id")).allowed)
        // Pcap path must stay under Termux home (no absolute, no traversal).
        assertFalse(ToolPolicy.evaluate(tshark, mapOf("-r" to "/etc/passwd")).allowed)
        assertFalse(ToolPolicy.evaluate(tshark, mapOf("-r" to "../escape.pcap")).allowed)
    }

    @Test
    fun digRecordTypesAreStrictlyAllowlisted() {
        val dig = ToolRegistry.byId("dig")!!
        for (t in listOf("A", "AAAA", "MX", "NS", "TXT", "SOA", "CNAME", "PTR")) {
            assertTrue(ToolPolicy.evaluate(dig, mapOf("positional:domain" to "lab.local", "positional:record type" to t)).allowed)
        }
        // AXFR (zone transfer) and ANY are refused: passive lookups only.
        assertFalse(ToolPolicy.evaluate(dig, mapOf("positional:domain" to "lab.local", "positional:record type" to "AXFR")).allowed)
        assertFalse(ToolPolicy.evaluate(dig, mapOf("positional:domain" to "lab.local", "positional:record type" to "ANY")).allowed)
        // Injection in record type refused.
        assertFalse(ToolPolicy.evaluate(dig, mapOf("positional:domain" to "lab.local", "positional:record type" to "A; id")).allowed)
    }

    @Test
    fun hydraIsAuditShapedAndLabScoped() {
        val hydra = ToolRegistry.byId("hydra")!!
        assertTrue(hydra.requiresLabScope)
        assertEquals(ToolTier.C, hydra.tier)
        // Valid audit run: fixed service + wordlist, spec order == CLI order.
        val ok = ToolPolicy.evaluate(hydra, mapOf(
            "positional:host" to "10.10.10.5", "positional:service" to "ssh",
            "-P" to "wordlists/passwords.txt", "-L" to "wordlists/users.txt"
        ))
        assertTrue(ok.allowed)
        // argv ends with the two positionals: host then service (hydra CLI form).
        assertEquals("10.10.10.5", ok.argv[ok.argv.size - 2])
        assertEquals("ssh", ok.argv.last())
        // Services outside the fixed list are refused.
        assertFalse(ToolPolicy.evaluate(hydra, mapOf(
            "positional:host" to "10.10.10.5", "positional:service" to "rdp",
            "-P" to "wordlists/passwords.txt"
        )).allowed)
        // Metacharacter injection in service refused.
        assertFalse(ToolPolicy.evaluate(hydra, mapOf(
            "positional:host" to "10.10.10.5", "positional:service" to "ssh; id",
            "-P" to "wordlists/passwords.txt"
        )).allowed)
        // Absolute wordlist paths refused (must stay under lab home).
        assertFalse(ToolPolicy.evaluate(hydra, mapOf(
            "positional:host" to "10.10.10.5", "positional:service" to "ssh",
            "-P" to "/etc/passwd"
        )).allowed)
        // Wordlist is required.
        assertFalse(ToolPolicy.evaluate(hydra, mapOf(
            "positional:host" to "10.10.10.5", "positional:service" to "ssh"
        )).allowed)
    }

    @Test
    fun curlRepeaterIsLabScopedAndStrict() {
        val curl = ToolRegistry.byId("curl")!!
        assertTrue(curl.requiresLabScope)
        assertEquals(ToolTier.A, curl.tier)
        val ok = ToolPolicy.evaluate(curl, mapOf(
            "positional:url" to "https://lab.local/login",
            "-X" to "POST",
            "--data-raw" to "{\"user\":\"admin\",\"pass\":\"x\"}",
            "-H" to "json"
        ))
        assertTrue(ok.allowed)
        assertEquals("https://lab.local/login", ok.argv.last())
        // Composer maps the symbolic content type to a real header.
        val composed = ToolProcessManager.composeToolArgs("curl", ok.argv)
        val h = composed.indexOf("-H")
        assertTrue(h >= 0)
        assertEquals("Content-Type: application/json", composed[h + 1])
        // Methods outside the fixed set refused (no TRACE/CONNECT).
        assertFalse(ToolPolicy.evaluate(curl, mapOf("positional:url" to "https://lab.local/", "-X" to "TRACE")).allowed)
        assertFalse(ToolPolicy.evaluate(curl, mapOf("positional:url" to "https://lab.local/", "-X" to "CONNECT")).allowed)
        // Injection in body refused.
        assertFalse(ToolPolicy.evaluate(curl, mapOf(
            "positional:url" to "https://lab.local/", "-X" to "POST",
            "--data-raw" to "{\"user\":\"a\"}; id", "-H" to "json"
        )).allowed)
        // Unsupported content type refused.
        assertFalse(ToolPolicy.evaluate(curl, mapOf(
            "positional:url" to "https://lab.local/", "-X" to "POST",
            "--data-raw" to "a=1", "-H" to "multipart"
        )).allowed)
        // Non-HTTP schemes refused by URL policy.
        assertFalse(ToolPolicy.evaluate(curl, mapOf("positional:url" to "file:///etc/passwd")).allowed)
    }

    @Test
    fun hydraPassesThroughUncomposed() {
        // Spec order is CLI order, so composeToolArgs is a no-op for hydra.
        val argv = ToolPolicy.evaluate(ToolRegistry.byId("hydra")!!, mapOf(
            "positional:host" to "10.10.10.5", "positional:service" to "ftp",
            "-P" to "wordlists/passwords.txt"
        )).argv
        assertEquals(argv, ToolProcessManager.composeToolArgs("hydra", argv))
    }

    @Test
    fun nucleiSeverityIsStrictlyAllowlisted() {
        val nuclei = ToolRegistry.byId("nuclei")!!
        assertTrue(ToolPolicy.evaluate(nuclei, mapOf("-u" to "https://lab.local", "-severity" to "high")).allowed)
        assertTrue(ToolPolicy.evaluate(nuclei, mapOf("-u" to "https://lab.local", "-severity" to "info,low")).allowed)
        assertFalse(ToolPolicy.evaluate(nuclei, mapOf("-u" to "https://lab.local", "-severity" to "all")).allowed)
        assertFalse(ToolPolicy.evaluate(nuclei, mapOf("-u" to "https://lab.local", "-severity" to "high; rm -rf /")).allowed)
        // Nuclei stays detection-only: no -l custom templates, no -t arbitrary paths.
        assertFalse(ToolPolicy.evaluate(nuclei, mapOf("-u" to "https://lab.local", "-t" to "/tmp/evil.yaml")).allowed)
    }

    @Test
    fun msfModuleIsRestrictedToAuxiliaryScanners() {
        val msf = ToolRegistry.byId("msfconsole")!!
        assertTrue(ToolPolicy.evaluate(
            msf, mapOf("-m" to "auxiliary/scanner/portscan/tcp", "-r" to "10.10.10.5")
        ).allowed)
        // Exploit modules are refused by construction.
        assertFalse(ToolPolicy.evaluate(
            msf, mapOf("-m" to "exploit/windows/smb/ms17_010_eternalblue", "-r" to "10.10.10.5")
        ).allowed)
        // Payload/encoders are refused too.
        assertFalse(ToolPolicy.evaluate(
            msf, mapOf("-m" to "payload/cmd/unix/reverse", "-r" to "10.10.10.5")
        ).allowed)
        // Metacharacters in module or rhosts are refused.
        assertFalse(ToolPolicy.evaluate(
            msf, mapOf("-m" to "auxiliary/scanner/x; id", "-r" to "10.10.10.5")
        ).allowed)
        assertFalse(ToolPolicy.evaluate(
            msf, mapOf("-m" to "auxiliary/scanner/portscan/tcp", "-r" to "10.10.10.5; id")
        ).allowed)
    }

    @Test
    fun msfArgsAreComposedToDeterministicXCommand() {
        // ToolPolicy output -> composed -x form, exactly the runner's contract.
        val composed = ToolProcessManager.composeToolArgs(
            "msfconsole",
            listOf("-m", "auxiliary/scanner/portscan/tcp", "-r", "10.10.10.0/24")
        )
        assertEquals(listOf("-x", "use auxiliary/scanner/portscan/tcp; set RHOSTS 10.10.10.0/24; run; exit"), composed)
        // Non-msf tools pass through unchanged.
        assertEquals(
            listOf("-sT", "10.10.10.5"),
            ToolProcessManager.composeToolArgs("nmap", listOf("-sT", "10.10.10.5"))
        )
        // Missing module or rhosts -> exception, never a half-composed command.
        try {
            ToolProcessManager.composeToolArgs("msfconsole", listOf("-m", "auxiliary/scanner/portscan/tcp"))
            assertTrue("missing -r must throw", false)
        } catch (_: IllegalArgumentException) {
        }
        try {
            ToolProcessManager.composeToolArgs("msfconsole", listOf("-r", "10.10.10.5"))
            assertTrue("missing -m must throw", false)
        } catch (_: IllegalArgumentException) {
        }
        try {
            ToolProcessManager.composeToolArgs("msfconsole", emptyList())
            assertTrue("empty argv must throw", false)
        } catch (_: IllegalArgumentException) {
        }
    }

    @Test
    fun msfTierCDispatchComposesAndIncludesSshAlias() {
        val argv = ToolPolicy.evaluate(
            ToolRegistry.byId("msfconsole")!!,
            mapOf("-m" to "auxiliary/scanner/portscan/tcp", "-r" to "10.10.10.5")
        ).argv
        val args = ToolProcessManager.runnerArgs("r1", "msfconsole", argv, ToolTier.C, "my-lab")
        assertEquals(
            listOf("run", "r1", "--ssh", "my-lab", "msfconsole", "-x",
                   "use auxiliary/scanner/portscan/tcp; set RHOSTS 10.10.10.5; run; exit"),
            args
        )
    }
}
