//! Нативное ядро Glass FM: листинг, поиск и анализ хранилища.
//! Ответы — строки в формате meta::Payload; разбирает их app.glassfm.core.nativebridge.NativeBridge.

mod cancel;
mod category;
mod content;
mod list;
mod meta;
mod rar;
mod rar_handles;
mod scan;
mod search;

use cancel::Checker;
use jni::objects::{JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jint, jlong, jstring};
use jni::JNIEnv;
use std::cell::RefCell;
use std::path::Path;

fn arg(env: &mut JNIEnv, s: &JString) -> String {
    env.get_string(s).map(String::from).unwrap_or_default()
}

fn answer(env: &mut JNIEnv, s: String) -> jstring {
    env.new_string(s)
        .map(|s| s.into_raw())
        .unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_app_glassfm_core_nativebridge_NativeBridge_nativeList<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
    count_children: jboolean,
    token: jlong,
) -> jstring {
    let path = arg(&mut env, &path);
    let out = list::list(Path::new(&path), count_children != 0, &Checker::new(token));
    answer(&mut env, meta::response(out))
}

#[no_mangle]
#[allow(clippy::too_many_arguments)]
pub extern "system" fn Java_app_glassfm_core_nativebridge_NativeBridge_nativeSearch<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    root: JString<'local>,
    text: JString<'local>,
    flags: jint,
    category: jint,
    min_size: jlong,
    max_size: jlong,
    modified_after_ms: jlong,
    limit: jint,
    token: jlong,
) -> jstring {
    let root = arg(&mut env, &root);
    let text = arg(&mut env, &text);
    let q = search::Query::new(
        &text,
        flags,
        category,
        min_size,
        max_size,
        modified_after_ms,
    );
    let checker = Checker::new(token);
    let hits = search::search(Path::new(&root), &q, limit.max(0) as usize, &checker);
    answer(&mut env, meta::response(hits))
}

#[no_mangle]
pub extern "system" fn Java_app_glassfm_core_nativebridge_NativeBridge_nativeScan<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    root: JString<'local>,
    top_n: jint,
    token: jlong,
) -> jstring {
    let root = arg(&mut env, &root);
    let checker = Checker::new(token);
    let s = scan::scan(Path::new(&root), top_n.max(0) as usize, &checker);
    answer(&mut env, meta::response(s.map(scan::encode)))
}

#[no_mangle]
pub extern "system" fn Java_app_glassfm_core_nativebridge_NativeBridge_nativeCancel<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    token: jlong,
) {
    cancel::cancel(token);
}

#[no_mangle]
pub extern "system" fn Java_app_glassfm_core_nativebridge_NativeBridge_nativeForget<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    token: jlong,
) {
    cancel::forget(token);
}

// ---------------------------------------------------------------- RAR

thread_local! {
    /// Ошибка последнего nativeRarOpen в этом потоке (открытие возвращает только дескриптор).
    static RAR_LAST_ERROR: RefCell<String> = const { RefCell::new(String::new()) };
}

fn opt_string(env: &mut JNIEnv, s: &JString) -> Option<String> {
    if s.is_null() {
        None
    } else {
        env.get_string(s).ok().map(String::from)
    }
}

