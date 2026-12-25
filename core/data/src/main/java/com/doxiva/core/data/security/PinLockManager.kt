package com.doxiva.core.data.security

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.model.AutoLockTimeout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec

data class SecuritySettingsState(
    val appLockEnabled: Boolean = false,
    val biometricEnabled: Boolean = false,
    val autoLockTimeout: AutoLockTimeout = AutoLockTimeout.IMMEDIATE,
    val hasPinSet: Boolean = false
)

/**
 * Pure-JVM PBKDF2-HMAC-SHA256 PIN hasher and verifier using platform [SecretKeyFactory].
 */
object PinHasher {
    private const val ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val ITERATIONS = 120_000
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16

    fun generateSalt(): ByteArray = ByteArray(SALT_BYTES).also { SecureRandom().nextBytes(it) }

    fun hashPin(pin: String, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(pin.toCharArray(), salt, ITERATIONS, KEY_LENGTH_BITS)
        return try {
            SecretKeyFactory.getInstance(ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    fun verifyPin(pin: String, salt: ByteArray, expectedHash: ByteArray): Boolean {
        val actual = hashPin(pin, salt)
        return MessageDigest.isEqual(actual, expectedHash)
    }
}

/**
 * Manages application PIN, biometric preference, and auto-lock state.
 * PIN hashes and security flags are encrypted with Android Keystore AES-GCM.
 */
class PinLockManager(private val context: Context) {

    private val prefs by lazy {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    }

    private val _securityState = MutableStateFlow(loadState())
    val securityState: StateFlow<SecuritySettingsState> = _securityState.asStateFlow()

    private val _isLocked = MutableStateFlow(_securityState.value.appLockEnabled)
    val isLocked: StateFlow<Boolean> = _isLocked.asStateFlow()

    private var failedAttempts = 0
    private var lockoutUntilMillis = 0L
    private var backgroundedAtMillis: Long? = null

    fun setPin(pin: String): AppResult<Unit> {
        if (pin.length < 4 || !pin.all(Char::isDigit)) {
            return AppResult.Error(AppError.Validation("PIN must be at least 4 digits"))
        }
        val salt = PinHasher.generateSalt()
        val hash = PinHasher.hashPin(pin, salt)
        val combined = "${Base64.encodeToString(salt, Base64.NO_WRAP)}:${Base64.encodeToString(hash, Base64.NO_WRAP)}"

        return runCatching {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
            val enc = cipher.doFinal(combined.toByteArray(Charsets.UTF_8))
            prefs.edit()
                .putString(KEY_PIN_ENC, Base64.encodeToString(enc, Base64.NO_WRAP))
                .putString(KEY_PIN_IV, Base64.encodeToString(cipher.iv, Base64.NO_WRAP))
                .putBoolean(KEY_APP_LOCK_ENABLED, true)
                .apply()
            _securityState.value = loadState()
        }.fold(
            onSuccess = { AppResult.Success(Unit) },
            onFailure = { AppResult.Error(AppError.Storage("Failed to store PIN securely", it)) }
        )
    }

    fun verifyAndUnlock(pin: String, nowMillis: Long = System.currentTimeMillis()): AppResult<Boolean> {
        if (nowMillis < lockoutUntilMillis) {
            val remainingSec = ((lockoutUntilMillis - nowMillis) / 1000L).coerceAtLeast(1L)
            return AppResult.Error(AppError.Validation("Too many attempts. Try again in ${remainingSec}s"))
        }

        val (salt, expectedHash) = readStoredPinHash()
            ?: return AppResult.Error(AppError.NotFound("No PIN configured"))

        return if (PinHasher.verifyPin(pin, salt, expectedHash)) {
            failedAttempts = 0
            lockoutUntilMillis = 0L
            _isLocked.value = false
            AppResult.Success(true)
        } else {
            failedAttempts++
            if (failedAttempts >= MAX_ATTEMPTS) {
                lockoutUntilMillis = nowMillis + LOCKOUT_DURATION_MS
                failedAttempts = 0
            }
            AppResult.Success(false)
        }
    }

    fun unlockWithBiometrics() {
        failedAttempts = 0
        lockoutUntilMillis = 0L
        _isLocked.value = false
    }

    fun setBiometricEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_BIOMETRIC_ENABLED, enabled).apply()
        _securityState.value = loadState()
    }

    fun setAutoLockTimeout(timeout: AutoLockTimeout) {
        prefs.edit().putString(KEY_AUTO_LOCK_TIMEOUT, timeout.name).apply()
        _securityState.value = loadState()
    }

    fun disableAppLock() {
        prefs.edit()
            .remove(KEY_PIN_ENC)
            .remove(KEY_PIN_IV)
            .putBoolean(KEY_APP_LOCK_ENABLED, false)
            .putBoolean(KEY_BIOMETRIC_ENABLED, false)
            .apply()
        _isLocked.value = false
        _securityState.value = loadState()
    }

    fun onAppBackgrounded(nowMillis: Long = System.currentTimeMillis()) {
        if (_securityState.value.appLockEnabled) {
            backgroundedAtMillis = nowMillis
        }
    }

    fun onAppForegrounded(nowMillis: Long = System.currentTimeMillis()) {
        val state = _securityState.value
        if (!state.appLockEnabled) {
            _isLocked.value = false
            return
        }
        val bgAt = backgroundedAtMillis ?: return
        backgroundedAtMillis = null
        val timeout = state.autoLockTimeout
        if (timeout != AutoLockTimeout.NEVER && (nowMillis - bgAt) >= timeout.durationMillis) {
            _isLocked.value = true
        }
    }

    private fun loadState(): SecuritySettingsState {
        val timeoutRaw = prefs.getString(KEY_AUTO_LOCK_TIMEOUT, AutoLockTimeout.IMMEDIATE.name)
        val timeout = runCatching { AutoLockTimeout.valueOf(timeoutRaw ?: AutoLockTimeout.IMMEDIATE.name) }
            .getOrDefault(AutoLockTimeout.IMMEDIATE)
        return SecuritySettingsState(
            appLockEnabled = prefs.getBoolean(KEY_APP_LOCK_ENABLED, false),
            biometricEnabled = prefs.getBoolean(KEY_BIOMETRIC_ENABLED, false),
            autoLockTimeout = timeout,
            hasPinSet = prefs.contains(KEY_PIN_ENC)
        )
    }

    private fun readStoredPinHash(): Pair<ByteArray, ByteArray>? {
        val encB64 = prefs.getString(KEY_PIN_ENC, null) ?: return null
        val ivB64 = prefs.getString(KEY_PIN_IV, null) ?: return null
        return runCatching {
            val enc = Base64.decode(encB64, Base64.NO_WRAP)
            val iv = Base64.decode(ivB64, Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(128, iv))
            val plain = String(cipher.doFinal(enc), Charsets.UTF_8)
            val parts = plain.split(":")
            Base64.decode(parts[0], Base64.NO_WRAP) to Base64.decode(parts[1], Base64.NO_WRAP)
        }.getOrNull()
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
        private const val PREFS_NAME = "doxiva_security_prefs"
        private const val KEY_PIN_ENC = "pin_enc"
        private const val KEY_PIN_IV = "pin_iv"
        private const val KEY_APP_LOCK_ENABLED = "app_lock_enabled"
        private const val KEY_BIOMETRIC_ENABLED = "biometric_enabled"
        private const val KEY_AUTO_LOCK_TIMEOUT = "auto_lock_timeout"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "doxiva_pin_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val MAX_ATTEMPTS = 5
        private const val LOCKOUT_DURATION_MS = 30_000L
    }
}
