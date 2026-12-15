package app.glassfm.core.network

import net.schmizz.sshj.connection.channel.direct.Session
import net.schmizz.sshj.connection.channel.direct.SessionFactory
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream

/**
 * Поток SFTP не по протоколу: сервер перед ответом что-то напечатал. Так бывает, когда скрипт
 * входа (.bashrc, .profile, termux-login.sh) выводит текст и в неинтерактивных сеансах.
 */
internal class NotSftpException(val preview: String) : IOException("Вместо SFTP сервер прислал текст: «$preview»")

/**
 * Сеансы, у которых поток SFTP проверяется по кадрам: длина каждого пакета должна быть разумной.
 * Без этого sshj принимает напечатанный сервером текст за длину пакета и выделяет до 1 ГБ —
 * приложение падает с нехваткой памяти вместо понятной ошибки.
 */
internal class GuardedSessions(private val inner: SessionFactory) : SessionFactory by inner {
    override fun startSession(): Session {
        val session = inner.startSession()
        return object : Session by session {
            override fun startSubsystem(name: String): Session.Subsystem {
                val sub = session.startSubsystem(name)
                val guarded = SftpFrameGuard(sub.inputStream)
                return object : Session.Subsystem by sub {
                    override fun getInputStream(): InputStream = guarded
                }
            }
        }
    }
}

/** Следит за границами пакетов SFTP (4 байта длины + тело) и обрывает поток на неправдоподобной длине. */
internal class SftpFrameGuard(input: InputStream) : FilterInputStream(input) {
    private val header = ByteArray(4)
    private var headerFill = 0
    private var bodyLeft = 0L

    override fun read(): Int {
        val b = super.read()
        if (b >= 0) inspect(byteArrayOf(b.toByte()), 0, 1)
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = super.read(b, off, len)
        if (n > 0) inspect(b, off, n)
        return n
    }

    private fun inspect(b: ByteArray, off: Int, n: Int) {
        var i = off
        val end = off + n
        while (i < end) {
            if (bodyLeft > 0) {
                val take = minOf(bodyLeft, (end - i).toLong()).toInt()
                bodyLeft -= take
                i += take
                continue
            }
            header[headerFill++] = b[i++]
            if (headerFill == 4) {
                headerFill = 0
                val length = ((header[0].toLong() and 0xFF) shl 24) or ((header[1].toLong() and 0xFF) shl 16) or
                    ((header[2].toLong() and 0xFF) shl 8) or (header[3].toLong() and 0xFF)
                if (length < 1 || length > MAX_PACKET) throw NotSftpException(preview(header, b, i, end))
                bodyLeft = length
            }
        }
    }

    private fun preview(head: ByteArray, b: ByteArray, from: Int, end: Int): String {
        val bytes = head + b.copyOfRange(from, minOf(end, from + 60))
        return String(bytes, Charsets.UTF_8).replace(Regex("[\\p{Cntrl}�]+"), " ").trim().take(60)
    }

    private companion object {
        /** Серверы шлют пакеты до 256 КБ; 16 МБ — с большим запасом, но далеко от гигабайта. */
        const val MAX_PACKET = 16L shl 20
    }
}
