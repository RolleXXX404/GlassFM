//! Время, обход дерева и запись результата для Kotlin.

use std::ffi::OsStr;
use std::fmt::{self, Write};
use std::fs::{self, Metadata, ReadDir};
use std::io;
use std::path::Path;
use std::time::UNIX_EPOCH;

/// Замена неверных байтов на U+FFFD может выдать путь другого существующего файла.
pub fn utf8_name(name: &OsStr) -> io::Result<&str> {
    name.to_str().ok_or_else(|| {
        io::Error::new(
            io::ErrorKind::InvalidData,
            "в папке есть имя, которое нельзя прочитать в UTF-8",
        )
    })
}

pub fn mtime_ms(meta: &Metadata) -> i64 {
    match meta.modified() {
        Ok(time) => match time.duration_since(UNIX_EPOCH) {
            Ok(d) => d.as_millis() as i64,
            Err(e) => -(e.duration().as_millis() as i64),
        },
        Err(_) => 0,
    }
}

/// Если сам корень недоступен, показываем причину. Недоступные подпапки
/// пропускаем, чтобы остальные результаты оставались доступны.
pub fn entries(dir: &Path, root: &Path) -> io::Result<Option<ReadDir>> {
    match fs::read_dir(dir) {
        Ok(reader) => Ok(Some(reader)),
        Err(e) if dir == root => Err(e),
        Err(_) => Ok(None),
    }
}

/// Строки с '!' в начале NativePayload преобразует в IOException.
pub fn response(result: io::Result<String>) -> String {
    result.unwrap_or_else(|e| match e.kind() {
        io::ErrorKind::NotFound => "!Папка не найдена".into(),
        io::ErrorKind::NotADirectory => "!Это не папка".into(),
        io::ErrorKind::PermissionDenied => "!Нет доступа к папке".into(),
        _ => format!("!Не удалось прочитать папку: {e}"),
    })
}

/// Записи разделены NUL, поля — '/', последнее поле содержит имя или полный путь.
/// Пишем числа сразу в ответ, без выделения отдельной строки на каждое поле.
#[derive(Default)]
pub struct Payload {
    out: String,
}

impl Payload {
    pub fn record(&mut self, fields: fmt::Arguments<'_>) {
        if !self.out.is_empty() {
            self.out.push('\0');
        }
        self.append(fields);
    }

    pub fn append(&mut self, fields: fmt::Arguments<'_>) {
        self.out.write_fmt(fields).expect("запись в String");
    }

    pub fn finish(self) -> String {
        self.out
    }
}
