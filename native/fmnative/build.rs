//! UnRAR — C++. Привязки unrar-ng-sys линкуют стандартную библиотеку C++ только для Linux/macOS;
//! для Android берём статическую libc++ из NDK, чтобы не возить в APK отдельную libc++_shared.so.
//! Ещё они просят -lpthread, а в bionic pthread встроен в libc и отдельной библиотеки в NDK нет:
//! подкладываем пустой архив-заглушку.
use std::path::PathBuf;

fn main() {
    let target = std::env::var("TARGET").unwrap_or_default();
    if target.contains("android") {
        let out = PathBuf::from(std::env::var("OUT_DIR").expect("OUT_DIR"));
        // Пустой ar-архив: только сигнатура.
        std::fs::write(out.join("libpthread.a"), b"!<arch>\n").expect("заглушка libpthread.a");
        println!("cargo:rustc-link-search=native={}", out.display());
        println!("cargo:rustc-link-lib=static=c++_static");
        println!("cargo:rustc-link-lib=static=c++abi");
    }
    println!("cargo:rerun-if-changed=build.rs");
}
