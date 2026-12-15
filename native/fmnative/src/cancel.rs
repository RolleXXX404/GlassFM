//! Отмена долгих обходов: Kotlin зовёт nativeCancel(token), обход проверяет флаг
//! каждые несколько сотен записей. Токен 0 — «без отмены».

use std::sync::Mutex;

static CANCELLED: Mutex<Vec<i64>> = Mutex::new(Vec::new());

pub fn cancel(token: i64) {
    if token == 0 {
        return;
    }
    if let Ok(mut v) = CANCELLED.lock() {
        if !v.contains(&token) {
            v.push(token);
        }
    }
}

pub fn forget(token: i64) {
    if let Ok(mut v) = CANCELLED.lock() {
        v.retain(|t| *t != token);
    }
}

fn is_cancelled(token: i64) -> bool {
    token != 0 && CANCELLED.lock().map(|v| v.contains(&token)).unwrap_or(false)
}

pub struct Checker {
    token: i64,
    counter: u32,
    stopped: bool,
}

impl Checker {
    pub fn new(token: i64) -> Self {
        Checker { token, counter: 0, stopped: false }
    }

    /// true — обход пора прекращать.
    pub fn stop(&mut self) -> bool {
        if self.stopped {
            return true;
        }
        self.counter = self.counter.wrapping_add(1);
        if self.counter.is_multiple_of(256) && is_cancelled(self.token) {
            self.stopped = true;
        }
        self.stopped
    }
}

impl Drop for Checker {
    fn drop(&mut self) {
        forget(self.token);
    }
}
