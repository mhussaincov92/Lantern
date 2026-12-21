package com.localchat.app

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class BackupCryptoTest {
    @Test
    fun roundTripsLargePayloadAndUsesFreshSaltAndNonce() {
        val plaintext = ByteArray(96 * 1024 + 19) { (it % 239).toByte() }
        val firstPassword = "a sufficiently long backup password".toCharArray()
        val first = ByteArrayOutputStream()
        BackupCrypto.encrypt(ByteArrayInputStream(plaintext), first, firstPassword)

        assertTrue(firstPassword.all { it == '\u0000' })
        val firstEnvelope = first.toByteArray()
        assertTrue(firstEnvelope.size > plaintext.size)

        val restored = ByteArrayOutputStream()
        val restorePassword = "a sufficiently long backup password".toCharArray()
        BackupCrypto.decrypt(ByteArrayInputStream(firstEnvelope), restored, restorePassword)
        assertTrue(restorePassword.all { it == '\u0000' })
        assertArrayEquals(plaintext, restored.toByteArray())

        val second = ByteArrayOutputStream()
        BackupCrypto.encrypt(
            ByteArrayInputStream(plaintext),
            second,
            "a sufficiently long backup password".toCharArray()
        )
        assertFalse(firstEnvelope.copyOfRange(16, 44).contentEquals(second.toByteArray().copyOfRange(16, 44)))
    }

    @Test
    fun rejectsWrongPasswordAndModifiedCiphertext() {
        val encrypted = ByteArrayOutputStream()
        BackupCrypto.encrypt(
            ByteArrayInputStream("private Lantern data".toByteArray()),
            encrypted,
            "correct horse battery staple".toCharArray()
        )
        val envelope = encrypted.toByteArray()

        val wrongPasswordFailure = runCatching {
            BackupCrypto.decrypt(
                ByteArrayInputStream(envelope),
                ByteArrayOutputStream(),
                "incorrect horse battery staple".toCharArray()
            )
        }.exceptionOrNull()
        assertTrue(wrongPasswordFailure is SecurityException)

        val modified = envelope.copyOf()
        modified[modified.lastIndex - 3] = (modified[modified.lastIndex - 3].toInt() xor 0x40).toByte()
        val tamperFailure = runCatching {
            BackupCrypto.decrypt(
                ByteArrayInputStream(modified),
                ByteArrayOutputStream(),
                "correct horse battery staple".toCharArray()
            )
        }.exceptionOrNull()
        assertTrue(tamperFailure is SecurityException)
    }

    @Test
    fun rejectsInvalidMagicVersionAndUnboundedKdfWorkBeforeDecrypting() {
        val encrypted = ByteArrayOutputStream()
        BackupCrypto.encrypt(
            ByteArrayInputStream(byteArrayOf(1, 2, 3)),
            encrypted,
            "correct horse battery staple".toCharArray()
        )
        val original = encrypted.toByteArray()

        val badMagic = original.copyOf().also { it[0] = 0 }
        assertTrue(runCatching {
            BackupCrypto.decrypt(ByteArrayInputStream(badMagic), ByteArrayOutputStream(), "correct horse battery staple".toCharArray())
        }.exceptionOrNull() is IllegalArgumentException)

        val badVersion = original.copyOf()
        ByteBuffer.wrap(badVersion, 8, 4).order(ByteOrder.BIG_ENDIAN).putInt(99)
        assertTrue(runCatching {
            BackupCrypto.decrypt(ByteArrayInputStream(badVersion), ByteArrayOutputStream(), "correct horse battery staple".toCharArray())
        }.exceptionOrNull() is IllegalArgumentException)

        val excessiveWork = original.copyOf()
        ByteBuffer.wrap(excessiveWork, 12, 4).order(ByteOrder.BIG_ENDIAN).putInt(Int.MAX_VALUE)
        assertTrue(runCatching {
            BackupCrypto.decrypt(ByteArrayInputStream(excessiveWork), ByteArrayOutputStream(), "correct horse battery staple".toCharArray())
        }.exceptionOrNull() is IllegalArgumentException)
    }

    @Test
    fun rejectsShortPasswordsAndClearsTheirBuffers() {
        val shortPassword = "too short".toCharArray()
        val failure = runCatching {
            BackupCrypto.encrypt(ByteArrayInputStream(byteArrayOf(1)), ByteArrayOutputStream(), shortPassword)
        }.exceptionOrNull()

        assertTrue(failure is IllegalArgumentException)
        assertTrue(shortPassword.all { it == '\u0000' })
    }

    @Test
    fun rejectsTruncatedEnvelope() {
        val failure = runCatching {
            BackupCrypto.decrypt(
                ByteArrayInputStream(byteArrayOf(1, 2, 3)),
                ByteArrayOutputStream(),
                "correct horse battery staple".toCharArray()
            )
        }.exceptionOrNull()

        assertTrue(failure is java.io.EOFException)
    }


}
