# Glass FM — правила для агента

Файловый менеджер на Kotlin/Compose с Rust-ядром. Что умеет и как устроено — `README.md`.

## Сборка и проверка

- **APK и полную сборку Gradle — только по явной команде пользователя.** Сборка идёт на телефоне
  (proot Debian, aarch64, около 2 ГБ памяти) и занимает минуты. Проверка кода без APK:
  `./gradlew :модуль:test` или `:app:compileDebugKotlin`.
- Готовый debug-APK кладётся в `/sdcard/apk/GlassFM/GlassFM-<версия>-debug.apk`, копия сверяется по sha256.
- После правки экрана — `tools/ui-preview/run.sh <сценарии>` и открыть PNG в `tools/ui-preview/.cache/png`.
  Скриншот, который не открыли, проверкой не считается. Новый экран — новый сценарий в `src/harness/Samples.kt`.
- Rust: `cd native/fmnative && cargo test --release`. Списки расширений в `category.rs` и `FileCategory`
  меняются вместе (их сверяет `FileCategoryTest`).

## debugcli — проверка после каждой правки

После изменения кода запускай `tools/glassfm-debug` (подробно — `debugcli/README.md`) и исправляй
найденное, пока отчёт не станет чистым. Вывод — JSON, копия — `build/debugcli/last-report.json`.

| Что менялось | Что запускать |
|---|---|
| `:core:fs` (движок, корзина, Vfs) | `glassfm-debug fuzz` (и `--no-faults`), затем `test --module :core:fs` |
| `:core:archive`, формат архива | `glassfm-debug archives` |
| Rust-ядро, `NativeBridge`, `NativePayload` | `glassfm-debug native`, `audit` (контракт JNI) |
| `:core:network` | `test --module :core:network`; живой сервер — `net <url> --write`; поиск в сети — `lan` |
| модули, зависимости, импорты, цвета, значки | `glassfm-debug audit` |
| редактор (кодировки) | `glassfm-debug text <файл>`, `test --module :feature:editor` |
| keep-правила R8, Gradle-конфиги, release | `./gradlew :app:assembleRelease` → `glassfm-debug verify-release` |
| перед завершением задачи | `glassfm-debug run all` (с `--with-tests`, если менялся Kotlin) |

- Код выхода `1` — задача не закончена. `2` — сначала `glassfm-debug doctor` и его подсказки.
  `3` (нет ядра для хоста, нет cargo) — не ошибка проекта: скажи пользователю, что пропущено и почему.
- Непонятный код — `glassfm-debug explain FS-001`. Находку fuzz воспроизводи тем же `--seed`
  (команда — в `checks[].details.repeat`), журнал — в `artifacts`; исправив, закрепи случай тестом.
- Не ослабляй проверки и не подавляй находки ради «чисто». Подавление `debugcli:allow КОД` —
  только с причиной в том же комментарии.
- Утилита в APK не входит: от `:debugcli` никто не зависит (`audit`, DEP-006).

## Устройство

- Файловые системы — только через `Vfs` (`:core:fs`): локальная, Shizuku, SFTP/SMB/FTP/WebDAV. Операции — только
  движком `FileOperations`/`ArchiveOperations` через `OperationQueue`: прогресс, отмена, конфликты, итог для
  отмены. Прямых `File.delete()` в экранах и моделях нет.
- Экраны обозревателя, анализа, редактора, настроек и просмотра — чистые функции состояния и действий без
  Android (их компилирует стенд). Android — в `*Route`, `MainActivity`, `:app` и `feature/viewer/…/android/`
  (декодеры, плеер, PDF; стенд этот пакет не берёт). Новый файл экрана обозревателя — в список `run.sh`.
- Значки — только `GlassIcons` (генерируются из `tools/icons/icons.py`: линия, мягкая заливка, сплошная
  деталь), цвета — `GlassColors`, отступы — `Spacing`, радиусы — `Radius`. Значки Material не используются.
- Две темы: `GlassColors` читает текущую `GlassPalette` (тёмную или светлую) — любой цвет интерфейса
  берётся оттуда. `Color.White`/`Color.Black` для подложек не годятся: в светлой теме нужен `GlassColors.Tint`
  (контрастная подкраска), над акцентом — `GlassColors.OnAccent`. Стекло — `Modifier.glass`, папки и файлы —
  `FolderArt`/`PageArt`, движение — `Motion.kt` (каскад, нажатие, блик), всё на слое отрисовки.
- Экран проверяется на стенде в обеих темах: `run.sh экран экран-light`; кадр анимации — `экран@мс`
  (например `grid@160`); значок приложения — сценарий `launcher`.
- Обратимое (корзина, перенос, переименование) выполняется сразу и предлагает «Отменить»; подтверждение —
  только для безвозвратного удаления.
- Ошибки для человека — по-русски и с подсказкой, что делать (`humanMessage`, `NetError`).
- Локальная сеть на Android 17+ — по разрешению `ACCESS_LOCAL_NETWORK`: перед поиском и подключением к
  серверу с частным адресом модель шлёт `WsEvent.RequestLocalNetwork`; отказ системы (EPERM) объясняет
  `networkError`. Сертификаты: FTPS — «по первому подключению», WebDAV по HTTPS — системные центры, а
  самоподписанный — только с `allowSelfSigned` и тоже запоминается (`HostKeys`, «tls:хост:порт»).
- Запись файла — всегда под скрытым временным именем (`partName`) и переименованием в итоговое;
  замена — через `swapIn`: оборванная запись не выдаёт себя за целый файл, а старый удаляется
  последним. Сетевые изменения после обрыва не повторяются вслепую — сначала проверка, сделано ли.
- Приложение никуда не выставлялось: убранное убирается целиком, без миграций старых данных.
