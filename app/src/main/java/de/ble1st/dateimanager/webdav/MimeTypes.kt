package de.ble1st.dateimanager.webdav

import android.webkit.MimeTypeMap

object MimeTypes {
    fun guess(fileName: String): String {
        val extension = fileName.substringAfterLast('.', "").lowercase()
        if (extension.isEmpty()) return "application/octet-stream"
        // getSingleton() ist in JVM-Unit-Tests (android.jar-Stubs) null – dann eben der Fallback.
        val map: MimeTypeMap? = MimeTypeMap.getSingleton()
        return map?.getMimeTypeFromExtension(extension) ?: "application/octet-stream"
    }
}
