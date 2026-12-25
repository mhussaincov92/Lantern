package com.localchat.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ServerUrlValidatorTest {
    @Test fun addsHttpSchemeToLanHost() {
        assertEquals("http://192.168.1.20:11434", ServerUrlValidator.normalize("192.168.1.20:11434/"))
    }

    @Test fun canonicalizesHttpsHostnameAndPreservesBasePath() {
        assertEquals("https://inference.example:8443/ollama", ServerUrlValidator.normalize("HTTPS://INFERENCE.EXAMPLE:8443/ollama/"))
    }

    @Test fun acceptsIpv6Literal() {
        assertEquals("http://[::1]:11434", ServerUrlValidator.normalize("http://[::1]:11434"))
    }

    @Test fun rejectsUnsupportedSchemes() {
        assertEquals("", ServerUrlValidator.normalize("ftp://inference.example"))
        assertEquals("", ServerUrlValidator.normalize("file:///tmp/model"))
    }

    @Test fun rejectsCredentialsAndAmbiguousUrlComponents() {
        assertEquals("", ServerUrlValidator.normalize("http://user:secret@192.168.1.20:11434"))
        assertEquals("", ServerUrlValidator.normalize("http://192.168.1.20:11434?next=https://evil.example"))
        assertEquals("", ServerUrlValidator.normalize("http://192.168.1.20:11434/#fragment"))
    }

    @Test fun rejectsInvalidPortsAndMissingHosts() {
        assertEquals("", ServerUrlValidator.normalize("http://inference.example:0"))
        assertEquals("", ServerUrlValidator.normalize("http://inference.example:65536"))
        assertEquals("", ServerUrlValidator.normalize("http:///missing-host"))
        assertEquals("", ServerUrlValidator.normalize("   "))
    }

    @Test fun acceptsBearerKeysOverHttps() {
        ServerUrlValidator.requireSafeBearerTransport("https://inference.example:8443", "secret")
    }

    @Test fun rejectsScopedIpv6AddressesUnsupportedByTheHttpClient() {
        listOf(
            "http://[fe80::1234%wlan0]:8080",
            "http://[fe80::1234%25wlan0]:8080"
        ).forEach { url ->
            assertEquals("", ServerUrlValidator.normalize(url))
            assertTrue(!ServerUrlValidator.isSafeConnectionTransport(url))
        }
    }

    @Test fun acceptsBearerKeysForPrivateLanAndLocalHosts() {
        listOf(
            "http://192.168.1.20:11434",
            "http://10.0.0.8:8080",
            "http://172.31.5.4:5000",
            "http://127.0.0.1:11434",
            "http://acer.local:8080",
            "http://[fd00::20]:8080"
        ).forEach { url -> ServerUrlValidator.requireSafeBearerTransport(url, "secret") }
    }

    @Test fun rejectsBearerKeysOverPublicCleartextHttp() {
        val failure = runCatching {
            ServerUrlValidator.requireSafeBearerTransport("http://inference.example:8080", "secret")
        }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }

    @Test fun blankKeysDoNotTriggerBearerSpecificRestriction() {
        ServerUrlValidator.requireSafeBearerTransport("http://inference.example:8080", "")
    }

    @Test fun blocksAllPublicHttpConnectionsEvenWithoutBearerAuthentication() {
        assertTrue(!ServerUrlValidator.isSafeConnectionTransport("http://inference.example:8080"))
        val failure = runCatching {
            ServerUrlValidator.requireSafeConnectionTransport("http://inference.example:8080")
        }.exceptionOrNull()
        assertTrue(failure is IllegalArgumentException)
    }

    @Test fun numericPrivatePrefixesInsidePublicHostnamesAreNotTreatedAsPrivate() {
        listOf(
            "192.168.1.5.attacker.example",
            "10.0.0.7.public.example",
            "127.0.0.1.attacker.test",
            "172.16.0.1.example.org"
        ).forEach { host ->
            assertTrue("$host must not be classified as local", !ServerUrlValidator.isPrivateOrLocalHost(host))
            assertTrue("$host must not be allowed over HTTP", !ServerUrlValidator.isSafeConnectionTransport("http://$host"))
        }
    }

    @Test fun allowsPrivateLanHttpConnectionsWithoutKeys() {
        assertTrue(ServerUrlValidator.isSafeConnectionTransport("http://192.168.1.20:11434"))
        ServerUrlValidator.requireSafeConnectionTransport("http://192.168.1.20:11434")
    }

    @Test fun requiresExplicitLocalSuffixForHostnames() {
        assertTrue(ServerUrlValidator.isPrivateOrLocalHost("acer.local"))
        assertTrue(ServerUrlValidator.isSafeConnectionTransport("http://acer.local:8080"))
        assertTrue(!ServerUrlValidator.isPrivateOrLocalHost("acer"))
        assertTrue(!ServerUrlValidator.isSafeConnectionTransport("http://acer:8080"))
    }

    @Test fun rejectsLegacyNumericIpv4AddressAliases() {
        listOf("2130706433", "0x7f000001", "134744072").forEach { host ->
            assertTrue("$host is not a local DNS hostname", !ServerUrlValidator.isPrivateOrLocalHost(host))
            assertTrue("$host must not be allowed over HTTP", !ServerUrlValidator.isSafeConnectionTransport("http://$host"))
        }
    }

    @Test fun rejectsOctalLookingIpv4Literals() {
        listOf("010.0.0.1", "001.2.3.4", "192.168.001.5").forEach { host ->
            assertTrue("$host is not canonical IPv4", !ServerUrlValidator.isPrivateOrLocalHost(host))
            assertTrue("$host must not be allowed over HTTP", !ServerUrlValidator.isSafeConnectionTransport("http://$host"))
        }
    }

    @Test fun acceptsHostnameWithoutExplicitPort() {
        assertTrue(ServerUrlValidator.normalize("inference.example").startsWith("http://"))
    }
}
