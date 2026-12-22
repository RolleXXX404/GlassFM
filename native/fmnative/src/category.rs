//! Категории файлов по расширению. Порядок и списки ДОЛЖНЫ совпадать с enum FileCategory
//! в Kotlin (core/model/.../Models.kt) — это проверяет FileCategoryTest.

pub const CATS: usize = 7;
pub const OTHER: usize = 6;

pub const IMAGES: &[&str] = &[
    "jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "svg", "raw", "dng", "tif", "tiff",
    "avif", "ico",
];
pub const VIDEO: &[&str] = &[
    "mp4", "mkv", "avi", "mov", "webm", "3gp", "flv", "wmv", "m4v", "ts", "mpg", "mpeg", "vob",
];
pub const AUDIO: &[&str] = &[
    "mp3", "flac", "wav", "ogg", "m4a", "aac", "opus", "wma", "mid", "amr", "ape", "aiff", "m4b",
];
pub const DOCS: &[&str] = &[
    "pdf", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "md", "rtf", "odt", "ods", "odp",
    "csv", "epub", "fb2", "djvu", "mobi", "azw3",
];
pub const ARCHIVES: &[&str] = &[
    "zip", "rar", "7z", "tar", "gz", "bz2", "xz", "zst", "tgz", "lz4", "lzma", "cab", "iso",
];
pub const APPS: &[&str] = &["apk", "xapk", "apks", "aab", "apkm"];

/// Расширение как в Kotlin extensionOf. У «.bashrc» и «name.» расширения нет.
pub fn category_of(name: &str) -> usize {
    let Some((base, ext)) = name.rsplit_once('.') else {
        return OTHER;
    };
    if base.is_empty() || ext.is_empty() {
        return OTHER;
    }
    let lower;
    let key = if ext.bytes().any(|b| b.is_ascii_uppercase() || !b.is_ascii()) {
        lower = ext.to_lowercase();
        lower.as_str()
    } else {
        ext
    };
    [IMAGES, VIDEO, AUDIO, DOCS, ARCHIVES, APPS]
        .iter()
        .position(|list| list.contains(&key))
        .unwrap_or(OTHER)
}

/// Категории, внутри которых текст не ищем: это заведомо двоичные форматы.
pub fn is_binary_category(cat: usize) -> bool {
    matches!(cat, 0 | 1 | 2 | 4 | 5)
}
