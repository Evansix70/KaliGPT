package com.kaligpt.fullpro.util

import java.net.InetAddress
import java.net.Inet4Address
import java.net.UnknownHostException

/**
 * Authorized laboratory definition. Every tool execution must declare a lab,
 * and every target must fall inside the lab's declared scope.
 *
 * SECURITY: this is the authorization boundary of the whole toolkit.
 * A run is refused unless (a) a lab is active, (b) the user has confirmed
 * authorization for it, and (c) the target matches one of the lab's
 * host/domain/CIDR entries. Matching is exact or CIDR-based — no wildcards,
 * no "similar host" heuristics.
 */
data class LabConfig(
    val id: String,
    val name: String,
    val targets: List<String>,          // hosts, domains, https URLs, CIDRs
    val authorizationNote: String,       // free text: why this lab is authorized
    val userConfirmedAuthorization: Boolean
) {
    fun isValid(): Boolean =
        id.isNotBlank() && targets.isNotEmpty() && userConfirmedAuthorization
}

object LabScope {

    sealed class Check {
        data class Allowed(val matchedTarget: String) : Check()
        data class Blocked(val reason: String) : Check()
    }

    /**
     * Verify that [target] (host, domain, or URL) falls inside [lab] scope.
     * URLs are reduced to their hostnames first.
     */
    fun check(lab: LabConfig, target: String): Check {
        if (!lab.isValid()) {
            return Check.Blocked("No active authorized lab. Configure and confirm a lab first.")
        }
        val host = extractHost(target)
            ?: return Check.Blocked("Cannot determine target host from '$target'.")
        for (entry in lab.targets) {
            when {
                isCidr(entry) -> {
                    if (hostInCidr(host, entry)) return Check.Allowed(entry)
                }
                entry.equals(host, ignoreCase = true) -> return Check.Allowed(entry)
                // A lab entry that is a bare domain also covers the www-style
                // host ONLY when the host is exactly "domain" or ends with ".domain".
                isDomain(entry) && hostEndsWithDomain(host, entry) -> return Check.Allowed(entry)
            }
        }
        return Check.Blocked(
            "Target '$host' is outside lab '${lab.name}' scope. Add it to the lab targets or pick another lab."
        )
    }

    fun extractHost(target: String): String? {
        val t = target.trim()
        if (t.isEmpty()) return null
        // URL form
        if (t.startsWith("http://") || t.startsWith("https://")) {
            return t.substringAfter("://").substringBefore('/').substringBefore(':').lowercase()
        }
        // host:port form
        if (Regex("^[^/]+:[0-9]{1,5}$").matches(t)) {
            return t.substringBefore(':').lowercase()
        }
        // bare host/domain
        return t.substringBefore('/').lowercase().takeIf { it.isNotBlank() }
    }

    private fun isCidr(entry: String): Boolean = entry.contains('/')

    private fun isDomain(entry: String): Boolean =
        Regex("^(?!-)[A-Za-z0-9-]{1,63}(\\.[A-Za-z0-9-]{1,63})+$").matches(entry)

    private fun hostEndsWithDomain(host: String, domain: String): Boolean {
        val d = domain.lowercase()
        return host == d || host.endsWith(".$d")
    }

    private fun hostInCidr(host: String, cidr: String): Boolean {
        return try {
            val parts = cidr.split('/')
            val network = InetAddress.getByName(parts[0]) as? Inet4Address ?: return false
            val prefix = parts.getOrNull(1)?.toIntOrNull() ?: return false
            if (prefix !in 0..32) return false
            val addr = InetAddress.getByName(host) as? Inet4Address ?: return false
            val mask = if (prefix == 0) 0L else (-1L shl (32 - prefix)) and 0xFFFFFFFFL
            val netValue = ipToLong(network)
            val addrValue = ipToLong(addr)
            (netValue and mask) == (addrValue and mask)
        } catch (_: UnknownHostException) {
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun ipToLong(addr: Inet4Address): Long {
        val b = addr.address
        return ((b[0].toLong() and 0xFF) shl 24) or
            ((b[1].toLong() and 0xFF) shl 16) or
            ((b[2].toLong() and 0xFF) shl 8) or
            (b[3].toLong() and 0xFF)
    }
}
