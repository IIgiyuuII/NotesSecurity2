package edu.androidsec.notes.data.db

import android.util.Log
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey
import edu.androidsec.notes.crypto.EncryptedField
import edu.androidsec.notes.crypto.FieldCipher
import edu.androidsec.notes.domain.Note
import edu.androidsec.notes.domain.NoteValidator

/**
 * Строка заметки.
 *
 * У обычной заметки поля [title], [body] и [tags] хранятся открыто, а `*_enc`/`*_iv` — null.
 * У секретной заметки открытые поля Пустые, а заголовок, текст и теги лежат в
 * [titleEnc]/[titleIv], [bodyEnc]/[bodyIv], [tagsEnc]/[tagsIv]: шифротекст AES-GCM и IV,
 * который использовался именно для этой операции (см. [FieldCipher]).
 *
 * [isSecret], [id], [updatedAt], [deletedAt] остаются открытыми: по ним строятся запросы
 * списка, поиска и удаления. Признак секретности не является секретом.
 */
@Entity(tableName = "notes")
data class NoteEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val title: String,
    val body: String,
    @ColumnInfo(name = "photo_path") val photoPath: String?,
    @ColumnInfo(name = "updated_at") val updatedAt: Long,
    /** Теги одной строкой через пробел («kotlin room-2»); пустая строка — тегов нет. */
    @ColumnInfo(name = "tags", defaultValue = "''") val tags: String = "",
    @ColumnInfo(name = "is_secret", defaultValue = "0") val isSecret: Boolean = false,
    /**
     * Метка «удалена, но ещё можно отменить» (время удаления). null — заметка живая.
     * Используется удалением с отменой; настоящее удаление строки происходит позже.
     */
    @ColumnInfo(name = "deleted_at") val deletedAt: Long? = null,
    @ColumnInfo(name = "title_enc") val titleEnc: ByteArray? = null,
    @ColumnInfo(name = "title_iv") val titleIv: ByteArray? = null,
    @ColumnInfo(name = "body_enc") val bodyEnc: ByteArray? = null,
    @ColumnInfo(name = "body_iv") val bodyIv: ByteArray? = null,
    @ColumnInfo(name = "tags_enc") val tagsEnc: ByteArray? = null,
    @ColumnInfo(name = "tags_iv") val tagsIv: ByteArray? = null,
)

/**
 * Превращает строку в [Note], расшифровывая поля секретной заметки.
 *
 * Если шифротекста нет (например, строка, созданная старым кодом напрямую через DAO),
 * возвращается открытое значение — так данные не теряются. После миграции 2 → 3 у секретных
 * заметок открытые поля уже пусты, поэтому штатный путь — именно расшифровка.
 */
fun NoteEntity.toDomain(cipher: FieldCipher): Note {
    if (!isSecret) {
        return Note(
            id = id,
            title = title,
            body = body,
            photoPath = photoPath,
            updatedAt = updatedAt,
            tags = NoteValidator.parseTags(tags),
            isSecret = false,
        )
    }
    return Note(
        id = id,
        title = decryptOrFallback(cipher, FieldCipher.TITLE, titleEnc, titleIv, title),
        body = decryptOrFallback(cipher, FieldCipher.BODY, bodyEnc, bodyIv, body),
        photoPath = photoPath,
        updatedAt = updatedAt,
        tags = NoteValidator.parseTags(
            decryptOrFallback(cipher, FieldCipher.TAGS, tagsEnc, tagsIv, tags),
        ),
        isSecret = true,
    )
}

/**
 * Превращает заметку в строку. У секретной заметки открытые поля очищаются, а каждое из полей
 * шифруется отдельно, со своим новым IV. Поэтому сохранение секретной заметки каждый раз
 * даёт новые шифротексты, даже если текст не менялся.
 */
fun Note.toEntity(cipher: FieldCipher): NoteEntity {
    val tagsText = NoteValidator.formatTags(tags)
    if (!isSecret) {
        return NoteEntity(
            id = id,
            title = title,
            body = body,
            photoPath = photoPath,
            updatedAt = updatedAt,
            tags = tagsText,
            isSecret = false,
        )
    }

    val titleField = cipher.encrypt(FieldCipher.TITLE, title)
    val bodyField = cipher.encrypt(FieldCipher.BODY, body)
    val tagsField = cipher.encrypt(FieldCipher.TAGS, tagsText)
    return NoteEntity(
        id = id,
        title = "",
        body = "",
        photoPath = photoPath,
        updatedAt = updatedAt,
        tags = "",
        isSecret = true,
        titleEnc = titleField.ciphertext,
        titleIv = titleField.iv,
        bodyEnc = bodyField.ciphertext,
        bodyIv = bodyField.iv,
        tagsEnc = tagsField.ciphertext,
        tagsIv = tagsField.iv,
    )
}

private fun decryptOrFallback(
    cipher: FieldCipher,
    field: String,
    ciphertext: ByteArray?,
    iv: ByteArray?,
    fallback: String,
): String {
    if (ciphertext == null || iv == null) return fallback
    return runCatching<String> { cipher.decrypt(field, EncryptedField(ciphertext, iv)) }
        .getOrElse {
            // Ключ мог быть сброшен пользователем (очистка данных Keystore) или данные
            // повреждены. Не роняем список; поле останется пустым.
            Log.e(TAG, "Cannot decrypt field '$field'", it)
            fallback
        }
}

private const val TAG = "NoteEntity"
