package app.glassfm.core.model

/**
 * Сервер, найденный в локальной сети («Найти в сети»): адрес, имя (из mDNS, NetBIOS или DNS)
 * и что на нём отвечает. Один и тот же адрес приходит снова, когда о нём узнали больше.
 */
data class FoundServer(
    /** IPv4: по нему и подключаемся — имена .local Android разрешает не везде. */
    val address: String,
    val name: String? = null,
    val services: List<FoundService> = emptyList(),
    /** Этот же телефон: Termux, сервер в proot. */
    val isSelf: Boolean = false,
) {
    val title: String get() = if (isSelf) "Этот телефон" else name ?: address
}

data class FoundService(
    val protocol: Protocol,
    val port: Int,
    /** Что отвечает: «OpenSSH 9.6», «vsFTPd 3.0.5», «Nextcloud». */
    val detail: String? = null,
    /** С какой папки начинать (Nextcloud: remote.php/dav/files/, WebDAV из mDNS — path=). */
    val path: String = "",
) {
    /** Как подписать на кнопке: протокол и порт, если он не стандартный. */
    val label: String
        get() = when (protocol) {
            Protocol.SMB -> "SMB"
            Protocol.SFTP -> "SFTP"
            Protocol.FTP -> "FTP"
            Protocol.FTPS -> "FTPS"
            Protocol.WEBDAV, Protocol.WEBDAVS -> "WebDAV"
        } + if (port != protocol.defaultPort) " :$port" else ""

    /** Заготовка подключения: адрес, протокол, порт и папка — остальное спросит диалог. */
    fun draft(server: FoundServer): RemoteServer = RemoteServer(
        id = "",
        protocol = protocol,
        host = server.address,
        port = port,
        path = path,
        label = if (server.isSelf) "Этот телефон" else server.name.orEmpty(),
    )
}

/** Общая папка SMB-сервера (для выбора в диалоге и для корня сервера). */
data class SmbShare(val name: String, val remark: String = "")

/** Ход поиска в сети: найден (или дополнен) сервер, проверена ещё часть адресов. */
sealed interface DiscoveryEvent {
    data class Found(val server: FoundServer) : DiscoveryEvent

    /** Проверенная доля адресов сети: 0..1. */
    data class Progress(val fraction: Float) : DiscoveryEvent
}
