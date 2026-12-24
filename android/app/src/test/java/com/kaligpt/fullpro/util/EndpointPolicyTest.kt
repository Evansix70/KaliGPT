package com.kaligpt.fullpro.util

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EndpointPolicyTest {

    @Test
    fun allowsHttpsRemoteBackends() {
        val result = EndpointPolicy.validate("https://my-app.onrender.com/")
        assertTrue(result.isSuccess)
        assertEquals("https://my-app.onrender.com/", result.getOrThrow())
    }

    @Test
    fun allowsCleartextOnlyForLocalDevelopmentHosts() {
        for (url in listOf("http://10.0.2.2:8000", "http://127.0.0.1:8000", "http://localhost:8000", "10.0.2.2:8000")) {
            assertTrue("Expected allowed for $url", EndpointPolicy.validate(url).isSuccess)
        }
    }

    @Test
    fun blocksCleartextHttpForRemoteHosts() {
        val result = EndpointPolicy.validate("http://my-app.onrender.com")
        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("HTTPS"))
    }

    @Test
    fun blocksCredentialsAndQueryInUrl() {
        assertTrue(EndpointPolicy.validate("https://user:pass@example.com").isFailure)
        assertTrue(EndpointPolicy.validate("https://example.com?token=abc").isFailure)
        assertTrue(EndpointPolicy.validate("https://example.com#frag").isFailure)
    }

    @Test
    fun defaultsMissingSchemeToHttpsForRemoteHosts() {
        val result = EndpointPolicy.validate("my-app.onrender.com")
        assertTrue(result.isSuccess)
        assertEquals("https://my-app.onrender.com/", result.getOrThrow())
    }
}
