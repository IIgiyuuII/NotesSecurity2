package edu.androidsec.notes.crypto

/**
 * Результат шифрования одного поля: сам шифротекст (вместе с GCM-тегом) и IV,
 * который был использован именно для этой операции.
 *
 * IV не секрет, но хранить его нужно рядом с шифротекстом: без него поле не расшифровать.
 * Для каждой операции шифрования генерируется новый IV, поэтому одинаковая строка,
 * зашифрованная дважды, даёт разные [ciphertext] и [iv].
 */
class EncryptedField(
    val ciphertext: ByteArray,
    val iv: ByteArray,
) {
    // data class с ByteArray сравнивал бы массивы по ссылке; для тестов и отладки
    // сравниваем содержимое явно.
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is EncryptedField) return false
        return ciphertext.contentEquals(other.ciphertext) && iv.contentEquals(other.iv)
    }

    override fun hashCode(): Int = 31 * ciphertext.contentHashCode() + iv.contentHashCode()

    override fun toString(): String =
        "EncryptedField(ciphertext=${ciphertext.size} bytes, iv=${iv.size} bytes)"
}

/**
 * Шифрование полей заметки. Интерфейс отделяет криптографию от Room: миграция,
 * репозиторий и Preferences DataStore работают с одним и тем же ключом из AndroidKeyStore,
 * а тесты могут подменить реализацию.
 */
interface FieldCipher {

    /**
     * Шифрует [plaintext] для поля [field]. [field] — имя поля, оно попадает в AAD:
     * шифротекст заголовка нельзя выдать за шифротекст текста или тегов.
     */
    fun encrypt(field: String, plaintext: String): EncryptedField

    /** Расшифровывает поле [field]. Бросает исключение, если ключ или данные повреждены. */
    fun decrypt(field: String, encrypted: EncryptedField): String

    companion object {
        /** Имена полей: одинаковые при шифровании и расшифровке (входят в AAD). */
        const val TITLE = "title"
        const val BODY = "body"
        const val TAGS = "tags"
        const val TEMPLATE = "template"
    }
}
