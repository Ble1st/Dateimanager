package de.ble1st.dateimanager.data

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

sealed class FileOpProgress {
    data class Running(val currentName: String, val done: Int, val total: Int) : FileOpProgress()
    data class Failed(val name: String, val message: String) : FileOpProgress()
    object Done : FileOpProgress()
}

/** Was mit einem Element passiert, dessen Name im Zielordner schon vergeben ist. */
enum class ConflictResolution { SKIP, REPLACE, KEEP_BOTH }

/**
 * Kapselt sämtliche Schreiboperationen auf dem Dateisystem. Bewusst ohne Storage-Access-Framework
 * (SAF) – mit [android.Manifest.permission.MANAGE_EXTERNAL_STORAGE] arbeitet die App direkt über
 * [java.io.File], genau wie Material Files/X-plore, statt über URI-Baumzugriffe pro Ordner.
 */
class FileRepository(
    private val trashManager: TrashManager,
    private val changeNotifier: FileChangeNotifier = FileChangeNotifier.NONE,
    private val usableSpace: (File) -> Long = { it.usableSpace },
    private val renameFile: (File, File) -> Boolean = File::renameTo,
) {

    /** null = der Ordner ist nicht lesbar (fehlende Berechtigung, Android/data ab Android 11 …). */
    fun listDirectory(dir: File): List<FileEntry>? {
        val children = dir.listFiles() ?: return null
        return children
            .filterNot { trashManager.isTrashDirectory(it) }
            .map { FileEntry.from(it) }
            .sortedWith(compareByDescending<FileEntry> { it.isDirectory }.thenBy { it.name.lowercase() })
    }

    /** Rekursive Namenssuche unterhalb von [root] – bewusst ohne Index/Datenbank, da eine
     * vollständige Traversierung des lokalen Dateisystems für ein Handy-Volume schnell genug ist.
     * [limit] verhindert, dass eine sehr große Trefferzahl (z. B. Suche nach "a") den Speicher füllt. */
    fun search(root: File, query: String, limit: Int = 500): List<FileEntry> {
        val needle = query.lowercase()
        val results = mutableListOf<FileEntry>()
        fun walk(dir: File) {
            if (results.size >= limit) return
            val children = dir.listFiles() ?: return
            for (child in children) {
                if (results.size >= limit) return
                if (trashManager.isTrashDirectory(child)) continue
                if (child.name.lowercase().contains(needle)) results += FileEntry.from(child)
                if (child.isDirectory) walk(child)
            }
        }
        walk(root)
        return results
    }

    fun rootFor(file: File, roots: List<StorageRoot>): StorageRoot? {
        val path = file.absolutePath
        return roots.filter { path.startsWith(it.root.absolutePath) }
            .maxByOrNull { it.root.absolutePath.length }
    }

    suspend fun createDirectory(parent: File, name: String): Result<File> = withContext(Dispatchers.IO) {
        try {
            val target = validatedChild(parent, name)
            if (target.exists()) throw IllegalStateException("\"${target.name}\" existiert bereits")
            if (!target.mkdir()) throw IllegalStateException("Ordner konnte nicht erstellt werden")
            Result.success(target)
        } catch (e: IllegalStateException) {
            Result.failure(e)
        } catch (e: IllegalArgumentException) {
            Result.failure(e)
        } catch (e: SecurityException) {
            Result.failure(e)
        }
    }

    suspend fun createFile(parent: File, name: String): Result<File> = withContext(Dispatchers.IO) {
        try {
            val target = validatedChild(parent, name)
            if (target.exists()) throw IllegalStateException("\"${target.name}\" existiert bereits")
            if (!target.createNewFile()) throw IllegalStateException("Datei konnte nicht erstellt werden")
            Result.success(target)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun rename(target: File, newName: String): Result<File> = withContext(Dispatchers.IO) {
        try {
            val parent = target.parentFile ?: throw IllegalStateException("Umbenennen fehlgeschlagen")
            val destination = validatedChild(parent, newName)
            if (destination.name == target.name) return@withContext Result.success(target)
            val oldPaths = changeNotifier.snapshot(listOf(target))
            // Auf Dateisystemen ohne Unterscheidung von Groß-/Kleinschreibung (SD-Karte, interner
            // Speicher ab Android 11) meldet exists() "foto.jpg" als vorhanden, wenn nur "foto.JPG"
            // existiert – dann ist das Ziel die Datei selbst, und es braucht einen Zwischenschritt.
            val caseOnly = destination.name.equals(target.name, ignoreCase = true) &&
                parent.list()?.contains(destination.name) != true
            if (caseOnly) {
                val temp = tempSibling(target)
                if (!target.renameTo(temp)) throw IllegalStateException("Umbenennen fehlgeschlagen")
                if (!temp.renameTo(destination)) {
                    temp.renameTo(target)
                    throw IllegalStateException("Umbenennen fehlgeschlagen")
                }
            } else {
                if (destination.exists()) throw IllegalStateException("\"${destination.name}\" existiert bereits")
                if (!target.renameTo(destination)) throw IllegalStateException("Umbenennen fehlgeschlagen")
            }
            changeNotifier.onChanged(oldPaths + changeNotifier.snapshot(listOf(destination)))
            Result.success(destination)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Kopiert [sources] rekursiv nach [destinationDir]. Bei Namenskonflikten entscheidet
     * [resolveConflict]; Kopien in denselben Ordner bekommen immer " (Kopie)" angehängt. */
    suspend fun copy(
        sources: List<File>,
        destinationDir: File,
        resolveConflict: (File) -> ConflictResolution = { ConflictResolution.KEEP_BOTH },
        onProgress: (FileOpProgress) -> Unit = {},
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val changed = ArrayList<String>()
        val checkActive = { ensureActive() }
        try {
            checkNotIntoItself(sources, destinationDir)
            ensureSpace(destinationDir, sources.sumOf { FileSizeCalculator.sizeOf(it) })
            sources.forEachIndexed { index, source ->
                ensureActive()
                onProgress(FileOpProgress.Running(source.name, index, sources.size))
                val existing = File(destinationDir, source.name)
                val resolution = when {
                    !existing.exists() -> null
                    existing.canonicalFile == source.canonicalFile -> ConflictResolution.KEEP_BOTH
                    else -> resolveConflict(source)
                }
                when (resolution) {
                    ConflictResolution.SKIP -> Unit
                    ConflictResolution.REPLACE -> {
                        changed += changeNotifier.snapshot(listOf(existing))
                        val temp = tempSibling(existing)
                        copyItem(source, temp, checkActive)
                        try {
                            replaceWith(temp, existing)
                        } catch (e: IOException) {
                            temp.deleteRecursively()
                            throw e
                        }
                        changed += changeNotifier.snapshot(listOf(existing))
                    }
                    ConflictResolution.KEEP_BOTH, null -> {
                        val destination = if (resolution == null) existing else uniqueDestination(destinationDir, source.name)
                        copyItem(source, destination, checkActive)
                        changed += changeNotifier.snapshot(listOf(destination))
                    }
                }
            }
            onProgress(FileOpProgress.Done)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onProgress(FileOpProgress.Failed(e.message ?: "Kopieren fehlgeschlagen", e.toString()))
            Result.failure(e)
        } finally {
            changeNotifier.onChanged(changed)
        }
    }

    /** Verschiebt [sources] nach [destinationDir]. Auf demselben Volume ein reines Rename, sonst
     * Kopieren + Löschen der Quelle – die Quelle wird erst entfernt, wenn jede Datei vollständig
     * und in voller Größe am Ziel angekommen ist. */
    suspend fun move(
        sources: List<File>,
        destinationDir: File,
        resolveConflict: (File) -> ConflictResolution = { ConflictResolution.KEEP_BOTH },
        onProgress: (FileOpProgress) -> Unit = {},
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val changed = ArrayList<String>()
        val checkActive = { ensureActive() }
        try {
            checkNotIntoItself(sources, destinationDir)
            sources.forEachIndexed { index, source ->
                ensureActive()
                onProgress(FileOpProgress.Running(source.name, index, sources.size))
                if (source.parentFile?.canonicalFile == destinationDir.canonicalFile) return@forEachIndexed
                val existing = File(destinationDir, source.name)
                val resolution = if (existing.exists()) resolveConflict(source) else null
                if (resolution == ConflictResolution.SKIP) return@forEachIndexed

                val oldPaths = changeNotifier.snapshot(listOf(source))
                val replacedPaths = if (resolution == ConflictResolution.REPLACE) changeNotifier.snapshot(listOf(existing)) else emptyList()
                val finalTarget = if (resolution == ConflictResolution.KEEP_BOTH) uniqueDestination(destinationDir, source.name) else existing
                val staging = if (resolution == ConflictResolution.REPLACE) tempSibling(existing) else finalTarget

                val renamed = renameFile(source, staging)
                if (!renamed) {
                    ensureSpace(destinationDir, FileSizeCalculator.sizeOf(source))
                    copyItem(source, staging, checkActive)
                }
                if (resolution == ConflictResolution.REPLACE) {
                    try {
                        replaceWith(staging, existing)
                    } catch (e: IOException) {
                        if (renamed) staging.renameTo(source) else staging.deleteRecursively()
                        throw e
                    }
                }
                changed += oldPaths
                changed += replacedPaths
                changed += changeNotifier.snapshot(listOf(finalTarget))
                if (!renamed && !source.deleteRecursively()) {
                    throw IOException("\"${source.name}\" wurde vollständig kopiert, die Quelle konnte aber nicht entfernt werden")
                }
            }
            onProgress(FileOpProgress.Done)
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            onProgress(FileOpProgress.Failed(e.message ?: "Verschieben fehlgeschlagen", e.toString()))
            Result.failure(e)
        } finally {
            changeNotifier.onChanged(changed)
        }
    }

    suspend fun deleteToTrash(sources: List<File>, roots: List<StorageRoot>): Result<Unit> = withContext(Dispatchers.IO) {
        val changed = ArrayList<String>()
        try {
            for (source in sources) {
                val root = rootFor(source, roots) ?: throw IllegalStateException("Kein Speicherort für \"${source.name}\" gefunden")
                val oldPaths = changeNotifier.snapshot(listOf(source))
                trashManager.moveToTrash(root, source).getOrThrow()
                changed += oldPaths
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            changeNotifier.onChanged(changed)
        }
    }

    suspend fun deletePermanently(sources: List<File>): Result<Unit> = withContext(Dispatchers.IO) {
        val changed = ArrayList<String>()
        try {
            for (source in sources) {
                changed += changeNotifier.snapshot(listOf(source))
                if (source.exists() && !source.deleteRecursively()) {
                    throw IllegalStateException("\"${source.name}\" konnte nicht gelöscht werden")
                }
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            changeNotifier.onChanged(changed)
        }
    }

    /** Auch von außerhalb genutzt (siehe `ShareImportViewModel`), um für per Teilen-Funktion
     * empfangene Dateien dieselbe Kollisionsvermeidung zu bekommen wie beim Kopieren im Browser.
     * [name] kann aus einer nicht vertrauenswürdigen Quelle stammen (fremder Content-Provider bei
     * "Teilen") – deshalb wird er zunächst auf einen sicheren Basisnamen reduziert und das Ergebnis
     * zusätzlich per canonical-path-Vergleich gegen [destinationDir] abgesichert, bevor irgendetwas
     * geschrieben wird (Path-Traversal-Schutz, z. B. gegen "../../etc/irgendwas" oder ".."). */
    internal fun uniqueDestination(destinationDir: File, name: String): File {
        val safeName = sanitizeFileName(name)
        var candidate = resolveWithin(destinationDir, safeName)
        if (!candidate.exists()) return candidate
        val dotIndex = safeName.lastIndexOf('.')
        val hasExtension = dotIndex > 0
        val base = if (hasExtension) safeName.substring(0, dotIndex) else safeName
        val ext = if (hasExtension) safeName.substring(dotIndex) else ""
        var counter = 1
        while (candidate.exists()) {
            counter++
            val suffix = if (counter == 2) " (Kopie)" else " (Kopie $counter)"
            candidate = resolveWithin(destinationDir, "$base$suffix$ext")
        }
        return candidate
    }

    /** Reduziert einen Dateinamen auf seinen Basisnamen (keine Pfadanteile wie "/" oder "..") und
     * entfernt Steuerzeichen. Bleibt danach nichts Sinnvolles übrig, wird ein Fallback-Name erzeugt,
     * statt eine leere oder rein aus "." bestehende Zeichenkette weiterzureichen. */
    private fun sanitizeFileName(rawName: String): String {
        val baseName = File(rawName).name
        val cleaned = baseName.filter { it.code >= 0x20 && it.code != 0x7f }.trim()
        return if (cleaned.isEmpty() || cleaned == "." || cleaned == "..") {
            "datei_${System.currentTimeMillis()}"
        } else {
            cleaned
        }
    }

    /** Für vom Nutzer eingegebene Namen: statt sie still zu bereinigen, wird ein ungültiger Name
     * mit einer verständlichen Meldung abgelehnt. */
    private fun validatedChild(parent: File, rawName: String): File {
        val name = rawName.trim()
        fileNameError(name)?.let { throw IllegalArgumentException(it) }
        return resolveWithin(parent, name)
    }

    /** Baut ein [File] aus [destinationDir] und [name] und stellt per canonical-path-Vergleich
     * sicher, dass es garantiert innerhalb von [destinationDir] liegt – dieselbe Absicherung wie
     * [ArchiveManager]s "safeTarget" beim Entpacken, hier für Namen aus nicht vertrauenswürdigen
     * Quellen (z. B. "Teilen"-Intents). */
    private fun resolveWithin(destinationDir: File, name: String): File {
        val target = File(destinationDir, name)
        val destCanonical = destinationDir.canonicalFile
        val targetCanonical = target.canonicalFile
        if (targetCanonical != destCanonical && !targetCanonical.path.startsWith(destCanonical.path + File.separator)) {
            throw SecurityException("Ungültiger Zielname: \"$name\"")
        }
        return target
    }

    private fun checkNotIntoItself(sources: List<File>, destinationDir: File) {
        val destination = destinationDir.canonicalFile
        for (source in sources) {
            if (!source.isDirectory) continue
            val src = source.canonicalFile
            if (destination == src || destination.path.startsWith(src.path + File.separator)) {
                throw IllegalArgumentException("\"${source.name}\" kann nicht in sich selbst oder einen eigenen Unterordner abgelegt werden")
            }
        }
    }

    private fun ensureSpace(destinationDir: File, requiredBytes: Long) {
        val free = usableSpace(destinationDir)
        if (requiredBytes > free) {
            throw IOException("Nicht genug Speicherplatz: ${formatBytes(requiredBytes)} benötigt, nur ${formatBytes(free)} frei")
        }
    }

    /** Kopiert [source] (Datei oder Ordnerbaum) nach [destination], das noch nicht existieren darf.
     * Schlägt irgendetwas fehl oder wird abgebrochen, werden alle dabei angelegten Dateien und
     * Ordner wieder entfernt – es bleiben keine halben Kopien zurück. */
    // Throwable wird hier nur gefangen, um die bereits angelegten Ziele wieder zu entfernen, und
    // danach unveraendert weitergereicht – auch Errors duerfen keine halbe Kopie hinterlassen.
    @Suppress("TooGenericExceptionCaught")
    private fun copyItem(source: File, destination: File, checkActive: () -> Unit) {
        if (destination.exists()) throw IOException("\"${destination.name}\" existiert bereits")
        val created = ArrayList<File>()
        try {
            copyTree(source, destination, created, checkActive)
        } catch (e: Throwable) {
            for (file in created.asReversed()) file.delete()
            throw e
        }
    }

    private fun copyTree(source: File, destination: File, created: MutableList<File>, checkActive: () -> Unit) {
        checkActive()
        if (source.isDirectory) {
            val children = source.listFiles() ?: throw IOException("Ordner \"${source.path}\" kann nicht gelesen werden")
            if (!destination.mkdir()) throw IOException("Ordner \"${destination.name}\" konnte nicht angelegt werden")
            created += destination
            for (child in children) copyTree(child, File(destination, child.name), created, checkActive)
            destination.setLastModified(source.lastModified())
        } else {
            created += destination
            val copied = FileInputStream(source).use { input ->
                FileOutputStream(destination).use { output -> copyStream(input, output, checkActive) }
            }
            val expected = source.length()
            if (copied != expected || destination.length() != expected) {
                throw IOException("Kopie von \"${source.name}\" ist unvollständig")
            }
            destination.setLastModified(source.lastModified())
        }
    }

    private fun copyStream(input: InputStream, output: OutputStream, checkActive: () -> Unit): Long {
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            checkActive()
            val read = input.read(buffer)
            if (read < 0) break
            output.write(buffer, 0, read)
            total += read
        }
        return total
    }

    /** Ersetzt [existing] durch das bereits vollständig geschriebene [replacement] im selben Ordner.
     * Das Alte wird erst gelöscht, wenn das Neue fertig daliegt. */
    private fun replaceWith(replacement: File, existing: File) {
        if (!existing.deleteRecursively()) throw IOException("\"${existing.name}\" konnte nicht ersetzt werden")
        if (!replacement.renameTo(existing)) {
            throw IOException("\"${existing.name}\" konnte nicht ersetzt werden, die neue Fassung liegt unter \"${replacement.name}\"")
        }
    }

    private fun tempSibling(file: File): File {
        val parent = file.parentFile ?: throw IOException("Kein übergeordneter Ordner für \"${file.name}\"")
        var candidate: File
        do {
            candidate = File(parent, ".${file.name}.dateimanager-${System.nanoTime()}")
        } while (candidate.exists())
        return candidate
    }

    companion object {
        /** Liefert eine Fehlermeldung für einen ungültigen, vom Nutzer eingegebenen Namen, sonst null. */
        fun fileNameError(name: String): String? = when {
            name.isBlank() -> "Der Name darf nicht leer sein"
            name == "." || name == ".." -> "\"$name\" ist kein gültiger Name"
            '/' in name -> "Der Name darf keinen Schrägstrich enthalten"
            name.any { it.code < 0x20 || it.code == 0x7f } -> "Der Name enthält ungültige Steuerzeichen"
            name.toByteArray(Charsets.UTF_8).size > 255 -> "Der Name ist zu lang"
            else -> null
        }

        /** Android/data und Android/obb sind seit Android 11 für Dateimanager gesperrt – dort zeigt
         * die App einen Hinweis statt einer scheinbar leeren Liste. */
        fun isProtectedAppDataDir(root: File, dir: File): Boolean {
            val relative = dir.absolutePath.removePrefix(root.absolutePath).trim('/')
            return listOf("Android/data", "Android/obb").any {
                relative.equals(it, ignoreCase = true) || relative.startsWith("$it/", ignoreCase = true)
            }
        }

        internal fun formatBytes(bytes: Long): String {
            if (bytes < 1024) return "$bytes B"
            val units = listOf("KB", "MB", "GB", "TB")
            var value = bytes.toDouble()
            var unitIndex = -1
            while (value >= 1024 && unitIndex < units.lastIndex) {
                value /= 1024
                unitIndex++
            }
            return "%.1f %s".format(value, units[unitIndex])
        }
    }
}
