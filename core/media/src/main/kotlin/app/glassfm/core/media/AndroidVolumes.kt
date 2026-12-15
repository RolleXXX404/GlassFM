package app.glassfm.core.media

import android.content.Context
import android.os.Environment
import android.os.StatFs
import android.os.storage.StorageManager
import app.glassfm.core.model.StorageVolume
import app.glassfm.core.model.VolumeKind

/** Подключённые тома: внутренняя память, SD-карты, флешки (OTG). */
class AndroidVolumes(private val context: Context) {
    fun list(): List<StorageVolume> {
        val sm = context.getSystemService(StorageManager::class.java) ?: return emptyList()
        return sm.storageVolumes
            .filter { it.state == Environment.MEDIA_MOUNTED || it.state == Environment.MEDIA_MOUNTED_READ_ONLY }
            .mapNotNull { v ->
                val dir = v.directory ?: return@mapNotNull null
                val stat = runCatching { StatFs(dir.path) }.getOrNull()
                val label = v.getDescription(context)
                StorageVolume(
                    path = dir.path,
                    totalBytes = stat?.totalBytes ?: 0,
                    freeBytes = stat?.availableBytes ?: 0,
                    label = if (v.isPrimary) "Память устройства" else label,
                    kind = when {
                        v.isPrimary -> VolumeKind.INTERNAL
                        label.contains("usb", ignoreCase = true) -> VolumeKind.USB
                        else -> VolumeKind.SD_CARD
                    },
                )
            }
    }

    fun spaceOf(path: String): Pair<Long, Long>? = runCatching { StatFs(path).let { it.availableBytes to it.totalBytes } }.getOrNull()
}
