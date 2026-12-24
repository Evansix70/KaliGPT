package com.kaligpt.fullpro.util

/** Explicit allowlist + denylist for commands dispatched to Termux.
 *
 * The app never executes commands itself; this policy decides whether a
 * user-approved command may be handed to Termux at all. Denylist and
 * dangerous-syntax checks always run BEFORE the allowlist.
 */
object TermuxCommandPolicy {
    enum class Decision { EMPTY, ALLOWED, BLOCKED_DANGEROUS, BLOCKED_NOT_ALLOWLISTED }

    data class Check(val decision: Decision, val reason: String, val category: String? = null)

    private const val MAX_LENGTH = 512
    private val SHELL_METACHARS = charArrayOf(
        ';', '|', '&', '$', '`', '>', '<', '(', ')', '{', '}', '\\', '"', '\'', '*', '?', '~', '!', '#', '\n', '\r'
    )

    /** Never allowed, regardless of arguments. */
    private val DENY_HEADS = setOf(
        "rm", "rmdir", "mkfs", "dd", "shred", "wipefs", "mv", "cp", "truncate", "termux-reset",
        "chmod", "chown", "chgrp", "chattr", "lsattr", "fdisk", "parted",
        "kill", "killall", "pkill", "xkill", "reboot", "shutdown", "halt", "poweroff",
        "su", "sudo", "doas", "mount", "umount", "chroot", "nsenter", "unshare",
        "bash", "sh", "zsh", "dash", "eval", "exec", "source",
        "python", "python3", "perl", "ruby", "node", "php", "lua",
        "wget", "apt", "apt-get", "dpkg", "pip", "pip3", "npm", "yarn",
        "crontab", "at", "systemctl", "service", "iptables", "nft", "ufw", "sysctl",
        "useradd", "userdel", "passwd", "visudo",
        "nc", "ncat", "netcat", "socat", "telnet", "ftp",
        "am", "pm", "settings", "input", "logcat",
        "nmap", "masscan", "hydra", "sqlmap", "msfconsole", "metasploit"
    )

    private val DENY_FRAGMENTS = listOf(
        "..", "/data/data/", "/system/", "/sdcard/", "shared_prefs",
        "id_rsa", "shadow", "/etc/passwd", "--upload-file", "--output",
        "--data", "--execute", "--eval", "-X POST", "-X PUT", "-X DELETE"
    )

    private val NO_ARG_ALLOWED = setOf(
        "pwd", "whoami", "id", "date", "uptime", "termux-info", "clear"
    )
    private val ALLOWED_PACKAGES = setOf(
        "python", "curl", "jq", "openssl", "termux-tools", "net-tools", "dnsutils"
    )
    private val SIMPLE_TOKEN = Regex("^[A-Za-z0-9_.-]+$")
    private val SAFE_REL_PATH = Regex("^[A-Za-z0-9_./-]+$")
    private val SAFE_URL = Regex("^https://[A-Za-z0-9._-]+(:[0-9]{1,5})?(/[A-Za-z0-9_./-]*)?$")
    private val HOST = Regex("^[A-Za-z0-9._-]+$")
    private val SENSITIVE_FILE = Regex("(shared_prefs|credential|\\.ssh|id_rsa|\\.env|token|password)", RegexOption.IGNORE_CASE)

