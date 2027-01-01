package com.nitin.jarvis

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed AndroidKeyStore AES-256-GCM vault for storing sensitive settings
 * (such as the user's optional Gemini API key) without leaving plaintext secrets in SharedPreferences.
 * Transparently migrates legacy plaintext keys from prefs("j").getString("key").
 */
object SecureVault {
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val KEY_ALIAS = "sarvesh_vault_aes256_v1"
    private const val VAULT_PREF = "sarvesh_secure_vault"
    private const val KEY_API_ENC = "gemini_key_gcm"
    private const val LEGACY_PREF = "j"
    private const val LEGACY_KEY_API = "key"
    private const val GCM_IV_LEN = 12
    private const val GCM_TAG_BITS = 128

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = ks.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey
        val kg = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        kg.init(
            KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return kg.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
        val combined = ByteArray(iv.size + ct.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ct, 0, combined, iv.size, ct.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        if (combined.size <= GCM_IV_LEN) return ""
        val iv = combined.copyOfRange(0, GCM_IV_LEN)
        val ct = combined.copyOfRange(GCM_IV_LEN, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return String(cipher.doFinal(ct), StandardCharsets.UTF_8)
    }

    /** Saves API key encrypted via AndroidKeyStore and removes plaintext copy from legacy prefs. */
    fun saveApiKey(c: Context, rawKey: String): Boolean {
        val clean = rawKey.filter { !it.isWhitespace() }
        val vp = c.getSharedPreferences(VAULT_PREF, Context.MODE_PRIVATE)
        val lp = c.getSharedPreferences(LEGACY_PREF, Context.MODE_PRIVATE)
        if (clean.isEmpty()) {
            vp.edit().remove(KEY_API_ENC).apply()
            lp.edit().remove(LEGACY_KEY_API).apply()
            return true
        }
        return try {
            val enc = encrypt(clean)
            vp.edit().putString(KEY_API_ENC, enc).apply()
            lp.edit().remove(LEGACY_KEY_API).apply()
            true
        } catch (_: Exception) {
            false
        }
    }

    /** Loads API key from AES-256-GCM vault; auto-migrates legacy plaintext key on first read. */
    fun getApiKey(c: Context): String {
        val vp = c.getSharedPreferences(VAULT_PREF, Context.MODE_PRIVATE)
        val enc = vp.getString(KEY_API_ENC, "").orEmpty()
        if (enc.isNotBlank()) {
            val dec = try { decrypt(enc) } catch (_: Exception) { "" }
            if (dec.isNotBlank()) return dec.filter { !it.isWhitespace() }
        }
        val lp = c.getSharedPreferences(LEGACY_PREF, Context.MODE_PRIVATE)
        val legacy = (lp.getString(LEGACY_KEY_API, "") ?: "").filter { !it.isWhitespace() }
        if (legacy.isNotBlank()) {
            // Best-effort transparent upgrade to encrypted storage
            saveApiKey(c, legacy)
            return legacy
        }
        return ""
    }

    fun isApiKeyEncrypted(c: Context): Boolean {
        val vp = c.getSharedPreferences(VAULT_PREF, Context.MODE_PRIVATE)
        val lp = c.getSharedPreferences(LEGACY_PREF, Context.MODE_PRIVATE)
        return vp.getString(KEY_API_ENC, "").orEmpty().isNotBlank() &&
            lp.getString(LEGACY_KEY_API, "").orEmpty().isBlank()
    }

    fun hasPlaintextLegacyKey(c: Context): Boolean =
        c.getSharedPreferences(LEGACY_PREF, Context.MODE_PRIVATE).getString(LEGACY_KEY_API, "").orEmpty().isNotBlank()

    fun wipeApiKey(c: Context) {
        c.getSharedPreferences(VAULT_PREF, Context.MODE_PRIVATE).edit().remove(KEY_API_ENC).apply()
        c.getSharedPreferences(LEGACY_PREF, Context.MODE_PRIVATE).edit().remove(LEGACY_KEY_API).apply()
    }

    /** Pure JVM-testable helper: strips secrets/API keys from logs and diagnostics. */
    fun redactSecret(text: String, secret: String): String {
        var out = text
        if (secret.length >= 6) {
            out = out.replace(secret, "[REDACTED]")
        }
        // Also redact common Google API key pattern (AIza...) if present
        out = Regex("AIza[0-9A-Za-z_\\-]{20,}").replace(out, "[REDACTED_KEY]")
        return out
    }
}
