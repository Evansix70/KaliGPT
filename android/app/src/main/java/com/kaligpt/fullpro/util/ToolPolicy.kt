package com.kaligpt.fullpro.util

import com.kaligpt.fullpro.data.tools.ArgType
import com.kaligpt.fullpro.data.tools.ToolSpec

/**
 * Validates user-supplied tool arguments against the registered ToolSpec.
 *
 * SECURITY MODEL:
 *  - Input is (flag, value) pairs from structured UI fields — NEVER a raw
 *    command string. There is no shell parsing anywhere in the pipeline.
 *  - Each value is validated by its ArgType with strict character allowlists.
 *  - Unknown flags are rejected; required args must be present.
 *  - The built argv is returned in a fixed order (spec order), so the runner
 *    receives a deterministic, fully-validated argv array.
 */
object ToolPolicy {

    data class Check(val allowed: Boolean, val argv: List<String>, val reason: String?)

    // Host or host:port (sslscan accepts host:port; LabScope reduces both to host).
    private val HOST_RE = Regex("^[A-Za-z0-9._-]{1,253}(:[0-9]{1,5})?$")
    private val DOMAIN_RE = Regex("^(?!-)[A-Za-z0-9-]{1,63}(\\.[A-Za-z0-9-]{1,63})+$")
    // Query strings (e.g. sqlmap --url "https://lab.local/page?id=1") are allowed
    // with a strict character class; shell metacharacters (; | $ ` < > spaces quotes)
    // remain impossible by construction. No shell ever interprets this argv.
    private val URL_RE = Regex(
        "^https?://[A-Za-z0-9._-]+(:[0-9]{1,5})?(/[A-Za-z0-9._~/-]*)?(\\?[A-Za-z0-9._~%+=&]*)?$"
    )
    private val PORT_RANGE_RE = Regex("^[0-9]{1,5}(-[0-9]{1,5})?$")
    private val NUMBER_RE = Regex("^[0-9]{1,3}$")
    private val WORDLIST_RE = Regex("^[A-Za-z0-9_./-]+$")
    private val ENUM_DIR_RE = Regex("^(dir|dns|vhost)$")
    // theHarvester data sources accepted by -b (strict allowlist, no shell chars).
    private val HARVESTER_SOURCE_RE = Regex("^(crtsh|bing|google|duckduckgo|certspotter|otx|virustotal)$")
    // Nuclei severity filter: comma-separated subset of the fixed set.
    private val NUCLEI_SEVERITY_RE = Regex("^(info|low|medium|high|critical)(,(info|low|medium|high|critical))*$")
    // Metasploit: ONLY auxiliary/scanner modules (recon/verify, no exploitation).
    // Format enforced: auxiliary/scanner/<group>/<name> with [a-z0-9_] parts.
    private val MSF_MODULE_RE = Regex("^auxiliary/scanner/[a-z0-9_]+/[a-z0-9_]+$")
    // TShark statistics: only the fixed read-only report forms.
    private val TSHARK_STAT_RE = Regex("^(io,stat|conv,ip|conv,tcp|endpoints,ip)$")
    // Dig record types: passive public-DNS lookups only.
    private val DIG_RECORD_RE = Regex("^(A|AAAA|MX|NS|TXT|SOA|CNAME|PTR)$")
    // Hydra audit services: fixed protocol list, nothing else.
    private val HYDRA_SERVICE_RE = Regex("^(ssh|ftp|http-get|http-post|smb)$")
    // Hydra audit shortcut: null/same/reverse login probes.
    private val HYDRA_SHORTCUT_RE = Regex("^nsr$")
    // HTTP Repeater (curl): fixed method set — no TRACE/CONNECT, no custom verbs.
    private val HTTP_METHOD_RE = Regex("^(GET|HEAD|OPTIONS|POST|PUT|PATCH|DELETE)$")
    // HTTP Repeater content type: symbolic names mapped by composeCurl to real headers.
    private val HTTP_CONTENT_TYPE_RE = Regex("^(json|form|text|xml)$")
    // Request body: bounded JSON/form-safe character class. Shell metacharacters
    // (;, |, $, backtick, backslash, quotes) and newlines are impossible.
    private val HTTP_BODY_RE = Regex("^[A-Za-z0-9._~%+=&?/:,{}\"@()\\[\\] -]{1,1024}$")

