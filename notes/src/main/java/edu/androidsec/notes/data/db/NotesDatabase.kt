package edu.androidsec.notes.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import edu.androidsec.notes.crypto.FieldCipher

@Database(entities = [NoteEntity::class], version = 3, exportSchema = false)
abstract class NotesDatabase : RoomDatabase() {

    abstract fun noteDao(): NoteDao

    companion object {
        private const val NAME = "notes.db"

        /**
         * Версия 1 → 2: теги, признак «секретная» и метка отложенного удаления.
         *
         * ALTER TABLE ... ADD COLUMN не трогает существующие строки, поэтому все заметки,
         * созданные до обновления, сохраняются: они получают значения по умолчанию
         * (без тегов, не секретная, не удалена). DEFAULT здесь должен совпадать
         * с defaultValue в NoteEntity, иначе Room при открытии сочтёт схему неверной.
         * fallbackToDestructiveMigration не используется: потеря данных недопустима.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE notes ADD COLUMN tags TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE notes ADD COLUMN is_secret INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE notes ADD COLUMN deleted_at INTEGER")
            }
        }

        /**
         * Версия 2 → 3: заголовок, текст и теги секретных заметок переезжают в шифротекст.
         *
         * 1. Добавляем по паре колонок (шифротекст + IV) на каждое из трёх полей.
         * 2. В ОДНОЙ транзакции (миграция Room и так выполняется в транзакции; своя
         *    beginTransaction нужна, чтобы чтение и очистка шли атомарно) для каждой строки
         *    с is_secret = 1 шифруем поля ключом из AndroidKeyStore и записываем результат,
         *    а прежние открытые title/body/tags очищаем.
         * 3. Строки обычных заметок не трогаем: у них открытые поля остаются как были,
         *    а `*_enc` / `*_iv` — null.
         *
         * id, updated_at, photo_path, tags, deleted_at и is_secret сохраняются. Если миграция
         * упадёт посередине, транзакция откатится целиком и база останется версии 2.
         *
         * PRAGMA secure_delete заставляет SQLite затирать освобождённые участки страниц:
         * старый открытый текст не останется в файле после UPDATE.
         */
        fun MIGRATION_2_3(cipher: FieldCipher): Migration = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.beginTransaction()
                try {
                    // PRAGMA возвращает строку результата, поэтому выполняем его через query,
                    // а не execSQL (execSQL на API 36 бросает «Queries can be performed...»).
                    db.query("PRAGMA secure_delete = ON").use { it.moveToFirst() }
                    db.execSQL("ALTER TABLE notes ADD COLUMN title_enc BLOB")
                    db.execSQL("ALTER TABLE notes ADD COLUMN title_iv BLOB")
                    db.execSQL("ALTER TABLE notes ADD COLUMN body_enc BLOB")
                    db.execSQL("ALTER TABLE notes ADD COLUMN body_iv BLOB")
                    db.execSQL("ALTER TABLE notes ADD COLUMN tags_enc BLOB")
                    db.execSQL("ALTER TABLE notes ADD COLUMN tags_iv BLOB")

                    val secretRows = mutableListOf<SecretRow>()
                    db.query(
                        "SELECT id, title, body, tags FROM notes WHERE is_secret = 1",
                    ).use { cursor ->
                        while (cursor.moveToNext()) {
                            secretRows += SecretRow(
                                id = cursor.getLong(0),
                                title = cursor.getString(1).orEmpty(),
                                body = cursor.getString(2).orEmpty(),
                                tags = cursor.getString(3).orEmpty(),
                            )
                        }
                    }
                    // Курсор уже закрыт: UPDATE не конфликтует с открытым чтением.
                    for (row in secretRows) encryptSecretRow(db, row, cipher)

                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
        }

        private data class SecretRow(
            val id: Long,
            val title: String,
            val body: String,
            val tags: String,
        )

        private fun encryptSecretRow(
            db: SupportSQLiteDatabase,
            row: SecretRow,
            cipher: FieldCipher,
        ) {
            val encryptedTitle = cipher.encrypt(FieldCipher.TITLE, row.title)
            val encryptedBody = cipher.encrypt(FieldCipher.BODY, row.body)
            val encryptedTags = cipher.encrypt(FieldCipher.TAGS, row.tags)

            db.execSQL(
                "UPDATE notes SET title = '', body = '', tags = '', " +
                    "title_enc = ?, title_iv = ?, body_enc = ?, body_iv = ?, " +
                    "tags_enc = ?, tags_iv = ? WHERE id = ?",
                arrayOf(
                    encryptedTitle.ciphertext,
                    encryptedTitle.iv,
                    encryptedBody.ciphertext,
                    encryptedBody.iv,
                    encryptedTags.ciphertext,
                    encryptedTags.iv,
                    row.id,
                ),
            )
        }

        fun create(context: Context, cipher: FieldCipher): NotesDatabase =
            Room.databaseBuilder(context.applicationContext, NotesDatabase::class.java, NAME)
                .addMigrations(MIGRATION_1_2, MIGRATION_2_3(cipher))
                .addCallback(SeedCallback)
                .build()
    }

    /**
     * Стартовые данные: три заметки с id 1, 2, 3, чтобы ссылке `notes://note/1`
     * было что открывать сразу после установки.
     */
    private object SeedCallback : Callback() {
        override fun onCreate(db: SupportSQLiteDatabase) {
            val now = System.currentTimeMillis()
            db.execSQL(
                "INSERT INTO notes (id, title, body, photo_path, updated_at) VALUES " +
                    "(1, 'Подготовиться к защите ЛР2', " +
                    "'Проверить каждую точку входа через adb: am start, am broadcast, content query.', NULL, ${now - 2000}), " +
                    "(2, 'Прочитать лекцию 6', " +
                    "'Явные и неявные интенты, android:exported, PendingIntent и FLAG_IMMUTABLE.', NULL, ${now - 1000}), " +
                    "(3, 'Список покупок', " +
                    "'Молоко, хлеб, кофе.', NULL, $now)"
            )
        }
    }
}
