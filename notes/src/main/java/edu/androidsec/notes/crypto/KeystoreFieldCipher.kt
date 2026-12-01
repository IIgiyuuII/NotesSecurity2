package edu.androidsec.notes.crypto

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * AES-256-GCM с ключом, который генерируется и хранится в AndroidKeyStore.
 *
 * Ключ никогда не покидает Keystore и не попадает ни в базу, ни в DataStore, ни в бэкап.
 * Для каждой операции шифрования Keystore выдаёт новый IV (`Cipher.iv` после init);
 * IV сохраняется рядом с шифротекстом. При расшифровке IV передаётся в `GCMParameterSpec`,
 * а GCM-тег (128 бит) проверяет целостность: подмена шифротекста или IV не пройдёт.
 *
 * AAD привязывает шифротекст к имени поля: заголовок нельзя расшифровать как текст.
 */
class KeystoreFieldCipher : FieldCipher {

    private val keyStore: KeyStore by lazy {
        KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
    }

    override fun encrypt(field: String, plaintext: String): EncryptedField {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        // IV не передаём: при randomizedEncryptionRequired=true его генерирует Keystore.
        // Каждый init — новый случайный IV, что и требуется заданием.
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        cipher.updateAAD(aad(field))
        val iv = cipher.iv
        check(iv != null && iv.size == GCM_IV_BYTES) { "Unexpected GCM IV from Keystore" }
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        return EncryptedField(ciphertext = ciphertext, iv = iv)
    }

    override fun decrypt(field: String, encrypted: EncryptedField): String {
        require(encrypted.iv.size == GCM_IV_BYTES) { "Unexpected GCM IV size: ${encrypted.iv.size}" }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(
            Cipher.DECRYPT_MODE,
            getOrCreateKey(),
            GCMParameterSpec(GCM_TAG_BITS, encrypted.iv),
        )
        cipher.updateAAD(aad(field))
        val plaintext = cipher.doFinal(encrypted.ciphertext)
        return String(plaintext, Charsets.UTF_8)
    }

    private fun aad(field: String): ByteArray = "$AAD_PREFIX$field".toByteArray(Charsets.UTF_8)

    /** Ключ создаётся при первом обращении; повторные вызовы возвращают тот же ключ. */
    private fun getOrCreateKey(): SecretKey = synchronized(KEY_LOCK) {
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey) ?: generateKey()
    }

    private fun generateKey(): SecretKey {
        Log.i(TAG, "Generating AES-GCM key in AndroidKeyStore")
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(KEY_SIZE_BITS)
            // Запрещает использовать один IV дважды: Keystore сам генерирует случайный IV.
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        const val TAG = "KeystoreFieldCipher"
        const val ANDROID_KEYSTORE = "AndroidKeyStore"
        const val KEY_ALIAS = "notes_secret_fields_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val AAD_PREFIX = "edu.androidsec.notes.field:"
        private const val GCM_TAG_BITS = 128
        private const val GCM_IV_BYTES = 12
        private const val KEY_SIZE_BITS = 256
        private val KEY_LOCK = Any()
    }
}
