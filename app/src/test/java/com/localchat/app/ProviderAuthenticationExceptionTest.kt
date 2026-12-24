package com.localchat.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderAuthenticationExceptionTest {
    @Test
    fun reportsHttpStatusAndActionableAuthenticationContext() {
        val error = ProviderAuthenticationException(401, "Check the key configured for this server.")
        assertEquals(401, error.statusCode)
        assertTrue(error.message!!.contains("HTTP 401"))
        assertTrue(error.message!!.contains("rejected"))
        assertTrue(error.message!!.contains("Check the key"))
    }
}
