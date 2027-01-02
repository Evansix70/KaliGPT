package com.kaligpt.fullpro.data.tools

/**
 * Tool execution tiers.
 * A = native Termux package (pkg install)
 * B = proot-distro Kali (kali rootless)
 * C = external SSH lab (any Linux host the user controls)
 */
enum class ToolTier { A, B, C }

/** Availability of a tool on this device/installation. */
enum class ToolStatus { NOT_INSTALLED, INSTALLING, INSTALLED, NEEDS_PROOT, NEEDS_LAB, OPT_IN_DISABLED }

data class ToolArgSpec(
    val name: String,
    val flag: String,
    val type: ArgType,
    val required: Boolean = false,
    val default: String? = null,
    val description: String
)

enum class ArgType { HOST, URL, DOMAIN, PORT_RANGE, NUMBER, ENUM, PATH, WORDLIST, BODY }

data class ToolSpec(
    val id: String,               // runner-visible executable name
    val displayName: String,
    val category: String,
    val tier: ToolTier,
    val installCommand: String,   // display-only; actual install goes through the runner
    val versionCommand: List<String>, // argv to check version (used for status)
    val dependencies: List<String>,
    val args: List<ToolArgSpec>,
    val description: String,
    val requiresLabScope: Boolean = true,
    val optInOnly: Boolean = false
)

/**
 * Central registry of supported security tools.
 *
 * SECURITY MODEL: every tool declares the exact argv shapes it accepts.
 * ToolPolicy validates a user-supplied (flag, value) list against this spec
 * and REFUSES anything else — no shell strings, no wildcards, no injection
 * surface. The runner additionally refuses shell wrappers as executables.
 */
object ToolRegistry {

