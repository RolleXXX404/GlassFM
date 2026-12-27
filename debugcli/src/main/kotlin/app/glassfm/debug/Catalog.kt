package app.glassfm.debug

/** Каталог кодов находок: `glassfm-debug explain <КОД>`. */
object Catalog {
    class Entry(val title: String, val why: String, val fix: String)

    private val entries: Map<String, Entry> = linkedMapOf(
        "DBG-001" to Entry(
            "Сбой самой утилиты",
            "Проверка бросила исключение вместо находки — это ошибка debugcli или окружения, а не проекта.",
            "Посмотрите context.stack; если причина в окружении — glassfm-debug doctor.",
        ),

        "ENV-001" to Entry("Старый JDK", "Сборке и утилите нужен JDK 17+.", "apt install openjdk-21-jdk-headless"),
        "ENV-002" to Entry("Нет cargo", "Без Rust не собрать ядро: ни APK, ни проверки native/test --only rust.", "curl https://sh.rustup.rs -sSf | sh"),
        "ENV-003" to Entry("Нет цели aarch64-linux-android", "cargo ndk не соберёт libfmnative.so для телефона.", "rustup target add aarch64-linux-android"),
        "ENV-004" to Entry("Нет cargo-ndk", "Задача cargoBuildDebug/Release вызывает cargo ndk.", "cargo install cargo-ndk"),
        "ENV-005" to Entry("Не найден Android SDK", "Нет ANDROID_HOME/ANDROID_SDK_ROOT и sdk.dir в local.properties.", "Пропишите sdk.dir=/opt/android-sdk в local.properties"),
        "ENV-006" to Entry("Нет NDK нужной версии", "Сборка закреплена на NDK 29.0.14206865 (core/nativebridge/build.gradle.kts).", "sdkmanager \"ndk;29.0.14206865\""),
        "ENV-007" to Entry(
            "Нет подмены aapt2",
            "На aarch64-хосте aapt2 из Maven — под x86_64 и не запустится: ресурсы не соберутся.",
            "Добавьте android.aapt2FromMavenOverride=<путь к aarch64 aapt2> в ~/.gradle/gradle.properties",
        ),
        "ENV-008" to Entry("Мало памяти", "Gradle с Kotlin и R8 на телефоне требует около 2 ГБ свободной памяти.", "Закройте приложения; ./gradlew --stop; не запускайте сборки параллельно"),
        "ENV-009" to Entry("Мало места на диске", "Сборке, кэшам Gradle и cargo нужно несколько ГБ.", "Очистите ~/.gradle/caches/build-cache-*, native/fmnative/target/debug"),
        "ENV-010" to Entry(
            "Нативное ядро для хоста не загружается",
            "Нет native/fmnative/target/release/libfmnative.so или она не грузится в JVM: проверки ядра и RAR пропускаются.",
            "./gradlew :core:nativebridge:cargoBuildHost (или запускайте через tools/glassfm-debug — он соберёт сам)",
        ),
        "ENV-011" to Entry("Ядро для хоста устарело", "Исходники Rust новее собранной libfmnative.so — проверяется не тот код.", "./gradlew :core:nativebridge:cargoBuildHost"),
        "ENV-012" to Entry("Нет gradlew", "Без обёртки Gradle сборка и тесты не запустятся.", "Восстановите gradlew и gradle/wrapper из репозитория; chmod +x gradlew"),
        "ENV-013" to Entry(
            "JVM читает имена файлов не в UTF-8",
            "Кириллица в путях превратится в «?», и файлы «не найдутся», лёжа на месте.",
            "Запускайте через tools/glassfm-debug (ставит LANG=C.UTF-8)",
        ),

        "DEP-001" to Entry("Ядро зависит от экрана", "Модуль :core:* подключает :feature:* или :app — слои перевёрнуты.", "Перенесите общее в :core, экран оставьте наверху"),
        "DEP-002" to Entry("Экран зависит от другого экрана", "Модули :feature:* должны быть независимыми; общее — в :core.", "Вынесите общий код в :core:*"),
        "DEP-003" to Entry("У :core:model появились зависимости", "Модель — нижний слой без зависимостей.", "Уберите project(...) из core/model/build.gradle.kts"),
        "DEP-004" to Entry("Чистый JVM-модуль зависит от Android-модуля", "core:model/fs/archive/network компилируются стендом и debugcli без Android.", "Оставьте зависимость в Android-модуле или сделайте нужное чистым JVM"),
        "DEP-005" to Entry("Цикл зависимостей модулей", "Gradle не соберёт цикл; обычно признак перепутанных слоёв.", "Разорвите цикл, вынеся общее вниз"),
        "DEP-006" to Entry("Отладочная утилита в зависимостях", "Модуль подключает :debugcli — отладочный код уедет в APK.", "Уберите project(\":debugcli\") из зависимостей"),

        "CODE-001" to Entry("Android в чистом модуле", "В :core:model/fs/archive/network нельзя android.*/androidx.*: их собирают стенд и debugcli.", "Перенесите код в Android-модуль или в *Route/MainActivity"),
        "CODE-002" to Entry("Значки Material", "Правило проекта: только GlassIcons (tools/icons/icons.py).", "Добавьте значок в tools/icons/icons.py и сгенерируйте GlassIcons.kt"),
        "CODE-003" to Entry("Цвет литералом", "Цвета — только из GlassColors, иначе тема расползается.", "Используйте GlassColors.* или добавьте цвет в core/designsystem"),
        "CODE-004" to Entry("File.delete() в экране или модели", "Удаление — только движком (корзина, отмена, прогресс).", "Используйте env.ops / FileOperations через OperationQueue"),
        "CODE-005" to Entry("GlobalScope", "Корутины без владельца живут вечно и теряют ошибки.", "appScope (AppGraph) или viewModelScope"),
        "CODE-006" to Entry("runBlocking в UI-слое", "Блокирует поток; в главном — ANR.", "suspend + withContext(Dispatchers.IO)"),
        "CODE-007" to Entry("Ошибка для человека не по-русски", "Тексты IOException показываются в интерфейсе как есть.", "Русский текст с подсказкой, что делать (humanMessage, NetError)"),
        "CODE-008" to Entry("printStackTrace", "В приложении стек уходит в никуда, а ошибку человек не видит.", "Покажите humanMessage() или передайте исключение дальше"),
        "CODE-009" to Entry("Thread.sleep в UI-слое", "Задержки — delay() в корутине.", "kotlinx.coroutines.delay"),
        "CODE-011" to Entry("TODO/FIXME", "Незавершённое место в рабочем коде.", "Доделайте или заведите задачу"),

        "JNI-001" to Entry("Kotlin объявляет функцию, которой нет в Rust", "Вызов упадёт с UnsatisfiedLinkError.", "Добавьте #[no_mangle] Java_app_glassfm_core_nativebridge_NativeBridge_<имя> в lib.rs"),
        "JNI-002" to Entry("Rust экспортирует функцию, которую Kotlin не объявляет", "Мёртвый код в .so или забытое объявление external.", "Удалите экспорт или объявите @JvmStatic external fun в NativeBridge.kt"),
        "JNI-003" to Entry("Сигнатура обратного вызова RAR разошлась", "Rust зовёт RarSink.write(\"([BI)Z\"); другая сигнатура — NoSuchMethodError посреди распаковки.", "Сверьте call_method в lib.rs и interface RarSink"),
        "JNI-004" to Entry("Функции нет в собранной .so", "Исходники и библиотека разошлись — библиотека устарела или экспорт под cfg.", "./gradlew :core:nativebridge:cargoBuildHost"),
        "JNI-005" to Entry("R8 вырежет JNI", "В consumer-rules.pro нет keep для NativeBridge/RarSink: в release-сборке ядро не найдёт методы.", "Добавьте -keep для native-методов и RarSink.write"),
        "ICON-001" to Entry("GlassIcons.kt не совпадает с icons.py", "Значки правят в tools/icons/icons.py, а .kt генерируется.", "python3 tools/icons/icons.py core/designsystem/src/main/kotlin/app/glassfm/core/designsystem/GlassIcons.kt"),

        "NAT-001" to Entry("Листинг Rust и java.io расходятся", "Папка в приложении выглядит иначе, чем на диске (размер, тип, ссылки, счётчики).", "Сравните context: поле, значение Rust и java.io; правьте list.rs или LocalVfs"),
        "NAT-002" to Entry("Поиск Rust и Kotlin находят разное", "С ядром и без него (запасной путь) поиск даёт разные результаты.", "context: запрос и пути «только Rust» / «только Kotlin»; правьте search.rs или kotlinSearch"),
        "NAT-003" to Entry("Анализ места Rust и Kotlin считают по-разному", "Итоги экрана «Анализ» зависят от движка.", "context: какое поле разошлось; правьте scan.rs или kotlinScan"),
        "NAT-004" to Entry("Отмена обхода не срабатывает", "Поиск или анализ продолжают работать после закрытия экрана — батарея и память.", "Проверьте опрос токена отмены в обходе Rust"),
        "NAT-005" to Entry("RAR: тестовый архив читается неправильно", "Список, данные, пароль или тома RAR обрабатываются не так, как ждут тесты ядра.", "cargo test --release в native/fmnative; RarTest в :core:nativebridge"),
        "NAT-006" to Entry("Нативный вызов слишком медленный", "Листинг небольшой папки дольше порога — регресс производительности.", "Профилируйте list.rs (лишние stat, счётчики)"),

        "FS-001" to Entry(
            "Потеря данных",
            "После операции пропало содержимое файла, которое не просили удалить или заменить. Самое серьёзное в файловом менеджере.",
            "Повторите: glassfm-debug fuzz --seed <seed> --rounds <round>; журнал — в artifacts",
        ),
        "FS-002" to Entry("Остались временные файлы", "После операции на диске .glassfm-part/-old/-rename — мусор, а иногда единственная копия данных.", "Повторите fuzz с тем же seed; смотрите очистку в catch/finally движка"),
        "FS-003" to Entry("Результат операции не тот", "Операция сообщила об успехе, но на диске не то, что обещано (копия не совпала, источник остался и т.п.).", "Повторите fuzz с тем же seed; context — ожидание и факт"),
        "FS-004" to Entry("«Отменить» не вернуло как было", "Обратная операция не восстановила прежнее дерево.", "Проверьте relocate и Transfer в итоге операции"),
        "FS-005" to Entry("Неожиданное исключение из движка", "Наружу вышло не IOException/отмена: в приложении это сбой операции без понятного текста или падение.", "Перехватите и переведите в IOException с текстом для человека"),
        "FS-006" to Entry("Операция зависла", "Дольше таймаута — вероятно, вопрос без ответа или бесконечный обход.", "Смотрите журнал fuzz: последнюю операцию и вопросы"),
        "FS-007" to Entry("Корзина рассогласована", "Файл в корзине без записи о происхождении (не восстановить) или запись без файла.", "Проверьте TrashStore.moveToTrash/restore при сбоях"),
        "FS-008" to Entry("Недопустимое имя принято", "Создание/переименование с именем \"\", \".\", \"..\" или со \"/\" должно отклоняться.", "Names.validate"),
        "FS-009" to Entry("Неполный откат переименования", "При отказе или отмене пакета изменились имена или содержимое.", "Повторите checks[].details.repeat и проверьте обратный порядок шагов в renameMany"),

        "AR-001" to Entry("Архив туда-обратно не совпал", "Сжатие и распаковка тем же движком изменили файлы.", "context: формат и разошедшиеся пути"),
        "AR-002" to Entry("Список записей архива неверен", "entries() не совпадает с тем, что сжимали.", "Проверьте ArchiveReader для формата"),
        "AR-003" to Entry("Пароль ZIP не работает", "Зашифрованный архив не открывается верным паролем или открывается неверным.", "Проверьте Zip4jSession и PasswordRequiredException"),
        "AR-004" to Entry("Запись архива вышла за папку (zip slip)", "Имя «../…» в архиве записало файл вне папки распаковки — уязвимость.", "EntryNames.normalize должен отбрасывать такие записи"),
        "AR-005" to Entry("Остатки после распаковки", "Временные файлы распаковки не убраны.", "Проверьте writeEntry/partName в ArchiveOperations"),

        "REL-001" to Entry("Нет release-APK", "Проверять нечего: APK не собран или лежит не там.", "./gradlew :app:assembleRelease (или укажите путь: verify-release <apk>)"),
        "REL-002" to Entry("В APK нет Rust-ядра", "libfmnative.so не попала в APK: листинг, поиск, анализ и RAR не заработают.", "Проверьте cargoBuildRelease и abiFilters в app/build.gradle.kts"),
        "REL-003" to Entry("Тестовые данные в APK", "В приложение попали файлы из testdata.", "Уберите их из ресурсов и assets"),
        "REL-004" to Entry("Release помечен debuggable", "Такую сборку можно отлаживать на устройстве — не для людей.", "Уберите isDebuggable из buildTypes.release"),
        "REL-005" to Entry("Подпись", "APK не проходит проверку подписи или подписан отладочным ключом.", "Для публикации — свой ключ в signingConfigs.release"),
        "REL-006" to Entry("Ядро в APK не экспортирует нужную функцию", "Kotlin объявляет native-метод, которого нет в libfmnative.so из APK.", "Пересоберите ядро; сверьте lib.rs и NativeBridge.kt (audit, JNI-001)"),
        "REL-007" to Entry("Ядру нужна библиотека, которой нет", "libfmnative.so ссылается на .so, которой нет ни в APK, ни в системе (например, libc++_shared.so).", "Линкуйте C++ статически (build.rs) или упакуйте библиотеку"),
        "REL-008" to Entry("R8 переименовал или удалил то, что ищут по имени", "Ядро зовёт native-методы и RarSink.write по имени, Shizuku создаёт сервис по имени класса — после R8 они должны остаться как были.", "Добавьте -keep в consumer-rules.pro модуля"),
        "REL-010" to Entry("Ядро не готово к 16-КБ страницам", "На Android 15+ с 16-КБ страницами памяти .so с выравниванием LOAD 4 КБ не загрузится.", "NDK r28+ или -C link-arg=-Wl,-z,max-page-size=16384"),
        "REL-009" to Entry("Отладочный код в APK", "В приложение попали классы debugcli или тестовых библиотек.", "Уберите зависимость от :debugcli/тестовых библиотек из implementation"),

        "TEST-001" to Entry("Тест не прошёл", "JUnit/cargo test сообщили о провале.", "Откройте location; повторите ./gradlew :модуль:test --tests <класс>"),
        "TEST-002" to Entry("Ошибка компиляции", "Gradle не собрал модуль.", "Исправьте ошибку по location"),
        "TEST-003" to Entry("Сборка тестов упала", "Задача Gradle или cargo завершилась ошибкой без отчёта о тестах.", "Смотрите хвост вывода в context.tail"),
        "TEST-004" to Entry("Тесты не уложились во время", "Зависание или нехватка памяти.", "./gradlew --stop и повторите с одним модулем"),
        "TEST-005" to Entry("Нет результатов тестов", "Для выполненной задачи нет читаемого отчёта JUnit с тестами.", "Проверьте build/test-results и повторите задачу"),
        "TEST-006" to Entry("Есть пропущенные тесты", "Пропущенные тесты учтены отдельно от успешных.", "Проверьте причину пропуска в отчёте"),

        "LO-001" to Entry("Недописанная копия", ".имя.glassfm-part-* — копирование или распаковка оборвались. Оригинал не тронут.", "glassfm-debug leftovers <папка> --clean удалит"),
        "LO-002" to Entry("Отложенная старая версия", ".имя.glassfm-old-* — прежний файл при замене. Если основного файла нет — это единственная копия!", "--clean вернёт её на место, если основного нет, иначе удалит"),
        "LO-003" to Entry("Временное имя пакетного переименования", ".glassfm-rename-* — объект, которому не вернули имя после сбоя.", "Переименуйте вручную: исходное имя в журнале не сохраняется"),

        "TR-001" to Entry("Файл в корзине без записи", "Нет .trashinfo — неизвестно, куда восстанавливать.", "Переместите вручную или удалите"),
        "TR-002" to Entry("Запись без файла", ".trashinfo осталась, а файла нет — призрак в корзине.", "--clean удалит такие записи"),
        "TR-003" to Entry("Запись ведёт за пределы тома", "Восстановление по такой записи могло бы писать куда угодно — оно запрещено.", "Удалите запись; проверьте, кто её создал"),
        "TR-004" to Entry("Нет .nomedia в корзине", "Галерея покажет удалённые фото.", "Создайте пустой .Trash-glassfm/.nomedia"),

        "TXT-001" to Entry("Сохранение без правок изменит файл", "Раскодировать и закодировать обратно — не те же байты: редактор испортит файл.", "Проверьте TextCodec для этой кодировки"),
        "TXT-002" to Entry("Двоичный файл", "Есть нулевые байты — редактор откроет его только для просмотра или откажется.", ""),
        "TXT-003" to Entry("Смешанные переводы строк", "Файл со смешанными переносами изменится при сохранении без правок.", "Проверьте режим MIXED в TextCodec"),
        "TXT-004" to Entry("Ошибка кодировки", "Чтобы не подменить символы, редактор откажется открыть файл.", "Проверьте UTF-8, BOM и Windows-1251"),

        "NET-001" to Entry("Не подключиться", "Сервер недоступен, неверный пароль или ключ сменился — текст как в приложении.", "Проверьте адрес, порт и учётные данные"),
        "NET-002" to Entry("Не читается папка", "Подключение есть, но список не получить.", "Права на сервере и путь"),
        "NET-003" to Entry("Запись и чтение не совпали", "Файл, записанный на сервер, читается иначе.", "Режим передачи (BINARY), кодировка имён, квоты"),
        "NET-004" to Entry("FTP без шифрования", "Пароль и файлы идут открытым текстом.", "SFTP или FTPS"),
        "NET-005" to Entry("Медленный ответ", "Задержка выше секунды — интерфейс будет ждать на каждом шаге.", ""),
        "NET-006" to Entry("Нет локальной сети", "Телефон не в Wi-Fi/Ethernet и не раздаёт сеть — искать негде.", "Подключитесь к Wi-Fi"),
        "NET-007" to Entry("Серверов не найдено", "В сети никто не ответил по SMB, SSH, FTP или WebDAV.", "Включите общий доступ к папкам, SSH или FTP; проверьте брандмауэр"),
        "NET-008" to Entry("Список общих папок не получен", "Сервер не дал список ресурсов (гостю часто запрещено).", "Укажите имя и пароль; папку можно ввести вручную"),
    )

    fun hint(code: String): String? = entries[code]?.fix?.takeIf { it.isNotEmpty() }

    fun explain(code: String?) {
        if (code == null) {
            println("Коды находок (glassfm-debug explain <КОД>):")
            entries.forEach { (k, e) -> println("  ${k.padEnd(9)} ${e.title}") }
            return
        }
        val e = entries[code.uppercase()] ?: throw UsageError("Нет такого кода: $code. Список: glassfm-debug explain")
        println("${code.uppercase()} — ${e.title}")
        println()
        println(e.why)
        if (e.fix.isNotEmpty()) {
            println()
            println("Что делать: ${e.fix}")
        }
    }

    val codes: Set<String> get() = entries.keys
}
