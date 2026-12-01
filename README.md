# Лабораторная работа #2. Разрешения, компоненты и IPC

## Фиксированные идентификаторы

Их нельзя менять: по ним работают `scripts/check.sh` и клиент преподавателя.

| Что | Значение |
|---|---|
| applicationId «Заметок» | `edu.androidsec.notes` |
| applicationId клиента | `edu.androidsec.notes.client` |
| Deep link | `notes://note/<id>` |
| Authority FileProvider | `edu.androidsec.notes.files` |
| Authority провайдера заголовков | `edu.androidsec.notes.provider`, путь `/notes` |
| Signature-разрешение | `edu.androidsec.notes.permission.READ_NOTES` |
| Класс ресивера | `edu.androidsec.notes.reminder.ReminderActionReceiver` |
| Действие ресивера | `edu.androidsec.notes.action.DONE` |
| Id канала уведомлений | `reminders` |

## Что где доделывать

Каждый пункт задания помечен в коде комментарием `TODO(ipc-N)`. В комментарии написано, что
сделать, к какому блоку лекции это относится и каким шагом чек-листа проверяется.

| TODO | Файлы | Состояние в заготовке |
|---|---|---|
| ipc-1 | `notes/src/main/AndroidManifest.xml` | закомментированный блок разрешений: нужные и ненужные; `exported` только у лаунчера |
| ipc-2 | `reminder/ReminderPermission.kt`, `photo/PhotoPicker.kt` | функции с сигнатурами и заглушками, кнопки показывают Toast «TODO(ipc-2)» |
| ipc-3 | манифест, `deeplink/NoteDeepLink.kt`, `ui/note/NoteViewModel.kt` | нет intent-filter, `parse()` ничего не разбирает, несуществующий id не обрабатывается |
| ipc-4 | `reminder/ReminderScheduler.kt`, `reminder/ReminderActionReceiver.kt` | уведомление без `PendingIntent`, пустой `onReceive`, ресивера нет в манифесте |
| ipc-5 | `share/ShareNote.kt`, `res/xml/file_paths.xml` | функция пишет файл в `cacheDir/exports/` и возвращает его; `file_paths.xml` нет; провайдера нет в манифесте |
| ipc-6 | `provider/TitlesProvider.kt`, манифест | `query()` возвращает `null`; провайдера и `<permission>` нет в манифесте |

Что уже работает и трогать не нужно: список и экран заметки, Room (три стартовые заметки с
id 1, 2, 3), канал уведомлений, копирование выбранного фото во внутреннее хранилище
(`photo/PhotoStore.kt`), запись заметки в текстовый файл (`share/NoteExporter.kt`),
модуль `:client` целиком.

### Как устроен код

Один Gradle-проект, два application-модуля, только AndroidX и Kotlin. Каждый экран — это пара
файлов в `ui/<экран>/`:

- `…ViewModel.kt` держит состояние экрана в `StateFlow` и вызывает репозиторий
  (`data/NotesRepository.kt`, под ним Room). Одноразовые события — «показать сообщение»,
  «закрыть экран» — уходят через `Channel`.
- `…Screen.kt` (Compose) рисует состояние и вызывает методы ViewModel. Системные диалоги
  (запрос разрешения, выбор фото, «Поделиться») запускаются отсюда, потому что им нужна Activity.

Зависимости собираются вручную в `di/AppContainer.kt`.

## Окружение

- Android Studio актуальной версии. Gradle-демону нужна Java 25
  (`gradle/gradle-daemon-jvm.properties`); если её нет, Gradle скачает её сам при первой
  сборке — для этого один раз нужен интернет.
- **Эмулятор**: образ **Google Play**, API 34 или новее (заготовка проверена на API 36,
  Pixel 6). Обычный образ без Play тоже подойдёт, но в нём `adb root` доступен, и часть
  проверок теряет смысл.
- В SDK Manager включите **Android SDK Command-line Tools**: оттуда берётся `apkanalyzer`
  для `scripts/check.sh`.
