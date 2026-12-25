package com.localchat.app

import java.util.Base64
import javax.crypto.spec.SecretKeySpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class CredentialVaultTest {
    private fun testKey(byte: Byte = 7) = SecretKeySpec(ByteArray(32) { byte }, "AES")

    @Test
    fun encryptsAndDecryptsCredentialWithAuthenticatedEnvelope() {
        val key = testKey()
        val original = "lantern-kb-private-client-key"
        val encrypted = CredentialVault.encryptWithKey(original, key)

        assertTrue(CredentialVault.isEncrypted(encrypted))
        assertNotEquals(original, encrypted)
        assertEquals(original, CredentialVault.decryptWithKey(encrypted, key))
    }

    @Test
    fun createsFreshNonceForEachEncryption() {
        val first = CredentialVault.encryptWithKey("same secret", testKey())
        val second = CredentialVault.encryptWithKey("same secret", testKey())

        assertNotEquals(first, second)
    }

    @Test
    fun rejectsCiphertextTamperingAndWrongKeystoreKey() {
        val encrypted = CredentialVault.encryptWithKey("private secret", testKey())
        val payload = encrypted.removePrefix("LANTERN-CREDENTIAL-V1:")
        val bytes = Base64.getUrlDecoder().decode(payload)
        bytes[bytes.lastIndex - 1] = (bytes[bytes.lastIndex - 1].toInt() xor 0x20).toByte()
        val tampered = "LANTERN-CREDENTIAL-V1:" + Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)

        assertThrows(SecurityException::class.java) {
            CredentialVault.decryptWithKey(tampered, testKey())
        }
        assertThrows(SecurityException::class.java) {
            CredentialVault.decryptWithKey(encrypted, testKey(8))
        }
    }

    @Test
    fun rejectsUnknownVersionAndTruncatedEnvelope() {
        val encrypted = CredentialVault.encryptWithKey("secret", testKey())
        val bytes = Base64.getUrlDecoder().decode(encrypted.removePrefix("LANTERN-CREDENTIAL-V1:"))

        val unknown = bytes.copyOf().also { it[0] = 99 }
        val unknownEnvelope = "LANTERN-CREDENTIAL-V1:" + Base64.getUrlEncoder().withoutPadding().encodeToString(unknown)
        assertThrows(IllegalArgumentException::class.java) {
            CredentialVault.decryptWithKey(unknownEnvelope, testKey())
        }

        val truncated = "LANTERN-CREDENTIAL-V1:" + Base64.getUrlEncoder().withoutPadding().encodeToString(byteArrayOf(1, 2, 3))
        assertThrows(IllegalArgumentException::class.java) {
            CredentialVault.decryptWithKey(truncated, testKey())
        }
    }

    @Test
    fun legacyPlaintextIsRecognisedForMigrationAndEmptyValuesRemainEmpty() {
        assertFalse(CredentialVault.isEncrypted("old-plaintext-key"))
        assertEquals("old-plaintext-key", CredentialVault.decrypt("old-plaintext-key"))
        assertEquals("", CredentialVault.encrypt(""))
        assertEquals("", CredentialVault.decrypt(""))
    }
}
