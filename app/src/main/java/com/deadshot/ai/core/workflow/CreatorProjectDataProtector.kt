package com.deadshot.ai.core.workflow

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.IOException
import java.nio.ByteBuffer
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Protects Creator scripts, project metadata and version snapshots at rest.
 * Each save uses a fresh AES-GCM IV and authentication tag; a wrong or lost key
 * fails closed rather than exposing partially decrypted content.
 */
interface CreatorProjectDataProtector {
    fun encrypt(plaintext: ByteArray): ByteArray
    fun decrypt(ciphertext: ByteArray): ByteArray
}

class AesGcmCreatorProjectDataProtector(
    private val secretKey: () -> SecretKey
) : CreatorProjectDataProtector {
    override fun encrypt(plaintext: ByteArray): ByteArray {
        require(plaintext.size <= MAX_PLAINTEXT_BYTES) { "Project data exceeds the encryption size limit." }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val iv = cipher.iv ?: throw IOException("AES-GCM did not provide a fresh initialization vector.")
        require(iv.size == GCM_IV_BYTES) { "Unexpected AES-GCM initialization vector length." }
        val encrypted = cipher.doFinal(plaintext)
        return ByteBuffer.allocate(MAGIC.size + 1 + iv.size + encrypted.size)
            .put(MAGIC)
            .put(iv.size.toByte())
            .put(iv)
            .put(encrypted)
            .array()
    }

    override fun decrypt(ciphertext: ByteArray): ByteArray {
        require(ciphertext.size in (MAGIC.size + 1 + GCM_IV_BYTES + GCM_TAG_BYTES)..MAX_CIPHERTEXT_BYTES) {
            "Encrypted Creator project data has an invalid size."
        }
        val buffer = ByteBuffer.wrap(ciphertext)
        val magic = ByteArray(MAGIC.size)
        buffer.get(magic)
        require(magic.contentEquals(MAGIC)) { "Creator project encryption format is unsupported." }
        val ivLength = buffer.get().toInt() and 0xFF
        require(ivLength == GCM_IV_BYTES && buffer.remaining() > ivLength + GCM_TAG_BYTES - 1) {
            "Creator project encryption header is invalid."
        }
        val iv = ByteArray(ivLength)
        buffer.get(iv)
        val encrypted = ByteArray(buffer.remaining())
        buffer.get(encrypted)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
        return cipher.doFinal(encrypted)
    }

    private companion object {
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        const val GCM_IV_BYTES = 12
        const val GCM_TAG_BITS = 128
        const val GCM_TAG_BYTES = GCM_TAG_BITS / 8
        const val MAX_PLAINTEXT_BYTES = 250_000
        const val MAX_CIPHERTEXT_BYTES = MAX_PLAINTEXT_BYTES + 128
        val MAGIC = byteArrayOf(0x44, 0x53, 0x43, 0x50, 0x01)
    }
}

/** Android Keystore-backed AES key; no raw key bytes are written to app storage. */
class AndroidKeystoreCreatorProjectDataProtector(
    private val alias: String = DEFAULT_ALIAS
) : CreatorProjectDataProtector {
    private val delegate = AesGcmCreatorProjectDataProtector(::loadOrCreateKey)

    override fun encrypt(plaintext: ByteArray): ByteArray = delegate.encrypt(plaintext)
    override fun decrypt(ciphertext: ByteArray): ByteArray = delegate.decrypt(ciphertext)

    @Synchronized
    private fun loadOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE)
        keyStore.load(null)
        (keyStore.getKey(alias, null) as? SecretKey)?.let { return it }

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        generator.init(
            KeyGenParameterSpec.Builder(
                alias,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private companion object {
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val DEFAULT_ALIAS = "deadshot.creator.project.history.aes.v1"
    }
}
