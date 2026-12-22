//! Листинг сразу в ответ JNI. Для обычной записи достаточно одного lstat.

use crate::meta::{mtime_ms, utf8_name, Payload};
use std::fs;
use std::io;
use std::path::Path;

pub fn list(path: &Path, count_children: bool) -> io::Result<String> {
    let mut out = Payload::default();
    for entry in fs::read_dir(path)? {
        let entry = entry?;
        let file_name = entry.file_name();
        let name = utf8_name(&file_name)?;
        let Ok(lmeta) = entry.metadata() else {
            continue;
        };
        let is_link = lmeta.is_symlink();
        // По ссылке на папку можно войти, битую показываем как пустой файл.
        let meta = if is_link {
            fs::metadata(entry.path()).unwrap_or(lmeta)
        } else {
            lmeta
        };
        let is_dir = meta.is_dir();
        let count = if is_dir && count_children {
            fs::read_dir(entry.path())
                .and_then(|mut items| items.try_fold(0i64, |n, child| child.map(|_| n + 1)))
                .unwrap_or(-1)
        } else {
            -1
        };
        let flags = match (is_dir, is_link) {
            (true, true) => "dl",
            (true, false) => "d",
            (false, true) => "l",
            _ => "-",
        };
        let size = if meta.is_file() { meta.len() } else { 0 };
        let time = mtime_ms(&meta);
        out.record(format_args!("{flags}/{size}/{time}/{count}/{name}"));
    }
    Ok(out.finish())
}