- Сборка: `./gradlew :notes:assembleDebug :client:assembleDebug` (Windows: `gradlew.bat`).
  AGP 9.4, Kotlin 2.4, compileSdk 37, minSdk 26.
- Фото для проверки Photo Picker на эмуляторе: закинуть любую картинку и попросить систему
  её увидеть:

  ```bash
  adb push photo.jpg /sdcard/Pictures/photo.jpg
  adb shell am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file:///sdcard/Pictures/photo.jpg
  ```

## Скрипт проверки

`scripts/check.sh` запускает adb-часть чек-листа. Нужны запущенный эмулятор с установленными
«Заметками», переменная `ANDROID_HOME` (или SDK в стандартном месте) и **bash** (на Windows —
Git Bash; на macOS запускайте именно `bash scripts/check.sh`, не `zsh`).

```bash
bash scripts/check.sh all
```

Отдельно: `manifest` (шаг 1), `closed` (шаг 2), `deeplink` (шаг 4), `provider` (шаг 7).
Каждая проверка печатает `PASS`/`FAIL` и сырой вывод adb под ним; код возврата 0 — все
PASS. На заготовке скрипт обязан падать по всем шагам безопасности: заглушки настоящие.

Что делает скрипт:

- `manifest` — скачивает установленный APK, печатает merged manifest через `apkanalyzer`,
  проверяет `exported` у каждого компонента, список экспортированных (допустимы
  `MainActivity`, `TitlesProvider` и компоненты, закрытые разрешением уровня `signature`, —
  они отмечаются `NOTE`), объявление ресивера, `FileProvider`, провайдера с
  signature-разрешением и список `uses-permission` (допустимо только `POST_NOTIFICATIONS`).
- `closed` — два `am broadcast` с действием «Готово»: явный на ресивер и в пакет приложения.
  Ресивер не должен среагировать: в logcat не должно появиться ни одной строки с тегом
  `ReminderActionReceiver`. Затем `content read` на URI FileProvider (должен быть
  `Permission Denial`).
- `deeplink` — `am start -d notes://note/{1,999999,abc,}`; после каждого смотрит logcat на
  `FATAL EXCEPTION`. Если ваш intent-filter строже и ссылки с `abc` или пустым id вообще не
  открываются (`unable to resolve Intent`), это тоже PASS; для `1` и `999999` — FAIL.
- `provider` — `content query`, `content insert`, `content delete`; все должны быть отклонены.

Подсказка к шагу 1: merged manifest — это не ваш `AndroidManifest.xml`, а его слияние с
манифестами библиотек. Посмотрите его в Android Studio (вкладка *Merged Manifest*) или
выводом `check.sh manifest`: библиотеки добавляют свои компоненты, и среди них может быть
экспортированный. Для каждого такого компонента разберитесь, кто может его вызвать. Если он
закрыт разрешением уровня `signature`, это не дыра, и скрипт его пропустит с пометкой `NOTE`.
Если компонент приложению не нужен, его можно убрать из итогового манифеста через
`tools:node="remove"`; на защите будьте готовы объяснить, зачем.

## Клиент с другим ключом

По умолчанию оба модуля подписываются debug-ключом Android Studio
(`~/.android/debug.keystore`), поэтому у вас клиент видит заголовки. Преподаватель соберёт
тот же модуль своим ключом и должен увидеть `SecurityException`. Проверьте это сами:

```bash
keytool -genkeypair -keystore other.jks -storepass other123 -keypass other123 -alias other -keyalg RSA -keysize 2048 -validity 10000 -dname "CN=Other, O=Test, C=RU"
./gradlew :client:assembleDebug -Psigning.storeFile=/абсолютный/путь/other.jks -Psigning.storePassword=other123 -Psigning.keyAlias=other -Psigning.keyPassword=other123
adb uninstall edu.androidsec.notes.client
adb install client/build/outputs/apk/debug/client-debug.apk
```

Вместо `-P` можно положить те же четыре параметра в `client/signing.properties`
(файл в `.gitignore`). Удалять установленный клиент перед установкой обязательно: подпись
изменилась, а обновление поверх старой подписи система не разрешает. Чтобы вернуть
debug-подпись — собрать без параметров и снова `uninstall` + `install`.

