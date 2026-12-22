//! Анализ занятого места одним обходом: объём по категориям, размеры прямых потомков корня
//! (какие папки «тяжёлые») и N самых крупных файлов во всём дереве.

use crate::cancel::Checker;
use crate::category::{category_of, CATS};
use crate::meta::{entries, mtime_ms, Payload};
use std::cmp::Reverse;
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

pub fn scan(root: &Path, top_n: usize, checker: &Checker) -> io::Result<Scan> {
    let mut s = Scan::default();
    let mut heap: BinaryHeap<Reverse<(u64, i64, String)>> = BinaryHeap::new();
    // В стеке — папка и номер прямого потомка корня, к которому она относится.
    let mut stack: Vec<(PathBuf, Option<usize>)> = vec![(root.to_path_buf(), None)];
    'outer: while let Some((dir, owner)) = stack.pop() {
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
            // DirEntry::metadata делает lstat. Тип уже есть в результате.
            let Ok(meta) = entry.metadata() else { continue };
            if meta.is_symlink() {
                continue;
            }
            let name = entry.file_name();
            let slot = owner.unwrap_or_else(|| {
                s.children.push(Child {
                    name: name.to_string_lossy().into_owned(),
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
                s.bytes[category_of(&name.to_string_lossy())] += len;
                s.children[slot].bytes += len;
                s.children[slot].files += 1;

                // Для подавляющего большинства файлов хватает сравнения размера.
                // Полный путь нужен только при попадании в список крупнейших.
                if top_n == 0
                    || (heap.len() == top_n && heap.peek().is_some_and(|Reverse(min)| len <= min.0))
                {
                    continue;
                }
                if heap.len() == top_n {
                    heap.pop();
                }
                let path = entry
                    .path()
                    .into_os_string()
                    .into_string()
                    .unwrap_or_else(|s| s.to_string_lossy().into_owned());
                heap.push(Reverse((len, mtime_ms(&meta), path)));
            }
        }
    }
    if checker.stop() {
        // Не сортируем и не передаём в JNI неполный отчёт.
        return Ok(Scan::default());
    }
    s.children.sort_by_key(|a| Reverse(a.bytes));
    s.top = heap
        .into_sorted_vec()
        .into_iter()
        .map(|Reverse(x)| x)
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
