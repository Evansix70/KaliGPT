package com.kaligpt.fullpro.util

import org.junit.Assert.assertEquals
import org.junit.Test

class TermuxCommandPolicyTest {

    @Test
    fun allowsCommonSafeCommands() {
        val allowed = listOf(
            "pkg update",
            "pkg upgrade",
            "pkg list-installed",
            "pkg install python curl",
            "pkg info python",
            "pkg search dnsutils",
            "pwd",
            "whoami",
            "uname -a",
            "df -h",
            "free -h",
            "ls -la",
            "cd Downloads",
            "cat notes.txt",
            "ip addr",
            "ip route",
            "openssl version",
            "ping -c 2 1.1.1.1",
            "curl -I https://example.com",
            "curl -sI https://example.com"
        )
        for (cmd in allowed) {
            assertEquals("Expected ALLOWED for: $cmd", TermuxCommandPolicy.Decision.ALLOWED, TermuxCommandPolicy.evaluate(cmd).decision)
        }
    }

    @Test
    fun blocksDestructiveAndPrivilegedCommands() {
        val dangerous = listOf(
            "rm -rf /",
            "rm -rf \$HOME",
            "mkfs.ext4 /dev/sda1",
            "dd if=/dev/zero of=/dev/sda",
            "chmod 777 /data/data/com.termux",
            "sudo su",
            "su -",
            "reboot",
            "kill -9 1",
            "mv secret.txt /sdcard/",
            "termux-reset"
        )
        for (cmd in dangerous) {
            assertEquals("Expected BLOCKED_DANGEROUS for: $cmd", TermuxCommandPolicy.Decision.BLOCKED_DANGEROUS, TermuxCommandPolicy.evaluate(cmd).decision)
        }
    }

    @Test
    fun blocksShellChainingAndInjection() {
        val injections = listOf(
            "pwd; rm -rf /",
            "pwd && rm -rf /",
            "echo ok || shutdown",
            "cat \$(cat secret.txt)",
            "pkg update | sh",
            "echo hi > /etc/passwd",
            "bash -c 'rm -rf /'",
            "python -c \"import os; os.system('id')\"",
            "ls ../../etc",
            "cat shared_prefs/kaligpt_secure_prefs.xml",
            "curl -X POST https://example.com --data secret=1"
        )
        for (cmd in injections) {
            val decision = TermuxCommandPolicy.evaluate(cmd).decision
            assertEquals("Expected BLOCKED for: $cmd", true, decision != TermuxCommandPolicy.Decision.ALLOWED)
        }
    }

    @Test
    fun blocksNonAllowlistedCommandsAndPackages() {
        val notAllowed = listOf(
            "nmap 1.1.1.1",
            "nc -lvp 4444",
            "wget https://example.com/payload.sh",
            "pkg install metasploit",
            "ip link set wlan0 down",
            "curl https://example.com",
            "uname --kernel-release-extra",
            ""
        )
        for (cmd in notAllowed) {
            val decision = TermuxCommandPolicy.evaluate(cmd).decision
            assertEquals("Expected BLOCKED/EMPTY for: '$cmd'", true, decision != TermuxCommandPolicy.Decision.ALLOWED)
        }
    }
}
