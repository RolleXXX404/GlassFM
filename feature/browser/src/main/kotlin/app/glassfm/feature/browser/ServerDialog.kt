package app.glassfm.feature.browser

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.glassfm.core.designsystem.CheckRow
import app.glassfm.core.designsystem.DialogButton
import app.glassfm.core.designsystem.GlassChip
import app.glassfm.core.designsystem.GlassColors
import app.glassfm.core.designsystem.GlassDialog
import app.glassfm.core.designsystem.GlassPasswordField
import app.glassfm.core.designsystem.GlassTextField
import app.glassfm.core.designsystem.Spacing
import app.glassfm.core.model.Protocol
import app.glassfm.core.model.RemoteServer
import app.glassfm.core.model.ServerAddress

/**
 * Что выбирают сверху: семейство протокола (шифрование — отдельной галочкой: FTP/FTPS,
 * WebDAV по HTTP/HTTPS) или сразу сервис — Яндекс.Диск ищут по имени, а не как «WebDAV».
 */
private enum class Kind(val label: String, val caption: String) {
    SMB("SMB", "Общие папки Windows, NAS и роутеров"),
    SFTP("SFTP", "Доступ по SSH: Linux, macOS, Termux, роутеры"),
    FTP("FTP", "Файловые серверы FTP; с шифрованием — FTPS"),
    WEBDAV("WebDAV", "Облака и NAS: Nextcloud, Synology, rclone, Apache"),
    YANDEX("Яндекс.Диск", "Яндекс.Диск по WebDAV"),
}

/** Готовые настройки WebDAV-сервисов: протокол, адрес, порт или папка — и подсказка, где взять пароль. */
private enum class DavPreset(val label: String) {
    YANDEX("Яндекс.Диск"),
    NEXTCLOUD("Nextcloud"),
    SYNOLOGY("Synology"),
}

private const val YANDEX_HOST = "webdav.yandex.ru"
private const val NEXTCLOUD_FILES = "remote.php/dav/files/"
private const val SYNOLOGY_PORT = "5006"

/**
 * Сетевая папка: новая (возможно, с заготовкой [draft] из «Найти в сети») или правка
 * сохранённой. Ссылку можно вставить в поле адреса целиком. [shares] — общие папки SMB,
 * если их запросили кнопкой.
 */
