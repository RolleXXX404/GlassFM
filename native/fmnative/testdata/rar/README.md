# Тестовые RAR-архивы

Взяты из крейта `unrar` 0.5.8 (https://github.com/muja/unrar.rs), лицензия MIT/Apache-2.0
(см. LICENSE-MIT). Создать RAR можно только проприетарным `rar`, поэтому образцы — готовые.

| Файл | Что внутри |
|---|---|
| version.rar | `VERSION` = «unrar-0.4.0» |
| crypted.rar | данные зашифрованы, пароль `unrar`; заголовки открыты |
| comment-hpw-password.rar | заголовки зашифрованы, пароль `password` |
| unicode.rar | имя `te…―st✌` |
| unicode-entry.rar | `unicodefilename❤️.txt` = «foobar\n» |
| solid.rar | solid-архив |
| archive.part1.rar | первый том многотомного архива (второго нет) |