    val tools: List<ToolSpec> = listOf(
        ToolSpec(
            id = "nmap",
            displayName = "Nmap",
            category = "Network Recon",
            tier = ToolTier.A,
            installCommand = "pkg install nmap",
            versionCommand = listOf("--version"),
            dependencies = listOf("nmap"),
            description = "Network discovery and port scanning (TCP connect mode on Termux, no root).",
            args = listOf(
                ToolArgSpec("scan type", "-sT", ArgType.ENUM, default = "-sT", description = "TCP connect scan (no root)"),
                ToolArgSpec("no ping", "-Pn", ArgType.ENUM, description = "Treat all hosts as online"),
                ToolArgSpec("ports", "-p", ArgType.PORT_RANGE, description = "Port range e.g. 1-1000"),
                ToolArgSpec("service version", "-sV", ArgType.ENUM, description = "Probe service versions"),
                ToolArgSpec("timing", "-T", ArgType.NUMBER, description = "Timing template 1-5"),
                ToolArgSpec("target", "", ArgType.HOST, required = true, description = "Host or CIDR within lab scope")
            )
        ),
        ToolSpec(
            id = "whatweb",
            displayName = "WhatWeb",
            category = "Web Fingerprint",
            tier = ToolTier.A,
            installCommand = "pkg install whatweb",
            versionCommand = listOf("--version"),
            dependencies = listOf("whatweb"),
            description = "Identifies websites: CMS, platforms, JS libraries, web servers.",
            args = listOf(
                ToolArgSpec("aggression", "-a", ArgType.NUMBER, default = "1", description = "Aggression level 1-3"),
                ToolArgSpec("no color", "--color=never", ArgType.ENUM, default = "--color=never", description = "Plain output"),
                ToolArgSpec("target", "", ArgType.URL, required = true, description = "Target URL within lab scope")
            )
        ),
        ToolSpec(
            id = "nikto",
            displayName = "Nikto",
            category = "Web Server",
            tier = ToolTier.B,
            installCommand = "proot-distro login kali -- apt install nikto   (inside Kali rootless)",
            versionCommand = listOf("-Version"),
            dependencies = listOf("proot-distro", "kali (rootless)"),
            description = "Web server scanner: dangerous files, outdated software, misconfigurations.",
            args = listOf(
                ToolArgSpec("host", "-h", ArgType.URL, required = true, description = "Target URL within lab scope"),
                ToolArgSpec("tuning", "-Tuning", ArgType.NUMBER, description = "Scan tuning 1-9"),
                ToolArgSpec("no interactive", "-nointeractive", ArgType.ENUM, description = "Disable interactive features"),
                ToolArgSpec("timeout", "-timeout", ArgType.NUMBER, default = "10", description = "Per-request timeout seconds")
            )
        ),
        ToolSpec(
            id = "gobuster",
            displayName = "Gobuster",
            category = "Content Discovery",
            tier = ToolTier.B,
            installCommand = "proot-distro login kali -- apt install gobuster   (inside Kali rootless)",
            versionCommand = listOf("version"),
            dependencies = listOf("proot-distro", "kali (rootless)"),
            description = "Directory/file, DNS and vhost brute-forcing.",
            args = listOf(
                ToolArgSpec("mode", "", ArgType.ENUM, required = true, default = "dir", description = "dir | dns | vhost"),
                ToolArgSpec("url", "-u", ArgType.URL, description = "Target URL (dir/vhost mode)"),
                ToolArgSpec("domain", "-d", ArgType.DOMAIN, description = "Target domain (dns mode)"),
                ToolArgSpec("wordlist", "-w", ArgType.WORDLIST, description = "Wordlist path inside Termux home")
            )
        ),
        ToolSpec(
            id = "dnsenum",
            displayName = "Dnsenum",
            category = "DNS Recon",
            tier = ToolTier.B,
            installCommand = "proot-distro login kali -- apt install dnsenum   (inside Kali rootless)",
            versionCommand = listOf("--version"),
            dependencies = listOf("proot-distro", "kali (rootless)"),
            description = "DNS enumeration: subdomains, MX, NS records.",
            args = listOf(
                ToolArgSpec("domain", "", ArgType.DOMAIN, required = true, description = "Target domain within lab scope")
            )
        ),
        ToolSpec(
            id = "sslscan",
            displayName = "SSLScan",
            category = "TLS Audit",
            tier = ToolTier.B,
            installCommand = "proot-distro login kali -- apt install sslscan   (inside Kali rootless)",
            versionCommand = listOf("--version"),
            dependencies = listOf("proot-distro", "kali (rootless)"),
            description = "TLS/SSL cipher suite and certificate checks.",
            args = listOf(
                ToolArgSpec("no failed", "--no-failed", ArgType.ENUM, default = "--no-failed", description = "Show only accepted ciphers"),
                ToolArgSpec("no color", "--no-colour", ArgType.ENUM, default = "--no-colour", description = "Plain output"),
                ToolArgSpec("target", "", ArgType.HOST, required = true, description = "host or host:port within lab scope")
            )
        ),
        ToolSpec(
            id = "sqlmap",
            displayName = "SQLMap",
            category = "SQLi Detection",
            tier = ToolTier.C,
            installCommand = "ssh lab: apt install sqlmap   (external lab only)",
            versionCommand = listOf("--version"),
            dependencies = listOf("external lab (SSH)"),
            description = "SQL injection DETECTION only (--batch, level/risk capped, no os-shell/os-cmd).",
            args = listOf(
                ToolArgSpec("url", "--url", ArgType.URL, required = true, description = "Target URL within lab scope"),
                ToolArgSpec("batch", "--batch", ArgType.ENUM, default = "--batch", description = "Never ask interactive questions"),
                ToolArgSpec("level", "--level", ArgType.NUMBER, default = "1", description = "Level 1-3 (detection depth)"),
                ToolArgSpec("risk", "--risk", ArgType.NUMBER, default = "1", description = "Risk 1-3")
            )
        ),
        ToolSpec(
            id = "nuclei",
            displayName = "Nuclei",
            category = "Vulnerability Check",
            tier = ToolTier.B,
            installCommand = "proot-distro login kali -- apt install nuclei   (inside Kali rootless)",
            versionCommand = listOf("-version"),
            dependencies = listOf("proot-distro", "kali (rootless)"),
            description = "Template-based vulnerability scanner (detection only; severity-filtered).",
            args = listOf(
                ToolArgSpec("target", "-u", ArgType.URL, required = true, description = "Target URL within lab scope"),
                ToolArgSpec("silent", "-silent", ArgType.ENUM, default = "-silent", description = "Only results in output"),
                ToolArgSpec("no color", "-no-color", ArgType.ENUM, default = "-no-color", description = "Plain output"),
                ToolArgSpec("severity", "-severity", ArgType.ENUM, description = "Filter by severity e.g. info,low,medium,high,critical")
            )
        ),
        ToolSpec(
            id = "msfconsole",
            displayName = "Metasploit (controlled lab)",
            category = "Controlled Lab",
            tier = ToolTier.C,
            installCommand = "ssh lab: apt install metasploit-framework   (external controlled lab only)",
            versionCommand = listOf("-version"),
            dependencies = listOf("external controlled lab (SSH)"),
            description = "Metasploit auxiliary/verify modules on an authorized controlled lab. " +
                "Module and RHOSTS are validated against a strict allowlist; msfconsole runs a " +
                "composed deterministic command — never free-form input.",
            requiresLabScope = true,
            args = listOf(
                ToolArgSpec("module", "-m", ArgType.ENUM, required = true, description = "auxiliary/scanner module path"),
                ToolArgSpec("rhosts", "-r", ArgType.HOST, required = true, description = "Lab host or CIDR (RHOSTS)")
            )
        ),
        ToolSpec(
            id = "tshark",
            displayName = "TShark (Wireshark CLI)",
            category = "Traffic Analysis",
            tier = ToolTier.A,
            installCommand = "pkg install tshark",
            versionCommand = listOf("--version"),
            dependencies = listOf("tshark"),
            description = "Read-only pcap analysis: protocol statistics and conversation tables " +
                "from capture files. Analysis only — no live interface capture.",
            requiresLabScope = false,
            args = listOf(
                ToolArgSpec("pcap file", "-r", ArgType.PATH, required = true, description = "Pcap file relative to Termux home"),
                ToolArgSpec("quiet", "-q", ArgType.ENUM, default = "-q", description = "Print statistics only"),
                ToolArgSpec("statistics", "-z", ArgType.ENUM, description = "io,stat | conv,ip | conv,tcp | endpoints,ip")
            )
        ),
        ToolSpec(
            id = "dig",
            displayName = "Dig",
            category = "DNS Recon",
            tier = ToolTier.A,
            installCommand = "pkg install dig",
            versionCommand = listOf("-v"),
            dependencies = listOf("dnsutils"),
            description = "Passive DNS record lookup against public resolvers (A, AAAA, MX, NS, TXT, SOA, CNAME, PTR).",
            requiresLabScope = false,
            args = listOf(
                ToolArgSpec("domain", "", ArgType.DOMAIN, required = true, description = "Domain to look up (public DNS, passive)"),
                ToolArgSpec("record type", "", ArgType.ENUM, description = "A | AAAA | MX | NS | TXT | SOA | CNAME | PTR")
            )
        ),
        ToolSpec(
            id = "whois",
            displayName = "Whois",
            category = "OSINT",
            tier = ToolTier.A,
            installCommand = "pkg install whois",
            versionCommand = listOf("--version"),
            dependencies = listOf("whois"),
            description = "Public registry lookups: ownership, nameservers, registration data.",
            requiresLabScope = false,
            args = listOf(
                ToolArgSpec("domain", "", ArgType.DOMAIN, required = true, description = "Domain to look up (public registry data)")
            )
        ),
        ToolSpec(
            id = "traceroute",
            displayName = "Traceroute",
            category = "Network Recon",
            tier = ToolTier.A,
            installCommand = "pkg install traceroute",
            versionCommand = listOf("--version"),
            dependencies = listOf("traceroute"),
            description = "Network path discovery to an authorized lab host (UDP probes, no root).",
            args = listOf(
                ToolArgSpec("host", "", ArgType.HOST, required = true, description = "Host within lab scope")
            )
        ),
        ToolSpec(
            id = "hydra",
            displayName = "Hydra (auth audit)",
            category = "Auth Audit",
            tier = ToolTier.C,
            installCommand = "ssh lab: apt install hydra   (external authorized lab only)",
            versionCommand = listOf("-h"),
            dependencies = listOf("external controlled lab (SSH)"),
            description = "Authentication security audit on YOUR OWN authorized lab services: " +
                "verifies whether accounts resist weak-password guessing with your wordlist. " +
                "Fixed protocol list (ssh|ftp|http-get|http-post|smb), files under the lab home.",
            requiresLabScope = true,
            // Spec order == hydra CLI order: options first, then host service positionals.
            args = listOf(
                ToolArgSpec("user list", "-L", ArgType.PATH, description = "Username file relative to lab home"),
                ToolArgSpec("wordlist", "-P", ArgType.PATH, required = true, description = "Password wordlist relative to lab home"),
                ToolArgSpec("audit shortcut", "-e", ArgType.ENUM, default = "nsr", description = "Try null/same/reverse logins"),
                ToolArgSpec("host", "", ArgType.HOST, required = true, description = "Lab host within scope"),
                ToolArgSpec("service", "", ArgType.ENUM, required = true, description = "ssh | ftp | http-get | http-post | smb")
            )
        ),
        ToolSpec(
            id = "curl",
            displayName = "HTTP Repeater (Burp workflow)",
            category = "Web Interception",
            tier = ToolTier.A,
            installCommand = "pkg install curl",
            versionCommand = listOf("--version"),
            dependencies = listOf("curl"),
            description = "Burp Suite Repeater-style workflow: craft one HTTP request " +
                "(fixed method + content type + bounded body) against a lab target and " +
                "inspect the real response headers and body (curl -i). Full Burp " +
                "proxy interception lives on the external SSH lab.",
            requiresLabScope = true,
            args = listOf(
                ToolArgSpec("response headers", "-i", ArgType.ENUM, default = "-i", description = "Include response headers"),
                ToolArgSpec("silent", "-sS", ArgType.ENUM, default = "-sS", description = "Silent mode, show errors"),
                ToolArgSpec("max time", "--max-time", ArgType.NUMBER, default = "15", description = "Request timeout 1-60s"),
                ToolArgSpec("method", "-X", ArgType.ENUM, required = true, default = "GET", description = "GET | HEAD | OPTIONS | POST | PUT | PATCH | DELETE"),
                ToolArgSpec("content type", "-H", ArgType.ENUM, description = "json | form | text | xml"),
                ToolArgSpec("body", "--data-raw", ArgType.BODY, description = "Request body (bounded, allowlisted chars)"),
                ToolArgSpec("url", "", ArgType.URL, required = true, description = "Target URL within lab scope")
            )
        ),
        ToolSpec(
            id = "theHarvester",
            displayName = "theHarvester",
            category = "OSINT",
            tier = ToolTier.A,
            installCommand = "pkg install theharvester",
            versionCommand = listOf("--version"),
            dependencies = listOf("python"),
            description = "OSINT: emails, subdomains, hosts from public sources.",
            requiresLabScope = false,
            args = listOf(
                ToolArgSpec("domain", "-d", ArgType.DOMAIN, required = true, description = "Domain to research (public OSINT, no lab scope needed)"),
                ToolArgSpec("source", "-b", ArgType.ENUM, required = true, default = "crtsh", description = "Data source e.g. crtsh, bing")
            )
        )
    )

    fun byId(id: String): ToolSpec? = tools.firstOrNull { it.id == id }

    fun byCategory(): Map<String, List<ToolSpec>> = tools.groupBy { it.category }

    /** Tools usable in the given tier configuration. */
    fun forTier(tier: ToolTier): List<ToolSpec> = tools.filter { it.tier == tier }
}
