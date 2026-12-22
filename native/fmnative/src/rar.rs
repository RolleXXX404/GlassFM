//! RAR (4 и 5) через официальный UnRAR (крейт unrar-ng-sys, исходник RARLAB 7.x).
//!
//! Данные не собираются в память и не пишутся во временные файлы: UnRAR в режиме проверки
//! (RAR_TEST) отдаёт распакованные куски через callback UCM_PROCESSDATA, и они сразу уходят
//! получателю — в Kotlin это поток записи файла с прогрессом и отменой.
//!
//! Все вызовы одного архива — из одного потока, по очереди (так работает распаковка).

use std::ffi::CString;
use std::os::raw::{c_char, c_int, c_uint};
use unrar_ng_sys as sys;

#[derive(Debug)]
pub struct Entry {
    pub name: String,
    pub is_dir: bool,
    pub encrypted: bool,
    /// Ссылка (symlink/hardlink) — данных нет, такие записи пропускаются.
    pub redirect: bool,
    pub size: u64,
    pub mtime_ms: i64,
}

#[derive(Debug, PartialEq)]
pub enum RarError {
    /// Нужен пароль, а его нет.
    MissingPassword,
    /// Пароль не подошёл (или данные повреждены — UnRAR их не различает).
    BadPassword,
    /// Нет следующего тома многотомного архива.
    MissingVolume,
    /// Словарь больше 4 ГБ — на телефоне не распаковать.
    LargeDictionary,
    /// Получатель отказался от данных (отмена или ошибка записи).
    Aborted,
    Closed,
    Busy,
    Other(c_int),
}

impl RarError {
    fn from_code(code: c_int, ctx: &Ctx) -> RarError {
        match code {
            _ if ctx.missing_volume => RarError::MissingVolume,
            _ if ctx.need_password => RarError::MissingPassword,
            _ if ctx.aborted => RarError::Aborted,
            sys::ERAR_MISSING_PASSWORD => RarError::MissingPassword,
            sys::ERAR_BAD_PASSWORD => RarError::BadPassword,
            sys::ERAR_LARGE_DICT => RarError::LargeDictionary,
            // Неверный пароль у зашифрованных данных RAR 4 выглядит как повреждение.
            sys::ERAR_BAD_DATA if ctx.has_password => RarError::BadPassword,
            other => RarError::Other(other),
        }
    }

    /// Код для Kotlin: PASSWORD_MISSING, PASSWORD_WRONG, VOLUME, DICT, ABORTED или ERROR:<текст>.
    pub fn code(&self) -> String {
        match self {
            RarError::MissingPassword => "PASSWORD_MISSING".into(),
            RarError::BadPassword => "PASSWORD_WRONG".into(),
            RarError::MissingVolume => "VOLUME".into(),
            RarError::LargeDictionary => "DICT".into(),
            RarError::Aborted => "ABORTED".into(),
            RarError::Closed => "ERROR:архив закрыт".into(),
            RarError::Busy => "ERROR:архив уже читается".into(),
            RarError::Other(c) => format!("ERROR:{}", describe(*c)),
        }
    }
}

fn describe(code: c_int) -> &'static str {
    match code {
        sys::ERAR_NO_MEMORY => "не хватает памяти",
        sys::ERAR_BAD_DATA => "архив повреждён",
        sys::ERAR_BAD_ARCHIVE => "это не RAR-архив",
        sys::ERAR_UNKNOWN_FORMAT => "неизвестный формат RAR",
        sys::ERAR_EOPEN => "архив не открывается",
        sys::ERAR_EREAD => "ошибка чтения архива",
        sys::ERAR_ECREATE | sys::ERAR_EWRITE => "ошибка записи",
        _ => "ошибка UnRAR",
    }
}

