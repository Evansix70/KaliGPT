package com.kaligpt.fullpro.util

import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertEquals
import org.junit.Test

class LabScopeTest {

    private fun lab(vararg targets: String) = LabConfig(
        id = "lab-1",
        name = "Home Lab",
        targets = targets.toList(),
        authorizationNote = "I own this network",
        userConfirmedAuthorization = true
    )

    @Test
    fun exactHostMatchAllowed() {
        val check = LabScope.check(lab("10.10.10.5"), "10.10.10.5")
        assertTrue(check is LabScope.Check.Allowed)
    }

    @Test
    fun outsideHostBlocked() {
        val check = LabScope.check(lab("10.10.10.5"), "192.168.1.1")
        assertTrue(check is LabScope.Check.Blocked)
        assertTrue((check as LabScope.Check.Blocked).reason.contains("outside lab"))
    }

    @Test
    fun cidrMatchAllowed() {
        val check = LabScope.check(lab("10.10.10.0/24"), "10.10.10.77")
        assertTrue(check is LabScope.Check.Allowed)
    }

    @Test
    fun hostOutsideCidrBlocked() {
        val check = LabScope.check(lab("10.10.10.0/24"), "10.10.20.77")
        assertTrue(check is LabScope.Check.Blocked)
    }

    @Test
    fun urlIsReducedToHost() {
        val check = LabScope.check(lab("lab.local"), "https://lab.local/app/page?id=1")
        assertTrue(check is LabScope.Check.Allowed)
    }

    @Test
    fun subdomainOfLabDomainAllowed() {
        val check = LabScope.check(lab("lab.local"), "www.lab.local")
        assertTrue(check is LabScope.Check.Allowed)
    }

    @Test
    fun unrelatedDomainBlocked() {
        val check = LabScope.check(lab("lab.local"), "evil.local")
        assertTrue(check is LabScope.Check.Blocked)
    }

    @Test
    fun unconfirmedLabIsAlwaysBlocked() {
        val unconfirmed = lab("10.10.10.5").copy(userConfirmedAuthorization = false)
        val check = LabScope.check(unconfirmed, "10.10.10.5")
        assertTrue(check is LabScope.Check.Blocked)
        assertTrue((check as LabScope.Check.Blocked).reason.contains("No active authorized lab"))
    }

    @Test
    fun emptyTargetsBlocked() {
        val empty = lab().copy(targets = emptyList())
        val check = LabScope.check(empty, "10.10.10.5")
        assertTrue(check is LabScope.Check.Blocked)
    }

    @Test
    fun hostPortFormIsReducedToHost() {
        val check = LabScope.check(lab("10.10.10.5"), "10.10.10.5:8443")
        assertTrue(check is LabScope.Check.Allowed)
    }

    @Test
    fun extractHostHandlesForms() {
        assertEquals("lab.local", LabScope.extractHost("https://lab.local/a"))
        assertEquals("10.10.10.5", LabScope.extractHost("10.10.10.5:443"))
        assertEquals("x.local", LabScope.extractHost("x.local"))
    }
}