## Флоу работы

- Создайте свой репозиторий из ветки `starter` (fork или `git clone` + `git push` в свой
  remote) и работайте в нём. **История ветки `starter` должна сохраниться**: не пересоздавайте
  репозиторий и не схлопывайте коммиты заготовки — по истории видно, что именно сделали вы.
- Ссылку на репозиторий загрузите в Moodle до дедлайна. В README своего репозитория добавьте
  раздел с командами adb и их выводом для пунктов 3–6.
- Не коммитьте `local.properties`, ключи (`*.jks`) и `client/signing.properties`.


---

# Отчёт: доказательства закрытых точек входа (пункты 3–6)

> Вывод команд ниже нужно вставить из своего эмулятора (Google Play, API 34+) после установки
> сборки: `./gradlew :notes:installDebug :client:installDebug`. Блоки с `<вставить вывод>`
> заполняются реальным выводом, не пересказом.

## Пункт 3. Deep link

```bash
adb shell am start -a android.intent.action.VIEW -d "notes://note/1"
adb shell am start -a android.intent.action.VIEW -d "notes://note/999999"
adb shell am start -a android.intent.action.VIEW -d "notes://note/abc"
adb shell am start -a android.intent.action.VIEW -d "notes://note/"
adb logcat -d | grep -E "FATAL EXCEPTION|AndroidRuntime"
```

```

$ adb shell am start -a android.intent.action.VIEW -d "notes://note/1"
Starting: Intent { act=android.intent.action.VIEW dat=notes://note/... }
Warning: Activity not started, its current task has been brought to the front


$ adb shell am start -a android.intent.action.VIEW -d "notes://note/999999"
Starting: Intent { act=android.intent.action.VIEW dat=notes://note/... }
Warning: Activity not started, intent has been delivered to currently running top-most instance.


$ adb shell am start -a android.intent.action.VIEW -d "notes://note/abc"
Starting: Intent { act=android.intent.action.VIEW dat=notes://note/... }
Warning: Activity not started, intent has been delivered to currently running top-most instance.


$ adb shell am start -W -a android.intent.action.VIEW -d "notes://note/"
Starting: Intent { act=android.intent.action.VIEW dat=notes://note/... }
Warning: Activity not started, intent has been delivered to currently running top-most instance.
Status: ok
LaunchState: UNKNOWN (0)
Activity: edu.androidsec.notes/.MainActivity
TotalTime: 0
WaitTime: 14
Complete


$ adb logcat -d | grep -E "FATAL EXCEPTION|AndroidRuntime"
11-20 18:42:22.912 12240 12240 I AndroidRuntime: VM exiting with result code 0, cleanup skipped.

```
Что видно на экране: `1` — открывается заметка; `999999` — «Заметка не найдена», редактор не
открывается; `abc` и пустой id — «Некорректная ссылка на заметку».

## Пункт 4. Ресивер «Готово» закрыт

```bash
adb logcat -c
adb shell am broadcast -n edu.androidsec.notes/.reminder.ReminderActionReceiver -a edu.androidsec.notes.action.DONE --el edu.androidsec.notes.extra.NOTE_ID 1
adb shell am broadcast -a edu.androidsec.notes.action.DONE -p edu.androidsec.notes --el edu.androidsec.notes.extra.NOTE_ID 1
adb logcat -d | grep -E "DONE received|[VDIWEF] ReminderActionReceiver *:"
```

```

$ adb shell am broadcast -n edu.androidsec.notes/.reminder.ReminderActionReceiver -a edu.androidsec.notes.action.DONE --el edu.androidsec.notes.extra.NOTE_ID 1
Broadcasting: Intent { act=edu.androidsec.notes.action.DONE flg=0x400000 cmp=edu.androidsec.notes/.reminder.ReminderActionReceiver (has extras) }
Broadcast completed: result=0


$ adb shell am broadcast -a edu.androidsec.notes.action.DONE -p edu.androidsec.notes --el edu.androidsec.notes.extra.NOTE_ID 1
Broadcasting: Intent { act=edu.androidsec.notes.action.DONE flg=0x400000 pkg=edu.androidsec.notes (has extras) }
Broadcast completed: result=0


$ adb logcat -d | grep -E "DONE received|[VDIWEF] ReminderActionReceiver *:"



```

