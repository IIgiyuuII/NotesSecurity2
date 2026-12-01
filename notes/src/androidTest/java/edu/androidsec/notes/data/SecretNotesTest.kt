package edu.androidsec.notes.data

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import edu.androidsec.notes.crypto.KeystoreFieldCipher
import edu.androidsec.notes.data.db.NoteDao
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

@RunWith(AndroidJUnit4::class)
class SecretNotesTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val cipher = KeystoreFieldCipher()
    private lateinit var db: NotesDatabase
    private lateinit var dao: NoteDao
    private lateinit var repo: RoomNotesRepository

    @Before
    fun setUp() {
        db = Room.inMemoryDatabaseBuilder(context, NotesDatabase::class.java).build()
        dao = db.noteDao()
        repo = RoomNotesRepository(dao, cipher)
    }

    @After
    fun tearDown() {
        db.close()
    }

    @Test
    fun secretFlagAndTags_surviveSaveAndLoad() = runBlocking {
        val id = repo.save(Note(title = "Пароли", body = "hunter2", tags = listOf("bank", "pin-1"), isSecret = true))

        val loaded = repo.get(id)
        assertNotNull(loaded)
        assertTrue(loaded!!.isSecret)
        assertEquals(listOf("bank", "pin-1"), loaded.tags)
        assertEquals("hunter2", loaded.body)
    }

    @Test
    fun ordinaryNote_isNotSecretByDefault() = runBlocking {
        val id = repo.save(Note(title = "Обычная"))
        assertFalse(repo.get(id)!!.isSecret)
    }

    /** Сырая строка базы: то, что увидит человек с доступом к файлу notes.db. */
    private fun rawRow(id: Long, vararg columns: String): Array<Any?> {
        val sql = "SELECT ${columns.joinToString()} FROM notes WHERE id = ?"
        db.openHelper.readableDatabase.query(sql, arrayOf<Any>(id)).use { cursor ->
            assertTrue("нет строки $id", cursor.moveToFirst())
            return Array(columns.size) { index ->
                when (cursor.getType(index)) {
                    android.database.Cursor.FIELD_TYPE_NULL -> null
                    android.database.Cursor.FIELD_TYPE_BLOB -> cursor.getBlob(index)
                    else -> cursor.getString(index)
                }
            }
        }
    }

    @Test
    fun secretNote_isStoredOnlyAsCiphertext() = runBlocking {
        val id = repo.save(
            Note(title = "Пароль от банка", body = "hunter2", tags = listOf("bank", "pin-1"), isSecret = true),
        )

        val row = rawRow(
            id,
            "title", "body", "tags",
            "title_enc", "title_iv", "body_enc", "body_iv", "tags_enc", "tags_iv",
        )
        // Открытых полей в строке нет.
        assertEquals("", row[0])
        assertEquals("", row[1])
        assertEquals("", row[2])
        // Для каждого поля есть шифротекст и свой IV (12 байт для GCM).
        for (index in 3..8 step 2) {
            val ciphertext = row[index] as? ByteArray
            assertNotNull("нет шифротекста в колонке $index", ciphertext)
            assertTrue(ciphertext!!.isNotEmpty())
        }
        for (index in 4..8 step 2) {
            assertEquals("IV должен быть 12 байт", 12, (row[index] as ByteArray).size)
        }

        // А через репозиторий заметка читается как обычно: расшифровка прозрачна для UI.
        val loaded = repo.get(id)!!
        assertEquals("Пароль от банка", loaded.title)
        assertEquals("hunter2", loaded.body)
        assertEquals(listOf("bank", "pin-1"), loaded.tags)
    }

    @Test
    fun ordinaryNote_staysInPlainText() = runBlocking {
        val id = repo.save(Note(title = "Обычная", body = "открытый текст", tags = listOf("home")))

        val row = rawRow(id, "title", "body", "tags", "title_enc", "body_enc", "tags_enc")
        assertEquals("Обычная", row[0])
        assertEquals("открытый текст", row[1])
        assertEquals("home", row[2])
        assertNull(row[3])
        assertNull(row[4])
        assertNull(row[5])
    }

    @Test
    fun markingOrdinaryNoteSecret_encryptsFields_andUnmarkingRestoresPlainText() = runBlocking {
        val id = repo.save(Note(title = "Стала секретной", body = "текст", tags = listOf("tag-1")))
        val ordinary = repo.get(id)!!

        repo.save(ordinary.copy(isSecret = true))
        val secretRow = rawRow(id, "title", "body", "tags", "title_enc", "body_enc", "tags_enc")
        assertEquals("", secretRow[0])
        assertEquals("", secretRow[1])
        assertEquals("", secretRow[2])
        assertNotNull(secretRow[3])
        assertNotNull(secretRow[4])
        assertNotNull(secretRow[5])
        val secret = repo.get(id)!!
        assertTrue(secret.isSecret)
        assertEquals("Стала секретной", secret.title)
        assertEquals("текст", secret.body)
        assertEquals(listOf("tag-1"), secret.tags)

        // Снятие признака возвращает открытые поля: заметка снова обычная.
        repo.save(secret.copy(isSecret = false))
        val plainRow = rawRow(id, "title", "body", "tags", "title_enc", "body_enc", "tags_enc")
        assertEquals("Стала секретной", plainRow[0])
        assertEquals("текст", plainRow[1])
        assertEquals("tag-1", plainRow[2])
        assertNull(plainRow[3])
        assertNull(plainRow[4])
        assertNull(plainRow[5])
    }

    @Test
    fun everySave_usesFreshIv() = runBlocking {
        val id = repo.save(Note(title = "Один и тот же текст", body = "body", isSecret = true))
        val first = rawRow(id, "title_iv", "body_iv", "tags_iv")
        repo.save(repo.get(id)!!)
        val second = rawRow(id, "title_iv", "body_iv", "tags_iv")

        for (index in 0..2) {
            assertFalse(
                "IV поля $index не должен повторяться при новой операции шифрования",
                (first[index] as ByteArray).contentEquals(second[index] as ByteArray),
            )
        }
    }

    @Test
    fun titlesProvider_doesNotExposeSecretOrDeletedNotes() = runBlocking {
        repo.save(Note(title = "Открытая"))
        repo.save(Note(title = "Секретная", isSecret = true))
        val deletedId = repo.save(Note(title = "Удалённая"))
        repo.softDelete(deletedId)

        // Именно этот запрос вызывает ContentProvider для клиентского приложения.
        assertEquals(listOf("Открытая"), dao.titlesBlocking().map { it.title })
    }
}
