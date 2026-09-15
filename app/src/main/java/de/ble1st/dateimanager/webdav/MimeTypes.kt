package de.ble1st.dateimanager.webdav

import android.webkit.MimeTypeMap

object MimeTypes {
    fun guess(fileName: String): String {
        val extension = fileName.substringAfterLast('.', "").lowercase()
        if (extension.isEmpty()) return "application/octet-stream"
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension) ?: "application/octet-stream"
    }
}