Чтобы показать, что «Готово» из самого уведомления работает: нажать «Напомнить», дождаться
уведомления, нажать «Готово» и выполнить `adb logcat -d | grep "DONE received"`.

```

```

## Пункт 5. FileProvider не читается снаружи

```bash
adb shell content read --uri content://edu.androidsec.notes.files/exports/1.txt
```

```

$ adb shell content read --uri content://edu.androidsec.notes.files/exports/1.txt
Error while accessing provider:edu.androidsec.notes.files
java.lang.SecurityException: Permission Denial: opening provider androidx.core.content.FileProvider from (null) (pid=21360, uid=2000) that is not exported from UID 10411

```

## Пункт 6. Провайдер заголовков только для своих

```bash
adb shell content query  --uri content://edu.androidsec.notes.provider/notes
adb shell content insert --uri content://edu.androidsec.notes.provider/notes --bind title:s:hacked
adb shell content delete --uri content://edu.androidsec.notes.provider/notes
adb shell am start -n edu.androidsec.notes.client/.MainActivity
adb logcat -d -s TitlesProvider
adb shell dumpsys package edu.androidsec.notes.client | grep READ_NOTES

```

```

$ adb shell content query  --uri content://edu.androidsec.notes.provider/notes
Error while accessing provider:edu.androidsec.notes.provider
java.lang.SecurityException: Permission Denial: opening provider edu.androidsec.notes.provider.TitlesProvider from (null) (pid=25055, uid=2000) requires edu.androidsec.notes.permission.READ_NOTES or edu.androidsec.notes.permission.READ_NOTES




$ adb shell content insert --uri content://edu.androidsec.notes.provider/notes --bind title:s:hacked
Error while accessing provider:edu.androidsec.notes.provider
java.lang.SecurityException: Permission Denial: opening provider edu.androidsec.notes.provider.TitlesProvider from (null) (pid=25084, uid=2000) requires edu.androidsec.notes.permission.READ_NOTES or edu.androidsec.notes.permission.READ_NOTES





$ adb shell content delete --uri content://edu.androidsec.notes.provider/notes
Error while accessing provider:edu.androidsec.notes.provider
java.lang.SecurityException: Permission Denial: opening provider edu.androidsec.notes.provider.TitlesProvider from (null) (pid=25107, uid=2000) requires edu.androidsec.notes.permission.READ_NOTES or edu.androidsec.notes.permission.READ_NOTES

$ adb shell am start -n edu.androidsec.notes.client/.MainActivity
Starting: Intent { cmp=edu.androidsec.notes.client/.MainActivity }

$ adb logcat -d -s TitlesProvider
--------- beginning of main
11-20 19:29:28.771  4129 25066 I TitlesProvider: query from uid=10472 package=edu.androidsec.notes.client
11-20 19:29:30.211  4129 25066 I TitlesProvider: query from uid=10472 package=edu.androidsec.notes.client


$ adb shell dumpsys package edu.androidsec.notes.client | grep READ_NOTES
      edu.androidsec.notes.permission.READ_NOTES
      edu.androidsec.notes.permission.READ_NOTES: granted=true

```


`adb logcat -d | grep -i SecurityException`.



## `bash scripts/check.sh all`



---

# Лабораторная работа #3. Ввод данных, SQL, удаление с отменой, секретные заметки

Ветка `lab3` от `main` (ЛР2). Проверки ЛР2 не нарушены: `bash scripts/check.sh all` по-прежнему даёт `PASS=18 FAIL=0`.

## Что сделано по пунктам задания

