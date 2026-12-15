package app.glassfm.core.network

import net.schmizz.sshj.common.SecurityUtils
import net.schmizz.sshj.transport.verification.HostKeyVerifier
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.security.PublicKey
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.X509TrustManager

/**
 * Ключи серверов «по первому подключению» (TOFU), как known_hosts у OpenSSH: новый сервер
 * запоминается, а сменившийся ключ — повод не подключаться (подмена?). Хранит ключи SSH
 * («хост:порт») и отпечатки сертификатов FTPS и WebDAV по HTTPS («tls:хост:порт»).
 */
class HostKeys(private val file: File) : HostKeyVerifier {
    @Synchronized
    private fun load(): MutableMap<String, String> =
        if (!file.exists()) mutableMapOf() else file.readLines().filter { ' ' in it }.associate { it.substringBefore(' ') to it.substringAfter(' ') }.toMutableMap()

    /** Первая встреча — запомнить; дальше — сверять. false: отпечаток сменился. */
    @Synchronized
    fun trust(id: String, fingerprint: String): Boolean {
        val known = load()
        return when (known[id]) {
            null -> {
                known[id] = fingerprint
                save(known)
                true
            }
            fingerprint -> true
            else -> false
        }
    }

    /** Запомнен ли именно этот отпечаток (без запоминания нового). */
    @Synchronized
    fun isTrusted(id: String, fingerprint: String): Boolean = load()[id] == fingerprint

    override fun verify(hostname: String, port: Int, key: PublicKey): Boolean = trust("$hostname:$port", SecurityUtils.getFingerprint(key))

    override fun findExistingAlgorithms(hostname: String, port: Int): List<String> = emptyList()

    /** Забыть ключ и сертификат сервера (после его переустановки). */
    @Synchronized
    fun forget(host: String, port: Int) {
        val known = load()
        val ssh = known.remove("$host:$port") != null
        val tls = known.remove(tlsId(host, port)) != null
        if (ssh || tls) save(known)
    }

    /** Через временный файл: оборванная запись не теряет остальные ключи. */
    private fun save(known: Map<String, String>) {
        file.parentFile?.mkdirs()
        val temp = File(file.parentFile, "${file.name}.tmp")
        temp.writeText(known.entries.joinToString("\n") { "${it.key} ${it.value}" })
        if (!temp.renameTo(file)) {
            temp.delete()
            throw IOException("Не удалось сохранить ключи серверов")
        }
    }

    companion object {
        /** Сертификат TLS (FTPS, WebDAV по HTTPS) — по адресу и порту. */
        fun tlsId(host: String, port: Int) = "tls:$host:$port"
    }
}

/** Сертификат сервера не тот, что был при первом подключении. */
internal class CertificateChangedException : CertificateException("Сертификат сервера изменился")

/**
 * Сертификат FTPS-сервера — тоже «по первому подключению». У домашних NAS он почти всегда
 * самоподписанный, так что проверка по центрам сертификации их бы отвергла; а принимать любой
 * (так commons-net делает по умолчанию) — значит отдать пароль первому, кто встанет посередине.
 */
internal class PinnedCertificates(private val keys: HostKeys, private val id: String) : X509TrustManager {
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) {
        val leaf = chain?.firstOrNull() ?: throw CertificateException("Сервер не предъявил сертификат")
        val print = "SHA256:" + Base64.getEncoder().withoutPadding().encodeToString(MessageDigest.getInstance("SHA-256").digest(leaf.encoded))
        if (!keys.trust(id, print)) throw CertificateChangedException()
    }

    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) =
        throw CertificateException("Сертификаты клиентов не принимаются")

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}
