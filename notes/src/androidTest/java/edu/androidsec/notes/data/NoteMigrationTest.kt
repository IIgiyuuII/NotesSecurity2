package edu.androidsec.notes.data

import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import edu.androidsec.notes.crypto.KeystoreFieldCipher
import edu.androidsec.notes.data.db.NotesDatabase
import edu.androidsec.notes.domain.Note
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Миграция 2 → 3 на настоящем файле базы версии 2 (такой была ЛР3).
 *
 * Проверяем ровно требования задания:
 * - обычная заметка остаётся с исходными открытыми значениями;
 * - секретная заметка сохраняет id, дату и признак секретности, её поля очищены
 *   от открытого текста и лежат в шифротексте;
 * - через репозиторий секретная заметка читается как раньше (расшифровка прозрачна).
 */
@RunWith(AndroidJUnit4::class)
class NoteMigrationTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val cipher = KeystoreFieldCipher()
    private val dbName = "migration-2-3-test.db"

    @Before
    fun setUp() {
        context.deleteDatabase(dbName)
    }

    @After
    fun tearDown() {
        context.deleteDatabase(dbName)
    }

    /** Создаёт базу ровно в схеме версии 2, как её оставила ЛР3. */
    private fun createVersion2Database() {
        val file = context.getDatabasePath(dbName)
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(
                "CREATE TABLE IF NOT EXISTS notes (" +
                    "id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "title TEXT NOT NULL, " +
                    "body TEXT NOT NULL, " +
                    "photo_path TEXT, " +
                    "updated_at INTEGER NOT NULL, " +
                    "tags TEXT NOT NULL DEFAULT '', " +
                    "is_secret INTEGER NOT NULL DEFAULT 0, " +
                    "deleted_at INTEGER)",
            )
            db.execSQL(
                "INSERT INTO notes (id, title, body, photo_path, updated_at, tags, is_secret, deleted_at) " +
                    "VALUES (1, 'Обычная заметка', 'Открытый текст обычной', NULL, 111, 'home work', 0, NULL)",
            )
            db.execSQL(
                "INSERT INTO notes (id, title, body, photo_path, updated_at, tags, is_secret, deleted_at) " +
                    "VALUES (2, 'Секретный заголовок', 'hunter2', '/photos/secret.jpg', 222, 'bank pin-1', 1, NULL)",
            )
            db.version = 2
        }
    }

    private fun openMigrated(): NotesDatabase =
        Room.databaseBuilder(context, NotesDatabase::class.java, dbName)
            .addMigrations(
                NotesDatabase.MIGRATION_1_2,
                NotesDatabase.MIGRATION_2_3(cipher),
            )
            .build()

    @Test
    fun migration_movesSecretFieldsToCiphertext_andKeepsOrdinaryNote() = runBlocking {
        createVersion2Database()

        val migrated = openMigrated()
        try {
            // ---------- обычная заметка: всё как было ----------
            val ordinary = migrated.noteDao().getById(1)
            assertNotNull(ordinary)
            assertEquals("Обычная заметка", ordinary!!.title)
            assertEquals("Открытый текст обычной", ordinary.body)
            assertEquals("home work", ordinary.tags)
            assertEquals(111L, ordinary.updatedAt)
            assertFalse(ordinary.isSecret)
            assertNull(ordinary.titleEnc)
            assertNull(ordinary.bodyEnc)
            assertNull(ordinary.tagsEnc)

            // ---------- секретная заметка: id/дата/флаг сохранены ----------
            val secret = migrated.noteDao().getById(2)
            assertNotNull("секретная заметка пропала после миграции", secret)
            assertEquals(2L, secret!!.id)
            assertEquals(222L, secret.updatedAt)
            assertEquals("/photos/secret.jpg", secret.photoPath)
            assertTrue(secret.isSecret)
            // Открытый текст из строки удалён.
            assertEquals("", secret.title)
            assertEquals("", secret.body)
            assertEquals("", secret.tags)
            // Шифротекст и IV есть для каждого поля.
            assertNotNull(secret.titleEnc)
            assertNotNull(secret.titleIv)
            assertNotNull(secret.bodyEnc)
            assertNotNull(secret.bodyIv)
            assertNotNull(secret.tagsEnc)
            assertNotNull(secret.tagsIv)

            // ---------- репозиторий возвращает исходные значения ----------
            val repo = RoomNotesRepository(migrated.noteDao(), cipher)
            val decrypted = repo.get(2)
            assertNotNull(decrypted)
            assertEquals(
                Note(
                    id = 2,
                    title = "Секретный заголовок",
                    body = "hunter2",
                    photoPath = "/photos/secret.jpg",
                    updatedAt = 222,
                    tags = listOf("bank", "pin-1"),
                    isSecret = true,
                ),
                decrypted,
            )
        } finally {
            migrated.close()
        }
    }

    @Test
    fun migration_usesDifferentIvForDifferentFields() = runBlocking {
        createVersion2Database()
        val migrated = openMigrated()
        try {
            val secret = migrated.noteDao().getById(2)!!
            // Три поля шифруются тремя отдельными операциями — IV не должны совпасть.
            assertEquals(3, setOf(
                secret.titleIv!!.toList(),
                secret.bodyIv!!.toList(),
                secret.tagsIv!!.toList(),
            ).size)
            // Заголовок не равен открытому тексту даже по размеру: GCM добавляет тег.
            assertTrue(secret.titleEnc!!.size > "Секретный заголовок".toByteArray().size)
        } finally {
            migrated.close()
        }
    }
}
