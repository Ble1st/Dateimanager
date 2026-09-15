package de.ble1st.dateimanager.data

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

/** Ein in den Papierkorb verschobener Eintrag. [trashFile] ist der tatsächliche Ort auf der Platte
 * (umbenannt auf [id], damit zwei Löschungen mit demselben Namen sich nie in die Quere kommen),
 * [originalPath] der Ort, an den [restore] zurückschreibt. */
data class TrashEntry(
    val id: String,
    val originalPath: String,
    val originalName: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val deletedAtMillis: Long,
    val trashFile: File,
)

/**
 * Eigener, app-interner Papierkorb – Android bietet für beliebige Dateien außerhalb von MediaStore
 * keinen systemweiten Papierkorb. Jede [StorageRoot] bekommt einen eigenen versteckten
 * Papierkorb-Ordner, damit "Löschen" ein reines Umbenennen auf demselben Volume ist (schnell,
 * kein Kopieren) statt eines riskanten Verschiebens über Volume-Grenzen.
 *
 * Nicht threadsicher gegen parallele Aufrufe auf demselben Volume – [FileRepository] serialisiert
 * alle Dateioperationen ohnehin über einen einzelnen Hintergrund-Dispatcher.
 */
class TrashManager {
    private val trashDirCache = HashMap<String, File>()

    private fun trashDirFor(root: StorageRoot): File {
        return trashDirCache.getOrPut(root.root.absolutePath) {
            File(root.root, TRASH_DIR_NAME).apply { mkdirs() }
        }
    }

    private fun indexFile(trashDir: File) = File(trashDir, INDEX_FILE_NAME)

    private fun readIndex(trashDir: File): JSONArray {
        val file = indexFile(trashDir)
        if (!file.exists()) return JSONArray()
        return try {
            JSONArray(file.readText())
        } catch (e: Exception) {
            JSONArray()
        }
    }

    private fun writeIndex(trashDir: File, array: JSONArray) {
        indexFile(trashDir).writeText(array.toString())
    }

    /** Verschiebt [source] in den Papierkorb von [root]. [source] muss unterhalb von [root.root] liegen. */
    fun moveToTrash(root: StorageRoot, source: File): Result<TrashEntry> {
        val trashDir = trashDirFor(root)
        val id = UUID.randomUUID().toString()
        val destination = File(trashDir, id)
        val sizeBytes = if (source.isDirectory) FileSizeCalculator.sizeOf(source) else source.length()

        if (!source.renameTo(destination)) {
            return Result.failure(IllegalStateException("Konnte ${source.name} nicht in den Papierkorb verschieben"))
        }

        val entry = TrashEntry(
            id = id,
            originalPath = source.absolutePath,
            originalName = source.name,
            isDirectory = destination.isDirectory,
            sizeBytes = sizeBytes,
            deletedAtMillis = System.currentTimeMillis(),
            trashFile = destination,
        )

        val array = readIndex(trashDir)
        array.put(entry.toJson())
        writeIndex(trashDir, array)
        return Result.success(entry)
    }

    fun list(root: StorageRoot): List<TrashEntry> {
        val trashDir = trashDirFor(root)
        val array = readIndex(trashDir)
        val entries = ArrayList<TrashEntry>(array.length())
        var changed = false
        val kept = JSONArray()
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            val entry = obj.toTrashEntry(trashDir)
            // Stale Einträge (Datei manuell aus dem Papierkorb-Ordner entfernt) beim nächsten
            // Listing stillschweigend aussortieren, statt sie ewig anzuzeigen.
            if (entry.trashFile.exists()) {
                entries += entry
                kept.put(obj)
            } else {
                changed = true
            }
        }
        if (changed) writeIndex(trashDir, kept)
        return entries.sortedByDescending { it.deletedAtMillis }
    }

    fun listAll(roots: List<StorageRoot>): List<Pair<StorageRoot, TrashEntry>> =
        roots.flatMap { root -> list(root).map { root to it } }

    /** Verschiebt [entry] zurück an [TrashEntry.originalPath]. Existiert dort inzwischen etwas
     * anderes, wird NICHT überschrieben, sondern mit einem Zusatz im Namen wiederhergestellt –
     * lieber ein doppelter Name als stiller Datenverlust. */
    fun restore(root: StorageRoot, entry: TrashEntry): Result<File> {
        var target = File(entry.originalPath)
        target.parentFile?.mkdirs()
        if (target.exists()) {
            target = uniqueSibling(target, suffix = " (wiederhergestellt)")
        }
        if (!entry.trashFile.renameTo(target)) {
            return Result.failure(IllegalStateException("Konnte ${entry.originalName} nicht wiederherstellen"))
        }
        removeFromIndex(root, entry.id)
        return Result.success(target)
    }

    fun deleteForever(root: StorageRoot, entry: TrashEntry): Result<Unit> {
        if (entry.trashFile.exists() && !entry.trashFile.deleteRecursively()) {
            return Result.failure(IllegalStateException("Konnte ${entry.originalName} nicht endgültig löschen"))
        }
        removeFromIndex(root, entry.id)
        return Result.success(Unit)
    }

    fun emptyTrash(root: StorageRoot) {
        val trashDir = trashDirFor(root)
        for (entry in list(root)) {
            entry.trashFile.deleteRecursively()
        }
        writeIndex(trashDir, JSONArray())
    }

    private fun removeFromIndex(root: StorageRoot, id: String) {
        val trashDir = trashDirFor(root)
        val array = readIndex(trashDir)
        val kept = JSONArray()
        for (i in 0 until array.length()) {
            val obj = array.getJSONObject(i)
            if (obj.optString("id") != id) kept.put(obj)
        }
        writeIndex(trashDir, kept)
    }

    /** Ob [file] innerhalb eines beliebigen Papierkorb-Ordners liegt (Browser blendet diese
     * Ordner aus, siehe [FileRepository.listDirectory]). */
    fun isTrashDirectory(file: File): Boolean = file.name == TRASH_DIR_NAME && file.isDirectory

    companion object {
        private const val TRASH_DIR_NAME = ".dateimanager_papierkorb"
        private const val INDEX_FILE_NAME = ".trash_index.json"

        private fun uniqueSibling(target: File, suffix: String): File {
            val base = target.nameWithoutExtension
            val ext = target.extension
            var candidate = File(target.parentFile, if (ext.isEmpty()) "$base$suffix" else "$base$suffix.$ext")
            var counter = 2
            while (candidate.exists()) {
                candidate = File(target.parentFile, if (ext.isEmpty()) "$base$suffix ($counter)" else "$base$suffix ($counter).$ext")
                counter++
            }
            return candidate
        }

        private fun TrashEntry.toJson(): JSONObject = JSONObject().apply {
            put("id", id)
            put("originalPath", originalPath)
            put("originalName", originalName)
            put("isDirectory", isDirectory)
            put("sizeBytes", sizeBytes)
            put("deletedAtMillis", deletedAtMillis)
        }

        private fun JSONObject.toTrashEntry(trashDir: File): TrashEntry {
            val id = getString("id")
            return TrashEntry(
                id = id,
                originalPath = getString("originalPath"),
                originalName = getString("originalName"),
                isDirectory = optBoolean("isDirectory", false),
                sizeBytes = optLong("sizeBytes", 0L),
                deletedAtMillis = optLong("deletedAtMillis", 0L),
                trashFile = File(trashDir, id),
            )
        }
    }
}

internal object FileSizeCalculator {
    fun sizeOf(file: File): Long {
        if (!file.isDirectory) return file.length()
        var total = 0L
        file.listFiles()?.forEach { child -> total += sizeOf(child) }
        return total
    }
}
