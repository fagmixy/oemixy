package com.oemixy.app

import android.content.res.AssetManager
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

object AssetVault {
    private val MAGIC = byteArrayOf(0x4F, 0x45, 0x4D, 0x58, 0x45, 0x4E, 0x43, 0x31) // "OEMXENC1"
    private const val IV_LEN = 12
    private const val TAG_BITS = 128
    private val random = SecureRandom()

    private val aesKeyBytes: ByteArray? by lazy {
        val maskedHex = BuildConfig.VAULT_KEY_HEX.trim()
        val padHex = BuildConfig.VAULT_PAD_HEX.trim()
        if (maskedHex.length != 64 || padHex.length != 64) return@lazy null
        runCatching {
            val masked = hexToBytes(maskedHex)
            val pad = hexToBytes(padHex)
            ByteArray(32) { i -> (masked[i].toInt() xor pad[i].toInt()).toByte() }
        }.getOrNull()
    }

    private val febboxTokenCached: String by lazy {
        decryptTokenHex(BuildConfig.FEBBOX_TOKEN_ENC)
    }

    private val teleboxTokenCached: String by lazy {
        decryptTokenHex(BuildConfig.TELEBOX_TOKEN_ENC)
    }

    fun hasKey(): Boolean = aesKeyBytes != null

    fun getFebboxToken(): String = febboxTokenCached

    fun getTeleboxToken(): String = teleboxTokenCached

    fun isEncryptedPayload(data: ByteArray): Boolean {
        if (data.size <= MAGIC.size + IV_LEN + 16) return false
        for (i in MAGIC.indices) {
            if (data[i] != MAGIC[i]) return false
        }
        return true
    }

    fun decryptBytesStrict(raw: ByteArray): ByteArray? {
        if (!isEncryptedPayload(raw)) return raw
        val key = aesKeyBytes ?: run {
            android.util.Log.e("OEMixyVault", "Encrypted payload found but VAULT_KEY_HEX/VAULT_PAD_HEX is missing.")
            return null
        }
        return runCatching {
            val iv = raw.copyOfRange(MAGIC.size, MAGIC.size + IV_LEN)
            val cipherBody = raw.copyOfRange(MAGIC.size + IV_LEN, raw.size)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
            cipher.doFinal(cipherBody)
        }.onFailure { err ->
            android.util.Log.e("OEMixyVault", "AES-GCM decryption failed: ${err.message}")
        }.getOrNull()
    }

    /**
     * Strictly decrypts an OEMXENC1 payload. Returns null on decryption failure or missing key
     * (never returns raw encrypted bytes as if they were valid plaintext/tokens).
     */
    fun decryptBytes(raw: ByteArray): ByteArray? {
        return decryptBytesStrict(raw)
    }

    /**
     * Encrypts sensitive data when the vault key is configured; returns null instead of
     * silently passing plaintext when the key is missing or encryption fails.
     */
    fun encryptSensitiveOrNull(plain: ByteArray): ByteArray? {
        if (isEncryptedPayload(plain)) return plain
        val key = aesKeyBytes ?: run {
            android.util.Log.w("OEMixyVault", "Vault key missing; refusing silent plaintext fallback for sensitive payload.")
            return null
        }
        return runCatching {
            val iv = ByteArray(IV_LEN)
            random.nextBytes(iv)
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, iv))
            val encrypted = cipher.doFinal(plain)
            ByteArray(MAGIC.size + IV_LEN + encrypted.size).apply {
                System.arraycopy(MAGIC, 0, this, 0, MAGIC.size)
                System.arraycopy(iv, 0, this, MAGIC.size, IV_LEN)
                System.arraycopy(encrypted, 0, this, MAGIC.size + IV_LEN, encrypted.size)
            }
        }.onFailure { err ->
            android.util.Log.e("OEMixyVault", "AES-GCM encryption failed: ${err.message}")
        }.getOrNull()
    }

    fun encryptIfConfigured(plain: ByteArray): ByteArray {
        return encryptSensitiveOrNull(plain)
            ?: throw IllegalStateException("Vault encryption key is unavailable or encryption failed.")
    }

    fun openDecryptedStream(raw: ByteArray): InputStream? {
        return openDecryptedStreamStrict(raw)
    }

    fun openDecryptedStreamStrict(raw: ByteArray): InputStream? {
        val decrypted = decryptBytesStrict(raw) ?: return null
        return ByteArrayInputStream(decrypted)
    }

    fun decryptText(raw: ByteArray): String? {
        return decryptBytes(raw)?.toString(Charsets.UTF_8)
    }

    fun openAssetDecryptedStream(assets: AssetManager, relPath: String): InputStream? {
        return openAssetDecryptedStreamStrict(assets, relPath)
    }

    fun openAssetDecryptedStreamStrict(assets: AssetManager, relPath: String): InputStream? {
        return runCatching {
            val raw = assets.open(relPath).use { it.readBytes() }
            val decrypted = decryptBytesStrict(raw) ?: return null
            ByteArrayInputStream(decrypted)
        }.getOrNull()
    }

    fun readAssetDecryptedText(assets: AssetManager, relPath: String): String? {
        return runCatching {
            val raw = assets.open(relPath).use { it.readBytes() }
            decryptText(raw)
        }.getOrNull()
    }

    private fun decryptTokenHex(encHex: String): String {
        val clean = encHex.trim()
        if (clean.length < (MAGIC.size + IV_LEN + 16) * 2) return ""
        return runCatching {
            val raw = hexToBytes(clean)
            if (!isEncryptedPayload(raw)) return@runCatching ""
            val decrypted = decryptBytesStrict(raw) ?: return@runCatching ""
            decrypted.toString(Charsets.UTF_8).trim()
        }.getOrDefault("")
    }

    private fun hexToBytes(hex: String): ByteArray {
        val len = hex.length / 2
        val out = ByteArray(len)
        for (i in 0 until len) {
            val hi = Character.digit(hex[i * 2], 16)
            val lo = Character.digit(hex[i * 2 + 1], 16)
            out[i] = ((hi shl 4) or lo).toByte()
        }
        return out
    }
}
