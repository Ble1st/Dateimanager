package de.ble1st.dateimanager.data

import java.io.File

/** Ein einzelner Eintrag in einer Ordneransicht. Absichtlich ein reiner Snapshot (kein Live-Objekt) –
 * Änderungen auf der Platte werden über einen neuen Scan sichtbar, nicht über Observer auf [File]. */
data class FileEntry(
    val file: File,
    val name: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val lastModifiedMillis: Long,
) {
    val extension: String
        get() = if (isDirectory) "" else name.substringAfterLast('.', "").lowercase()

    val archiveType: ArchiveType?
        get() = ArchiveType.fromExtension(extension)

    companion object {
        fun from(file: File): FileEntry = FileEntry(
            file = file,
            name = file.name,
            isDirectory = file.isDirectory,
            sizeBytes = if (file.isDirectory) 0L else file.length(),
            lastModifiedMillis = file.lastModified(),
        )
    }
}

enum class ArchiveType {
    ZIP, SEVEN_ZIP, RAR;

    companion object {
        fun fromExtension(extension: String): ArchiveType? = when (extension.lowercase()) {
            "zip" -> ZIP
            "7z" -> SEVEN_ZIP
            "rar" -> RAR
            else -> null
        }
    }
}

/** Ob dieser Archivtyp auch erstellt (nicht nur entpackt) werden kann – RAR ist proprietär, dafür
 * gibt es keine freie Bibliothek, die RAR-Archive schreiben kann (siehe [de.ble1st.dateimanager.data.ArchiveManager]). */
val ArchiveType.canCreate: Boolean
    get() = this != ArchiveType.RAR