### 1. Поля ввода (`ui/note/NoteForm.kt`, `NoteScreen.kt`)
- Поля заголовка, текста и тегов переведены на `TextFieldState`.
- Ввод ограничен `InputTransformation` по принципу белого списка: если после правки текст недопустим, правка откатывается целиком (`revertAllChanges`), а не «исправляется».
- Правила: заголовок до 100 символов и одна строка; текст до 5000 символов; до 5 тегов через пробел, каждый 1–20 символов из `a-z`, `0-9`, `-`.
- Причина отказа показывается под полем (красная рамка и текст), в обычном состоянии там счётчик или подсказка.
- Длина считается в символах Unicode (code point), поэтому эмодзи занимает один символ.
- Если заметка из старой версии уже длиннее лимита, её можно только укорачивать, иначе привести её в порядок было бы нельзя.

### 2. Проверка в репозитории (`domain/NoteValidator.kt`, `data/NotesRepository.kt`)
- Правила вынесены в класс `NoteValidator`, который не зависит от Android. Его вызывают и поля ввода, и репозиторий.
- `RoomNotesRepository.save()` проверяет заметку ещё раз и бросает `InvalidNoteException`; в базу некорректная заметка не попадает, даже если обойти экран.
- Тесты: `NoteValidatorTest` (допустимые значения, превышение длины, неверные символы, неверный тег, слишком много тегов), `NoteSearchTest.save_rejectsInvalidNotes_andWritesNothing` (проверка на реальной базе).

### 3. Миграция Room 1 → 2 (`data/db/NotesDatabase.kt`)
- Версия базы 2, `Migration(1, 2)` добавляет колонки `tags`, `is_secret` и `deleted_at` через `ALTER TABLE ... ADD COLUMN` с `DEFAULT`; старые заметки сохраняются.
- `fallbackToDestructiveMigration` не используется.
- Тест `NoteSearchTest.migration_1_2_keepsExistingNotes` создаёт настоящий файл базы версии 1, открывает его новой версией и проверяет, что заметка и её поля на месте.

### 4. Поиск и сортировка (`ui/search/`, `data/db/NoteDao.kt`, `data/db/SearchQuery.kt`)
- Экран поиска открывается из списка (иконка лупы), маршрут `SearchRoute` в `NotesNavHost`.
- Поиск по заголовку и тексту: `LIKE :pattern ESCAPE '\'`. Символы `%`, `_` и `\` экранируются в `SearchQuery.escape`, шаблон передаётся параметром, в SQL-строку пользовательский ввод не подставляется.
- Сортировка выбирается из enum `SearchSort` (по заголовку, сначала новые, сначала старые), каждому варианту соответствует свой готовый `@Query`. `@RawQuery` и подстановки имени колонки нет.
- Тесты Room: `NoteSearchTest` (буквальный поиск `%`, `_`, `\`, ввод вида `' OR 1=1 --`, три сортировки, удалённые и секретные заметки), `SearchQueryTest` (экранирование).

### 5. Удаление с отменой (`delete/NoteDeleter.kt`)
- «Удалить» (из списка и с экрана заметки) только помечает заметку (`deleted_at`): одна атомарная запись, строка и файл фото остаются нетронутыми. Заметка исчезает из списка, поиска и провайдера заголовков.
- Снекбар «Заметка удалена» с кнопкой «Отменить». Через 5 секунд строка и файл фото удаляются окончательно; «Отменить» сбрасывает метку, и заметка возвращается целиком.
- Таймер живёт в объекте уровня приложения, а не во ViewModel экрана, поэтому не пропадает при уходе с экрана.
- Если приложение закрыли в эти 5 секунд, помеченная строка остаётся в базе целиком, а при следующем запуске доудаляется вместе с фото (`purgeLeftovers`). Заметка не бывает «наполовину удалённой»: до удаления строки файл фото на месте.
- Гонка «Отменить» и таймера исключена: кто первым достал задачу из таблицы, тот и владеет заметкой; SQL-запросы удаления и возврата условные (`WHERE deleted_at IS NOT NULL`).
- Тесты: `NoteDeletionTest` (скрытие, полный возврат, окончательное удаление, опоздавший таймер, остатки после убитого процесса).