@Composable
internal fun ServerDialog(existing: RemoteServer?, draft: RemoteServer?, shares: SharesUi?, onAction: (WsAction) -> Unit) {
    val start = existing ?: draft
    var protocol by remember(start) { mutableStateOf(start?.protocol ?: Protocol.SMB) }
    var host by remember(start) { mutableStateOf(start?.host ?: "") }
    // Пусто — порт протокола по умолчанию: при смене протокола он меняется вместе с ним.
    var port by remember(start) { mutableStateOf(start?.port?.takeIf { it != start.protocol.defaultPort }?.toString() ?: "") }
    var user by remember(start) { mutableStateOf(start?.user ?: "") }
    var password by remember(start) { mutableStateOf(start?.password ?: "") }
    var path by remember(start) { mutableStateOf(start?.path ?: "") }
    var domain by remember(start) { mutableStateOf(start?.domain ?: "") }
    var label by remember(start) { mutableStateOf(start?.label ?: "") }
    var selfSigned by remember(start) { mutableStateOf(start?.allowSelfSigned ?: false) }
    var passwordCleared by remember(start) { mutableStateOf(false) }
    var passwordField by remember(start) { mutableIntStateOf(0) }
    var sharesCurrent by remember(start) { mutableStateOf(true) }

    fun effectivePort(): Int? = if (port.isEmpty()) protocol.defaultPort else port.toIntOrNull()

    /** Сбрасываем доступ синхронно, чтобы даже нажатие сразу после вставки не отправило старый пароль. */
    fun changeConnection(change: () -> Unit) {
        val oldProtocol = protocol
        val oldHost = host.trim()
        val oldPort = effectivePort()
        val oldUser = user.trim()
        val oldDomain = domain.trim()
        change()
        val moved = oldProtocol != protocol || !oldHost.equals(host.trim(), ignoreCase = true) || oldPort != effectivePort()
        if (!moved && oldUser == user.trim() && oldDomain == domain.trim()) return
        if (moved) selfSigned = false
        if (password.isNotEmpty()) passwordCleared = true
        password = ""
        passwordField++
        sharesCurrent = false
    }

    /** Ссылка целиком ("https://…/remote.php/dav/files/me", "\\NAS\Public") — по полям. */
    fun applyAddress(text: String): Boolean {
        val a = ServerAddress.parse(text) ?: return false
        changeConnection {
            if (!host.trim().equals(a.host, true)) {
                user = ""
                domain = ""
            }
            protocol = a.protocol
            host = a.host
            port = a.port?.toString() ?: ""
            if (a.user.isNotEmpty()) user = a.user
        }
        if (a.password.isNotEmpty()) {
            password = a.password
            passwordCleared = false
            passwordField++
            sharesCurrent = false
        }
        path = a.path
        return true
    }

    fun applyPreset(p: DavPreset) {
        protocol = Protocol.WEBDAVS
        when (p) {
            DavPreset.YANDEX -> {
                host = YANDEX_HOST
                port = ""
                path = ""
            }
            DavPreset.NEXTCLOUD -> {
                if (host == YANDEX_HOST) host = ""
                if (port == SYNOLOGY_PORT) port = ""
                if (!path.startsWith(NEXTCLOUD_FILES)) path = NEXTCLOUD_FILES + user.trim()
            }
            DavPreset.SYNOLOGY -> {
                if (host == YANDEX_HOST) host = ""
                port = SYNOLOGY_PORT
                if (path.startsWith(NEXTCLOUD_FILES)) path = ""
            }
        }
        if (label.isBlank() || DavPreset.entries.any { it.label == label }) label = p.label
    }

    val dav = protocol == Protocol.WEBDAV || protocol == Protocol.WEBDAVS
    val preset = when {
        !dav -> null
        host.equals(YANDEX_HOST, ignoreCase = true) -> DavPreset.YANDEX
        path.startsWith(NEXTCLOUD_FILES) -> DavPreset.NEXTCLOUD
        port == SYNOLOGY_PORT || port == "5005" -> DavPreset.SYNOLOGY
        else -> null
    }
    val kind = when (protocol) {
        Protocol.SMB -> Kind.SMB
        Protocol.SFTP -> Kind.SFTP
        Protocol.FTP, Protocol.FTPS -> Kind.FTP
        Protocol.WEBDAV, Protocol.WEBDAVS -> if (preset == DavPreset.YANDEX) Kind.YANDEX else Kind.WEBDAV
    }

    fun choose(k: Kind) {
        if (k != Kind.YANDEX && host.equals(YANDEX_HOST, ignoreCase = true)) host = ""
        when (k) {
            Kind.SMB -> protocol = Protocol.SMB
            Kind.SFTP -> protocol = Protocol.SFTP
            Kind.FTP -> if (protocol != Protocol.FTPS) protocol = Protocol.FTP
            // По умолчанию — с шифрованием: WebDAV чаще всего облако в интернете.
            Kind.WEBDAV -> if (protocol != Protocol.WEBDAV) protocol = Protocol.WEBDAVS
            Kind.YANDEX -> applyPreset(DavPreset.YANDEX)
        }
        if (k != Kind.YANDEX && label == DavPreset.YANDEX.label) label = ""
    }

    val invalidPort = port.isNotEmpty() && (port.any { it !in '0'..'9' } || (port.toIntOrNull() ?: 0) !in 1..65535)
    val error = when {
        invalidPort -> "Порт должен быть от 1 до 65535"
        host.isBlank() -> "Укажите адрес сервера"
        "://" in host && ServerAddress.parse(host) == null -> "Проверьте адрес и порт в ссылке"
        "://" !in host && !ServerAddress.validHost(host.trim()) -> "Укажите имя или IP. Для порта и папки есть отдельные поля."
        preset == DavPreset.NEXTCLOUD && path.trim('/') == NEXTCLOUD_FILES.trim('/') -> "Укажите пользователя — папка Nextcloud называется по нему"
        else -> null
    }

    fun build(): RemoteServer {
        // Ссылку набрали руками и сразу нажали «Подключить» — разобрать и её.
        if ("://" in host) applyAddress(host)
        return RemoteServer(
            id = existing?.id ?: java.util.UUID.randomUUID().toString(),
            protocol = protocol,
            host = host.trim(),
            port = port.toIntOrNull()?.takeIf { it in 1..65535 } ?: protocol.defaultPort,
            user = user.trim(),
            password = password,
            path = path.trim().trim('/'),
            label = label.trim(),
            domain = if (protocol == Protocol.SMB) domain.trim() else "",
            allowSelfSigned = protocol == Protocol.WEBDAVS && selfSigned,
        )
    }

    GlassDialog(
        title = when {
            existing != null -> "Сервер «${existing.title}»"
            draft != null && draft.label.isNotBlank() -> "Подключение к «${draft.label}»"
            else -> "Сетевая папка"
        },
        onDismiss = { onAction(WsAction.DismissDialog) },
        wide = true,
        confirm = { DialogButton("Подключить", { onAction(WsAction.SaveServer(build(), connect = true)) }, enabled = error == null, accent = true) },
        dismiss = {
            if (existing != null) DialogButton("Удалить", { onAction(WsAction.DeleteServer(existing.id)) }, danger = true)
            DialogButton("Отмена", { onAction(WsAction.DismissDialog) })
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(Spacing.s)) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(Spacing.xs), verticalArrangement = Arrangement.spacedBy(Spacing.xs)) {
                Kind.entries.forEach { k -> GlassChip(k.label, k == kind, { changeConnection { choose(k) } }) }
            }
            Text(kind.caption, fontSize = 12.sp, color = GlassColors.TextMid)
            if (kind == Kind.WEBDAV) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
                    verticalArrangement = Arrangement.spacedBy(Spacing.xs),
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Подставить:", fontSize = 12.sp, color = GlassColors.TextMid)
                    listOf(DavPreset.NEXTCLOUD, DavPreset.SYNOLOGY).forEach { p -> GlassChip(p.label, p == preset, { changeConnection { applyPreset(p) } }) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(Spacing.s)) {
                GlassTextField(
                    host,
                    // При замене адреса вставленная ссылка может быть и короче старой.
                    { v ->
                        val pasted = v.length - host.length > 1 || ("://" in v && "://" !in host)
                        if (!pasted || !applyAddress(v)) changeConnection { host = v }
                    },
                    Modifier.weight(1f).onFocusChanged { if (!it.isFocused && "://" in host) applyAddress(host) },
                    label = "Адрес сервера",
                    placeholder = if (dav) "cloud.example.com" else "nas.local",
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Next),
                )
                GlassTextField(
                    port, { v -> changeConnection { port = v } }, Modifier.width(96.dp),
                    label = "Порт", placeholder = protocol.defaultPort.toString(), isError = invalidPort,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Next),
                )
            }
            if (error != null && (host.isNotEmpty() || invalidPort)) Text(error, color = GlassColors.Danger, fontSize = 13.sp)
            GlassTextField(
                user,
                { v ->
                    // Папка Nextcloud называется по пользователю — меняется вместе с ним.
                    if (path == NEXTCLOUD_FILES + user.trim()) path = NEXTCLOUD_FILES + v.trim()
                    changeConnection { user = v }
                },
                Modifier.fillMaxWidth(),
                label = if (preset == DavPreset.YANDEX) "Логин Яндекса" else "Пользователь",
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next, autoCorrectEnabled = false),
                placeholder = when (protocol) {
                    Protocol.SFTP -> "Пользователь"
                    Protocol.WEBDAV, Protocol.WEBDAVS -> if (preset == DavPreset.YANDEX) "Логин Яндекса" else "Пользователь (пусто — без входа)"
                    else -> "Пользователь (пусто — гость)"
                },
            )
            if (passwordCleared) Text(
                "Пароль очищен. Для нового подключения введите его заново.",
                color = GlassColors.Amber, fontSize = 12.sp,
            )
            key(start, passwordField) {
                GlassPasswordField(
                    password, { password = it; passwordCleared = false; sharesCurrent = false }, Modifier.fillMaxWidth(),
                    label = if (preset == DavPreset.YANDEX) "Пароль приложения" else "Пароль",
                )
            }
            if (protocol == Protocol.SMB) {
                GlassTextField(domain, { v -> changeConnection { domain = v } }, Modifier.fillMaxWidth(), label = "Домен Windows", placeholder = "Необязательно")
            }
            GlassTextField(
                path, { path = it }, Modifier.fillMaxWidth(),
                label = if (protocol == Protocol.SMB) "Общая папка" else "Папка",
                placeholder = when {
                    protocol == Protocol.SMB -> "Общая папка (пусто — все): Public/Фото"
                    dav -> "Папка (необязательно): Документы"
                    else -> "Папка (необязательно): /home/me"
                },
            )
            if (protocol == Protocol.SMB) {
                SharesPicker(
                    shares.takeIf { sharesCurrent }, enabled = error == null && "://" !in host,
                    chosen = path.trim('/').substringBefore('/'),
                    onLoad = { sharesCurrent = true; onAction(WsAction.LoadShares(build())) },
                ) { path = it }
            }
            GlassTextField(label, { label = it }, Modifier.fillMaxWidth(), label = "Название", placeholder = "Необязательно")
            when (kind) {
                Kind.FTP -> CheckRow("Шифрование TLS (FTPS)", protocol == Protocol.FTPS, { tls ->
                    changeConnection { protocol = if (tls) Protocol.FTPS else Protocol.FTP }
                })
                Kind.WEBDAV -> CheckRow("Шифрование HTTPS", protocol == Protocol.WEBDAVS, { https ->
                    changeConnection {
                        protocol = if (https) Protocol.WEBDAVS else Protocol.WEBDAV
                        // У Synology порты WebDAV парные: 5005 — HTTP, 5006 — HTTPS.
                        if (port == "5005" || port == SYNOLOGY_PORT) port = if (https) SYNOLOGY_PORT else "5005"
                    }
                })
                else -> Unit
            }
            if (protocol == Protocol.WEBDAVS && kind != Kind.YANDEX) {
                CheckRow("Доверять самоподписанному сертификату", selfSigned, { selfSigned = it })
            }
            Hints(protocol, preset, selfSigned)
        }
    }
}

