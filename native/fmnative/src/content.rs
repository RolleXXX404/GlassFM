//! Поиск фразы в обычных текстовых файлах. Окно и буфер переиспользуются
//! для всего обхода. Кодировка выбирается по всему файлу, включая конец.

use crate::cancel::Checker;
use std::fs::{File, Metadata};
use std::io::{self, Read, Seek};
use std::path::Path;

const MAX_BYTES: u64 = 16 * 1024 * 1024;
const BLOCK: usize = 128 * 1024;
const BINARY_PROBE: usize = 8192;

fn same_file(expected: &Metadata, current: &Metadata) -> bool {
    #[cfg(unix)]
    {
        use std::os::unix::fs::MetadataExt;
        if expected.dev() != current.dev() || expected.ino() != current.ino() {
            return false;
        }
    }
    current.is_file()
        && expected.len() == current.len()
        && expected.modified().ok() == current.modified().ok()
}

#[derive(Default)]
pub(super) struct ContentSearch {
    bytes: Vec<u8>,
    window: String,
}

impl ContentSearch {
    pub(super) fn matches(
        &mut self,
        path: &Path,
        expected: &Metadata,
        needle: &str,
        checker: &Checker,
    ) -> bool {
        let size = expected.len();
        if !expected.is_file() || size == 0 || size > MAX_BYTES || checker.stop() {
            return false;
        }
        let mut options = File::options();
        options.read(true);
        #[cfg(unix)]
        {
            use std::os::unix::fs::OpenOptionsExt;
            options.custom_flags(libc::O_NOFOLLOW | libc::O_NONBLOCK);
        }
        let Ok(mut file) = options.open(path) else {
            return false;
        };
        // Между readdir, открытием и выдачей результата имя может перейти к другому файлу.
        file.metadata().is_ok_and(|m| same_file(expected, &m))
            && self
                .search(&mut file, size as usize, needle, checker)
                .unwrap_or(false)
            && path
                .symlink_metadata()
                .is_ok_and(|m| same_file(expected, &m))
    }

    fn search(
        &mut self,
        file: &mut (impl Read + Seek),
        size: usize,
        needle: &str,
        checker: &Checker,
    ) -> io::Result<bool> {
        // Обе строчные формы сигмы эквивалентны при поиске. Так даже на стыке
        // блоков результат не зависит от того, виден ли конец греческого слова.
        let folded;
        let needle = if needle.contains('ς') {
            folded = needle.replace('ς', "σ");
            folded.as_str()
        } else {
            needle
        };
        // До трёх начальных байт символа UTF-8 могут перейти в следующий блок.
        self.bytes.resize(size.min(BLOCK) + 3, 0);
        if let Some(found) = self.pass(file, size, needle, checker, false)? {
            return Ok(found);
        }
        // Только для невалидного UTF-8 повторяем поиск в Windows-1251.
        file.rewind()?;
        Ok(self
            .pass(file, size, needle, checker, true)?
            .unwrap_or(false))
    }

    /// None означает, что UTF-8 не подошёл. Сбой чтения не меняет кодировку.
    fn pass(
        &mut self,
        file: &mut impl Read,
        size: usize,
        needle: &str,
        checker: &Checker,
        mut windows: bool,
    ) -> io::Result<Option<bool>> {
        self.window.clear();
        let mut found = false;
        let mut tail = 0;
        let mut left = size;
        while left > 0 {
            if checker.stop() {
                return Ok(Some(false));
            }
            // Читаем не больше размера из stat, даже если в файл продолжают писать.
            let count = left.min(BLOCK);
            let block = &mut self.bytes[..tail + count];
            file.read_exact(&mut block[tail..])?;
            if left == size && block[..count.min(BINARY_PROBE)].contains(&0) {
                return Ok(Some(false));
            }
            left -= count;
            if !windows {
                let valid = match std::str::from_utf8(block) {
                    Ok(s) => Some(s),
                    Err(e) if left > 0 && e.error_len().is_none() => Some(
                        std::str::from_utf8(&block[..e.valid_up_to()]).map_err(io::Error::other)?,
                    ),
                    // Обычный случай для Windows-1251. Первый блок уже в памяти.
                    Err(_) if left + count == size => None,
                    Err(_) => return Ok(None),
                };
                if let Some(text) = valid {
                    if !found {
                        append_lower(&mut self.window, text);
                    }
                    let valid_len = text.len();
                    tail = block.len() - valid_len;
                    block.copy_within(valid_len.., 0);
                } else {
                    windows = true;
                }
            }
            if windows {
                self.window.extend(block.iter().copied().map(cp1251_lower));
            }
            // Даже после совпадения проверяем UTF-8 до конца, иначе можно
            // ошибочно принять начало файла Windows-1251 за текст UTF-8.
            if !found {
                found = self.window.contains(needle);
                if found && windows {
                    break;
                }
                // Для совпадения на стыке нужны последние needle.len()-1 байт.
                let start = self
                    .window
                    .len()
                    .saturating_sub(needle.len().saturating_sub(1));
                self.window.drain(..self.window.floor_char_boundary(start));
            }
        }
        Ok(Some(found && !checker.stop()))
    }
}

