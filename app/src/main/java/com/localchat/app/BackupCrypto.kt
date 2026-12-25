package com.localchat.app

import java.io.DataInputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.GeneralSecurityException
import java.security.SecureRandom
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * Versioned authenticated-encryption envelope for full Lantern backups.
 *
 * The plaintext stream is expected to be a ZIP archive. Decryption writes
 * provisional plaintext before GCM authentication completes; callers MUST
 * direct it to a private staging file and discard that file unless this
 * function returns successfully. Never parse or install the output earlier.
 *
 * Both methods consume and clear the supplied password char array. They do
 * not close caller-owned streams.
 */
internal object BackupCrypto {
    private val MAGIC = byteArrayOf(0x4c, 0x41, 0x4e, 0x54, 0x45, 0x52, 0x4e, 0x42) // LANTERNB
    private const val FORMAT_VERSION = 1
    private const val SALT_BYTES = 16
    private const val NONCE_BYTES = 12
    private const val TAG_BITS = 128
    private const val KEY_BITS = 256
    private const val BUFFER_BYTES = 32 * 1024

    // Version 1 deliberately fixes a minimum and caps attacker-controlled work.
    private const val MIN_ITERATIONS = 600_000
    private const val DEFAULT_ITERATIONS = 600_000
    private const val MAX_ITERATIONS = 1_200_000
    private const val MIN_PASSWORD_CHARS = 12

    private val random = SecureRandom()

    /**
     * Writes: magic | version | PBKDF2 iterations | salt | nonce | AES-GCM ciphertext+tag.
     * The complete header is authenticated as GCM additional authenticated data.
     */
    @Throws(Exception::class)
    fun encrypt(
        plaintext: InputStream,
        encryptedOutput: OutputStream,
        password: CharArray
    ) {
        try {
            require(password.size >= MIN_PASSWORD_CHARS) {
                "Backup password must contain at least $MIN_PASSWORD_CHARS characters"
            }
            val salt = ByteArray(SALT_BYTES).also(random::nextBytes)
            val nonce = ByteArray(NONCE_BYTES).also(random::nextBytes)
            val header = ByteBuffer.allocate(HEADER_BYTES).order(ByteOrder.BIG_ENDIAN)
                .put(MAGIC)
                .putInt(FORMAT_VERSION)
                .putInt(DEFAULT_ITERATIONS)
                .put(salt)
                .put(nonce)
                .array()

            val cipher = newCipher(Cipher.ENCRYPT_MODE, password, salt, nonce, DEFAULT_ITERATIONS)
            cipher.updateAAD(header)
            encryptedOutput.write(header)

            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val count = plaintext.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                val encrypted = cipher.update(buffer, 0, count)
                if (encrypted != null && encrypted.isNotEmpty()) encryptedOutput.write(encrypted)
            }
            val finalBytes = cipher.doFinal()
            if (finalBytes.isNotEmpty()) encryptedOutput.write(finalBytes)
            encryptedOutput.flush()
        } finally {
            password.fill('\u0000')
        }
    }

    /**
     * Authenticates and decrypts an envelope. The caller must discard any
     * output written if an exception is thrown; GCM authenticity is only
     * established when the final tag has been checked.
     */
    @Throws(Exception::class)
    fun decrypt(
        encryptedInput: InputStream,
        provisionalPlaintext: OutputStream,
        password: CharArray
    ) {
        require(password.size >= MIN_PASSWORD_CHARS) {
            password.fill('\u0000')
            "Backup password must contain at least $MIN_PASSWORD_CHARS characters"
        }
        try {
            val header = ByteArray(HEADER_BYTES)
            DataInputStream(encryptedInput).readFully(header)

            val parsed = ByteBuffer.wrap(header).order(ByteOrder.BIG_ENDIAN)
            val magic = ByteArray(MAGIC.size).also { parsed.get(it) }
            if (!magic.contentEquals(MAGIC)) {
                throw IllegalArgumentException("This is not a Lantern encrypted backup")
            }
            val version = parsed.int
            if (version != FORMAT_VERSION) {
                throw IllegalArgumentException("Unsupported Lantern backup format version: $version")
            }
            val iterations = parsed.int
            if (iterations !in MIN_ITERATIONS..MAX_ITERATIONS) {
                throw IllegalArgumentException("Lantern backup uses an unsupported key-derivation work factor")
            }
            val salt = ByteArray(SALT_BYTES).also { parsed.get(it) }
            val nonce = ByteArray(NONCE_BYTES).also { parsed.get(it) }

            val cipher = newCipher(Cipher.DECRYPT_MODE, password, salt, nonce, iterations)
            cipher.updateAAD(header)
            val buffer = ByteArray(BUFFER_BYTES)
            while (true) {
                val count = encryptedInput.read(buffer)
                if (count < 0) break
                if (count == 0) continue
                val decrypted = cipher.update(buffer, 0, count)
                if (decrypted != null && decrypted.isNotEmpty()) provisionalPlaintext.write(decrypted)
            }

            try {
                val finalBytes = cipher.doFinal()
                if (finalBytes.isNotEmpty()) provisionalPlaintext.write(finalBytes)
            } catch (error: AEADBadTagException) {
                throw SecurityException(
                    "Backup password is incorrect or the backup has been modified",
                    error
                )
            }
            provisionalPlaintext.flush()
        } finally {
            password.fill('\u0000')
        }
    }

    private fun newCipher(
        mode: Int,
        password: CharArray,
        salt: ByteArray,
        nonce: ByteArray,
        iterations: Int
    ): Cipher {
        val keySpec = PBEKeySpec(password, salt, iterations, KEY_BITS)
        val keyBytes = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
                .generateSecret(keySpec)
                .encoded
        } finally {
            keySpec.clearPassword()
        }
        return try {
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(keyBytes, "AES"), GCMParameterSpec(TAG_BITS, nonce))
            }
        } finally {
            keyBytes.fill(0)
        }
    }

    private const val HEADER_BYTES =
        8 + // magic
            4 + // format version
            4 + // PBKDF2 iterations
            SALT_BYTES +
            NONCE_BYTES
}
