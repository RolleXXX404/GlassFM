//! Нативное ядро Glass FM: листинг, поиск и анализ хранилища.
//! Ответы — строки в формате meta::Payload; разбирает их app.glassfm.core.nativebridge.NativeBridge.

mod cancel;
mod category;
mod list;
mod meta;
mod rar;
mod scan;
mod search;

use cancel::Checker;
use jni::objects::{JClass, JObject, JString, JValue};
use jni::sys::{jboolean, jint, jlong, jstring};
use std::cell::RefCell;
use jni::JNIEnv;
use std::path::Path;

fn arg(env: &mut JNIEnv, s: &JString) -> String {
    env.get_string(s).map(String::from).unwrap_or_default()
}

fn answer(env: &mut JNIEnv, s: String) -> jstring {
    env.new_string(s).map(|s| s.into_raw()).unwrap_or(std::ptr::null_mut())
}

#[no_mangle]
pub extern "system" fn Java_app_glassfm_core_nativebridge_NativeBridge_nativeList<'local>(
    mut env: JNIEnv<'local>,
    _class: JClass<'local>,
    path: JString<'local>,
    count_children: jboolean,
) -> jstring {
    let path = arg(&mut env, &path);
    let out = list::encode(list::list(Path::new(&path), count_children != 0));
    answer(&mut env, out)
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
    let q = search::Query::new(&text, flags, category, min_size, max_size, modified_after_ms);
    let mut checker = Checker::new(token);
    let hits = search::search(Path::new(&root), &q, limit.max(1) as usize, &mut checker);
    answer(&mut env, search::encode(hits))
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
    let mut checker = Checker::new(token);
    let s = scan::scan(Path::new(&root), top_n.max(0) as usize, &mut checker);
    answer(&mut env, scan::encode(s))
}

#[no_mangle]
pub extern "system" fn Java_app_glassfm_core_nativebridge_NativeBridge_nativeCancel<'local>(
    _env: JNIEnv<'local>,
    _class: JClass<'local>,
    token: jlong,
) {
    cancel::cancel(token);
}

// ---------------------------------------------------------------- RAR

thread_local! {
    /// Ошибка последнего nativeRarOpen в этом потоке (открытие возвращает только дескриптор).
    static RAR_LAST_ERROR: RefCell<String> = const { RefCell::new(String::new()) };
}

fn rar_reader<'a>(handle: jlong) -> Option<&'a mut rar::Reader> {
    if handle == 0 {
        None
    } else {
        // SAFETY: дескриптор выдан nativeRarOpen и ещё не закрыт (за этим следит Kotlin).
        Some(unsafe { &mut *(handle as *mut rar::Reader) })
    }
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
        Ok(r) => Box::into_raw(Box::new(r)) as jlong,
        Err(e) => {
            RAR_LAST_ERROR.with(|cell| *cell.borrow_mut() = e.code());
            0
        }
    }
}

