//! Анализ занятого места одним обходом: объём по категориям, размеры прямых потомков корня
//! (какие папки «тяжёлые») и N самых крупных файлов во всём дереве.

use crate::cancel::Checker;
use crate::category::{category_of, CATS};
use crate::meta::{mtime_ms, Payload};
use std::cmp::Reverse;
use std::collections::BinaryHeap;
use std::fs;
use std::path::{Path, PathBuf};

pub struct Child {
    pub name: String,
    pub is_dir: bool,
    pub bytes: u64,
    pub files: u64,
    pub mtime_ms: i64,
}

pub struct Scan {
    pub files: u64,
    pub dirs: u64,
    pub bytes: [u64; CATS],
    pub children: Vec<Child>,
    /// (байты, время изменения, путь) — по убыванию размера.
    pub top: Vec<(u64, i64, String)>,
}

pub fn scan(root: &Path, top_n: usize, checker: &mut Checker) -> Scan {
    let mut s = Scan { files: 0, dirs: 0, bytes: [0; CATS], children: Vec::new(), top: Vec::new() };
    let mut heap: BinaryHeap<Reverse<(u64, i64, String)>> = BinaryHeap::new();
    // В стеке — папка и номер прямого потомка корня, к которому она относится.
    let mut stack: Vec<(PathBuf, Option<usize>)> = vec![(root.to_path_buf(), None)];
    'outer: while let Some((dir, owner)) = stack.pop() {
        let rd = match fs::read_dir(&dir) {
            Ok(r) => r,
            Err(_) => continue,
        };
        s.dirs += 1;
        for entry in rd.flatten() {
            if checker.stop() {
                break 'outer;
            }
            let ft = match entry.file_type() {
                Ok(t) => t,
                Err(_) => continue,
            };
            if ft.is_symlink() {
                continue;
            }
            let meta = match entry.metadata() {
                Ok(m) => m,
                Err(_) => continue,
            };
            let slot = owner.unwrap_or_else(|| {
                s.children.push(Child {
                    name: entry.file_name().to_string_lossy().into_owned(),
                    is_dir: ft.is_dir(),
                    bytes: 0,
                    files: 0,
                    mtime_ms: mtime_ms(&meta),
                });
                s.children.len() - 1
            });
            if ft.is_dir() {
                stack.push((entry.path(), Some(slot)));
            } else if ft.is_file() {
                let len = meta.len();
                let name = entry.file_name();
                s.files += 1;
                s.bytes[category_of(&name.to_string_lossy())] += len;
                s.children[slot].bytes += len;
                s.children[slot].files += 1;
                if top_n > 0 {
                    let item = (len, mtime_ms(&meta), entry.path().to_string_lossy().into_owned());
                    if heap.len() < top_n {
                        heap.push(Reverse(item));
                    } else if heap.peek().is_some_and(|Reverse(min)| len > min.0) {
                        heap.pop();
                        heap.push(Reverse(item));
                    }
                }
            }
        }
    }
    s.children.sort_by_key(|a| std::cmp::Reverse(a.bytes));
    let mut top: Vec<(u64, i64, String)> = heap.into_iter().map(|Reverse(x)| x).collect();
    top.sort_by_key(|a| std::cmp::Reverse(a.0));
    s.top = top;
    s
}

pub fn encode(s: Scan) -> String {
    let mut p = Payload::default();
    let mut head = vec!["S".to_string(), s.files.to_string(), s.dirs.to_string()];
    head.extend(s.bytes.iter().map(|b| b.to_string()));
    p.record(&head.iter().map(String::as_str).collect::<Vec<_>>());
    for c in s.children {
        p.record(&["C", if c.is_dir { "d" } else { "-" }, &c.bytes.to_string(), &c.files.to_string(), &c.mtime_ms.to_string(), &c.name]);
    }
    for (bytes, mtime, path) in s.top {
        p.record(&["T", &bytes.to_string(), &mtime.to_string(), &path]);
    }
    p.finish()
}