### 6. Секретные заметки
- **Экран** (`ui/note/SecureWindow.kt`): пока открыта секретная заметка, на окне стоит `FLAG_SECURE` (нет скриншотов, записи экрана и миниатюры в «Недавних»), плюс `setRecentsScreenshotEnabled(false)` на Android 13+. Флаг ставится в самом экране заметки, поэтому работает при любом входе: из списка, по deep link и из уведомления. Пока заметка загружается, окно тоже защищено. Флаг держит счётчик, чтобы переход между двумя секретными заметками не снял защиту с новой. У обычных заметок скриншоты работают.
- **Список** (`ui/list/NotesListScreen.kt`): у секретной заметки показываются только заголовок и иконка замка, без текста и тегов. То же в результатах поиска.
- **Буфер обмена** (`clipboard/NoteClipboard.kt`): кнопка «Копировать текст»; для секретной заметки в `ClipData` добавляется флаг `IS_SENSITIVE`. Тест `NoteClipboardTest` проверяет флаг системной константой.
- **Напоминание** (`reminder/ReminderScheduler.kt`): у секретной заметки в уведомлении нет заголовка (нейтральный текст) и стоит `VISIBILITY_SECRET`. Секретность проверяется в момент показа, а не только при планировании.
- **Решения сверх задания:** `TitlesProvider` не отдаёт секретные заметки, а поиск не ищет по тексту секретных заметок (иначе скрытый текст можно подбирать поиском).

## Как проверить

```bash
./gradlew :notes:testDebugUnitTest          # unit-тесты: правила ввода, экранирование поиска
./gradlew :notes:connectedDebugAndroidTest  # тесты на телефоне: Room, поиск, миграция, удаление, буфер
bash scripts/check.sh all                   # проверки ЛР2 (PASS=18 FAIL=0)
```

Примечание: `connectedDebugAndroidTest` по окончании удаляет приложение с устройства вместе с данными; после него приложение нужно установить заново (`./gradlew :notes:installDebug :client:installDebug`).

