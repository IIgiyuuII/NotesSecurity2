package edu.androidsec.notes.di

import android.content.Context
import edu.androidsec.notes.crypto.KeystoreFieldCipher
import edu.androidsec.notes.data.NotesRepository
import edu.androidsec.notes.data.RoomNotesRepository
import edu.androidsec.notes.data.db.NotesDatabase
import edu.androidsec.notes.data.template.SecretTemplateStore
import edu.androidsec.notes.delete.NoteDeleter
import edu.androidsec.notes.photo.PhotoStore
import edu.androidsec.notes.reminder.ReminderScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Ручной DI-контейнер: один экземпляр на процесс, живёт в [edu.androidsec.notes.NotesApp].
 * Сторонние DI-библиотеки в лабораторной не используются, чтобы все зависимости были читаемы.
 */
class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Один шифр на процесс: ключ в AndroidKeyStore общий для базы, миграции и DataStore. */
    val fieldCipher: KeystoreFieldCipher by lazy { KeystoreFieldCipher() }

    val database: NotesDatabase by lazy { NotesDatabase.create(appContext, fieldCipher) }

    val notesRepository: NotesRepository by lazy {
        RoomNotesRepository(database.noteDao(), fieldCipher)
    }

    /** Личный шаблон новой секретной заметки: Preferences DataStore, шифротекст + IV. */
    val noteTemplateStore: SecretTemplateStore by lazy {
        SecretTemplateStore(appContext, fieldCipher)
    }

    val photoStore: PhotoStore by lazy { PhotoStore(appContext) }

    val reminderScheduler: ReminderScheduler by lazy { ReminderScheduler(appContext, appScope, notesRepository) }

    /** Удаление с отменой: таймер живёт здесь, а не во ViewModel экрана. */
    val noteDeleter: NoteDeleter by lazy {
        NoteDeleter(appContext, notesRepository, appScope, photoStore, reminderScheduler)
    }
}
