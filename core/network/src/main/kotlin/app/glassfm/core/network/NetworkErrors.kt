package app.glassfm.core.network

import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLPeerUnverifiedException

/** Ошибка с текстом для человека — её не переформулируем и не повторяем запрос. */
class NetError(message: String, cause: Throwable? = null) : IOException(message, cause)

/**
 * Сетевые ошибки — по-русски и с подсказкой, что делать: по типу причины (библиотеки
 * заворачивают ошибки сокета в свои), иначе — с исходным текстом.
 */
internal fun networkError(e: Throwable, host: String): IOException {
    val chain = generateSequence(e) { it.cause }.take(6).toList()
    // Система не пустила в сеть (EPERM/EACCES): Android 17 без разрешения на локальную сеть,
    // запрет фоновых данных. Сокет при этом сообщает «connect failed» — похоже на выключенный сервер.
    if (chain.any { c -> c.message.orEmpty().let { "EPERM" in it || "EACCES" in it } }) {
        return NetError("Android не пустил Glass FM к «$host»: разрешите «Устройства поблизости» (доступ к локальной сети) в настройках приложения", e)
    }
    val text = chain.firstNotNullOfOrNull { c ->
        when (c) {
            is UnknownHostException -> "Сервер «$host» не найден — проверьте адрес и сеть"
            is ConnectException -> "«$host» не отвечает — сервер выключен или порт закрыт"
            is NoRouteToHostException -> "Нет маршрута до «$host» — другая сеть или VPN"
            is SocketTimeoutException -> "«$host» не ответил вовремя"
            is NotSftpException -> "«$host» печатает текст при входе («${c.preview}»), и SFTP не работает. " +
                "Уберите вывод из скриптов входа для неинтерактивных сеансов (например, в Termux — " +
                "fastfetch/echo в \$PREFIX/etc/termux-login.sh: оберните в if [ -t 1 ])"
            else -> null
        }
    } ?: chain.firstNotNullOfOrNull { c ->
        // TLS — после причин сокета: обёртка SSL бывает и вокруг таймаута.
        when {
            c is SSLPeerUnverifiedException -> "Сертификат выдан не для «$host» — проверьте адрес сервера"
            // JDK: «Unrecognized SSL message, plaintext connection?»; Android (Conscrypt): WRONG_VERSION_NUMBER.
            c is SSLException && PLAINTEXT.any { c.message.orEmpty().contains(it, ignoreCase = true) } ->
                "«$host» отвечает без шифрования — выберите вариант без TLS/HTTPS или другой порт"
            c is SSLException -> "Не удалось установить защищённое соединение с «$host»" +
                (c.message?.takeIf { it.length <= 120 }?.let { ": $it" } ?: "")
            else -> null
        }
    }
    if (text != null) return NetError(text, e)
    if (e is NetError) return e
    return NetError("Ошибка сети: " + (e.message?.takeIf { it.isNotBlank() } ?: e.javaClass.simpleName), e)
}

private val PLAINTEXT = listOf("plaintext", "WRONG_VERSION_NUMBER", "wrong version number")