fn append_lower(out: &mut String, text: &str) {
    if text.is_ascii() {
        let start = out.len();
        out.push_str(text);
        out[start..].make_ascii_lowercase();
    } else {
        out.reserve(text.len());
        for ch in text.chars() {
            match ch {
                'А'..='Я' => out.push(char::from_u32(ch as u32 + 32).unwrap_or(ch)),
                'а'..='я' => out.push(ch),
                'Σ' | 'ς' => out.push('σ'),
                c if c.is_ascii() => out.push(c.to_ascii_lowercase()),
                _ => out.extend(ch.to_lowercase()),
            }
        }
    }
}

fn cp1251_lower(b: u8) -> char {
    // 0x80..0xBF, включая Ё, украинские и белорусские буквы и знаки препинания.
    const EXTRA: [char; 64] = [
        'ђ', 'ѓ', '‚', 'ѓ', '„', '…', '†', '‡', '€', '‰', 'љ', '‹', 'њ', 'ќ', 'ћ', 'џ', 'ђ', '‘',
        '’', '“', '”', '•', '–', '—', '�', '™', 'љ', '›', 'њ', 'ќ', 'ћ', 'џ', '\u{a0}', 'ў', 'ў',
        'ј', '¤', 'ґ', '¦', '§', 'ё', '©', 'є', '«', '¬', '\u{ad}', '®', 'ї', '°', '±', 'і', 'і',
        'ґ', 'µ', '¶', '·', 'ё', '№', 'є', '»', 'ј', 'ѕ', 'ѕ', 'ї',
    ];
    match b {
        0..=0x7f => b.to_ascii_lowercase() as char,
        0x80..=0xbf => EXTRA[(b - 0x80) as usize],
        _ => char::from_u32(0x430 + (b & 31) as u32).unwrap_or(char::REPLACEMENT_CHARACTER),
    }
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::io::Cursor;

    fn contains(data: &[u8], needle: &str) -> bool {
        ContentSearch::default()
            .search(&mut Cursor::new(data), data.len(), needle, &Checker::new(0))
            .unwrap()
    }

    #[test]
    fn reads_phrases_and_partial_codepoints_across_blocks() {
        for split in 1..=4 {
            let mut data = vec![b'x'; BLOCK - split];
            data.extend_from_slice("🌅ПрИвЕт, МИР".as_bytes());
            assert!(contains(&data, "x🌅привет, мир"));
        }
        let mut win = vec![b'x'; BLOCK - 2];
        win.extend_from_slice(&[0xC5, 0xD9, 0xA8, 0x20, 0xB9, 0x31]);
        assert!(contains(&win, "ещё №1"));
    }

    #[test]
    fn late_invalid_utf8_invalidates_earlier_match() {
        let mut data = "ЭТО UTF".as_bytes().to_vec();
        data.resize(BLOCK + 10, b'x');
        data.push(0xc0);
        assert!(!contains(&data, "это utf"));
        assert!(contains(&data, "xа"));
    }

    #[test]
    fn skips_binary_and_does_not_read_past_stat_size() {
        assert!(!contains(b"find\0data", "find"));
        let mut file = Cursor::new(b"some old data APPENDED");
        let mut search = ContentSearch::default();
        assert!(!search
            .search(&mut file, 13, "appended", &Checker::new(0))
            .unwrap());
        assert_eq!(file.position(), 13);
        assert!(search
            .search(&mut file, 100, "appended", &Checker::new(0))
            .is_err());
    }

    #[test]
    fn cancellation_stops_reading_at_block_boundary() {
        struct StopAfterRead(usize);
        impl Read for StopAfterRead {
            fn read(&mut self, buf: &mut [u8]) -> io::Result<usize> {
                self.0 += 1;
                buf.fill(b'x');
                crate::cancel::cancel(82);
                Ok(buf.len())
            }
        }
        let checker = Checker::new(82);
        let mut input = StopAfterRead(0);
        let mut search = ContentSearch {
            bytes: vec![0; BLOCK + 3],
            ..Default::default()
        };
        let result = search
            .pass(&mut input, BLOCK * 3, "xx", &checker, false)
            .unwrap();
        assert_eq!(result, Some(false));
        assert_eq!(input.0, 1);
    }

    #[test]
    fn case_matching_does_not_depend_on_a_block_break_between_greek_letters() {
        for split in [2, 4] {
            let mut data = vec![b' '; BLOCK - split];
            data.extend_from_slice("ΟΣΟΣ και ΟΣ".as_bytes());
            assert!(contains(&data, "οσος και ος"));
            assert!(contains(&data, "οσοσ και οσ"));
        }
    }
}