#[no_mangle]
pub extern "system" fn Java_app_glassfm_core_nativebridge_NativeBridge_nativeRarLastError<'local>(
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
    let Some(r) = rar_reader(handle) else { return answer(&mut env, "!ERROR:архив закрыт".into()) };
    match r.next() {
        Ok(None) => std::ptr::null_mut(),
        Ok(Some(e)) => {
            let mut flags = String::new();
            if e.is_dir { flags.push('d') }
            if e.encrypted { flags.push('e') }
            if e.redirect { flags.push('l') }
            if flags.is_empty() { flags.push('-') }
            answer(&mut env, format!("{flags}/{}/{}/{}", e.size, e.mtime_ms, e.name))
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
    let Some(r) = rar_reader(handle) else { return answer(&mut env, "!ERROR:архив закрыт".into()) };
    match r.skip() {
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
    let Some(r) = rar_reader(handle) else { return answer(&mut env, "!ERROR:архив закрыт".into()) };
    const PIECE: usize = 1 << 20;
    let buffer = match env.new_byte_array(PIECE as jint) {
        Ok(b) => b,
        Err(_) => return answer(&mut env, "!ERROR:не хватает памяти".into()),
    };
    let result = {
        let env_ref = &mut env;
        let mut push = |data: &[u8]| -> bool {
            for piece in data.chunks(PIECE) {
                // SAFETY: u8 и i8 одного размера; JNI копирует байты как есть.
                let signed = unsafe { std::slice::from_raw_parts(piece.as_ptr() as *const i8, piece.len()) };
                if env_ref.set_byte_array_region(&buffer, 0, signed).is_err() {
                    let _ = env_ref.exception_clear();
                    return false;
                }
                let ok = env_ref
                    .call_method(&sink, "write", "([BI)Z", &[JValue::Object(&buffer), JValue::Int(piece.len() as jint)])
                    .and_then(|v| v.z());
                match ok {
                    Ok(true) => {}
                    _ => {
                        let _ = env_ref.exception_clear();
                        return false;
                    }
                }
            }
            true
        };
        r.stream(&mut push)
    };
    let _ = env.delete_local_ref(buffer);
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
    if handle != 0 {
        // SAFETY: дескриптор выдан nativeRarOpen; Kotlin закрывает его ровно один раз.
        drop(unsafe { Box::from_raw(handle as *mut rar::Reader) });
    }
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
        write(root.join("old.txt"), [0xCF, 0xD0, 0xC8, 0xC2, 0xC5, 0xD2, 0x20, 0xEC, 0xE8, 0xF0]).unwrap();
        root
    }

    fn q(text: &str) -> search::Query {
        search::Query::new(text, 0, -1, -1, -1, 0)
    }

    #[test]
    fn category_follows_kotlin_rules() {
        assert_eq!(category::category_of("A.PNG"), 0);
        assert_eq!(category::category_of("app.apk"), 5);
        assert_eq!(category::category_of("Makefile"), category::OTHER);
        assert_eq!(category::category_of(".mp3"), category::OTHER, "скрытое имя без расширения");
    }

    #[test]
    fn list_reports_types_sizes_and_counts() {
        let root = tree("list");
        let entries = list::list(&root, true).unwrap();
        let photos = entries.iter().find(|e| e.name == "Photos").unwrap();
        assert!(photos.is_dir);
        assert_eq!(photos.child_count, 2);
        let readme = entries.iter().find(|e| e.name == "README").unwrap();
        assert_eq!(readme.size, 3);
        assert!(readme.mtime_ms > 0);
        assert!(list::list(&root.join("nope"), false).is_err());
        let payload = list::encode(list::list(&root.join("Photos"), false));
        assert!(payload.split('\0').any(|r| r.starts_with("d/0/") && r.ends_with("/-1/Trip")));
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn search_needs_every_word_and_skips_hidden() {
        let root = tree("search");
        let mut c = Checker::new(0);
        let found = search::search(&root, &q("beach .jpg"), 10, &mut c);
        assert_eq!(found.len(), 1);
        assert!(found[0].path.ends_with("Beach.JPG"));
        assert!(search::search(&root, &q("secret"), 10, &mut c).is_empty());
        let hidden = search::Query::new("secret", search::FLAG_HIDDEN, -1, -1, -1, 0);
        assert_eq!(search::search(&root, &hidden, 10, &mut c).len(), 1);
        assert_eq!(search::search(&root, &q("o"), 1, &mut c).len(), 1);
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn masks_and_filters() {
        let root = tree("filters");
        let mut c = Checker::new(0);
        assert_eq!(search::search(&root, &q("*.mp4"), 10, &mut c).len(), 1);
        assert!(search::glob("img_0001.jpg", "img_????.jpg"));
        assert!(!search::glob("scan.pdf.bak", "*.pdf"));
        // Все видео — пустой текст и категория.
        let videos = search::Query::new("", 0, 1, -1, -1, 0);
        let hits = search::search(&root, &videos, 10, &mut c);
        assert_eq!(hits.len(), 1);
        assert!(hits[0].path.ends_with("clip.mp4"));
        // 15–25 байт: только clip.mp4 (notes.txt — 37 байт), папки отсекаются фильтром размера.
        let mid = search::Query::new("", 0, -1, 15, 25, 0);
        let hits = search::search(&root, &mid, 10, &mut c);
        assert_eq!(hits.len(), 1);
        assert!(hits[0].path.ends_with("clip.mp4"));
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn content_search_reads_utf8_and_cp1251() {
        let root = tree("content");
        let mut c = Checker::new(0);
        let milk = search::Query::new("МОЛОКО", search::FLAG_CONTENTS, -1, -1, -1, 0);
        let hits = search::search(&root, &milk, 10, &mut c);
        assert_eq!(hits.len(), 1);
        assert!(hits[0].path.ends_with("notes.txt"));
        let old = search::Query::new("привет мир", search::FLAG_CONTENTS, -1, -1, -1, 0);
        assert!(search::search(&root, &old, 10, &mut c)[0].path.ends_with("old.txt"));
        fs::remove_dir_all(root).unwrap();
    }

    #[test]
    fn scan_totals_children_and_largest_files() {
        let root = tree("scan");
        let mut c = Checker::new(0);
        let s = scan::scan(&root, 2, &mut c);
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
    fn cancelled_token_stops_the_walk() {
        let root = std::env::temp_dir().join(format!("fmnative-cancel-{}", std::process::id()));
        let _ = fs::remove_dir_all(&root);
        create_dir_all(&root).unwrap();
        for i in 0..2000 {
            write(root.join(format!("f{i}.txt")), b"x").unwrap();
        }
        cancel::cancel(77);
        let mut c = Checker::new(77);
        let hits = search::search(&root, &q("f"), 10_000, &mut c);
        assert!(hits.len() < 2000, "обход остановился: {}", hits.len());
        drop(c);
        let mut fresh = Checker::new(77);
        assert_eq!(search::search(&root, &q("f"), 10_000, &mut fresh).len(), 2000, "токен забыт после обхода");
        fs::remove_dir_all(root).unwrap();
    }
}
