package edu.androidsec.notes.data.template

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import edu.androidsec.notes.crypto.KeystoreFieldCipher
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Шаблон секретной заметки в Preferences DataStore.
 *
 * Проверяем, что шаблон читается обратно и что в файле DataStore нет открытого текста:
 * там лежат только Base64 от шифротекста и IV.
 */
@RunWith(AndroidJUnit4::class)
class SecretTemplateStoreTest {

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val store = SecretTemplateStore(context, KeystoreFieldCipher())
    private val dataStoreFile = File(
        File(context.filesDir, "datastore"),
        "${SecretTemplateStore.FILE_NAME}.preferences_pb",
    )

    @Before
    fun setUp() = runBlocking {
        store.clear()
    }

    @After
    fun tearDown() = runBlocking {
        store.clear()
    }

    @Test
    fun savedTemplate_isReadBack() = runBlocking {
        val template = "План: проверить пароли\nи включить двухфакторную аутентификацию 🔒"
        store.save(template)

        assertEquals(template, store.load())
    }

    @Test
    fun templateFile_doesNotContainPlainText() = runBlocking {
        val template = "уникальный-маркер-шаблона-12345"
        store.save(template)
        assertTrue("файл DataStore должен существовать", dataStoreFile.isFile)

        val bytes = dataStoreFile.readBytes()
        val asText = bytes.toString(Charsets.UTF_8)
        assertFalse("в DataStore не должно быть открытого шаблона", asText.contains(template))
        assertFalse(asText.contains("уникальный-маркер"))
    }

    @Test
    fun overwriteAndClear_work() = runBlocking {
        store.save("первый")
        store.save("второй")
        assertEquals("второй", store.load())

        store.clear()
        assertEquals("", store.load())
    }
}