/** Общие папки SMB-сервера: по кнопке — список (с введёнными именем и паролем), нажатие — в поле папки. */
@Composable
private fun SharesPicker(shares: SharesUi?, enabled: Boolean, chosen: String, onLoad: () -> Unit, onPick: (String) -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(Spacing.xs),
        verticalArrangement = Arrangement.spacedBy(Spacing.xs),
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        when (shares) {
            null, is SharesUi.Failed -> if (enabled) GlassChip("Показать общие папки", selected = false, onClick = onLoad, icon = app.glassfm.core.designsystem.GlassIcons.Folder)
            SharesUi.Loading -> Text("Спрашиваю у сервера список папок…", fontSize = 12.sp, color = GlassColors.TextMid)
            is SharesUi.Loaded -> {
                if (shares.shares.isEmpty()) Text("Общих папок с файлами нет", fontSize = 12.sp, color = GlassColors.TextMid)
                shares.shares.forEach { s -> GlassChip(s.name, s.name.equals(chosen, ignoreCase = true), { onPick(s.name) }) }
                GlassChip("Обновить", selected = false, onClick = onLoad, icon = app.glassfm.core.designsystem.GlassIcons.Refresh)
            }
        }
    }
    if (shares is SharesUi.Failed) Text(shares.message, fontSize = 12.sp, color = GlassColors.Danger)
}

