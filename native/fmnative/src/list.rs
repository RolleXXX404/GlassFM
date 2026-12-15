//! Листинг папки одним проходом: lstat на запись (java.io делал бы три-четыре вызова).

use crate::meta::{error, mtime_ms, Payload};
use std::fs;
use std::io::ErrorKind;
use std::path::Path;

pub struct Entry {
    pub name: String,
    pub is_dir: bool,
    pub is_link: bool,
    pub size: u64,
    pub mtime_ms: i64,
    pub child_count: i64,
}

pub fn list(path: &Path, count_children: bool) -> Result<Vec<Entry>, String> {
    let rd = fs::read_dir(path).map_err(|e| match e.kind() {
        ErrorKind::NotFound => "Папка не найдена".to_string(),
        ErrorKind::PermissionDenied => "Нет доступа к папке".to_string(),
        _ => format!("Не удалось прочитать папку: {e}"),
    })?;
    let mut out = Vec::new();
    for entry in rd.flatten() {
        let name = entry.file_name().to_string_lossy().into_owned();
        let lmeta = match entry.metadata() {
            Ok(m) => m,
            Err(_) => continue,
        };
        let is_link = lmeta.file_type().is_symlink();
        // У ссылки тип и размер — как у цели (в папку по ссылке можно войти); битая — пустой файл.
        let meta = if is_link { fs::metadata(entry.path()).unwrap_or(lmeta) } else { lmeta };
        let is_dir = meta.is_dir();
        let child_count = if is_dir && count_children {
            fs::read_dir(entry.path()).map(|r| r.count() as i64).unwrap_or(-1)
        } else {
            -1
        };
        out.push(Entry {
            name,
            is_dir,
            is_link,
            size: if meta.is_file() { meta.len() } else { 0 },
            mtime_ms: mtime_ms(&meta),
            child_count,
        });
    }
    Ok(out)
}

pub fn encode(result: Result<Vec<Entry>, String>) -> String {
    match result {
        Err(e) => error(&e),
        Ok(entries) => {
            let mut p = Payload::default();
            for e in entries {
                let flags = match (e.is_dir, e.is_link) {
                    (true, true) => "dl",
                    (true, false) => "d",
                    (false, true) => "l",
                    _ => "-",
                };
                p.record(&[flags, &e.size.to_string(), &e.mtime_ms.to_string(), &e.child_count.to_string(), &e.name]);
            }
            p.finish()
        }
    }
}
