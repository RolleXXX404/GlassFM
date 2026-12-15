package app.glassfm.core.media

import android.webkit.MimeTypeMap
import app.glassfm.core.model.FileTypes
import app.glassfm.core.model.extensionOf

object Mime {
    fun of(name: String): String =
        FileTypes.mimeOf(name)
            ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(extensionOf(name))
            ?: "application/octet-stream"
}
