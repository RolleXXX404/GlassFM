package app.glassfm.core.shizuku;

// Явные коды транзакций обязательны для Shizuku UserService (destroy = 16777114).
// Строковые методы возвращают null при успехе и текст ошибки при неудаче.
interface IFileService {
    void destroy() = 16777114;
    // Листинг потоком через трубу: записи "флаги/размер/время/число/имя", разделитель NUL.
    // Так огромная папка не упирается в предел транзакции Binder (~1 МБ).
    ParcelFileDescriptor list(String path) = 1;
    // Одна запись в том же формате; null — объекта нет.
    String stat(String path) = 2;
    String mkdir(String path) = 3;
    String createFile(String path) = 4;
    String rename(String from, String to) = 5;
    String delete(String path) = 6;
    // Дескриптор открытого файла: чтение и запись идут напрямую, без Binder.
    ParcelFileDescriptor open(String path, int mode) = 7;
    String setModified(String path, long ms) = 8;
}