/** Что важно знать о выбранном подключении: где взять пароль, что видно в сети. */
@Composable
private fun Hints(protocol: Protocol, preset: DavPreset?, selfSigned: Boolean) {
    @Composable
    fun hint(text: String, warn: Boolean = false) = Text(text, fontSize = 12.sp, color = if (warn) GlassColors.Amber else GlassColors.TextMid)

    when (preset) {
        DavPreset.YANDEX -> hint(
            "Яндекс.Диск пускает только по паролю приложения: id.yandex.ru → Безопасность → Пароли приложений → «Файлы». " +
                "Обычный пароль не подойдёт.",
        )
        DavPreset.NEXTCLOUD -> hint(
            "Ссылку WebDAV из Nextcloud (Файлы → Настройки) можно вставить в поле адреса целиком — адрес и папка заполнятся сами. " +
                "При двухфакторном входе нужен пароль приложения: Настройки → Безопасность.",
        )
        DavPreset.SYNOLOGY -> hint(
            "Включите пакет «WebDAV Server» в DSM (порт HTTPS — 5006). Сертификат DSM обычно самоподписанный — " +
                "отметьте «Доверять самоподписанному сертификату».",
        )
        null -> Unit
    }
    when (protocol) {
        Protocol.FTP -> hint("FTP передаёт пароль и файлы открытым текстом: подходит для домашней сети. Через интернет — SFTP или FTPS.", warn = true)
        Protocol.WEBDAV -> hint("WebDAV без HTTPS передаёт пароль и файлы открытым текстом: подходит для домашней сети. Через интернет — WebDAV (HTTPS).", warn = true)
        Protocol.WEBDAVS -> if (selfSigned) hint("Сертификат запомнится при первом подключении; если он сменится — Glass FM не подключится и предупредит.")
        else -> Unit
    }
    hint(
        "Пароль хранится зашифрованным ключом Android Keystore." +
            if (protocol == Protocol.SFTP) " Ключ SSH-сервера запоминается при первом подключении — если он сменится, Glass FM предупредит." else "",
    )
}
