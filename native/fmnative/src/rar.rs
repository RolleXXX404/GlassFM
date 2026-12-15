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

extern "C" fn callback(msg: sys::UINT, user: sys::LPARAM, p1: sys::LPARAM, p2: sys::LPARAM) -> c_int {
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
}

fn wide(s: &str) -> Vec<sys::WCHAR> {
    s.chars().map(|c| c as u32 as sys::WCHAR).chain(std::iter::once(0)).collect()
}

fn from_wide(buf: &[sys::WCHAR]) -> String {
    buf.iter()
        .take_while(|&&c| c != 0)
        .map(|&c| char::from_u32(c).unwrap_or('\u{FFFD}'))
        .collect()
}

impl Reader {
    pub fn open(path: &str, password: Option<&str>) -> Result<Reader, RarError> {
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
        // SAFETY: data и путь живы на время вызова.
        let handle = unsafe { sys::RAROpenArchiveEx(&data) };
        if handle.is_null() {
            let code = data.open_result as c_int;
            return Err(RarError::from_code(code, &ctx));
        }
        if let Some(p) = &ctx.password_utf8 {
            // SAFETY: handle открыт, строка жива.
            unsafe { sys::RARSetPassword(handle, p.as_ptr()) };
        }
        Ok(Reader { handle, ctx, _path: path_w })
    }

    /// Следующая запись; None — архив кончился.
    pub fn next(&mut self) -> Result<Option<Entry>, RarError> {
        // SAFETY: обнулённая структура для заполнения UnRAR; ~10 КБ — держим в куче.
        let header: Box<sys::HeaderDataEx> = Box::new(unsafe { std::mem::zeroed() });
        let code = unsafe { sys::RARReadHeaderEx(self.handle, &*header) };
        if code == sys::ERAR_END_ARCHIVE {
            return Ok(None);
        }
        if code != sys::ERAR_SUCCESS {
            return Err(RarError::from_code(code, &self.ctx));
        }
        let h = &*header;
        let long_name = if !h.file_name_ex.is_null() && h.file_name_ex_size > 0 {
            // SAFETY: UnRAR выделил буфер на file_name_ex_size символов.
            let slice = unsafe { std::slice::from_raw_parts(h.file_name_ex, h.file_name_ex_size as usize) };
            Some(from_wide(slice))
        } else {
            None
        };
        let name_w = h.filename_w;
        let name = long_name.filter(|n| !n.is_empty()).unwrap_or_else(|| from_wide(&name_w));
        let flags = h.flags;
        let size = (h.unp_size as u64) | ((h.unp_size_high as u64) << 32);
        let mtime = filetime_ms(h.mtime_low, h.mtime_high).unwrap_or_else(|| dos_time_ms(h.file_time));
        Ok(Some(Entry {
            name: name.replace('\\', "/"),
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
        self.ctx.sink = Some(unsafe { std::mem::transmute::<*mut (dyn FnMut(&[u8]) -> bool + '_), *mut (dyn FnMut(&[u8]) -> bool + 'static)>(raw) });
        let result = self.process(sys::RAR_TEST);
        self.ctx.sink = None;
        result
    }

    fn process(&mut self, op: c_int) -> Result<(), RarError> {
        // SAFETY: handle открыт; пустые пути — для RAR_SKIP/RAR_TEST они не нужны.
        let code = unsafe { sys::RARProcessFileW(self.handle, op, std::ptr::null(), std::ptr::null()) };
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
        PathBuf::from(env!("CARGO_MANIFEST_DIR")).join("testdata/rar").join(name).to_string_lossy().into_owned()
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
    fn lists_and_streams_a_plain_archive() {
        let files = read_all(&data("version.rar"), None).unwrap();
        assert_eq!(files.len(), 1);
        assert_eq!(files[0].0, "VERSION");
        assert_eq!(files[0].1, b"unrar-0.4.0");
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
        assert_eq!(Reader::open(&data("comment-hpw-password.rar"), None).err(), Some(RarError::MissingPassword));
        assert_eq!(Reader::open(&data("comment-hpw-password.rar"), Some("nope")).err(), Some(RarError::BadPassword));
        let files = read_all(&data("comment-hpw-password.rar"), Some("password")).unwrap();
        assert_eq!(files[0].1, b"target\nCargo.lock\n");
    }

    #[test]
    fn missing_volume_is_reported() {
        let err = read_all(&data("archive.part1.rar"), None).unwrap_err();
        assert_eq!(err, RarError::MissingVolume);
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
