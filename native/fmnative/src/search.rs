//! Поиск по дереву: имя содержит все слова запроса (или подходит под маску со * и ?),
//! фильтры по категории, размеру и дате, по желанию — текст внутри файла.
//! Правила сопоставления имён — те же, что у Kotlin NameMatcher.

use crate::cancel::Checker;
use crate::category::{category_of, is_binary_category};
use crate::meta::{mtime_ms, Payload};
use std::fs;
use std::path::{Path, PathBuf};

pub const FLAG_CONTENTS: i32 = 1;
pub const FLAG_HIDDEN: i32 = 2;

const MAX_CONTENT_BYTES: u64 = 16 * 1024 * 1024;

pub struct Query {
    pub tokens: Vec<String>,
    /// Текст для поиска внутри файлов, в нижнем регистре; None — не искать.
    pub content: Option<String>,
    pub category: Option<usize>,
    pub min_size: Option<u64>,
    pub max_size: Option<u64>,
    pub modified_after_ms: Option<i64>,
    pub include_hidden: bool,
}

impl Query {
    pub fn new(text: &str, flags: i32, category: i32, min_size: i64, max_size: i64, modified_after_ms: i64) -> Self {
        let lower = text.to_lowercase();
        let tokens = lower.split([' ', '\t']).filter(|t| !t.is_empty()).map(String::from).collect();
        let phrase = lower.trim().to_string();
        Query {
            tokens,
            content: if flags & FLAG_CONTENTS != 0 && !phrase.is_empty() { Some(phrase) } else { None },
            category: if category >= 0 { Some(category as usize) } else { None },
            min_size: if min_size >= 0 { Some(min_size as u64) } else { None },
            max_size: if max_size >= 0 { Some(max_size as u64) } else { None },
            modified_after_ms: if modified_after_ms > 0 { Some(modified_after_ms) } else { None },
            include_hidden: flags & FLAG_HIDDEN != 0,
        }
    }

    fn name_matches(&self, lower_name: &str) -> bool {
        self.tokens.iter().all(|t| if t.contains('*') || t.contains('?') { glob(lower_name, t) } else { lower_name.contains(t.as_str()) })
    }

    /// Файловые фильтры: категория и размер отсекают папки.
    fn filters_pass(&self, name: &str, is_dir: bool, size: u64, mtime: i64) -> bool {
        if let Some(after) = self.modified_after_ms {
            if mtime < after {
                return false;
            }
        }
        if self.category.is_some() || self.min_size.is_some() || self.max_size.is_some() {
            if is_dir {
                return false;
            }
            if let Some(c) = self.category {
                if category_of(name) != c {
                    return false;
                }
            }
            if self.min_size.is_some_and(|m| size < m) || self.max_size.is_some_and(|m| size > m) {
                return false;
            }
        }
        true
    }
}

/// Маска по всему имени (оба аргумента уже в нижнем регистре).
pub fn glob(name: &str, pattern: &str) -> bool {
    let n: Vec<char> = name.chars().collect();
    let p: Vec<char> = pattern.chars().collect();
    let (mut i, mut j) = (0usize, 0usize);
    let mut star: Option<usize> = None;
    let mut mark = 0usize;
    while i < n.len() {
        if j < p.len() && (p[j] == '?' || p[j] == n[i]) {
            i += 1;
            j += 1;
        } else if j < p.len() && p[j] == '*' {
            star = Some(j);
            j += 1;
            mark = i;
        } else if let Some(s) = star {
            j = s + 1;
            mark += 1;
            i = mark;
        } else {
            return false;
        }
    }
    while j < p.len() && p[j] == '*' {
        j += 1;
    }
    j == p.len()
}

pub struct Hit {
    pub path: String,
    pub is_dir: bool,
    pub size: u64,
    pub mtime_ms: i64,
}

pub fn search(root: &Path, q: &Query, limit: usize, checker: &mut Checker) -> Vec<Hit> {
    let mut hits = Vec::new();
    let mut stack: Vec<PathBuf> = vec![root.to_path_buf()];
    'outer: while let Some(dir) = stack.pop() {
        let rd = match fs::read_dir(&dir) {
            Ok(r) => r,
            Err(_) => continue,
        };
        for entry in rd.flatten() {
            if checker.stop() {
                break 'outer;
            }
            let name = entry.file_name().to_string_lossy().into_owned();
            if !q.include_hidden && name.starts_with('.') {
                continue;
            }
            let ft = match entry.file_type() {
                Ok(t) => t,
                Err(_) => continue,
            };
            let is_dir = ft.is_dir();
            let meta = entry.metadata().ok();
            let size = meta.as_ref().filter(|m| m.is_file()).map(|m| m.len()).unwrap_or(0);
            let mtime = meta.as_ref().map(mtime_ms).unwrap_or(0);
            if q.filters_pass(&name, is_dir, size, mtime) {
                let lower = name.to_lowercase();
                let matched = q.name_matches(&lower)
                    || (!is_dir && q.content.as_deref().is_some_and(|c| content_matches(&entry.path(), &name, size, c)));
                if matched {
                    hits.push(Hit { path: entry.path().to_string_lossy().into_owned(), is_dir, size, mtime_ms: mtime });
                    if hits.len() >= limit {
                        break 'outer;
                    }
                }
            }
            if is_dir && !ft.is_symlink() {
                stack.push(entry.path());
            }
        }
    }
    hits
}

fn content_matches(path: &Path, name: &str, size: u64, needle: &str) -> bool {
    if size == 0 || size > MAX_CONTENT_BYTES || is_binary_category(category_of(name)) {
        return false;
    }
    let bytes = match fs::read(path) {
        Ok(b) => b,
        Err(_) => return false,
    };
    if bytes[..bytes.len().min(8192)].contains(&0) {
        return false;
    }
    let text = match std::str::from_utf8(&bytes) {
        Ok(s) => s.to_lowercase(),
        // Не UTF-8 — скорее всего Windows-1251: русские документы из Windows.
        Err(_) => cp1251_lower(&bytes),
    };
    text.contains(needle)
}

/// Windows-1251 → строчные буквы Unicode (для поиска хватает букв; прочее — '?').
pub fn cp1251_lower(bytes: &[u8]) -> String {
    bytes
        .iter()
        .map(|&b| match b {
            0..=0x7F => (b as char).to_ascii_lowercase(),
            0xC0..=0xDF => char::from_u32(0x430 + (b - 0xC0) as u32).unwrap_or('?'),
            0xE0..=0xFF => char::from_u32(0x430 + (b - 0xE0) as u32).unwrap_or('?'),
            0xA8 | 0xB8 => 'ё',
            _ => '?',
        })
        .collect()
}

pub fn encode(hits: Vec<Hit>) -> String {
    let mut p = Payload::default();
    for h in hits {
        p.record(&[if h.is_dir { "d" } else { "-" }, &h.size.to_string(), &h.mtime_ms.to_string(), &h.path]);
    }
    p.finish()
}
