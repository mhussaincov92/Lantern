package com.localchat.app

import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Protects saved inference-server credentials with an Android Keystore AES key.
 *
 * Legacy plaintext values are read once and re-encrypted on the next read.
 * The ciphertext is safe to store in app-private SharedPreferences, but it is
 * deliberately useless on another installation/device because the Keystore
 * key is not exported or included in Android backup.
 */
internal object CredentialVault {
    private const val TAG = "LanternCredentialVault"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val ALIAS = "com.localchat.app.credentials.v1"
    private const val PREFIX = "LANTERN-CREDENTIAL-V1:"
    private const val VERSION = 1
    private const val IV_BYTES = 12
    private const val TAG_BITS = 128
    private const val KEY_BITS = 256
    private val aad = "com.localchat.app|credential-storage|v1".toByteArray(Charsets.UTF_8)

    fun isEncrypted(value: String): Boolean = value.startsWith(PREFIX)

    fun encrypt(value: String): String {
        if (value.isEmpty()) return ""
        // Callers pass runtime plaintext. Do not treat a user-supplied key
        // that happens to begin with our storage prefix as pre-encrypted.
        return encryptWithKey(value, keystoreKey())
    }

    fun decrypt(value: String): String {
        if (value.isEmpty() || !isEncrypted(value)) return value
        return decryptWithKey(value, keystoreKey())
    }

    fun decryptForRuntime(value: String, description: String): String {
        return try {
            decrypt(value)
        } catch (error: Exception) {
            // A missing/reset Keystore key must not crash the chat UI or cause
            // ciphertext to be sent as an API key. The user can re-enter it.
            Log.e(TAG, "Could not unlock $description; clearing that credential", error)
            ""
        }
    }

    /**
     * Reads a credential and transparently migrates a legacy plaintext value.
     * If an existing encrypted value can no longer be authenticated, it is
     * cleared instead of being sent or causing the whole app to crash.
     */
    fun readPreference(preferences: SharedPreferences, name: String): String {
        val stored = preferences.getString(name, "").orEmpty()
        if (stored.isEmpty()) return ""
        if (isEncrypted(stored)) {
            return try {
                decrypt(stored)
            } catch (error: Exception) {
                Log.e(TAG, "Could not unlock active server credential; clearing it", error)
                check(preferences.edit().remove(name).commit()) {
                    "Lantern could not clear an unreadable saved API key."
                }
                ""
            }
        }

        val encrypted = encrypt(stored)
        check(preferences.edit().putString(name, encrypted).commit()) {
            "Lantern could not secure the saved API key. Re-enter it after restarting the app."
        }
        Log.i(TAG, "Migrated a legacy credential preference to Android Keystore storage")
        return stored
    }

    internal fun encryptWithKey(value: String, key: SecretKey): String {
        if (value.isEmpty()) return ""
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        // Let the Android Keystore/JCA provider generate the GCM nonce. The
        // Keystore key has randomized encryption required, so callers must
        // never supply or reuse an IV themselves.
        cipher.init(Cipher.ENCRYPT_MODE, key)
        cipher.updateAAD(aad)
        val iv = cipher.iv ?: throw SecurityException("Credential cipher did not provide a GCM nonce")
        require(iv.size == IV_BYTES) { "Credential cipher returned an invalid GCM nonce" }
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        val envelope = ByteBuffer.allocate(1 + iv.size + encrypted.size)
            .order(ByteOrder.BIG_ENDIAN)
            .put(VERSION.toByte())
            .put(iv)
            .put(encrypted)
            .array()
        return PREFIX + Base64.getUrlEncoder().withoutPadding().encodeToString(envelope)
    }

    internal fun decryptWithKey(value: String, key: SecretKey): String {
        require(isEncrypted(value)) { "Credential is not in the encrypted format" }
        val encoded = value.removePrefix(PREFIX)
        val envelope = try {
            Base64.getUrlDecoder().decode(encoded)
        } catch (error: IllegalArgumentException) {
            throw SecurityException("Stored Lantern credential is malformed", error)
        }
        require(envelope.size >= 1 + IV_BYTES + 16) {
            "Stored Lantern credential is truncated"
        }
        val buffer = ByteBuffer.wrap(envelope).order(ByteOrder.BIG_ENDIAN)
        val version = buffer.get().toInt() and 0xff
        require(version == VERSION) { "Unsupported Lantern credential version: $version" }
        val iv = ByteArray(IV_BYTES).also { buffer.get(it) }
        val ciphertext = ByteArray(buffer.remaining()).also { buffer.get(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(TAG_BITS, iv))
        cipher.updateAAD(aad)
        return try {
            cipher.doFinal(ciphertext).toString(Charsets.UTF_8)
        } catch (error: Exception) {
            throw SecurityException("Lantern could not authenticate its stored API key", error)
        }
    }

    private fun keystoreKey(): SecretKey {
        val store = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        generator.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setKeySize(KEY_BITS)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .setUserAuthenticationRequired(false)
                .build()
        )
        return generator.generateKey()
    }
}
