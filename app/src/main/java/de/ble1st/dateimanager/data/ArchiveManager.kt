package de.ble1st.dateimanager.data

import com.github.junrar.Junrar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.sevenz.SevenZMethodConfiguration
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Packen/Entpacken von Archiven. ZIP und 7z können in beide Richtungen (beides offene, freie
 * Formate); RAR ist proprietär und patentiert – dafür gibt es keine freie Bibliothek, die RAR
 * schreiben kann, nur lesen (siehe [ArchiveType.canCreate]).
 *
 * Jeder Entpack-Pfad prüft gegen "Zip-Slip" (Einträge mit "../", die aus dem Zielordner
 * ausbrechen wollen) – ohne diese Prüfung könnte ein bösartiges Archiv beliebige Dateien
 * außerhalb des gewählten Ziels überschreiben.
 */
class ArchiveManager {

    suspend fun extract(archive: File, destinationDir: File, onEntry: (String) -> Unit = {}): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                destinationDir.mkdirs()
                when (archive.archiveTypeOrThrow()) {
                    ArchiveType.ZIP -> extractZip(archive, destinationDir, onEntry)
                    ArchiveType.SEVEN_ZIP -> extractSevenZip(archive, destinationDir, onEntry)
                    ArchiveType.RAR -> extractRar(archive, destinationDir, onEntry)
                }
                Result.success(Unit)
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun compress(
        sources: List<File>,
        destination: File,
        type: ArchiveType,
        onEntry: (String) -> Unit = {},
    ): Result<Unit> = withContext(Dispatchers.IO) {
        if (!type.canCreate) {
            return@withContext Result.failure(UnsupportedOperationException("${type.name} kann nicht erstellt werden, nur entpackt"))
        }
        try {
            when (type) {
                ArchiveType.ZIP -> compressZip(sources, destination, onEntry)
                ArchiveType.SEVEN_ZIP -> compressSevenZip(sources, destination, onEntry)
                ArchiveType.RAR -> error("unreachable, canCreate wurde oben geprüft")
            }
            Result.success(Unit)
        } catch (e: Exception) {
            destination.delete()
            Result.failure(e)
        }
    }

    // ---- ZIP ----

    private fun extractZip(archive: File, destinationDir: File, onEntry: (String) -> Unit) {
        ZipInputStream(archive.inputStream().buffered()).use { zip ->
            var entry: ZipEntry? = zip.nextEntry
            while (entry != null) {
                val target = safeTarget(destinationDir, entry.name)
                onEntry(entry.name)
                if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { out -> zip.copyTo(out) }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
    }

    private fun compressZip(sources: List<File>, destination: File, onEntry: (String) -> Unit) {
        ZipOutputStream(destination.outputStream().buffered()).use { zip ->
            for (source in sources) {
                addToZip(zip, source, source.name, onEntry)
            }
        }
    }

    private fun addToZip(zip: ZipOutputStream, file: File, entryName: String, onEntry: (String) -> Unit) {
        onEntry(entryName)
        if (file.isDirectory) {
            zip.putNextEntry(ZipEntry("$entryName/"))
            zip.closeEntry()
            file.listFiles()?.forEach { child -> addToZip(zip, child, "$entryName/${child.name}", onEntry) }
        } else {
            zip.putNextEntry(ZipEntry(entryName))
            file.inputStream().use { it.copyTo(zip) }
            zip.closeEntry()
        }
    }

    // ---- 7z (Apache Commons Compress + XZ/LZMA2) ----

    private fun extractSevenZip(archive: File, destinationDir: File, onEntry: (String) -> Unit) {
        SevenZFile.builder().setFile(archive).get().use { sevenZ ->
            var entry: SevenZArchiveEntry? = sevenZ.nextEntry
            while (entry != null) {
                val target = safeTarget(destinationDir, entry.name)
                onEntry(entry.name)
                if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    target.parentFile?.mkdirs()
                    target.outputStream().use { out ->
                        val buffer = ByteArray(64 * 1024)
                        var read = sevenZ.read(buffer)
                        while (read >= 0) {
                            out.write(buffer, 0, read)
                            read = sevenZ.read(buffer)
                        }
                    }
                }
                entry = sevenZ.nextEntry
            }
        }
    }

    private fun compressSevenZip(sources: List<File>, destination: File, onEntry: (String) -> Unit) {
        SevenZOutputFile(destination).use { sevenZ ->
            for (source in sources) {
                addToSevenZip(sevenZ, source, source.name, onEntry)
            }
        }
    }

    private fun addToSevenZip(sevenZ: SevenZOutputFile, file: File, entryName: String, onEntry: (String) -> Unit) {
        onEntry(entryName)
        val entry = sevenZ.createArchiveEntry(file, entryName)
        if (file.isDirectory) {
            sevenZ.putArchiveEntry(entry)
            sevenZ.closeArchiveEntry()
            file.listFiles()?.forEach { child -> addToSevenZip(sevenZ, child, "$entryName/${child.name}", onEntry) }
        } else {
            entry.contentMethods = listOf(SevenZMethodConfiguration(SevenZMethod.LZMA2))
            sevenZ.putArchiveEntry(entry)
            file.inputStream().use { input ->
                val buffer = ByteArray(64 * 1024)
                var read = input.read(buffer)
                while (read >= 0) {
                    sevenZ.write(buffer, 0, read)
                    read = input.read(buffer)
                }
            }
            sevenZ.closeArchiveEntry()
        }
    }

    // ---- RAR (nur Entpacken, siehe Klassenkommentar) ----

    private fun extractRar(archive: File, destinationDir: File, onEntry: (String) -> Unit) {
        onEntry(archive.name)
        Junrar.extract(archive, destinationDir)
    }

    private fun safeTarget(destinationDir: File, entryName: String): File {
        val target = File(destinationDir, entryName)
        val destCanonical = destinationDir.canonicalFile
        val targetCanonical = target.canonicalFile
        if (!targetCanonical.path.startsWith(destCanonical.path + File.separator) && targetCanonical != destCanonical) {
            throw SecurityException("Archiveintrag \"$entryName\" versucht, das Zielverzeichnis zu verlassen")
        }
        return target
    }

    private fun File.archiveTypeOrThrow(): ArchiveType =
        ArchiveType.fromExtension(extension) ?: throw IllegalArgumentException("Unbekanntes Archivformat: $name")
}
