//! У каждого обхода свой флаг. Мьютекс нужен только при регистрации, отмене и
//! завершении. Токен 0 отключает отмену. Сигнал может прийти до начала обхода.

use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, LazyLock, Mutex};

static FLAGS: LazyLock<Mutex<HashMap<i64, Arc<AtomicBool>>>> =
    LazyLock::new(|| Mutex::new(HashMap::new()));

fn flag(token: i64) -> Arc<AtomicBool> {
    let mut flags = FLAGS.lock().unwrap_or_else(|e| e.into_inner());
    Arc::clone(flags.entry(token).or_default())
}

pub fn cancel(token: i64) {
    if token != 0 {
        flag(token).store(true, Ordering::Relaxed);
    }
}

pub fn forget(token: i64) {
    if token != 0 {
        FLAGS
            .lock()
            .unwrap_or_else(|e| e.into_inner())
            .remove(&token);
    }
}

pub struct Checker {
    token: i64,
    flag: Option<Arc<AtomicBool>>,
}

impl Checker {
    pub fn new(token: i64) -> Self {
        Self {
            token,
            flag: (token != 0).then(|| flag(token)),
        }
    }

    pub fn stop(&self) -> bool {
        self.flag
            .as_ref()
            .is_some_and(|f| f.load(Ordering::Relaxed))
    }
}

impl Drop for Checker {
    fn drop(&mut self) {
        forget(self.token);
    }
}