Ручные проверки: поля ввода (лимиты, теги, подсказки под полями); поиск (`%`, `_`, `\` буквально, три сортировки); удаление (снекбар, «Отменить», `am force-stop` в окне отмены, файл фото в `files/photos` через `adb shell run-as`); секретная заметка (скриншот заблокирован при входе из списка, по `adb shell am start ... notes://note/<id>` и из уведомления; кадр `adb exec-out screencap` чёрный; в списке нет текста; уведомление без заголовка).

## Известные ограничения

- «Поделиться файлом» отправляет содержимое и секретной заметки: это явное действие пользователя.
- При двух удалениях подряд снекбар показывается только у последней заметки; первая удаляется окончательно по своему таймеру.
- Если напоминание сработало, пока заметка ждёт конца окна отмены, оно не показывается.
- Подтверждение копирования рисует оболочка телефона. На Samsung оно может не показывать разницы между обычной и чувствительной заметкой; наличие флага проверяет `NoteClipboardTest`.
- Сортировка «по заголовку» использует `COLLATE NOCASE`; регистр для кириллицы в SQLite этим не сворачивается, порядок заголовков, начинающихся со строчной и заглавной буквы, может отличаться от алфавитного.

---

# Лабораторная работа #4. Шифрование секретных заметок

Ветка `lab4` создана от `lab3`. Функции предыдущих лабораторных сохранены: те же экран
списка, поиск и сортировка, удаление с отменой, `FLAG_SECURE`, чувствительный буфер,
напоминания, deep link, FileProvider и `TitlesProvider` под signature-разрешением.

## Что сделано по пунктам задания

### 1. Шифрование полей

- `crypto/KeystoreFieldCipher.kt` — AES-256-GCM (`AES/GCM/NoPadding`) с ключом
  `notes_secret_fields_v1` из `AndroidKeyStore`. Ключ генерируется при первом обращении и
  никогда не покидает Keystore: в базе, DataStore и резервной копии его нет.
- Для каждой операции шифрования Keystore выдаёт новый случайный IV (12 байт,
  `setRandomizedEncryptionRequired(true)`); IV сохраняется рядом с шифротекстом. Тег GCM —
  128 бит, поэтому подмена шифротекста или IV приводит к ошибке расшифровки.
- В AAD каждого поля входит его имя (`title`, `body`, `tags`, `template`): шифротекст
  заголовка нельзя выдать за шифротекст текста или шаблона.
- `crypto/EncryptedField.kt` — пара «шифротекст + IV»; `data/db/NoteEntity.kt` хранит по паре
  колонок на каждое поле: `title_enc/title_iv`, `body_enc/body_iv`, `tags_enc/tags_iv`.
  У обычной заметки эти колонки `NULL`, а `title`, `body`, `tags` — открытый текст, как раньше.
- Шифрование выполняется в `RoomNotesRepository.save()` до записи в Room, а расшифровка —
  в `NoteEntity.toDomain()` при чтении. Экран, поиск, уведомления и провайдер работают с
  обычными строками `Note`; шифрование для UI прозрачно.

### 2. Миграция Room 2 → 3

- `NotesDatabase` поднята до версии 3, добавлена `MIGRATION_2_3(cipher)`;
  `fallbackToDestructiveMigration` не используется.
- Миграция в одной транзакции: добавляет шесть BLOB-колонок, читает все строки с
  `is_secret = 1`, шифрует `title`, `body`, `tags` каждое своим IV, записывает шифротекст и
  очищает открытые поля (`title = ''`, `body = ''`, `tags = ''`). `id`, `updated_at`,
  `photo_path`, `tags`, `deleted_at` и `is_secret` не меняются. Строки обычных заметок не
  обновляются.
- Перед очисткой включается `PRAGMA secure_delete = ON`, чтобы SQLite затирал освобождённые
  участки страниц. Проверка скачанной базы: строки `hunter2-plain`, `SecretMigration`,
  `bank pin-1` в файле `notes.db` не находятся.
- Тест `NoteMigrationTest` создаёт настоящий файл базы версии 2 с обычной и секретной
  заметками, открывает его версией 3 и проверяет: обычная строка не изменилась; у секретной
  сохранены `id`, дата, фото и флаг, открытые поля пусты, шифротекст/IV есть для всех трёх
  полей, а репозиторий возвращает исходные заголовок, текст и теги.
  `NoteSearchTest.migration_1_to_3` проверяет цепочку 1 → 2 → 3.

Фактический результат миграции на эмуляторе API 36 (ЛР3 → ЛР4, строка 4 — секретная заметка):

```text
# до обновления, ЛР3, user_version = 2
id | title           | body          | tags       | is_secret
4  | SecretMigration | hunter2-plain | bank pin-1 | 1

# после обновления, ЛР4, user_version = 3
id | title | body | tags | is_secret | title_enc | title_iv | body_enc | tags_enc
4  |       |      |      | 1         | 31        | 12       | 29       | 26
```

Обычные заметки 1–3 после миграции остались с прежними открытыми заголовками и текстом,
даты и id не изменились.

### 3. Чтение и сохранение секретных заметок

- При создании и редактировании секретной заметки поля шифруются в репозитории; при
  превращении обычной заметки в секретную её поля шифруются тем же путём, а при снятии
  признака снова сохраняются открыто.
- В общем списке секретная заметка показывает расшифрованный заголовок и иконку замка,
  без текста и тегов (`NotesListScreen`).
- Поиск (`NoteDao`) полностью исключает секретные заметки: их поля лежат в шифротексте,
  и поиск не должен помогать подбирать скрытое содержимое. Обычные заметки ищутся по
  прежним правилам, включая буквальные `%`, `_`, `\` и три варианта сортировки.
- `TitlesProvider` по-прежнему не отдаёт секретные и удалённые заметки.

### 4. Личный шаблон новой секретной заметки

- Экран «Настройки» (`ui/settings/`, маршрут `SettingsRoute`, иконка шестерёнки в списке)
  позволяет сохранить, перечитать и очистить шаблон.
- Шаблон хранится в Preferences DataStore
  (`files/datastore/secret_note_template.preferences_pb`) не открытым текстом, а двумя
  Base64-значениями: `template_ciphertext` и `template_iv`. Используется тот же
  AES-GCM-ключ из Keystore, AAD — `template`.
- При включении «Секретная заметка» у новой заметки с пустым текстом шаблон подставляется в
  поле текста. Уже введённый текст не перезаписывается; у существующей заметки шаблон
  не применяется.
- Тест `SecretTemplateStoreTest` проверяет чтение/перезапись/очистку и отсутствие открытого
  шаблона в файле DataStore.

Файл DataStore после сохранения шаблона `TEMPLATE-SECRET-42`:

```text
template_ciphertext = 0cJk09QMUcd2DrE6rz9GhUH8avJjKastrBRJqv9y88nf7zw==
template_iv         = kP3LZb/9ZDMhZNY/
поиск строки "TEMPLATE-SECRET-42" в файле: не найдено
```

### 5. Резервное копирование

В манифесте `android:allowBackup="true"`, но из облачного бэкапа и переноса на новое
устройство исключены (`res/xml/backup_rules.xml` и `res/xml/data_extraction_rules.xml`):

- `databases/notes.db`, `notes.db-wal`, `notes.db-shm` — в базе лежат и секретные заметки;
- `files/datastore/` — DataStore с зашифрованным шаблоном;
- `files/photos/` — фото не шифруются и не помечены «секретное», поэтому каталог исключён
  целиком, чтобы фото секретной заметки не попало в копию.

Ключ AndroidKeyStore в бэкап не входит по определению, поэтому даже копия шифротекста без
ключа не расшифровывается.

## Как проверялось

```bash
./gradlew :notes:testDebugUnitTest          # 31 тест, 0 ошибок
./gradlew :notes:connectedDebugAndroidTest  # 42 теста на эмуляторе API 36, 0 ошибок
bash scripts/check.sh all                   # PASS=18 FAIL=0
```

`check.sh all` после установки ЛР4: манифест (exported, разрешения, signature-провайдер),
закрытый ресивер «Готово», FileProvider, deep link и `TitlesProvider` — всё PASS.

### Демонстрация миграции вручную

1. Собрать и установить ЛР3:

   ```bash
   git worktree add ../NotesSecurity2-lab3 lab3
   cd ../NotesSecurity2-lab3
   ./gradlew :notes:assembleDebug
   adb install -r notes/build/outputs/apk/debug/notes-debug.apk
   ```

2. В ЛР3 создать заметку, отметить её секретной, сохранить и закрыть приложение.
3. Собрать и установить ЛР4 поверх (та же debug-подпись):

   ```bash
   cd ../NotesSecurity2
   ./gradlew :notes:assembleDebug
   adb install -r notes/build/outputs/apk/debug/notes-debug.apk
   adb shell am start -n edu.androidsec.notes/.MainActivity
   ```

4. Убедиться, что заметка на месте, в списке видны её заголовок и замок, а в скачанной базе
   открытых полей у неё нет:

   ```bash
   adb shell am force-stop edu.androidsec.notes
   adb exec-out run-as edu.androidsec.notes cat databases/notes.db > /tmp/notes.db
   sqlite3 /tmp/notes.db "PRAGMA user_version;"
   sqlite3 /tmp/notes.db "SELECT id,title,body,tags,is_secret,length(title_enc),length(title_iv) FROM notes;"
   ```

## Известные ограничения

- Из облачного бэкапа исключена вся база `notes.db`, а не только строки секретных заметок:
  секретные и обычные заметки живут в одной таблице, разделять их на два файла ради бэкапа
  в этой работе не требовалось. Поэтому обычные заметки в облако тоже не попадают.
- Фото секретной заметки не шифруется отдельно (задание требует шифровать заголовок, текст
  и теги); каталог фото целиком исключён из бэкапа.
- «Поделиться файлом» по-прежнему отправляет содержимое заметки, в том числе секретной:
  это явное действие пользователя. Копирование секретного текста помечает буфер как
  чувствительный.
- Если ключ AndroidKeyStore потерян (например, пользователь очистил данные приложения или
  ключ инвалидирован системой), старые шифротексты не восстановить: поля секретных заметок
  отобразятся пустыми, приложение не упадёт.