/// Указатель на FnMut callback, передаваемый в UnRAR.
type SinkPtr = *mut (dyn FnMut(&[u8]) -> bool + 'static);

/// Состояние для callback: живёт в Box, адрес не меняется, пока открыт архив.
struct Ctx {
    password_utf8: Option<CString>,
    password_wide: Option<Vec<sys::WCHAR>>,
    has_password: bool,
    /// Получатель данных текущей записи; выставляется только на время RARProcessFileW.
    sink: Option<SinkPtr>,
    need_password: bool,
    missing_volume: bool,
    aborted: bool,
}

extern "C" fn callback(
    msg: sys::UINT,
    user: sys::LPARAM,
    p1: sys::LPARAM,
    p2: sys::LPARAM,
) -> c_int {
    // SAFETY: user — адрес Box<Ctx>, который живёт дольше дескриптора архива.
    let ctx = unsafe { &mut *(user as *mut Ctx) };
    match msg {
        sys::UCM_PROCESSDATA => {
            let Some(sink) = ctx.sink else { return 1 };
            if p1 == 0 || p2 <= 0 {
                return 1;
            }
            // SAFETY: UnRAR передаёт указатель и длину буфера с распакованными данными.
            let data = unsafe { std::slice::from_raw_parts(p1 as *const u8, p2 as usize) };
            // SAFETY: sink выставлен в stream() и снят до его возврата.
            if unsafe { (*sink)(data) } {
                1
            } else {
                ctx.aborted = true;
                -1
            }
        }
        sys::UCM_NEEDPASSWORDW => match &ctx.password_wide {
            Some(w) if p1 != 0 && p2 > 0 => {
                let buf = p1 as *mut sys::WCHAR;
                let n = w.len().min(p2 as usize - 1);
                // SAFETY: буфер на p2 символов выдал UnRAR.
                unsafe {
                    std::ptr::copy_nonoverlapping(w.as_ptr(), buf, n);
                    *buf.add(n) = 0;
                }
                1
            }
            _ => {
                ctx.need_password = true;
                -1
            }
        },
        sys::UCM_NEEDPASSWORD => match &ctx.password_utf8 {
            Some(p) if p1 != 0 && p2 > 0 => {
                let bytes = p.as_bytes();
                let n = bytes.len().min(p2 as usize - 1);
                let buf = p1 as *mut c_char;
                // SAFETY: буфер на p2 байт выдал UnRAR.
                unsafe {
                    std::ptr::copy_nonoverlapping(bytes.as_ptr() as *const c_char, buf, n);
                    *buf.add(n) = 0;
                }
                1
            }
            _ => {
                ctx.need_password = true;
                -1
            }
        },
        sys::UCM_CHANGEVOLUME | sys::UCM_CHANGEVOLUMEW => {
            if p2 == sys::RAR_VOL_ASK {
                // Следующего тома рядом нет — просить некого.
                ctx.missing_volume = true;
                -1
            } else {
                1
            }
        }
        // Словари больше 4 ГБ (RAR 7) не пускаем: телефону не хватит памяти.
        sys::UCM_LARGEDICT => -1,
        _ => 0,
    }
}

pub struct Reader {
    handle: *const sys::Handle,
    ctx: Box<Ctx>,
    _path: Vec<sys::WCHAR>,
    header: Box<sys::HeaderDataEx>,
    file_name: Vec<sys::WCHAR>,
}

fn wide(s: &str) -> Vec<sys::WCHAR> {
    s.chars()
        .map(|c| c as u32 as sys::WCHAR)
        .chain(std::iter::once(0))
        .collect()
}

// На x86/x86_64 WCHAR знаковый, на ARM беззнаковый. Отрицательные
// значения и недопустимые кодовые точки не должны прерывать чтение архива.
fn filename_char(c: impl TryInto<u32>) -> char {
    match c.try_into().ok().and_then(char::from_u32) {
        Some('\\') => '/',
        Some(ch) => ch,
        None => char::REPLACEMENT_CHARACTER,
    }
}

fn from_wide(buf: &[sys::WCHAR]) -> String {
    buf.iter()
        .copied()
        .take_while(|&c| c != 0)
        .map(filename_char)
        .collect()
}

impl Reader {
    pub fn open(path: &str, password: Option<&str>) -> Result<Reader, RarError> {
        if path.contains('\0') {
            return Err(RarError::Other(sys::ERAR_EOPEN));
        }
        let path_w = wide(path);
        let mut ctx = Box::new(Ctx {
            password_utf8: password.and_then(|p| CString::new(p).ok()),
            password_wide: password.map(wide),
            has_password: password.is_some(),
            sink: None,
            need_password: false,
            missing_volume: false,
            aborted: false,
        });
        // SAFETY: структура для C, все поля обнуляются; заполняем нужные.
        let mut data: sys::OpenArchiveDataEx = unsafe { std::mem::zeroed() };
        data.archive_name_w = path_w.as_ptr();
        data.open_mode = sys::RAR_OM_EXTRACT;
        data.callback = Some(callback);
        data.user_data = (&mut *ctx as *mut Ctx) as sys::LPARAM;
        // В sys аргумент объявлен *const, но UnRAR записывает open_result и flags.
        // SAFETY: на время вызова у C есть исключительный доступ к data.
        let handle = unsafe { sys::RAROpenArchiveEx(&raw mut data) };
        let code = data.open_result as c_int;
        if handle.is_null() || code != sys::ERAR_SUCCESS {
            if !handle.is_null() {
                // SAFETY: UnRAR может вернуть открытый дескриптор даже для чужого формата.
                unsafe { sys::RARCloseArchive(handle) };
            }
            return Err(RarError::from_code(code, &ctx));
        }
        if let Some(p) = &ctx.password_utf8 {
            // SAFETY: handle открыт, строка жива.
            unsafe { sys::RARSetPassword(handle, p.as_ptr()) };
        }
        // FileNameW в базовом заголовке вмещает лишь 1023 символа. Для длинного
        // пути UnRAR ждёт буфер вызывающей стороны на MAXPATHSIZE символов и NUL.
        const MAX_PATH: usize = 0x10000;
        Ok(Reader {
            handle,
            ctx,
            _path: path_w,
            header: Box::default(),
            file_name: vec![0; MAX_PATH + 1],
        })
    }

    /// Следующая запись; None — архив кончился.
    pub fn next(&mut self) -> Result<Option<Entry>, RarError> {
        let h = &mut *self.header;
        h.file_name_ex = self.file_name.as_mut_ptr();
        h.file_name_ex_size = self.file_name.len() as c_uint;
        // SAFETY: оба буфера принадлежат Reader. На время вызова ими владеет UnRAR.
        let code = unsafe { sys::RARReadHeaderEx(self.handle, &raw mut *h) };
        if code == sys::ERAR_END_ARCHIVE {
            return Ok(None);
        }
        if code != sys::ERAR_SUCCESS {
            return Err(RarError::from_code(code, &self.ctx));
        }
        let name = from_wide(&self.file_name);
        let flags = h.flags;
        let size = (h.unp_size as u64) | ((h.unp_size_high as u64) << 32);
        let mtime =
            filetime_ms(h.mtime_low, h.mtime_high).unwrap_or_else(|| dos_time_ms(h.file_time));
        Ok(Some(Entry {
            name,
            is_dir: flags & sys::RHDF_DIRECTORY != 0,
            encrypted: flags & sys::RHDF_ENCRYPTED != 0,
            redirect: h.redir_type != 0,
            size,
            mtime_ms: mtime,
        }))
    }

    pub fn skip(&mut self) -> Result<(), RarError> {
        self.process(sys::RAR_SKIP)
    }

    /// Данные текущей записи — кусками в [sink]; false из sink прерывает распаковку.
    pub fn stream(&mut self, sink: &mut dyn FnMut(&[u8]) -> bool) -> Result<(), RarError> {
        self.ctx.aborted = false;
        // SAFETY: время жизни растягивается только на этот вызов: sink снимается ниже,
        // до возврата из функции, и callback после этого его не трогает.
        let raw: *mut (dyn FnMut(&[u8]) -> bool + '_) = sink;
        self.ctx.sink = Some(unsafe {
            std::mem::transmute::<
                *mut (dyn FnMut(&[u8]) -> bool + '_),
                *mut (dyn FnMut(&[u8]) -> bool + 'static),
            >(raw)
        });
        let result = self.process(sys::RAR_TEST);
        self.ctx.sink = None;
        result
    }

    fn process(&mut self, op: c_int) -> Result<(), RarError> {
        // SAFETY: handle открыт; пустые пути — для RAR_SKIP/RAR_TEST они не нужны.
        let code =
            unsafe { sys::RARProcessFileW(self.handle, op, std::ptr::null(), std::ptr::null()) };
        if code == sys::ERAR_SUCCESS {
            Ok(())
        } else {
            Err(RarError::from_code(code, &self.ctx))
        }
    }
}

impl Drop for Reader {
    fn drop(&mut self) {
        // SAFETY: дескриптор закрывается ровно один раз.
        unsafe { sys::RARCloseArchive(self.handle) };
    }
}

/// FILETIME (сотни наносекунд с 1601) → миллисекунды Unix; 0 — нет поля.
fn filetime_ms(low: c_uint, high: c_uint) -> Option<i64> {
    let ft = ((high as u64) << 32) | low as u64;
    if ft == 0 {
        return None;
    }
    Some((ft / 10_000) as i64 - 11_644_473_600_000)
}

/// Время DOS (RAR 4) → миллисекунды Unix (как UTC: часового пояса в архиве нет).
fn dos_time_ms(t: c_uint) -> i64 {
    let sec = ((t & 0x1F) * 2) as i64;
    let min = ((t >> 5) & 0x3F) as i64;
    let hour = ((t >> 11) & 0x1F) as i64;
    let day = ((t >> 16) & 0x1F).max(1) as i64;
    let month = ((t >> 21) & 0x0F).clamp(1, 12) as i64;
    let year = (((t >> 25) & 0x7F) + 1980) as i64;
    // Дни от 1970-01-01 по григорианскому календарю (алгоритм Хиннанта).
    let y = if month <= 2 { year - 1 } else { year };
    let era = y.div_euclid(400);
    let yoe = y - era * 400;
    let mp = (month + 9) % 12;
    let doy = (153 * mp + 2) / 5 + day - 1;
    let doe = yoe * 365 + yoe / 4 - yoe / 100 + doy;
    let days = era * 146_097 + doe - 719_468;
    ((days * 24 + hour) * 60 + min) * 60_000 + sec * 1000
}

#[cfg(test)]
mod tests {
    use super::*;
    use std::path::PathBuf;

    fn data(name: &str) -> String {
        PathBuf::from(env!("CARGO_MANIFEST_DIR"))
            .join("testdata/rar")
            .join(name)
            .to_string_lossy()
            .into_owned()
    }

    fn read_all(path: &str, password: Option<&str>) -> Result<Vec<(String, Vec<u8>)>, RarError> {
        let mut r = Reader::open(path, password)?;
        let mut out = Vec::new();
        while let Some(e) = r.next()? {
            if e.is_dir || e.redirect {
                r.skip()?;
                continue;
            }
            let mut buf = Vec::new();
            r.stream(&mut |chunk| {
                buf.extend_from_slice(chunk);
                true
            })?;
            out.push((e.name, buf));
        }
        Ok(out)
    }

    #[test]
    fn rejects_non_rar_even_if_unrar_returned_a_handle() {
        let err = Reader::open(&data("README.md"), None).err();
        assert_eq!(err, Some(RarError::Other(sys::ERAR_BAD_ARCHIVE)));
    }

    #[test]
    fn rejects_nul_in_archive_path() {
        let path = format!("{}\0other", data("version.rar"));
        assert!(Reader::open(&path, None).is_err());
    }

    #[test]
    fn lists_and_streams_a_plain_archive() {
        let files = read_all(&data("version.rar"), None).unwrap();
        assert_eq!(files.len(), 1);
        assert_eq!(files[0].0, "VERSION");
        assert_eq!(files[0].1, b"unrar-0.4.0");
    }

    #[test]
    fn extended_names_use_the_callers_buffer() {
        let path = format!("{}\\файл🌅.txt", "папка/".repeat(220));
        let mut reader = Reader::open(&data("version.rar"), None).unwrap();
        let data = wide(&path);
        reader.file_name[..data.len()].copy_from_slice(&data);
        assert_eq!(from_wide(&reader.file_name), path.replace('\\', "/"));
        assert_eq!(filename_char(-1i32), char::REPLACEMENT_CHARACTER);
        assert_eq!(filename_char(0xd800u32), char::REPLACEMENT_CHARACTER);
        // Новый заголовок перезаписывает старое длинное имя.
        assert_eq!(reader.next().unwrap().unwrap().name, "VERSION");
    }

    #[test]
    fn unicode_names_survive() {
        let mut r = Reader::open(&data("unicode.rar"), None).unwrap();
        assert_eq!(r.next().unwrap().unwrap().name, "te…―st✌");
        let files = read_all(&data("unicode-entry.rar"), None).unwrap();
        assert_eq!(files[0].0, "unicodefilename❤️.txt");
        assert_eq!(files[0].1, b"foobar\n");
    }

    #[test]
    fn encrypted_data_needs_the_right_password() {
        // Заголовки открыты: список читается без пароля, данные — нет.
        let mut r = Reader::open(&data("crypted.rar"), None).unwrap();
        let e = r.next().unwrap().unwrap();
        assert!(e.encrypted);
        let err = r.stream(&mut |_| true).unwrap_err();
        assert_eq!(err, RarError::MissingPassword);

        let files = read_all(&data("crypted.rar"), Some("unrar")).unwrap();
        assert_eq!(files[0].1, b"target\nCargo.lock\n");

        let wrong = read_all(&data("crypted.rar"), Some("nope")).unwrap_err();
        assert_eq!(wrong, RarError::BadPassword);
    }

    #[test]
    fn encrypted_headers_need_a_password_to_list() {
        // Зашифрованы заголовки — пароль нужен уже при открытии, чтобы прочесть список.
        assert_eq!(
            Reader::open(&data("comment-hpw-password.rar"), None).err(),
            Some(RarError::MissingPassword)
        );
        assert_eq!(
            Reader::open(&data("comment-hpw-password.rar"), Some("nope")).err(),
            Some(RarError::BadPassword)
        );
        let files = read_all(&data("comment-hpw-password.rar"), Some("password")).unwrap();
        assert_eq!(files[0].1, b"target\nCargo.lock\n");
    }

    #[test]
    fn missing_volume_is_reported() {
        let err = read_all(&data("archive.part1.rar"), None).unwrap_err();
        assert_eq!(err, RarError::MissingVolume);
    }

    #[test]
    fn closing_in_callback_defers_release_until_stream_finishes() {
        use crate::rar_handles::{close, register, with_reader};
        let id = register(Reader::open(&data("version.rar"), None).unwrap());
        assert!(with_reader(id, Reader::next).unwrap().is_some());
        let mut called = false;
        with_reader(id, |reader| {
            reader.stream(&mut |chunk| {
                called = true;
                assert_eq!(with_reader(id, Reader::skip), Err(RarError::Busy));
                close(id);
                assert_eq!(chunk, b"unrar-0.4.0");
                true
            })
        })
        .unwrap();
        assert!(called);
        close(id);
        assert_eq!(with_reader(id, Reader::skip), Err(RarError::Closed));
    }

    #[test]
    fn sink_can_abort() {
        let mut r = Reader::open(&data("version.rar"), None).unwrap();
        r.next().unwrap();
        assert_eq!(r.stream(&mut |_| false).unwrap_err(), RarError::Aborted);
    }

    #[test]
    fn solid_archives_stream_in_order() {
        let files = read_all(&data("solid.rar"), None).unwrap();
        assert!(!files.is_empty());
    }

    #[test]
    fn dos_time_conversion() {
        // 2006-07-24 12:34:56 → (26<<25)|(7<<21)|(24<<16)|(12<<11)|(34<<5)|(56/2)
        let t: c_uint = (26 << 25) | (7 << 21) | (24 << 16) | (12 << 11) | (34 << 5) | 28;
        assert_eq!(dos_time_ms(t), 1_153_744_496_000);
        assert_eq!(filetime_ms(0, 0), None);
    }
}
