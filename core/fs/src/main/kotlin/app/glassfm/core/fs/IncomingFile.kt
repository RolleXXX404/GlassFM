package app.glassfm.core.fs

import java.io.InputStream

/** Внешний поток может быть каналом без позиции, а заявленная длина — неизвестной. */
class IncomingFile(name: String, size: Long?, internal val open: () -> InputStream) {
    val name = buildString {
        for (ch in name) append(if (ch.code < 32 || ch in "/\\:*?\"<>|") '_' else ch)
    }.trim().trimEnd('.').trimEnd().ifEmpty { "файл" }
    val size = size?.takeIf { it >= 0 }

    companion object {
        /** Проверяем владельца без префикса профиля Android до первого обращения к провайдеру. */
        fun externalProvider(scheme: String?, authority: String?, ownPackage: String): String? {
            if (scheme != "content" || authority.isNullOrBlank()) return null
            val provider = authority.substringAfterLast('@')
            if (provider.isBlank() || provider.startsWith(ownPackage, ignoreCase = true)) return null
            if ('@' in authority && authority.substringBeforeLast('@').toIntOrNull() == null) return null
            return provider
        }
    }
}
