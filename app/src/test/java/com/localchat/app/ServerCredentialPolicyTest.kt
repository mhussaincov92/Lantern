package com.localchat.app

import org.junit.Assert.assertEquals
import org.junit.Test

class ServerCredentialPolicyTest {
    @Test
    fun reusesActiveKeyOnlyForSameNormalizedEndpoint() {
        assertEquals(
            "active-secret",
            ServerCredentialPolicy.resolve(
                targetUrl = "http://192.168.1.20:11434/",
                activeUrl = "http://192.168.1.20:11434",
                activeKey = "active-secret",
                savedProfiles = emptyList()
            )
        )
    }

    @Test
    fun usesCredentialFromExactSavedServerProfile() {
        assertEquals(
            "saved-secret",
            ServerCredentialPolicy.resolve(
                targetUrl = "http://192.168.1.30:8080",
                activeUrl = "http://192.168.1.20:11434",
                activeKey = "active-secret",
                savedProfiles = listOf(
                    "http://192.168.1.30:8080/" to "saved-secret"
                )
            )
        )
    }

    @Test
    fun doesNotReuseActiveKeyForNewlyDiscoveredHostOnSamePort() {
        assertEquals(
            "",
            ServerCredentialPolicy.resolve(
                targetUrl = "http://192.168.1.30:11434",
                activeUrl = "http://192.168.1.20:11434",
                activeKey = "active-secret",
                savedProfiles = emptyList()
            )
        )
    }

    @Test
    fun doesNotReuseCredentialForDifferentSchemeOrPort() {
        assertEquals(
            "",
            ServerCredentialPolicy.resolve(
                targetUrl = "https://192.168.1.20:11434",
                activeUrl = "http://192.168.1.20:11434",
                activeKey = "active-secret",
                savedProfiles = emptyList()
            )
        )
        assertEquals(
            "",
            ServerCredentialPolicy.resolve(
                targetUrl = "http://192.168.1.20:8080",
                activeUrl = "http://192.168.1.20:11434",
                activeKey = "active-secret",
                savedProfiles = emptyList()
            )
        )
    }

    @Test
    fun exactSavedProfileCanSupplyKeyEvenWhenActiveKeyIsBlank() {
        assertEquals(
            "saved-secret",
            ServerCredentialPolicy.resolve(
                targetUrl = "http://acer.local:8080",
                activeUrl = "http://192.168.1.20:11434",
                activeKey = "",
                savedProfiles = listOf("http://acer.local:8080" to "saved-secret")
            )
        )
    }

    @Test
    fun invalidTargetNeverReceivesCredential() {
        assertEquals(
            "",
            ServerCredentialPolicy.resolve(
                targetUrl = "not a valid url",
                activeUrl = "not a valid url",
                activeKey = "active-secret",
                savedProfiles = listOf("not a valid url" to "saved-secret")
            )
        )
    }
}
