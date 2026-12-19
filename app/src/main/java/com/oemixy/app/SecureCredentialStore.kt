package com.oemixy.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Stores sensitive user-entered credentials (subtitle provider logins & optional Gemini API key)
 * encrypted at rest using an Android Keystore AES-256-GCM key (API 23+).
 * Zero hardcoded keys; never silently persists plaintext if encryption fails.
 */
object SecureCredentialStore {
    private const val TAG = "OEMixySecureStore"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "oemixy_creds_aes_v1"
    private const val PREFS_NAME = "oemixy_secure_creds"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128
    private const val IV_LENGTH_BYTES = 12
    private const val ENC_PREFIX = "ENC1:"

    @Synchronized
    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        val existing = ks.getKey(KEY_ALIAS, null)
        if (existing is SecretKey) return existing

        val keyGen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        keyGen.init(spec)
        return keyGen.generateKey()
    }

    private fun encryptString(plain: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
        val packed = ByteArray(iv.size + ct.size)
        System.arraycopy(iv, 0, packed, 0, iv.size)
        System.arraycopy(ct, 0, packed, iv.size, ct.size)
        return ENC_PREFIX + Base64.encodeToString(packed, Base64.NO_WRAP)
    }

    private fun decryptString(encoded: String): String? {
        if (!encoded.startsWith(ENC_PREFIX)) return null
        return try {
            val packed = Base64.decode(encoded.removePrefix(ENC_PREFIX), Base64.NO_WRAP)
            if (packed.size <= IV_LENGTH_BYTES + 16) return null
            val iv = packed.copyOfRange(0, IV_LENGTH_BYTES)
            val ct = packed.copyOfRange(IV_LENGTH_BYTES, packed.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ct), StandardCharsets.UTF_8)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to decrypt credential blob: ${t.javaClass.simpleName}")
            null
        }
    }

    fun putSecret(context: Context, key: String, value: String): Boolean {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        if (value.isEmpty()) {
            prefs.edit().remove(key).apply()
            return true
        }
        return try {
            val encrypted = encryptString(value)
            prefs.edit().putString(key, encrypted).apply()
            true
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to encrypt credential '$key': ${t.javaClass.simpleName}")
            false
        }
    }

    fun getSecret(context: Context, key: String): String? {
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(key, null) ?: return null
        if (!raw.startsWith(ENC_PREFIX)) {
            // Never trust unencrypted blob in secure store; clear corrupted entry.
            prefs.edit().remove(key).apply()
            return null
        }
        return decryptString(raw)
    }

    fun removeSecret(context: Context, key: String) {
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().remove(key).apply()
    }
}
