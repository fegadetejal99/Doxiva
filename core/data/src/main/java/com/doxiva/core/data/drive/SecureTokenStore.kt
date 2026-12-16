package com.doxiva.core.data.drive

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts and persists OAuth access tokens in app-private storage using Android Keystore AES-GCM.
 */
class SecureTokenStore(private val context: Context) {

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    fun saveToken(accessToken: String, expiresAtMillis: Long) {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val encrypted = cipher.doFinal(accessToken.toByteArray(Charsets.UTF_8))

        prefs.edit()
            .putString(KEY_TOKEN_ENC, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString(KEY_TOKEN_IV, Base64.encodeToString(iv, Base64.NO_WRAP))
            .putLong(KEY_EXPIRES_AT, expiresAtMillis)
            .apply()
    }

    fun readValidToken(nowMillis: Long = System.currentTimeMillis()): String? {
        val expiresAt = prefs.getLong(KEY_EXPIRES_AT, 0L)
        if (expiresAt > 0L && nowMillis >= expiresAt - EXPIRY_BUFFER_MS) {
            return null
        }
        val encB64 = prefs.getString(KEY_TOKEN_ENC, null) ?: return null
        val ivB64 = prefs.getString(KEY_TOKEN_IV, null) ?: return null

        return runCatching {
            val enc = Base64.decode(encB64, Base64.NO_WRAP)
            val iv = Base64.decode(ivB64, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(128, iv))
            String(cipher.doFinal(enc), Charsets.UTF_8)
        }.getOrNull()
    }

    fun hasStoredToken(): Boolean = prefs.contains(KEY_TOKEN_ENC)

    fun clear() {
        prefs.edit().clear().apply()
    }

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val PREFS_NAME = "doxiva_secure_tokens"
        private const val KEY_TOKEN_ENC = "drive_token_enc"
        private const val KEY_TOKEN_IV = "drive_token_iv"
        private const val KEY_EXPIRES_AT = "drive_expires_at"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "doxiva_drive_token_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val EXPIRY_BUFFER_MS = 60_000L
    }
}
