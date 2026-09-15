package de.ble1st.dateimanager.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

sealed class FileOpProgress {
    data class Running(val currentName: String, val done: Int, val total: Int) : FileOpProgress()
    data class Failed(val name: String, val message: String) : FileOpProgress()
    object Done : FileOpProgress()
}

/**
 * Kapselt sämtliche Schreiboperationen auf dem Dateisystem. Bewusst ohne Storage-Access-Framework
 * (SAF) – mit [android.Manifest.permission.MANAGE_EXTERNAL_STORAGE] arbeitet die App direkt über
 * [java.io.File], genau wie Material Files/X-plore, statt über URI-Baumzugriffe pro Ordner.
 */
class FileRepository(private val trashManager: TrashManager) {

    fun listDirectory(dir: File): List<FileEntry> {
        val children = dir.listFiles() ?: return emptyList()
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
        val target = File(parent, name)
        if (target.exists()) return@withContext Result.failure(IllegalStateException("\"$name\" existiert bereits"))
        if (!target.mkdirs()) return@withContext Result.failure(IllegalStateException("Ordner konnte nicht erstellt werden"))
        Result.success(target)
    }

    suspend fun createFile(parent: File, name: String): Result<File> = withContext(Dispatchers.IO) {
        val target = File(parent, name)
        if (target.exists()) return@withContext Result.failure(IllegalStateException("\"$name\" existiert bereits"))
        try {
            if (!target.createNewFile()) return@withContext Result.failure(IllegalStateException("Datei konnte nicht erstellt werden"))
            Result.success(target)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun rename(target: File, newName: String): Result<File> = withContext(Dispatchers.IO) {
        val destination = File(target.parentFile, newName)
        if (destination.exists()) return@withContext Result.failure(IllegalStateException("\"$newName\" existiert bereits"))
        if (!target.renameTo(destination)) return@withContext Result.failure(IllegalStateException("Umbenennen fehlgeschlagen"))
        Result.success(destination)
    }

    /** Kopiert [sources] rekursiv nach [destinationDir]. Namenskollisionen werden automatisch
     * durch " (Kopie)", " (Kopie 2)" usw. aufgelöst statt stillschweigend zu überschreiben. */
    suspend fun copy(
        sources: List<File>,
        destinationDir: File,
        onProgress: (FileOpProgress) -> Unit = {},
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            sources.forEachIndexed { index, source ->
                onProgress(FileOpProgress.Running(source.name, index, sources.size))
                val destination = uniqueDestination(destinationDir, source.name)
                copyRecursive(source, destination)
            }
            onProgress(FileOpProgress.Done)
            Result.success(Unit)
        } catch (e: Exception) {
            onProgress(FileOpProgress.Failed(e.message ?: "Kopieren fehlgeschlagen", e.toString()))
            Result.failure(e)
        }
    }

    /** Verschiebt [sources] nach [destinationDir]. Auf demselben Volume ein reines Rename, sonst
     * Kopieren + Löschen der Quelle. */
    suspend fun move(
        sources: List<File>,
        destinationDir: File,
        onProgress: (FileOpProgress) -> Unit = {},
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            sources.forEachIndexed { index, source ->
                onProgress(FileOpProgress.Running(source.name, index, sources.size))
                val destination = uniqueDestination(destinationDir, source.name)
                if (!source.renameTo(destination)) {
                    copyRecursive(source, destination)
                    if (!source.deleteRecursively()) {
                        throw IllegalStateException("Quelle \"${source.name}\" konnte nach dem Kopieren nicht entfernt werden")
                    }
                }
            }
            onProgress(FileOpProgress.Done)
            Result.success(Unit)
        } catch (e: Exception) {
            onProgress(FileOpProgress.Failed(e.message ?: "Verschieben fehlgeschlagen", e.toString()))
            Result.failure(e)
        }
    }

    suspend fun deleteToTrash(sources: List<File>, roots: List<StorageRoot>): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            for (source in sources) {
                val root = rootFor(source, roots) ?: throw IllegalStateException("Kein Speicherort für \"${source.name}\" gefunden")
                trashManager.moveToTrash(root, source).getOrThrow()
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun deletePermanently(sources: List<File>): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            for (source in sources) {
                if (source.exists() && !source.deleteRecursively()) {
                    throw IllegalStateException("\"${source.name}\" konnte nicht gelöscht werden")
                }
            }
            Result.success(Unit)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /** Auch von außerhalb genutzt (siehe `ShareImportViewModel`), um für per Teilen-Funktion
     * empfangene Dateien dieselbe Kollisionsvermeidung zu bekommen wie beim Kopieren im Browser. */
    internal fun uniqueDestination(destinationDir: File, name: String): File {
        var candidate = File(destinationDir, name)
        if (!candidate.exists()) return candidate
        val dotIndex = name.lastIndexOf('.')
        val hasExtension = dotIndex > 0
        val base = if (hasExtension) name.substring(0, dotIndex) else name
        val ext = if (hasExtension) name.substring(dotIndex) else ""
        var counter = 1
        while (candidate.exists()) {
            counter++
            val suffix = if (counter == 2) " (Kopie)" else " (Kopie $counter)"
            candidate = File(destinationDir, "$base$suffix$ext")
        }
        return candidate
    }

    private fun copyRecursive(source: File, destination: File) {
        if (source.isDirectory) {
            destination.mkdirs()
            source.listFiles()?.forEach { child -> copyRecursive(child, File(destination, child.name)) }
        } else {
            FileInputStream(source).use { input ->
                FileOutputStream(destination).use { output ->
                    input.copyTo(output)
                }
            }
        }
    }
}