/// Открыть RAR. 0 — ошибка, её код — nativeRarLastError().
#[no_mangle]
pub extern "system" fn Java_app_glassfm_core_nativebridge_NativeBridge_nativeRarOpen<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
    password: JString<'local>,
) -> jlong {
    let path = arg(&mut env, &path);
    let password = opt_string(&mut env, &password);
    match rar::Reader::open(&path, password.as_deref()) {
        Ok(r) => {
            RAR_LAST_ERROR.with_borrow_mut(String::clear);
            rar_handles::register(r)
        }
        Err(e) => {
            RAR_LAST_ERROR.with(|cell| *cell.borrow_mut() = e.code());
            0
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_app_glassfm_core_nativebridge_NativeBridge_nativeRarLastError<
    'local,
>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
) -> jstring {
    let text = RAR_LAST_ERROR.with(|cell| cell.borrow().clone());
    answer(&mut env, text)
}

/// Следующая запись "флаги/размер/время/имя" (флаги: d — папка, e — зашифрована, l — ссылка),
/// null — конец архива, "!КОД" — ошибка.
#[no_mangle]
pub extern "system" fn Java_app_glassfm_core_nativebridge_NativeBridge_nativeRarNext<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
) -> jstring {
    match rar_handles::with_reader(handle, rar::Reader::next) {
        Ok(None) => std::ptr::null_mut(),
        Ok(Some(e)) => {
            let mut flags = String::new();
            if e.is_dir {
                flags.push('d')
            }
            if e.encrypted {
                flags.push('e')
            }
            if e.redirect {
                flags.push('l')
            }
            if flags.is_empty() {
                flags.push('-')
            }
            answer(
                &mut env,
                format!("{flags}/{}/{}/{}", e.size, e.mtime_ms, e.name),
            )
        }
        Err(e) => answer(&mut env, format!("!{}", e.code())),
    }
}

/// Пропустить текущую запись. null — успех, иначе "!КОД".
#[no_mangle]
pub extern "system" fn Java_app_glassfm_core_nativebridge_NativeBridge_nativeRarSkip<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
) -> jstring {
    match rar_handles::with_reader(handle, rar::Reader::skip) {
        Ok(()) => std::ptr::null_mut(),
        Err(e) => answer(&mut env, format!("!{}", e.code())),
    }
}

/// Данные текущей записи — в sink.write(byte[], int): Boolean кусками до 1 МБ.
/// null — успех, иначе "!КОД". Исключения Java внутри write не выпускаются: sink ловит их сам.
#[no_mangle]
pub extern "system" fn Java_app_glassfm_core_nativebridge_NativeBridge_nativeRarStream<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
    sink: JObject<'local>,
) -> jstring {
    const PIECE: usize = 1 << 20;
    // UnRAR отдаёт уже готовые блоки. Пустая запись не требует Java-массива,
    // а для мелких файлов достаточно фактической длины блока.
    let mut buffer = None;
    let mut capacity = 0;
    let mut push = |data: &[u8]| {
        let needed = data.len().min(PIECE);
        if needed > capacity {
            let Ok(array) = env.new_byte_array(needed as jint) else {
                return false;
            };
            buffer = Some(env.auto_local(array));
            capacity = needed;
        }
        let Some(array) = &buffer else { return true };
        for piece in data.chunks(capacity) {
            // SAFETY: u8 и i8 одного размера и выравнивания. JNI копирует байты как есть.
            let signed =
                unsafe { std::slice::from_raw_parts(piece.as_ptr().cast::<i8>(), piece.len()) };
            if env.set_byte_array_region(&**array, 0, signed).is_err() {
                return false;
            }
            let args = [JValue::Object(array), JValue::Int(piece.len() as jint)];
            let ok = env
                .call_method(&sink, "write", "([BI)Z", &args)
                .and_then(|v| v.z());
            if !matches!(ok, Ok(true)) {
                return false;
            }
        }
        true
    };
    let result = rar_handles::with_reader(handle, |r| r.stream(&mut push));
    // Если JVM сама выбросила исключение, вернём управление с исходной ошибкой.
    // Создавать строку через JNI в этом состоянии нельзя.
    if env.exception_check().unwrap_or(true) {
        return std::ptr::null_mut();
    }
    match result {
        Ok(()) => std::ptr::null_mut(),
        Err(e) => answer(&mut env, format!("!{}", e.code())),
    }
}

