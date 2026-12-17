package de.ble1st.dateimanager.data

import com.github.junrar.Archive
import com.github.junrar.Junrar
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.apache.commons.compress.archivers.sevenz.SevenZArchiveEntry
import org.apache.commons.compress.archivers.sevenz.SevenZFile
import org.apache.commons.compress.archivers.sevenz.SevenZMethod
import org.apache.commons.compress.archivers.sevenz.SevenZMethodConfiguration
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipFile
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.CodingErrorAction
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Obergrenze für die insgesamt entpackte Größe je Extract-Vorgang – unabhängig vom
 * Kompressionsverhältnis ein zusätzliches Netz gegen sehr große, aber realistisch komprimierte
 * Archive, die den Speicher trotzdem sprengen würden. */
private const val MAX_TOTAL_UNCOMPRESSED_BYTES = 2L * 1024 * 1024 * 1024 // 2 GiB

/** Ab diesem Vielfachen der Archivgröße auf der Platte gilt ein Archiv als verdächtige "Zip-Bombe". */
private const val MAX_COMPRESSION_RATIO = 100L

/**
 * Wächter gegen Zip-Bomben: bricht das Entpacken ab, sobald entweder die absolute entpackte
 * Gesamtgröße oder das Verhältnis zur komprimierten Archivgröße auf der Platte ein sinnvolles Maß
 * übersteigt. Zählt tatsächlich geschriebene Bytes statt sich auf (bei manchen Formaten unsichere
 * oder fälschbare) im Archiv deklarierte Größenangaben zu verlassen.
 */
internal class ExtractionGuard(
    archiveSizeOnDisk: Long,
    private val maxTotalBytes: Long = MAX_TOTAL_UNCOMPRESSED_BYTES,
    maxRatio: Long = MAX_COMPRESSION_RATIO,
) {
    private var totalWritten = 0L
    private val maxRatioBytes = maxOf(archiveSizeOnDisk, 1L) * maxRatio

    fun track(writtenBytes: Long) {
        totalWritten += writtenBytes
        if (totalWritten > maxTotalBytes || totalWritten > maxRatioBytes) {
            throw IOException("Archiv abgebrochen: die entpackte Größe übersteigt das erwartete Maß (möglicher Zip-Bomb-Schutz ausgelöst)")
        }
    }
}

/**
 * Dekodiert ZIP-Eintragsnamen. Ist das UTF-8-Flag gesetzt oder ein Unicode-Extrafeld vorhanden,
 * gilt dessen Name. Sonst ist die Kodierung nicht festgelegt: Windows schreibt CP437, macOS schreibt
 * UTF-8 ohne Flag. Deshalb wird erst strikt als UTF-8 gelesen und nur bei ungültigen Bytes auf CP437
 * zurückgefallen. Die CP437-Tabelle ist eingebaut, weil Android den Zeichensatz nicht zusichert.
 */
internal object ZipEntryNames {
    private const val CP437_HIGH =
        "ÇüéâäàåçêëèïîìÄÅÉæÆôöòûùÿÖÜ¢£¥₧ƒáíóúñÑªº¿⌐¬½¼¡«»░▒▓│┤╡╢╖╕╣║╗╝╜╛┐" +
            "└┴┬├─┼╞╟╚╔╩╦╠═╬╧╨╤╥╙╘╒╓╫╪┘┌█▄▌▐▀αßΓπΣσµτΦΘΩδ∞φε∩≡±≥≤⌠⌡÷≈°∙·√ⁿ²■ "

    fun decode(entry: ZipArchiveEntry): String {
        val raw = entry.rawName
        if (entry.nameSource != ZipArchiveEntry.NameSource.NAME || raw == null) return entry.name
        return decodeRaw(raw)
    }

    fun decodeRaw(raw: ByteArray): String = strictUtf8(raw) ?: cp437(raw)

    private fun strictUtf8(raw: ByteArray): String? = try {
        Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(raw))
            .toString()
    } catch (e: CharacterCodingException) {
        null
    }

    internal fun cp437(raw: ByteArray): String = buildString(raw.size) {
        for (byte in raw) {
            val value = byte.toInt() and 0xff
            append(if (value < 0x80) value.toChar() else CP437_HIGH[value - 0x80])
        }
    }
}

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
            } catch (e: IOException) {
                Result.failure(e)
            } catch (e: IllegalArgumentException) {
                Result.failure(e)
            } catch (e: IllegalStateException) {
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
        val guard = ExtractionGuard(archive.length())
        ZipFile.builder().setFile(archive).setUseUnicodeExtraFields(true).get().use { zip ->
            for (entry in zip.entriesInPhysicalOrder.asSequence()) {
                val name = ZipEntryNames.decode(entry)
                val target = safeTarget(destinationDir, name)
                onEntry(name)
                if (entry.isDirectory) {
                    target.mkdirs()
                } else {
                    if (!zip.canReadEntryData(entry)) {
                        throw IOException("\"$name\" ist verschlüsselt oder nutzt ein nicht unterstütztes Verfahren – passwortgeschützte ZIP-Archive werden nicht unterstützt")
                    }
                    target.parentFile?.mkdirs()
                    zip.getInputStream(entry).use { input ->
                        target.outputStream().use { out -> copyGuarded(input, out, guard) }
                    }
                }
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
        val guard = ExtractionGuard(archive.length())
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
                            guard.track(read.toLong())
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
        // Anders als bei ZIP/7z läuft der eigentliche Entpackvorgang über Junrars fertige
        // extract()-Funktion, die keine Zwischenhaken pro gelesenem Byte bietet. Deshalb wird hier
        // vorab über die im Archiv deklarierten Kopfzeilen (fullUnpackSize je Eintrag) geprüft, ohne
        // die eigentliche Entpacklogik (inkl. ihres bestehenden Zip-Slip-Schutzes) anzufassen.
        val guard = ExtractionGuard(archive.length())
        Archive(archive).use { rar ->
            var header = rar.nextFileHeader()
            while (header != null) {
                if (!header.isDirectory) guard.track(header.fullUnpackSize)
                header = rar.nextFileHeader()
            }
        }
        Junrar.extract(archive, destinationDir)
    }

    /** Kopiert [input] nach [output] und lässt [guard] laufend die tatsächlich geschriebenen Bytes
     * gegenprüfen – bricht bei Verdacht auf eine Zip-Bombe mitten im Kopieren ab. */
    private fun copyGuarded(input: java.io.InputStream, output: java.io.OutputStream, guard: ExtractionGuard) {
        val buffer = ByteArray(64 * 1024)
        var read = input.read(buffer)
        while (read >= 0) {
            output.write(buffer, 0, read)
            guard.track(read.toLong())
            read = input.read(buffer)
        }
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
