package com.example.novaai.core

import android.content.Context
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores the Gemini API key encrypted with an Android Keystore AES-GCM key on
 * Android 6.0+. Existing plaintext values are migrated the first time they are read.
 *
 * Android 5.x has no supported AES-GCM AndroidKeyStore path in this implementation,
 * so it retains the legacy preference storage on those older devices.
 */
object GeminiKeyStore {
    private const val PREFS = "nova"
    private const val LEGACY_KEY = "gemini_key"
    private const val ENCRYPTED_KEY = "gemini_key_encrypted"
    private const val KEY_ALIAS = "nova_gemini_api_key_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val IV_LENGTH = 12

    fun save(context: Context, apiKey: String) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            prefs.edit().putString(LEGACY_KEY, apiKey).remove(ENCRYPTED_KEY).apply()
            return
        }

        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val encrypted = cipher.doFinal(apiKey.toByteArray(Charsets.UTF_8))
        val payload = cipher.iv + encrypted
        prefs.edit()
            .putString(ENCRYPTED_KEY, Base64.encodeToString(payload, Base64.NO_WRAP))
            .remove(LEGACY_KEY)
            .apply()
    }

    fun delete(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            .edit().remove(LEGACY_KEY).remove(ENCRYPTED_KEY).apply()
    }

    fun read(context: Context): String {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            return prefs.getString(LEGACY_KEY, "") ?: ""
        }

        val encoded = prefs.getString(ENCRYPTED_KEY, null)
        if (!encoded.isNullOrBlank()) {
            return try {
                val payload = Base64.decode(encoded, Base64.NO_WRAP)
                require(payload.size > IV_LENGTH) { "Invalid encrypted API key" }
                val iv = payload.copyOfRange(0, IV_LENGTH)
                val ciphertext = payload.copyOfRange(IV_LENGTH, payload.size)
                val cipher = Cipher.getInstance(TRANSFORMATION)
                cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(128, iv))
                String(cipher.doFinal(ciphertext), Charsets.UTF_8)
            } catch (e: Exception) {
                // Do not silently fall back to plaintext if encrypted data is corrupt.
                ""
            }
        }

        // One-time migration from the previous plaintext preference.
        val legacy = prefs.getString(LEGACY_KEY, "") ?: ""
        if (legacy.isNotBlank()) {
            save(context, legacy)
        }
        return legacy
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }
}
