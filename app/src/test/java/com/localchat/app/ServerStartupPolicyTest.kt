package com.localchat.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerStartupPolicyTest {
    @Test
    fun freshInstallHasNoConfiguredServerAndNeverAutoConnects() {
        val initial = ServerStartupPolicy.initialServerUrl(
            storedUrl = null,
            explicitlyConfigured = false,
            savedServerUrls = emptyList()
        )
        assertEquals("", initial)
        assertFalse(ServerStartupPolicy.shouldAutoConnect(initial))
    }

    @Test
    fun unconfiguredLegacyDefaultIsIgnoredAndRemoved() {
        val initial = ServerStartupPolicy.initialServerUrl(
            storedUrl = "http://192.168.1.1:11434/",
            explicitlyConfigured = false,
            savedServerUrls = emptyList()
        )
        assertEquals("", initial)
        assertFalse(ServerStartupPolicy.shouldAutoConnect(initial))
        assertTrue(ServerStartupPolicy.shouldClearPersistedUrl(
            storedUrl = "http://192.168.1.1:11434",
            explicitlyConfigured = false,
            savedServerUrls = emptyList()
        ))
    }

    @Test
    fun explicitlyConfiguredLegacyAddressIsPreserved() {
        assertEquals(
            ServerStartupPolicy.LEGACY_DEFAULT_SERVER_URL,
            ServerStartupPolicy.initialServerUrl(
                storedUrl = ServerStartupPolicy.LEGACY_DEFAULT_SERVER_URL,
                explicitlyConfigured = true,
                savedServerUrls = emptyList()
            )
        )
    }

    @Test
    fun previouslySavedLegacyAddressRemainsAvailable() {
        assertEquals(
            ServerStartupPolicy.LEGACY_DEFAULT_SERVER_URL,
            ServerStartupPolicy.initialServerUrl(
                storedUrl = ServerStartupPolicy.LEGACY_DEFAULT_SERVER_URL,
                explicitlyConfigured = false,
                savedServerUrls = listOf("http://192.168.1.1:11434/")
            )
        )
    }

    @Test
    fun userConfiguredNonDefaultEndpointSurvivesLegacyMigration() {
        val configured = "http://192.168.0.236:11434"
        assertEquals(
            configured,
            ServerStartupPolicy.initialServerUrl(configured, false, emptyList())
        )
        assertTrue(ServerStartupPolicy.shouldAutoConnect(configured))
        assertFalse(ServerStartupPolicy.shouldClearPersistedUrl(configured, false, emptyList()))
    }

    @Test
    fun invalidStoredAddressIsClearedInsteadOfAttempted() {
        assertEquals("", ServerStartupPolicy.initialServerUrl("file:///tmp/model", true, emptyList()))
        assertTrue(ServerStartupPolicy.shouldClearPersistedUrl("file:///tmp/model", true, emptyList()))
    }

    @Test
    fun publicCleartextServerIsNotUsedAtStartupButHttpsIsAllowed() {
        val publicHttp = "http://example.com:11434"
        assertEquals("", ServerStartupPolicy.initialServerUrl(publicHttp, true, emptyList()))
        assertFalse(ServerStartupPolicy.shouldAutoConnect(publicHttp))
        assertTrue(ServerStartupPolicy.shouldClearPersistedUrl(publicHttp, true, emptyList()))

        val publicHttps = "https://example.com:11434"
        assertEquals(publicHttps, ServerStartupPolicy.initialServerUrl(publicHttps, false, emptyList()))
        assertTrue(ServerStartupPolicy.shouldAutoConnect(publicHttps))
    }
}