    fun evaluate(tool: ToolSpec, selections: Map<String, String>): Check {
        // 1. Every provided flag must be known to this tool.
        for (key in selections.keys) {
            if (tool.args.none { argKey(it) == key }) {
                return Check(false, emptyList(), "Unknown argument '$key' for ${tool.id}.")
            }
        }
        // 2. Required args present.
        for (arg in tool.args) {
            val key = argKey(arg)
            val provided = selections[key]
            if (arg.required && (provided.isNullOrBlank()) && arg.default == null) {
                return Check(false, emptyList(), "Missing required argument '${arg.description}'.")
            }
        }
        // 3. Validate each value by type; build argv in spec order.
        val argv = mutableListOf<String>()
        for (arg in tool.args) {
            val key = argKey(arg)
            val raw = selections[key]?.trim().takeUnless { it.isNullOrBlank() } ?: arg.default ?: continue
            val valid = when (arg.type) {
                ArgType.HOST -> validateHost(raw)
                ArgType.URL -> validateUrl(raw)
                ArgType.DOMAIN -> validateDomain(raw)
                ArgType.PORT_RANGE -> validatePortRange(raw)
                ArgType.NUMBER -> validateNumber(raw, arg.name)
                ArgType.ENUM -> validateEnum(raw, arg)
                ArgType.PATH -> validateWordlist(raw)
                ArgType.WORDLIST -> validateWordlist(raw)
                ArgType.BODY -> HTTP_BODY_RE.matches(raw)
            }
            if (!valid) {
                return Check(false, emptyList(), "Invalid value for '${arg.name}': '$raw'.")
            }
            // Flagless positional args (empty flag string) contribute only the value.
            // Boolean switch flags (e.g. -sT, --batch) use the flag itself as their
            // value: emit the switch once, not two duplicate tokens.
            if (arg.flag.isNotEmpty()) {
                argv.add(arg.flag)
                if (raw.isNotEmpty() && raw != arg.flag) argv.add(raw)
            } else if (raw.isNotEmpty()) {
                argv.add(raw)
            }
        }
        return Check(true, argv.toList(), null)
    }

    private fun argKey(arg: com.kaligpt.fullpro.data.tools.ToolArgSpec): String =
        if (arg.flag.isNotEmpty()) arg.flag else "positional:${arg.name}"

    private fun validateHost(v: String): Boolean {
        if (!HOST_RE.matches(v) || v.contains("..") || v.startsWith(".")) return false
        val port = v.substringAfterLast(':', "").ifBlank { return true }.toIntOrNull() ?: return false
        return port in 1..65535
    }

    private fun validateUrl(v: String): Boolean =
        URL_RE.matches(v) && !v.contains("..") && !v.split("/").any { it == ".." }

    private fun validateDomain(v: String): Boolean =
        DOMAIN_RE.matches(v) && !v.contains("..")

    private fun validatePortRange(v: String): Boolean {
        if (!PORT_RANGE_RE.matches(v)) return false
        return v.split("-").all { (it.toIntOrNull() ?: 0) in 1..65535 }
    }

    private fun validateNumber(v: String, name: String): Boolean {
        if (!NUMBER_RE.matches(v)) return false
        val n = v.toIntOrNull() ?: return false
        return when {
            name.contains("timing", ignoreCase = true) -> n in 1..5
            name.contains("aggression", ignoreCase = true) -> n in 1..3
            name.contains("tuning", ignoreCase = true) -> n in 1..9
            name.contains("level", ignoreCase = true) || name.contains("risk", ignoreCase = true) -> n in 1..3
            name.contains("timeout", ignoreCase = true) -> n in 1..60
            name.contains("max time", ignoreCase = true) -> n in 1..60
            else -> n in 1..100
        }
    }

    private fun validateEnum(v: String, arg: com.kaligpt.fullpro.data.tools.ToolArgSpec): Boolean = when {
        arg.name.equals("mode", ignoreCase = true) -> ENUM_DIR_RE.matches(v)
        arg.name.equals("source", ignoreCase = true) -> HARVESTER_SOURCE_RE.matches(v)
        arg.name.equals("module", ignoreCase = true) -> MSF_MODULE_RE.matches(v)
        arg.name.equals("severity", ignoreCase = true) -> NUCLEI_SEVERITY_RE.matches(v)
        arg.name.equals("statistics", ignoreCase = true) -> TSHARK_STAT_RE.matches(v)
        arg.name.equals("record type", ignoreCase = true) -> DIG_RECORD_RE.matches(v)
        arg.name.equals("service", ignoreCase = true) -> HYDRA_SERVICE_RE.matches(v)
        arg.name.equals("audit shortcut", ignoreCase = true) -> HYDRA_SHORTCUT_RE.matches(v)
        arg.name.equals("method", ignoreCase = true) -> HTTP_METHOD_RE.matches(v)
        arg.name.equals("content type", ignoreCase = true) -> HTTP_CONTENT_TYPE_RE.matches(v)
        v.startsWith("--") || v.startsWith("-") -> v matches Regex("^[-A-Za-z0-9=._]+$")
        else -> false
    }

    private fun validateWordlist(v: String): Boolean =
        WORDLIST_RE.matches(v) && !v.contains("..") && !v.startsWith("/")
}