#[no_mangle]
pub extern "system" fn Java_app_glassfm_core_nativebridge_NativeBridge_nativeRarClose<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    handle: jlong,
) {
    rar_handles::close(handle);
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::fs::{self, create_dir_all, write};
    use std::path::PathBuf;

    fn tree(name: &str) -> PathBuf {
        let root = std::env::temp_dir().join(format!("fmnative-{name}-{}", std::process::id()));
        let _ = fs::remove_dir_all(&root);
        create_dir_all(root.join("Photos/Trip")).unwrap();
        create_dir_all(root.join(".hidden")).unwrap();
        write(root.join("Photos/Trip/Beach.JPG"), [1u8; 10]).unwrap();
        write(root.join("Photos/clip.mp4"), [1u8; 20]).unwrap();
        write(root.join("README"), [1u8; 3]).unwrap();
        write(root.join(".hidden/secret beach.txt"), b"x").unwrap();
        write(root.join("notes.txt"), "Купить молоко\nи хлеб".as_bytes()).unwrap();
        // «ПРИВЕТ мир» в Windows-1251
        write(
            root.join("old.txt"),
            [0xCF, 0xD0, 0xC8, 0xC2, 0xC5, 0xD2, 0x20, 0xEC, 0xE8, 0xF0],
        )
        .unwrap();
        root
    }

    fn q(text: &str) -> search::Query {
        search::Query::new(text, 0, -1, -1, -1, 0)
    }

    fn search_paths(
        root: &Path,
        q: &search::Query,
        limit: usize,
        checker: &Checker,
    ) -> Vec<String> {
        search::search(root, q, limit, checker)
            .unwrap()
            .split('\0')
            .filter(|s| !s.is_empty())
            .map(|r| r.splitn(4, '/').nth(3).unwrap().to_owned())
            .collect()
    }

    #[test]
    #[cfg(unix)]
    fn invalid_names_never_alias_a_real_replacement_character() {
        use std::os::unix::ffi::OsStrExt;
        let root = tree("invalid-bytes");
        let valid = root.join("doc-�.txt");
        let invalid = root.join(std::ffi::OsStr::from_bytes(b"doc-\xff.txt"));
        write(&valid, "valid").unwrap();
        write(&invalid, "raw").unwrap();
        let check = Checker::new(0);
        assert_eq!(
            list::list(&root, false, &Checker::new(0))
                .unwrap_err()
                .kind(),
            std::io::ErrorKind::InvalidData
        );
        assert_eq!(
            search::search(&root, &q("doc-"), 100, &check)
                .unwrap_err()
                .kind(),
            std::io::ErrorKind::InvalidData
        );
        assert!(matches!(
            scan::scan(&root, 100, &check),
            Err(error) if error.kind() == std::io::ErrorKind::InvalidData
        ));
        fs::remove_file(invalid).unwrap();
        assert!(list::list(&root, false, &Checker::new(0))
            .unwrap()
            .contains("/doc-�.txt"));
        assert_eq!(
            search_paths(&root, &q("doc-"), 100, &check),
            vec![valid.to_str().unwrap()]
        );
        assert!(scan::scan(&root, 100, &check)
            .unwrap()
            .top
            .iter()
            .any(|(_, _, p)| Path::new(p) == valid));
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn unavailable_root_is_not_an_empty_directory() {
        let root = tree("missing");
        let checker = Checker::new(0);
        for (dir, err) in [
            (root.join("gone"), "!Папка не найдена"),
            (root.join("README"), "!Это не папка"),
        ] {
            assert_eq!(
                meta::response(list::list(&dir, false, &Checker::new(0))),
                err
            );
            assert_eq!(
                meta::response(search::search(&dir, &q("*"), 10, &checker)),
                err
            );
            assert_eq!(
                meta::response(scan::scan(&dir, 10, &checker).map(scan::encode)),
                err
            );
        }
        let empty = root.join("empty");
        fs::create_dir(&empty).unwrap();
        assert_eq!(search::search(&empty, &q("*"), 10, &checker).unwrap(), "");
        assert_eq!(scan::scan(&empty, 0, &checker).unwrap().dirs, 1);
        fs::remove_dir_all(root).unwrap();
    }

    #[cfg(unix)]
    #[test]
    fn links_are_marked_but_not_walked_or_counted_twice() {
        use std::os::unix::fs::symlink;
        let root = tree("links");
        symlink(&root, root.join("loop")).unwrap();
        symlink(root.join("missing"), root.join("broken")).unwrap();
        let records = list::list(&root, false, &Checker::new(0)).unwrap();
        assert!(records
            .split('\0')
            .any(|r| r.starts_with("dl/0/") && r.ends_with("/loop")));
        assert!(records
            .split('\0')
            .any(|r| r.starts_with("l/0/") && r.ends_with("/broken")));
        let checker = Checker::new(0);
        let hit = search::search(&root, &q("loop"), 10, &checker).unwrap();
        assert!(hit.starts_with("l/0/") && !hit.contains('\0'));
        let report = scan::scan(&root, 0, &checker).unwrap();
        assert_eq!(report.files, 6);
        assert!(report.top.is_empty());
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    #[cfg(unix)]
    fn content_open_refuses_a_file_replaced_by_a_link() {
        let root = tree("content-link");
        let source = root.join("notes.txt");
        let original = root.join("original.txt");
        let expected = fs::symlink_metadata(&source).unwrap();
        let check = Checker::new(0);
        let mut reader = content::ContentSearch::default();
        assert!(reader.matches(&source, &expected, "молоко", &check));
        fs::rename(&source, &original).unwrap();
        std::os::unix::fs::symlink(&original, &source).unwrap();
        let follows_link = reader.matches(&source, &expected, "молоко", &check);
        fs::remove_file(&source).unwrap();
        fs::copy(&original, &source).unwrap();
        let switched_file = reader.matches(&source, &expected, "молоко", &check);
        fs::remove_dir_all(root).unwrap();
        assert!(!follows_link);
        assert!(!switched_file);
    }

    #[test]
    fn category_follows_kotlin_rules() {
        assert_eq!(category::category_of("A.PNG"), 0);
        assert_eq!(category::category_of("app.apk"), 5);
        assert_eq!(category::category_of("movie.mKv"), 1);
        assert_eq!(category::category_of("Makefile"), category::OTHER);
        assert_eq!(
            category::category_of(".mp3"),
            category::OTHER,
            "скрытое имя без расширения"
        );
    }

    #[test]
    fn list_reports_types_sizes_and_counts() {
        let root = tree("list");
        let entries = list::list(&root, true, &Checker::new(0)).unwrap();
        let photos = entries
            .split('\0')
            .find(|e| e.ends_with("/Photos"))
            .unwrap();
        assert!(photos.starts_with("d/0/") && photos.ends_with("/2/Photos"));
        let readme = entries
            .split('\0')
            .find(|e| e.ends_with("/README"))
            .unwrap();
        assert!(readme.starts_with("-/3/"));
        assert!(readme.split('/').nth(2).unwrap().parse::<i64>().unwrap() > 0);
        assert!(list::list(&root.join("nope"), false, &Checker::new(0)).is_err());
        let payload = list::list(&root.join("Photos"), false, &Checker::new(0)).unwrap();
        assert!(payload
            .split('\0')
            .any(|r| r.starts_with("d/0/") && r.ends_with("/-1/Trip")));
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn search_needs_every_word_and_skips_hidden() {
        let root = tree("search");
        let c = Checker::new(0);
        let found = search_paths(&root, &q("beach .jpg"), 10, &c);
        assert_eq!(found.len(), 1);
        assert!(found[0].ends_with("Beach.JPG"));
        assert!(search_paths(&root, &q("secret"), 10, &c).is_empty());
        let hidden = search::Query::new("secret", search::FLAG_HIDDEN, -1, -1, -1, 0);
        assert_eq!(search_paths(&root, &hidden, 10, &c).len(), 1);
        assert_eq!(search_paths(&root, &q("o"), 1, &c).len(), 1);
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn masks_and_filters() {
        let root = tree("filters");
        let c = Checker::new(0);
        assert_eq!(search_paths(&root, &q("*.mp4"), 10, &c).len(), 1);
        assert!(search::glob("img_0001.jpg", "img_????.jpg"));
        assert!(!search::glob("scan.pdf.bak", "*.pdf"));
        // Все видео — пустой текст и категория.
        let videos = search::Query::new("", 0, 1, -1, -1, 0);
        let hits = search_paths(&root, &videos, 10, &c);
        assert_eq!(hits.len(), 1);
        assert!(hits[0].ends_with("clip.mp4"));
        // 15–25 байт: только clip.mp4 (notes.txt — 37 байт), папки отсекаются фильтром размера.
        let mid = search::Query::new("", 0, -1, 15, 25, 0);
        let hits = search_paths(&root, &mid, 10, &c);
        assert_eq!(hits.len(), 1);
        assert!(hits[0].ends_with("clip.mp4"));
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn content_search_reads_utf8_and_cp1251() {
        let root = tree("content");
        let c = Checker::new(0);
        let milk = search::Query::new("МОЛОКО", search::FLAG_CONTENTS, -1, -1, -1, 0);
        let hits = search_paths(&root, &milk, 10, &c);
        assert_eq!(hits.len(), 1);
        assert!(hits[0].ends_with("notes.txt"));
        let old = search::Query::new("привет мир", search::FLAG_CONTENTS, -1, -1, -1, 0);
        assert!(search_paths(&root, &old, 10, &c)[0].ends_with("old.txt"));
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn scan_totals_children_and_largest_files() {
        let root = tree("scan");
        let c = Checker::new(0);
        let s = scan::scan(&root, 2, &c).unwrap();
        assert_eq!(s.files, 6);
        assert_eq!(s.bytes[0], 10, "изображения");
        assert_eq!(s.bytes[1], 20, "видео");
        // notes.txt (37 байт UTF-8) тяжелее всей папки Photos (30).
        assert_eq!(s.children[0].name, "notes.txt");
        let photos = s.children.iter().find(|c| c.name == "Photos").unwrap();
        assert_eq!((photos.bytes, photos.files), (30, 2));
        assert_eq!(s.top.len(), 2);
        assert!(s.top[0].2.ends_with("notes.txt"));
        assert!(s.top[1].2.ends_with("clip.mp4"));
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn scan_ties_have_the_same_prefix_for_every_limit() {
        use std::time::{Duration, UNIX_EPOCH};
        let root = tree("top-ties");
        let dir = root.join("equal");
        create_dir_all(&dir).unwrap();
        let names = ["😀.bin", "\u{e000}.bin", "я.bin", "a.bin", "z.bin"];
        for name in names {
            let file = fs::File::create(dir.join(name)).unwrap();
            file.set_len(11).unwrap();
            let seconds = if name == "z.bin" { 2 } else { 1 };
            file.set_modified(UNIX_EPOCH + Duration::from_secs(seconds))
                .unwrap();
        }
        let expected = ["z.bin", "a.bin", "я.bin", "😀.bin", "\u{e000}.bin"];
        for n in 0..=names.len() + 1 {
            let s = scan::scan(&dir, n, &Checker::new(0)).unwrap();
            let top: Vec<_> = s
                .top
                .iter()
                .map(|(_, _, path)| Path::new(path).file_name().unwrap().to_str().unwrap())
                .collect();
            assert_eq!(top, &expected[..n.min(names.len())], "limit={n}");
            assert_eq!(s.files, names.len() as u64);
            assert_eq!(s.bytes.iter().sum::<u64>(), 55);
        }
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn cancelled_token_stops_the_walk() {
        let root = std::env::temp_dir().join(format!("fmnative-cancel-{}", std::process::id()));
        let _ = fs::remove_dir_all(&root);
        create_dir_all(&root).unwrap();
        for i in 0..2000 {
            write(root.join(format!("f{i}.txt")), b"x").unwrap();
        }
        cancel::cancel(77);
        let c = Checker::new(77);
        let hits = search_paths(&root, &q("f"), 10_000, &c);
        assert!(hits.len() < 2000, "обход остановился: {}", hits.len());
        drop(c);
        let fresh = Checker::new(77);
        assert_eq!(
            search_paths(&root, &q("f"), 10_000, &fresh).len(),
            2000,
            "токен забыт после обхода"
        );
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn zero_limit_does_not_return_first_match() {
        let root = tree("empty-limit");
        let hits = search_paths(&root, &q("*"), 0, &Checker::new(0));
        assert!(hits.is_empty());
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn cancelled_before_start_also_stops_small_trees() {
        let root = tree("cancel-small");
        cancel::cancel(78);
        let checker = Checker::new(78);
        let hits = search_paths(&root, &q("*"), 25, &checker);
        assert!(hits.is_empty());
        drop(checker);
        cancel::cancel(79);
        let scan = scan::scan(&root, 10, &Checker::new(79)).unwrap();
        assert_eq!((scan.dirs, scan.files), (0, 0));
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn cancelled_listing_does_not_open_a_directory_or_affect_the_next_request() {
        let root = tree("cancel-list");
        for (token, counts) in [(281, false), (282, true)] {
            cancel::cancel(token);
            assert!(
                list::list(&root.join("missing"), counts, &Checker::new(token))
                    .unwrap()
                    .is_empty()
            );
            let actual = list::list(&root, counts, &Checker::new(token)).unwrap();
            assert!(!actual.is_empty());
            assert_eq!(actual, list::list(&root, counts, &Checker::new(0)).unwrap());
        }
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn cancellation_during_walk_is_seen_before_next_file() {
        let checker = Checker::new(80);
        let other = Checker::new(81);
        assert!(!checker.stop());
        std::thread::spawn(|| cancel::cancel(80)).join().unwrap();
        assert!(checker.stop());
        assert!(!other.stop());
        cancel::cancel(0);
        assert!(!Checker::new(0).stop());
    }

    #[test]
    fn wildcards_consume_unicode_and_literal_stars_in_names() {
        assert!(search::glob("*фото.jpg", "*.jpg"));
        assert!(search::glob("фото🌅.jpg", "фото?.jpg"));
        assert!(!search::glob("фото🌅.jpg", "фото??.jpg"));
        assert!(search::glob("🌟*отчёт", "**?*отчёт"));
        assert!(search::glob("абба", "*?б*а"));
        assert!(!search::glob("аа", "а*б"));
    }

    #[test]
    fn content_windows_1251_includes_letters_and_punctuation() {
        let root = tree("win-letters");
        // «Їжак і ґанок — Є!» в Windows-1251.
        write(
            root.join("letters.txt"),
            [
                0xaf, 0xe6, 0xe0, 0xea, 0x20, 0xb3, 0x20, 0xb4, 0xe0, 0xed, 0xee, 0xea, 0x20, 0x97,
                0x20, 0xaa, 0x21,
            ],
        )
        .unwrap();
        let query = search::Query::new("їжак І ҐАНОК — є!", search::FLAG_CONTENTS, -1, -1, -1, 0);
        let hits = search_paths(&root, &query, 10, &Checker::new(0));
        assert_eq!(hits.len(), 1);
        assert!(hits[0].ends_with("letters.txt"));
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn timestamps_before_epoch_keep_the_sign() {
        use std::time::{Duration, UNIX_EPOCH};
        let root = tree("negative-time");
        let file = fs::File::open(root.join("notes.txt")).unwrap();
        file.set_modified(UNIX_EPOCH - Duration::from_millis(1500))
            .unwrap();
        assert_eq!(meta::mtime_ms(&file.metadata().unwrap()), -1500);
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn glob_matches_exhaustive_reference_for_short_names() {
        // Для коротких вариантов можно независимо перебрать все длины звёздочки.
        fn reference(name: &[char], pattern: &[char]) -> bool {
            match pattern {
                [] => name.is_empty(),
                ['*', rest @ ..] => (0..=name.len()).any(|n| reference(&name[n..], rest)),
                [p, rest @ ..] => {
                    !name.is_empty() && (*p == '?' || name[0] == *p) && reference(&name[1..], rest)
                }
            }
        }

        let mut words = vec![(String::new(), Vec::<char>::new())];
        for _ in 0..4 {
            let mut next = vec![(String::new(), Vec::new())];
            for (word, _) in &words {
                for ch in ['я', '🌅', '*', '?'] {
                    let s = format!("{word}{ch}");
                    next.push((s.clone(), s.chars().collect()));
                }
            }
            words = next;
        }
        for (name, chars) in &words {
            for (mask, pattern) in &words {
                assert_eq!(
                    search::glob(name, mask),
                    reference(chars, pattern),
                    "{name:?} {mask:?}"
                );
            }
        }
    }
}