    fun evaluate(raw: String): Check {
        val cmd = raw.trim()
        if (cmd.isEmpty()) return Check(Decision.EMPTY, "Command is empty.")
        if (cmd.length > MAX_LENGTH) return Check(Decision.BLOCKED_DANGEROUS, "Command exceeds $MAX_LENGTH characters.")
        if (cmd.any { it.code < 0x20 || it in SHELL_METACHARS }) {
            return Check(
                Decision.BLOCKED_DANGEROUS,
                "Shell operators, quotes, redirects, wildcards and control characters are blocked."
            )
        }
        val lower = cmd.lowercase()
        if (DENY_FRAGMENTS.any { lower.contains(it) }) {
            return Check(Decision.BLOCKED_DANGEROUS, "Command contains a blocked path, flag or pattern.")
        }
        val tokens = cmd.split(Regex("\\s+")).filter { it.isNotEmpty() }
        val head = tokens[0].substringAfterLast('/').lowercase()
        if (head in DENY_HEADS || head.startsWith("mkfs.") || head.startsWith("wipefs.")) {
            return Check(Decision.BLOCKED_DANGEROUS, "Command '$head' is on the denylist (destructive, privileged, scripting or network-abuse risk).")
        }
        val args = tokens.drop(1)
        return when (head) {
            in NO_ARG_ALLOWED -> if (args.isEmpty()) {
                Check(Decision.ALLOWED, "Safe read-only command.", head)
            } else Check(Decision.BLOCKED_NOT_ALLOWLISTED, "'$head' does not accept extra arguments in the allowlist.", head)

            "uname" -> if (args.isNotEmpty() && args.size <= 3 && args.all { it in setOf("-a", "-s", "-n", "-r", "-v", "-m", "-o") }) {
                Check(Decision.ALLOWED, "System information (read-only).", head)
            } else notAllowed("uname allows only -a/-s/-n/-r/-v/-m/-o")

            "df" -> if (args.all { it in setOf("-h", "-H", "-k", "-P", "-T") } && args.size <= 2) {
                Check(Decision.ALLOWED, "Disk usage (read-only).", head)
            } else notAllowed("df allows only -h/-H/-k/-P/-T without paths")

            "free" -> if (args.size == 1 && args[0] == "-h") {
                Check(Decision.ALLOWED, "Memory usage (read-only).", head)
            } else notAllowed("free allows only -h")

            "ls" -> if (args.all { it in setOf("-a", "-l", "-h", "-la", "-al", "-lah", "-lha") || isSafeRelPath(it) }) {
                Check(Decision.ALLOWED, "Directory listing (read-only, Termux home scope).", head)
            } else notAllowed("ls allows only listing flags and relative paths inside Termux home")

            "cd" -> if (args.size == 1 && isSafeRelPath(args[0])) {
                Check(Decision.ALLOWED, "Change directory inside Termux home.", head)
            } else notAllowed("cd allows a single relative path inside Termux home")

            "cat", "head", "tail" -> if (args.size == 1 && isSafeRelPath(args[0]) && !SENSITIVE_FILE.containsMatchIn(args[0])) {
                Check(Decision.ALLOWED, "Read a file inside Termux home.", head)
            } else notAllowed("Reading allows a single relative file inside Termux home, excluding sensitive files")

            "ip" -> if (args.size == 1 && args[0] in setOf("addr", "address", "route")) {
                Check(Decision.ALLOWED, "Network interface/route info (read-only).", head)
            } else notAllowed("ip allows only 'addr', 'address' or 'route'")

            "openssl" -> if (args == listOf("version")) {
                Check(Decision.ALLOWED, "TLS library version (read-only).", head)
            } else notAllowed("openssl allows only 'version'")

            "ping" -> if (args.size == 3 && args[0] == "-c" && args[1].toIntOrNull() in 1..5 && HOST.matches(args[2])) {
                Check(Decision.ALLOWED, "Limited connectivity check.", head)
            } else notAllowed("ping allows only '-c 1..5 <host>'")

            "curl" -> if (args.size == 2 && (args[0] == "-I" || args[0] == "-sI") && SAFE_URL.matches(args[1])) {
                Check(Decision.ALLOWED, "HTTPS header check (read-only).", head)
            } else notAllowed("curl allows only '-I <https-url>' or '-sI <https-url>'")

            "pkg" -> evaluatePkg(args)

            else -> Check(Decision.BLOCKED_NOT_ALLOWLISTED, "Command '$head' is not in the allowlist.")
        }
    }

    private fun evaluatePkg(args: List<String>): Check {
        if (args.isEmpty()) return notAllowed("pkg requires a subcommand")
        return when (args[0]) {
            "update", "upgrade", "list-installed" -> if (args.size == 1) {
                Check(Decision.ALLOWED, "Package maintenance.", "pkg")
            } else notAllowed("'pkg ${args[0]}' takes no extra arguments")

            "info", "search" -> if (args.size == 2 && SIMPLE_TOKEN.matches(args[1])) {
                Check(Decision.ALLOWED, "Package information lookup.", "pkg")
            } else notAllowed("'pkg ${args[0]}' requires one simple package/term name")

            "install" -> if (args.size >= 2 && args.drop(1).all { it in ALLOWED_PACKAGES }) {
                Check(Decision.ALLOWED, "Install allowlisted package(s).", "pkg")
            } else notAllowed("pkg install allows only: ${ALLOWED_PACKAGES.joinToString(", ")}")

            else -> Check(Decision.BLOCKED_NOT_ALLOWLISTED, "pkg subcommand '${args[0]}' is not in the allowlist.", "pkg")
        }
    }

    private fun isSafeRelPath(value: String): Boolean =
        !value.startsWith('/') && SAFE_REL_PATH.matches(value) && !value.contains("..")

    private fun notAllowed(detail: String) =
        Check(Decision.BLOCKED_NOT_ALLOWLISTED, "Blocked: $detail.")
}
