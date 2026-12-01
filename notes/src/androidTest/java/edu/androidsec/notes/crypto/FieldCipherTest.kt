package edu.androidsec.notes.crypto

import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Проверки AES/GCM-шифра на настоящем AndroidKeyStore. Это instrumentation-тесты:
 * JVM-тесты не имеют доступа к Keystore.
 */
@RunWith(AndroidJUnit4::class)
class FieldCipherTest {

    private val cipher = KeystoreFieldCipher()

    @Test
    fun roundTrip_eachFieldName() {
        for (field in listOf(FieldCipher.TITLE, FieldCipher.BODY, FieldCipher.TAGS, FieldCipher.TEMPLATE)) {
            val text = "Текст поля $field: %_\\ и эмодзи 🔒"
            val encrypted = cipher.encrypt(field, text)
            assertEquals(text, cipher.decrypt(field, encrypted))
            assertEquals(12, encrypted.iv.size)
            assertTrue(encrypted.ciphertext.size > text.toByteArray().size) // GCM-тег 16 байт
        }
    }

    @Test
    fun sameText_getsNewIvAndCiphertextEveryTime() {
        val first = cipher.encrypt(FieldCipher.TITLE, "одинаковый текст")
        val second = cipher.encrypt(FieldCipher.TITLE, "одинаковый текст")

        assertFalse(first.iv.contentEquals(second.iv))
        assertNotEquals(first, second)
        // Разные IV дают разные шифротексты при одном ключе.
        assertFalse(first.ciphertext.contentEquals(second.ciphertext))
    }

    @Test
    fun ciphertextOfOneField_cannotBeDecryptedAsAnother() {
        val encrypted = cipher.encrypt(FieldCipher.BODY, "секрет")
        try {
            cipher.decrypt(FieldCipher.TITLE, encrypted)
            fail("AAD должен запрещать расшифровку поля под другим именем")
        } catch (expected: Exception) {
            // Ожидаемо: GCM-тег не сходится из-за другого AAD.
        }
    }

    @Test
    fun tamperedCiphertext_isRejected() {
        val encrypted = cipher.encrypt(FieldCipher.TITLE, "секрет")
        encrypted.ciphertext[0] = (encrypted.ciphertext[0].toInt() xor 0x01).toByte()
        try {
            cipher.decrypt(FieldCipher.TITLE, encrypted)
            fail("изменённый шифротекст должен отклоняться GCM-тегом")
        } catch (expected: Exception) {
            // Ожидаемо: проверка целостности GCM.
        }
    }

    @Test
    fun emptyString_isEncryptedAndDecrypted() {
        val encrypted = cipher.encrypt(FieldCipher.TAGS, "")
        assertEquals("", cipher.decrypt(FieldCipher.TAGS, encrypted))
    }
}
