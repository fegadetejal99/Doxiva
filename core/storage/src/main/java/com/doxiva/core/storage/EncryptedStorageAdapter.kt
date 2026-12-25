package com.doxiva.core.storage

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import com.doxiva.core.common.AppError
import com.doxiva.core.common.AppResult
import com.doxiva.core.model.StorageProvider
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Decorator [StorageAdapter] that transparently encrypts/decrypts file payloads
 * using platform Android Keystore AES-256-GCM before delegating to [delegate].
 */
class EncryptedStorageAdapter(
    private val delegate: StorageAdapter,
    private val keyAlias: String = DEFAULT_KEY_ALIAS
) : StorageAdapter {

    override val provider: StorageProvider = delegate.provider

    override suspend fun save(
        reference: String,
        input: InputStream,
        overwrite: Boolean
    ): AppResult<StoredObjectInfo> {
        val plain = input.readBytes()
        val encrypted = encryptBytes(plain)
            ?: return AppResult.Error(AppError.Storage("Encryption failed"))
        return ByteArrayInputStream(encrypted).use { delegate.save(reference, it, overwrite) }
    }

    override suspend fun read(reference: String): AppResult<ByteArray> {
        val rawRes = delegate.read(reference)
        if (rawRes is AppResult.Error) return rawRes
        val decrypted = decryptBytes((rawRes as AppResult.Success).data)
            ?: return AppResult.Error(AppError.Storage("Decryption failed for $reference"))
        return AppResult.Success(decrypted)
    }

    override suspend fun update(reference: String, input: InputStream): AppResult<StoredObjectInfo> {
        val plain = input.readBytes()
        val encrypted = encryptBytes(plain)
            ?: return AppResult.Error(AppError.Storage("Encryption failed"))
        return ByteArrayInputStream(encrypted).use { delegate.update(reference, it) }
    }

    override suspend fun delete(reference: String) = delegate.delete(reference)
    override suspend fun exists(reference: String) = delegate.exists(reference)
    override suspend fun list(directoryReference: String) = delegate.list(directoryReference)
    override suspend fun createFolder(folderReference: String) = delegate.createFolder(folderReference)
    override suspend fun move(sourceReference: String, destinationReference: String, overwrite: Boolean) =
        delegate.move(sourceReference, destinationReference, overwrite)
    override suspend fun copy(sourceReference: String, destinationReference: String, overwrite: Boolean) =
        delegate.copy(sourceReference, destinationReference, overwrite)
    override suspend fun getInfo(reference: String) = delegate.getInfo(reference)
    override suspend fun getUsage() = delegate.getUsage()

    private fun encryptBytes(plain: ByteArray): ByteArray? = runCatching {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateSecretKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plain)
        ByteArray(1 + iv.size + ciphertext.size).apply {
            this[0] = iv.size.toByte()
            System.arraycopy(iv, 0, this, 1, iv.size)
            System.arraycopy(ciphertext, 0, this, 1 + iv.size, ciphertext.size)
        }
    }.getOrNull()

    private fun decryptBytes(payload: ByteArray): ByteArray? = runCatching {
        if (payload.size < 2) return null
        val ivLen = payload[0].toInt() and 0xFF
        if (payload.size < 1 + ivLen) return null
        val iv = payload.copyOfRange(1, 1 + ivLen)
        val ciphertext = payload.copyOfRange(1 + ivLen, payload.size)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(128, iv))
        cipher.doFinal(ciphertext)
    }.getOrNull()

    private fun getOrCreateSecretKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getKey(keyAlias, null) as? SecretKey
        if (existing != null) return existing

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            keyAlias,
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
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val DEFAULT_KEY_ALIAS = "doxiva_file_aes_key"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
