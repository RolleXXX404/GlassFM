package app.glassfm

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStoreFile
import app.glassfm.core.model.Protocol
import app.glassfm.core.model.RemoteServer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Сетевые папки. Пароли — AES-GCM ключом из Android Keystore: ключ не покидает
 * защищённое хранилище, а файл настроек без него бесполезен.
 */
class ServerStore(context: Context, scope: CoroutineScope) {
    private val store = PreferenceDataStoreFactory.create(scope = scope) { context.preferencesDataStoreFile("servers") }
    private val _servers = MutableStateFlow<List<RemoteServer>>(emptyList())
    val servers: StateFlow<List<RemoteServer>> = _servers.asStateFlow()

    init {
        // debugcli:allow CODE-006 — серверы нужны до первой вкладки: сохранённая вкладка
        // «sftp://…» без них открылась бы с ошибкой «сервер не настроен».
        val first = runBlocking { store.data.first() }
        _servers.value = decode(first[KEY].orEmpty())
    }

    // Шифрование выполняется в области приложения, вне главного потока. Каждая запись
    // содержит весь список, поэтому последнее удаление нельзя затереть старым сохранением.
    private val writes = preferenceWriter<List<RemoteServer>>(
        context, scope, "Не удалось сохранить список серверов. После перезапуска проверьте подключения.",
    ) { snapshot ->
        val text = encode(snapshot)
        store.edit { it[KEY] = text }
    }

    @Synchronized
    fun save(server: RemoteServer) {
        val next = _servers.value.filterNot { it.id == server.id } + server
        _servers.value = next
        writes.submit(next)
    }

    @Synchronized
    fun delete(id: String) {
        val next = _servers.value.filterNot { it.id == id }
        _servers.value = next
        writes.submit(next)
    }

    private fun enc(s: String) = URLEncoder.encode(s, "UTF-8")
    private fun dec(s: String) = URLDecoder.decode(s, "UTF-8")

    private fun encode(list: List<RemoteServer>): String = list.joinToString("\n") { s ->
        listOf(s.id, s.protocol.name, s.host, s.port.toString(), s.user, Secrets.encrypt(s.password), s.path, s.label, s.domain, if (s.allowSelfSigned) "1" else "0")
            .joinToString("\t") { enc(it) }
    }

    private fun decode(text: String): List<RemoteServer> = text.lineSequence().filter { it.isNotBlank() }.mapNotNull { line ->
        val f = line.split('\t').map { dec(it) }
        if (f.size < 9) return@mapNotNull null
        RemoteServer(
            id = f[0],
            protocol = runCatching { Protocol.valueOf(f[1]) }.getOrNull() ?: return@mapNotNull null,
            host = f[2],
            port = f[3].toIntOrNull() ?: 0,
            user = f[4],
            password = runCatching { Secrets.decrypt(f[5]) }.getOrDefault(""),
            path = f[6],
            label = f[7],
            domain = f[8],
            allowSelfSigned = f.getOrNull(9) == "1",
        )
    }.toList()

    private companion object {
        val KEY = stringPreferencesKey("servers")
    }
}

/** Шифрование ключом Android Keystore (AES-256-GCM). */
object Secrets {
    private const val ALIAS = "glassfm-servers"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (ks.getEntry(ALIAS, null) as? KeyStore.SecretKeyEntry)?.let { return it.secretKey }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
            )
        }.generateKey()
    }

    fun encrypt(text: String): String {
        if (text.isEmpty()) return ""
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, key())
        return Base64.encodeToString(c.iv + c.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    fun decrypt(text: String): String {
        if (text.isEmpty()) return ""
        val bytes = Base64.decode(text, Base64.NO_WRAP)
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes, 0, 12))
        return String(c.doFinal(bytes, 12, bytes.size - 12))
    }
}
