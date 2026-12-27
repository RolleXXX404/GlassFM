# Сборка и проверка Glass FM

[Главная](../README.md) · [Окружение](#окружение) · [Сборка APK](#сборка-apk) · [Проверка](#проверка) · [Скорость редактора](#проверка-скорости-редактора) · [Снимки интерфейса](#снимки-интерфейса) · [Модули](#модули)

## Окружение

Приложение работает на Android 11 и новее. Для сборки используйте Gradle Wrapper из репозитория. Указанные ниже версии соответствуют конфигурации проекта.

| Компонент | Версия и назначение |
| --- | --- |
| JDK | 21 для сборки, целевой байткод JVM 17 |
| Android SDK | Платформа 37.2, целевой API 37, минимальный API 30 |
| Android NDK | `29.0.14206865` |
| Gradle и Android Gradle Plugin | [Gradle 9.7.1](../gradle/wrapper/gradle-wrapper.properties), AGP 9.4.0 |
| Kotlin и Compose | Kotlin 2.4.20, Compose BOM 2026.12.00 |
| Rust | Стабильный Rust с Cargo, `rustup` и `cargo-ndk` |

Версии Android-библиотек собраны в [каталоге Gradle](../gradle/libs.versions.toml). Зависимости нативного ядра фиксирует [Cargo.lock](../native/fmnative/Cargo.lock).

1. Установите JDK и Android SDK с платформой `platforms;android-37.2` и указанной версией NDK.
2. Укажите каталог SDK через `ANDROID_HOME` или `sdk.dir` в локальном файле `local.properties`. Файл с путём вашей машины исключён из Git.
3. Установите инструменты Rust и цели, соответствующие нужным архитектурам.

```sh
rustup target add aarch64-linux-android armv7-linux-androideabi
cargo install cargo-ndk --locked
```

Для сборки нативных зависимостей и запуска тестов на хосте нужны компиляторы C и C++. На Linux в PRoot используйте инструменты для архитектуры хоста. В рабочем окружении Debian на ARM64 путь к `aapt2` задан в `~/.gradle/gradle.properties` через `android.aapt2FromMavenOverride`. На обычной установке SDK эта настройка, как правило, не требуется.

## Сборка APK

Все команды выполняются из корня репозитория. Gradle сам вызывает `cargo ndk` в модуле `:core:nativebridge`, собирает `libfmnative.so` и добавляет её в APK.

```sh
./gradlew -Pabis=arm64-v8a,armeabi-v7a :app:assembleDebug
```

Готовый файл — `app/build/outputs/apk/debug/app-debug.apk`. Отладочный вариант называется **Glass FM β** и использует идентификатор `app.glassfm.debug`. Его можно установить рядом с основной версией `app.glassfm`.

### Выбор архитектуры

- **ARM64** — уберите параметр `-Pabis`. По умолчанию используется цель Rust `aarch64-linux-android`.
- **32-битный ARM** — укажите `-Pabis=armeabi-v7a`. Для этого нужна цель `armv7-linux-androideabi`. Такой вариант подходит в том числе для телевизоров с 32-битной системой.
- **Оба варианта ARM** — оставьте `-Pabis=arm64-v8a,armeabi-v7a`, как в примере выше.
- **ARM и x86-64** — установите также цель `x86_64-linux-android` и замените `-Pabis` на `-PfullAbi=true`.

### Сборка release

Для проверки оптимизированной сборки с R8 выполните следующие команды.

```sh
./gradlew -Pabis=arm64-v8a,armeabi-v7a :app:assembleRelease
tools/glassfm-debug verify-release app/build/outputs/apk/release/app-release.apk --pretty
```

> [!IMPORTANT]
> В [конфигурации приложения](../app/build.gradle.kts) сборка `release` использует отладочную подпись для локальной установки. Перед распространением настройте собственный ключ выпуска. Держите ключ и пароли вне репозитория.

Если на машине мало памяти, добавьте `--no-parallel --max-workers=1`. После установки настройте [доступ к файлам](guide.md#доступ-к-файлам).

## Проверка

[Утилита debugcli](../debugcli/README.md) проверяет окружение, границы модулей, JNI, архивы и файловые операции на тестовых данных. Команда `run all --with-tests` добавляет тесты Kotlin и Rust. Тесты самой утилиты запускаются отдельно.

```sh
tools/glassfm-debug doctor --pretty
tools/glassfm-debug run all --with-tests --pretty
./gradlew :debugcli:test
```

Для проверки отдельного слоя подходят более короткие команды.

```sh
./gradlew :core:fs:test :core:archive:test
./gradlew :feature:browser:testDebugUnitTest
./gradlew :feature:editor:testDebugUnitTest :app:testDebugUnitTest
./gradlew :app:lintDebug :feature:browser:lintDebug
(cd native/fmnative && cargo test --release --locked)
tools/glassfm-debug native --pretty
```

Сравнить Rust и Kotlin можно без подключённого устройства. Для тестов JVM Gradle собирает библиотеку хоста задачей `:core:nativebridge:cargoBuildHost`. Тесты сетевого модуля используют локальные серверы.

Сценарий со сбоями можно повторить по номеру `seed`. Сохраняйте параметры `--faults` и `--verify` вместе с номером. [Проверяемые инварианты и ограничения](storage-invariants.md) описывают, что именно должно сохраниться при отмене или сбое.

```sh
tools/glassfm-debug fuzz --seed 49001 --rounds 270 --faults 0.25 --verify
tools/glassfm-debug fuzz --seed 48892 --rounds 150 --no-faults
```

## Проверка скорости редактора

Для [стенда Compose Desktop](#снимки-интерфейса) запустите команду из корня проекта.

```sh
tools/ui-preview/run.sh --editor-bench
```

Стенд создаёт во временной папке четыре файла HTML объёмом около 1,4 МБ. В них отдельно проверяются непрерывная строка, плотная разметка, короткие строки и длинный атрибут. После прогрева каждый файл открывается три раза через локальный файловый слой Glass FM. Стенд показывает медиану времени от создания модели до готовности текста и отдельно медиану отрисовки первого кадра. Размер поля указан в единицах UTF-16.

Время зависит от устройства и фоновой нагрузки. Сравнивайте запуски на одном стенде. Проверки размера поля, доступности правки и сохранности исходного текста выполняются при каждом запуске. Для измерения времени запуска приложения на Android нужен отдельный замер на устройстве.

## Снимки интерфейса

[Стенд Compose Desktop](../tools/ui-preview/) собирает экраны из исходников на демонстрационных данных. Для него нужны Bash, Python 3, JDK, `kotlinc` с Compose Compiler, `curl` и `unzip`. Скрипт загружает Compose Desktop 1.13.0 и Skiko 0.156.1 для Linux ARM64. JAR из разных групп Maven хранятся отдельно. Если метаданные содержат SHA-256, при подготовке библиотек проверяется контрольная сумма.

```sh
tools/ui-preview/run.sh --readme
tools/ui-preview/run.sh --no-compile --check
```

Первая команда пересобирает обложки и снимки в [docs/images](images/). Обложка читает исходный [значок приложения](../app/src/main/res/drawable/ic_launcher_foreground.xml). Режим документации использует фиксированное время и русскую локаль. Вторая команда проверяет нажатия, ввод текста, переключение вида, прокрутку и четыре стрелки пульта.

Для проверки отдельных экранов используйте имена [сценариев](../tools/ui-preview/src/harness/Samples.kt). Такие PNG остаются в `tools/ui-preview/.cache/png`. После изменения исходников запускайте стенд с компиляцией.

```sh
tools/ui-preview/run.sh list grid-light settings settings-no-gyro tv access-tv
tools/ui-preview/run.sh editor-html editor-html-light editor-structure editor-replace-light editor-appearance-tv
tools/ui-preview/run.sh --no-compile --motion
```

Значки задаются в [tools/icons/icons.py](../tools/icons/icons.py). После изменения их контуров обновите Kotlin-файл и проверьте обе темы.

```sh
python3 tools/icons/icons.py core/designsystem/src/main/kotlin/app/glassfm/core/designsystem/GlassIcons.kt
tools/ui-preview/run.sh icons icons-light
```

## Модули

Приложение связывает экраны и реализации хранилищ. Экраны используют модули `core`. Базовые модули не зависят от `feature` и `app`.

### Приложение и экраны

- [app](../app/) — вход в приложение, AppGraph, маршрутизация хранилищ, DataStore, Android Keystore и служба операций.
- [core/designsystem](../core/designsystem/) — палитры, стеклянные панели, пиктограммы, темы и анимации.
- [feature/browser](../feature/browser/) — вкладки, панели, файловые операции, поиск и диалоги.
- [feature/analytics](../feature/analytics/) — диаграмма хранилища, размеры папок и крупные файлы.
- [feature/editor](../feature/editor/) — разбиение текста на части, подсветка кода, структура HTML, поиск и замена, история правок, кодировки и сохранение изменений.
- [feature/settings](../feature/settings/) — настройки оформления, файловых операций и доступа.
- [feature/viewer](../feature/viewer/) — изображения, видео, музыка и PDF.

### Файлы и хранилища

- [core/model](../core/model/) — типы файлов, пути, сортировка, запросы поиска, настройки и серверы.
- [core/fs](../core/fs/) — интерфейс Vfs, локальные файлы, копирование, перенос, отмена, очередь и корзина.
- [core/archive](../core/archive/) — оглавление архивов, извлечение и сжатие с помощью Commons Compress, XZ и zip4j.
- [core/network](../core/network/) — SFTP, SMB, FTP, FTPS, WebDAV и обнаружение устройств в локальной сети.
- [core/shizuku](../core/shizuku/) — AIDL-сервис с правами shell и передача файловых дескрипторов.
- [core/media](../core/media/) — миниатюры, MediaStore, MIME, наблюдение за папками и томами.

### Нативное ядро и диагностика

- [native/fmnative](../native/fmnative/) — библиотека Rust для обхода папок, поиска, анализа хранилища, отмены обхода и чтения RAR через UnRAR.
- [core/nativebridge](../core/nativebridge/) — связь с Rust через JNI и запасные реализации обхода, поиска и анализа на Kotlin.
- [debugcli](../debugcli/) — отдельный инструмент для хоста. В APK не входит.

[Вернуться на главную](../README.md)
