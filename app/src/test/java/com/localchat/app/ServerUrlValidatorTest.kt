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

    @Test fun acceptsHostnameWithoutExplicitPort() {
        assertTrue(ServerUrlValidator.normalize("inference.example").startsWith("http://"))
    }
}
