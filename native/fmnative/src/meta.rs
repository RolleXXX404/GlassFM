//! Общие помощники: время изменения в миллисекундах и запись ответа для Kotlin.

use std::fs::Metadata;
use std::time::UNIX_EPOCH;

pub fn mtime_ms(meta: &Metadata) -> i64 {
    meta.modified()
        .ok()
        .and_then(|t| t.duration_since(UNIX_EPOCH).ok())
        .map(|d| d.as_millis() as i64)
        .unwrap_or(0)
}

/// Ответ для Kotlin: записи разделены NUL, поля — '/', последнее поле (имя или путь)
/// может содержать '/', но не NUL. Ни то, ни другое не встречается в именах файлов.
#[derive(Default)]
pub struct Payload {
    out: String,
}

impl Payload {
    pub fn record(&mut self, fields: &[&str]) {
        if !self.out.is_empty() {
            self.out.push('\0');
        }
        for (i, f) in fields.iter().enumerate() {
            if i > 0 {
                self.out.push('/');
            }
            self.out.push_str(f);
        }
    }

    pub fn finish(self) -> String {
        self.out
    }
}

/// Ошибка для Kotlin: строка с '!' в начале.
pub fn error(message: &str) -> String {
    format!("!{message}")
}
