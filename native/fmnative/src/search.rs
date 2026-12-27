//! Поиск по дереву: имя содержит все слова запроса (или подходит под маску со * и ?),
//! фильтры по категории, размеру и дате, по желанию — текст внутри файла.
//! Правила сопоставления имён — те же, что у Kotlin NameMatcher.

use crate::cancel::Checker;
use crate::category::{category_of, is_binary_category};
use crate::content::ContentSearch;
use crate::meta::{entries, mtime_ms, utf8_name, Payload};
use std::io;
use std::path::{Path, PathBuf};

pub const FLAG_CONTENTS: i32 = 1;
pub const FLAG_HIDDEN: i32 = 2;

enum Term {
    Word(String),
    Mask(String),
}

pub struct Query {
    tokens: Vec<Term>,
    /// Текст для поиска внутри файлов, в нижнем регистре; None — не искать.
    content: Option<String>,
    category: Option<usize>,
    min_size: Option<u64>,
    max_size: Option<u64>,
    modified_after_ms: Option<i64>,
    include_hidden: bool,
}

impl Query {
    pub fn new(
        text: &str,
        flags: i32,
        category: i32,
        min_size: i64,
        max_size: i64,
        modified_after_ms: i64,
    ) -> Self {
        let lower = text.to_lowercase();
        let tokens = lower
            .split([' ', '\t', '\r', '\n', '\u{a0}', '\u{202f}'])
            .filter(|t| !t.trim().is_empty())
            .map(|t| {
                if t.contains(['*', '?']) {
                    Term::Mask(t.to_owned())
                } else {
                    Term::Word(t.to_owned())
                }
            })
            .collect();
        let phrase = lower.trim();
        Query {
            tokens,
            content: (flags & FLAG_CONTENTS != 0 && !phrase.is_empty()).then(|| phrase.to_owned()),
            category: if category >= 0 {
                Some(category as usize)
            } else {
                None
            },
            min_size: if min_size >= 0 {
                Some(min_size as u64)
            } else {
                None
            },
            max_size: if max_size >= 0 {
                Some(max_size as u64)
            } else {
                None
            },
            modified_after_ms: if modified_after_ms > 0 {
                Some(modified_after_ms)
            } else {
                None
            },
            include_hidden: flags & FLAG_HIDDEN != 0,
        }
    }

    fn name_matches(&self, name: &str, scratch: &mut String) -> bool {
        if self.tokens.is_empty() {
            return true;
        }
        // Для имён камеры и загрузок переиспользуем буфер на весь обход.
        // Unicode учитывает контекст символов и может менять длину строки.
        let unicode;
        let lower = if name.is_ascii() {
            scratch.clear();
            scratch.push_str(name);
            scratch.make_ascii_lowercase();
            scratch.as_str()
        } else {
            unicode = name.to_lowercase();
            &unicode
        };
        self.tokens.iter().all(|term| match term {
            Term::Word(word) => lower.contains(word),
            Term::Mask(mask) => glob(lower, mask),
        })
    }

    fn accepts_type(&self, name: &str, is_dir: bool) -> bool {
        if is_dir {
            self.category.is_none() && self.min_size.is_none() && self.max_size.is_none()
        } else {
            self.category.is_none_or(|c| category_of(name) == c)
        }
    }

    fn accepts_metadata(&self, size: u64, mtime: i64) -> bool {
        self.modified_after_ms.is_none_or(|after| mtime >= after)
            && self.min_size.is_none_or(|min| size >= min)
            && self.max_size.is_none_or(|max| size <= max)
    }
}

/// Маска на всё имя. Курсоры всегда указывают на границу символа UTF-8.
/// Звёздочку шаблона обрабатываем первой, даже если само имя начинается с '*'.
pub fn glob(mut name: &str, mut pattern: &str) -> bool {
    let mut star = None;
    while let Some(ch) = name.chars().next() {
        if let Some(after) = pattern.strip_prefix('*') {
            if after.is_empty() {
                return true;
            }
            pattern = after;
            star = Some((name, pattern));
        } else if let Some(rest) = pattern
            .strip_prefix('?')
            .or_else(|| pattern.strip_prefix(ch))
        {
            name = &name[ch.len_utf8()..];
            pattern = rest;
        } else if let Some((mark, after)) = star {
            let Some(first) = mark.chars().next() else {
                return false;
            };
            name = &mark[first.len_utf8()..];
            pattern = after;
            star = Some((name, after));
        } else {
            return false;
        }
    }
    pattern.trim_start_matches('*').is_empty()
}

pub fn search(root: &Path, q: &Query, mut limit: usize, checker: &Checker) -> io::Result<String> {
    let mut hits = Payload::default();
    if limit == 0 {
        return Ok(hits.finish());
    }
    let mut contents = ContentSearch::default();
    let mut scratch = String::new();
    let mut stack: Vec<PathBuf> = vec![root.to_path_buf()];
    'outer: while let Some(dir) = stack.pop() {
        if checker.stop() {
            break;
        }
        let Some(rd) = entries(&dir, root)? else {
            continue;
        };
        for entry in rd {
            let entry = entry?;
            if checker.stop() {
                break 'outer;
            }
            let file_name = entry.file_name();
            let name = utf8_name(&file_name)?;
            if !q.include_hidden && name.starts_with('.') {
                continue;
            }
            let Ok(ft) = entry.file_type() else { continue };
            let is_dir = ft.is_dir();
            // Даже если папка не подходит по фильтрам, файлы в ней могут подойти.
            // file_type() не следует по символьным ссылкам.
            if is_dir {
                stack.push(entry.path());
            }
            if !q.accepts_type(name, is_dir) {
                continue;
            }
            let by_name = q.name_matches(name, &mut scratch);
            let needle = q.content.as_deref().filter(|_| {
                !by_name
                    && ft.is_file()
                    && !is_binary_category(q.category.unwrap_or_else(|| category_of(name)))
            });
            // Имя и тип доступны из readdir. lstat нужен только для кандидатов.
            if !by_name && needle.is_none() {
                continue;
            }
            let Ok(meta) = entry.metadata() else { continue };
            let size = if meta.is_file() { meta.len() } else { 0 };
            let mtime = mtime_ms(&meta);
            if !q.accepts_metadata(size, mtime) {
                continue;
            }
            let path = entry.path();
            if let Some(text) = needle {
                if !contents.matches(&path, &meta, text, checker) {
                    continue;
                }
            }
            let flags = if is_dir {
                "d"
            } else if ft.is_symlink() {
                "l"
            } else {
                "-"
            };
            let path = utf8_name(path.as_os_str())?;
            hits.record(format_args!("{flags}/{size}/{mtime}/{path}"));
            limit -= 1;
            if limit == 0 {
                break 'outer;
            }
        }
    }
    Ok(if checker.stop() {
        String::new()
    } else {
        hits.finish()
    })
}
