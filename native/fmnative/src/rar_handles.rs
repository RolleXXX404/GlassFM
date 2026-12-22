//! JNI передаёт Kotlin номер открытого архива. Один последовательный проход
//! RarSession выполняется целиком в одном потоке, включая вызовы приёмника.

use crate::rar::{RarError, Reader};
use std::cell::RefCell;
use std::collections::HashMap;
use std::rc::Rc;
use std::sync::atomic::{AtomicI64, Ordering};

static NEXT_ID: AtomicI64 = AtomicI64::new(1);

thread_local! {
    static READERS: RefCell<HashMap<i64, Rc<RefCell<Reader>>>> = RefCell::default();
}

pub fn register(reader: Reader) -> i64 {
    let id = NEXT_ID.fetch_add(1, Ordering::Relaxed);
    READERS.with_borrow_mut(|readers| readers.insert(id, Rc::new(RefCell::new(reader))));
    id
}

pub fn with_reader<T>(
    id: i64,
    operation: impl FnOnce(&mut Reader) -> Result<T, RarError>,
) -> Result<T, RarError> {
    // Kotlin может закрыть архив из sink.write. Сразу снимаем заимствование
    // таблицы, но удерживаем сам Reader до возврата из UnRAR.
    let reader = READERS
        .with_borrow(|readers| readers.get(&id).cloned())
        .ok_or(RarError::Closed)?;
    let mut reader = reader.try_borrow_mut().map_err(|_| RarError::Busy)?;
    operation(&mut reader)
}

pub fn close(id: i64) {
    READERS.with_borrow_mut(|readers| readers.remove(&id));
}
