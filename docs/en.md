<p align="center">
  <picture>
    <source media="(prefers-color-scheme: light)" srcset="images/cover-light.png">
    <img src="images/cover.png" width="100%" alt="Glass FM — file manager for Android and Android TV">
  </picture>
</p>

<p align="center">
  <a href="#build-an-apk"><strong>Build APK</strong></a> ·
  <a href="#android-tv">TV</a> ·
  <a href="#development">Tests</a> ·
  <a href="../README.md">Русский</a>
</p>

**Glass FM** is a file manager for phones, tablets and TVs running **Android 11 or later**. Open your camera roll in one pane and a folder on your home server in the other. Start a transfer, then track or pause it from the notification.

<p align="center">
  <a href="images/split.png"><img src="images/split.png" width="32%" alt="Tabbed file browser with two independent panes"></a>
  <a href="images/grid-light.png"><img src="images/grid-light.png" width="32%" alt="Light theme with folders and file previews in a grid"></a>
  <a href="images/analytics.png"><img src="images/analytics.png" width="32%" alt="Storage use by file type and folder"></a>
</p>

## Features

- **Organize files** in tabs and split panes. Preview batch renames, restore files from the trash and undo operations.
- **Star local files** to open them from [one list](guide.md#избранные-файлы) or jump to their folders. Removing a star leaves the file in place.
- **Search by name or content** with wildcards for names, filters for type, size and date, and text search in UTF-8 and Windows-1251 files.
- **Browse archives** like folders. Open ZIP, 7z, TAR and RAR files and extract just the entries you select.
- **Connect to servers** over SFTP, SMB 2/3, FTP, FTPS or WebDAV. Discover devices on your local network.
- **View media and documents** in the built-in players and PDF reader.
- [**Edit text and code**](guide.md#большие-файлы-и-код) in files up to 2 MiB. Jump to HTML headings with `Ctrl+Shift+O` or to a line and column with `Ctrl+G`. Search, replace, save and undo work across all parts of the document. Files over 2 MiB and up to 16 MiB open in a searchable read-only view.
- **Analyze storage** by file type, drill into folders and jump straight to large files.
- **Free up space** with [collections for manual review](guide.md#освободить-место). Find large files, downloads older than 30 days and screenshots older than four weeks.
- **Find duplicates** in a local folder and its subfolders. Glass FM keeps one file per group, checks the selected copies again and moves them to the trash only after confirmation.

> [!TIP]
> The interface is in Russian. Tap once to select and twice to open. To switch to single-tap opening, go to **Настройки → Открытие**.

### File transfers

Glass FM writes each copy under a temporary name and checks its length. Turn on **Проверять копии** to read the copy back and compare CRC32C checksums. When moving a file across volumes, Glass FM waits until the checked copy is in its final location before deleting the source.

Replacing a folder with a file requires a separate decision, even if you previously chose to replace all conflicting files.

After an unexpected restart, open **Незавершённые операции** (unfinished operations) at the bottom of the browser. You can restore a local backup under a free name, roll back a partial batch rename or copy missing files from the current source folders. Recovery skips existing files and retains the sources of interrupted moves. Deletions, overwrites and network requests require a fresh decision. Removing a journal entry leaves your files in place.

## Android TV

[![Android TV layout with storage locations on the left and a highlighted folder on the right](images/tv.png)](images/tv.png)

1. On Android TV 11 or 12, choose **Настройки приложения** (App settings). If your TV opens a list of apps, select Glass FM. Try **Все приложения** (All apps) if the first button does nothing.
2. Under **Permissions → Files and media**, choose **Allow all the time**. On newer versions, look for **All files access**. System labels vary by device.
3. Press **Back** to return. On Android TV 11 or 12, choose **Медиа и сеть** (Media and network) if you prefer limited access. Uninstalling the app removes files stored in its own folder.

Use the arrow keys to move focus, **OK** to open and a long press on **OK** to start selecting items. Shizuku is optional and can provide access to `Android/data` and `Android/obb` where the system allows it.

## Build an APK

Install JDK 21, Android SDK 37.2, NDK `29.0.14206865` and Rust with `rustup`. Set `ANDROID_HOME` to your SDK directory or specify `sdk.dir` in `local.properties`.

```sh
git clone https://github.com/RolleXXX404/GlassFM.git
cd GlassFM
rustup target add aarch64-linux-android armv7-linux-androideabi
cargo install cargo-ndk --locked
./gradlew -Pabis=arm64-v8a,armeabi-v7a :app:assembleDebug
```

The APK at `app/build/outputs/apk/debug/app-debug.apk` supports both 64-bit and 32-bit ARM devices. It installs as **Glass FM β** alongside the main app.

> [!IMPORTANT]
> Both `debug` and `release` currently use the debug signing key. Configure your own release key before distributing a build.

## Development

The UI uses **Kotlin and Jetpack Compose**. The **Rust** core handles directory listing, search and storage analysis, with a Kotlin fallback for each. The host checks exercise file operations under simulated I/O failures.

```sh
tools/glassfm-debug run all --with-tests --pretty
./gradlew :debugcli:test
```

Further reading in Russian includes the [user guide](guide.md), [build and test instructions](build.md), [file operation guarantees and limits](storage-invariants.md) and [debug CLI reference](../debugcli/README.md).

[Report an issue](https://github.com/RolleXXX404/GlassFM/issues/new) · [На главную](../README.md)

## License

The original Glass FM code, documentation and artwork are available under the [Apache License 2.0](../LICENSE). See [NOTICE](../NOTICE) for credits. [UnRAR](licenses/UnRAR.txt) and the [RAR test archives](../native/fmnative/testdata/rar/README.md) have separate terms.
