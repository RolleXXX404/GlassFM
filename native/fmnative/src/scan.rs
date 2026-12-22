//! Анализ занятого места одним обходом: объём по категориям, размеры прямых потомков корня
//! (какие папки «тяжёлые») и N самых крупных файлов во всём дереве.

use crate::cancel::Checker;
use crate::category::{category_of, CATS};
use crate::meta::{entries, mtime_ms, utf8_name, Payload};
use std::cmp::Ordering;
use std::collections::BinaryHeap;
use std::io;
use std::path::{Path, PathBuf};

pub struct Child {
    pub name: String,
    pub is_dir: bool,
    pub bytes: u64,
    pub files: u64,
    pub mtime_ms: i64,
}

#[derive(Default)]
pub struct Scan {
    pub files: u64,
    pub dirs: u64,
    pub bytes: [u64; CATS],
    pub children: Vec<Child>,
    /// (байты, время изменения, путь) — по убыванию размера.
    pub top: Vec<(u64, i64, String)>,
}

// Строки JVM сравниваются по UTF-16. В частности, эмодзи предшествуют U+E000.
fn by_name(a: &str, b: &str) -> Ordering {
    if a.is_ascii() && b.is_ascii() {
        a.cmp(b)
    } else {
        a.encode_utf16().cmp(b.encode_utf16())
    }
}

/// Порядок отчёта. В вершине BinaryHeap — последний (худший) из вошедших в топ.
#[derive(Eq, PartialEq)]
struct RankedFile {
    bytes: u64,
    changed: i64,
    path: String,
}

impl RankedFile {
    fn compare(&self, bytes: u64, changed: i64, path: &str) -> Ordering {
        bytes
            .cmp(&self.bytes)
            .then_with(|| changed.cmp(&self.changed))
            .then_with(|| by_name(&self.path, path))
    }
}

impl Ord for RankedFile {
    fn cmp(&self, other: &Self) -> Ordering {
        self.compare(other.bytes, other.changed, &other.path)
    }
}

impl PartialOrd for RankedFile {
    fn partial_cmp(&self, other: &Self) -> Option<Ordering> {
        Some(self.cmp(other))
    }
}

pub fn scan(root: &Path, top_n: usize, checker: &Checker) -> io::Result<Scan> {
    let mut s = Scan::default();
    let mut heap: BinaryHeap<RankedFile> = BinaryHeap::new();
    // В стеке — папка и номер прямого потомка корня, к которому она относится.
    let mut stack: Vec<(PathBuf, Option<usize>)> = vec![(root.to_path_buf(), None)];
    'outer: while let Some((mut dir, owner)) = stack.pop() {
        if checker.stop() {
            break;
        }
        let Some(rd) = entries(&dir, root)? else {
            continue;
        };
        s.dirs += 1;
        for entry in rd {
            let entry = entry?;
            if checker.stop() {
                break 'outer;
            }
            let file_name = entry.file_name();
            let name = utf8_name(&file_name)?;
            // DirEntry::metadata делает lstat. Тип уже есть в результате.
            let Ok(meta) = entry.metadata() else { continue };
            if meta.is_symlink() {
                continue;
            }
            let slot = owner.unwrap_or_else(|| {
                s.children.push(Child {
                    name: name.to_string(),
                    is_dir: meta.is_dir(),
                    bytes: 0,
                    files: 0,
                    mtime_ms: mtime_ms(&meta),
                });
                s.children.len() - 1
            });
            if meta.is_dir() {
                stack.push((entry.path(), Some(slot)));
            } else if meta.is_file() {
                let len = meta.len();
                s.files += 1;
                s.bytes[category_of(name)] += len;
                s.children[slot].bytes += len;
                s.children[slot].files += 1;

                if top_n == 0
                    || (heap.len() == top_n && heap.peek().is_some_and(|last| len < last.bytes))
                {
                    continue;
                }
                let changed = mtime_ms(&meta);
                // Путь для сравнения собираем в буфере папки. Владеют своей строкой
                // только вошедшие в топ, даже при тысячах файлов равного размера.
                dir.push(&file_name);
                let path = utf8_name(dir.as_os_str())?;
                if heap.len() < top_n {
                    heap.push(RankedFile {
                        bytes: len,
                        changed,
                        path: path.to_owned(),
                    });
                } else if let Some(mut last) = heap.peek_mut() {
                    if last.compare(len, changed, path).is_gt() {
                        last.bytes = len;
                        last.changed = changed;
                        last.path.clear();
                        last.path.push_str(path);
                    }
                }
                dir.pop();
            }
        }
    }
    if checker.stop() {
        // Не сортируем и не передаём в JNI неполный отчёт.
        return Ok(Scan::default());
    }
    s.children.sort_unstable_by(|a, b| {
        b.bytes
            .cmp(&a.bytes)
            .then_with(|| by_name(&a.name, &b.name))
    });
    s.top = heap
        .into_sorted_vec()
        .into_iter()
        .map(|x| (x.bytes, x.changed, x.path))
        .collect();
    Ok(s)
}

pub fn encode(s: Scan) -> String {
    let mut p = Payload::default();
    p.record(format_args!("S/{}/{}", s.files, s.dirs));
    for bytes in s.bytes {
        p.append(format_args!("/{bytes}"));
    }
    for c in s.children {
        let flags = if c.is_dir { "d" } else { "-" };
        p.record(format_args!(
            "C/{flags}/{}/{}/{}/{}",
            c.bytes, c.files, c.mtime_ms, c.name
        ));
    }
    for (bytes, mtime, path) in s.top {
        p.record(format_args!("T/{bytes}/{mtime}/{path}"));
    }
    p.finish()
}
