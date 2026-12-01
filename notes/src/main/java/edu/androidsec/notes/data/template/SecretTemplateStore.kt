package edu.androidsec.notes.data.template

import android.content.Context
import android.util.Base64
import android.util.Log
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import edu.androidsec.notes.crypto.EncryptedField
import edu.androidsec.notes.crypto.FieldCipher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.io.IOException

/** Шаблон текста, который подставляется в новую секретную заметку. */
interface NoteTemplateStore {
    /** Текущий шаблон; пустая строка — шаблона нет. */
    val template: Flow<String>

    suspend fun load(): String

    /** Сохраняет шаблон в зашифрованном виде. Пустая строка стирает шаблон. */
    suspend fun save(template: String)

    suspend fun clear()
}

/** Один файл DataStore на приложение: `files/datastore/secret_note_template.preferences_pb`. */
private val Context.secretTemplateDataStore: DataStore<Preferences> by preferencesDataStore(
    name = SecretTemplateStore.FILE_NAME,
)

/**
 * Личный шаблон новой секретной заметки.
 *
 * В Preferences DataStore не попадает открытый текст: только Base64 от шифротекста AES-GCM
 * и Base64 от IV. Ключ лежит в AndroidKeyStore и в DataStore не записывается, поэтому даже
 * копия файла DataStore без ключа бесполезна. Файл дополнительно исключён из резервного
 * копирования (см. res/xml/backup_rules.xml).
 *
 * AAD шаблона — [FieldCipher.TEMPLATE]: шифротекст шаблона нельзя выдать за поле заметки.
 */
class SecretTemplateStore(
    context: Context,
    private val cipher: FieldCipher,
) : NoteTemplateStore {

    private val dataStore = context.applicationContext.secretTemplateDataStore

    override val template: Flow<String> = dataStore.data
        .catch { throwable ->
            // Файл повреждён или недоступен: приложение работает без шаблона.
            if (throwable is IOException) {
                Log.e(TAG, "Cannot read template DataStore", throwable)
                emit(emptyPreferences())
            } else {
                throw throwable
            }
        }
        .map(::decode)

    override suspend fun load(): String = template.first()

    override suspend fun save(template: String) {
        if (template.isEmpty()) {
            clear()
            return
        }
        val encrypted = cipher.encrypt(FieldCipher.TEMPLATE, template)
        dataStore.edit { preferences ->
            preferences[KEY_CIPHERTEXT] = Base64.encodeToString(encrypted.ciphertext, Base64.NO_WRAP)
            preferences[KEY_IV] = Base64.encodeToString(encrypted.iv, Base64.NO_WRAP)
        }
    }

    override suspend fun clear() {
        dataStore.edit { preferences ->
            preferences.remove(KEY_CIPHERTEXT)
            preferences.remove(KEY_IV)
        }
    }

    private fun decode(preferences: Preferences): String {
        val ciphertext = preferences[KEY_CIPHERTEXT] ?: return ""
        val iv = preferences[KEY_IV] ?: return ""
        return runCatching {
            cipher.decrypt(
                FieldCipher.TEMPLATE,
                EncryptedField(
                    ciphertext = Base64.decode(ciphertext, Base64.NO_WRAP),
                    iv = Base64.decode(iv, Base64.NO_WRAP),
                ),
            )
        }.getOrElse {
            Log.e(TAG, "Cannot decrypt note template", it)
            ""
        }
    }

    companion object {
        const val FILE_NAME = "secret_note_template"
        const val TAG = "SecretTemplateStore"
        private val KEY_CIPHERTEXT = stringPreferencesKey("template_ciphertext")
        private val KEY_IV = stringPreferencesKey("template_iv")
    }
}
