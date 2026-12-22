package app.glassfm.core.fs

import java.io.IOException
import java.io.InputStream

/** До [limit] байтов, без доверия к available() и предварительного выделения всего лимита.
 * InputStream.readNBytes(int) на Android появился только в API 33. */
fun InputStream.readAtMost(limit: Int): ByteArray {
    require(limit >= 0)
    var data = ByteArray(minOf(limit, DEFAULT_BUFFER_SIZE))
    var used = 0
    while (used < limit) {
        if (used == data.size) data = data.copyOf(used + minOf(used, limit - used))
        val n = read(data, used, data.size - used)
        if (n < 0) break
        if (n == 0) throw IOException("Чтение остановилось — проверьте носитель и повторите")
        used += n
    }
    return if (used == data.size) data else data.copyOf(used)
}
