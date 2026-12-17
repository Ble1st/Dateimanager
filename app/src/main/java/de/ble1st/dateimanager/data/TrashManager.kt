package de.ble1st.dateimanager.data

import java.io.IOException
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.UUID

/** Ein in den Papierkorb verschobener Eintrag. [trashFile] ist der tatsächliche Ort auf der Platte
 * (umbenannt auf [id], damit zwei Löschungen mit demselben Namen sich nie in die Quere kommen),
 * [originalPath] der Ort, an den [TrashManager.restore] zurückschreibt. [originalUnknown] ist true
 * für Einträge, die ohne Indexdaten aus den Dateien im Papierkorb rekonstruiert wurden. */
data class TrashEntry(
    val id: String,
    val originalPath: String,
    val originalName: String,
    val isDirectory: Boolean,
    val sizeBytes: Long,
    val deletedAtMillis: Long,
    val trashFile: File,
    val originalUnknown: Boolean = false,
)

/**
 * Eigener, app-interner Papierkorb – Android bietet für beliebige Dateien außerhalb von MediaStore
 * keinen systemweiten Papierkorb. Jede [StorageRoot] bekommt einen eigenen versteckten
 * Papierkorb-Ordner, damit "Löschen" ein reines Umbenennen auf demselben Volume ist (schnell,
 * kein Kopieren) statt eines riskanten Verschiebens über Volume-Grenzen.
 *
 * Browser-Vorgänge laufen parallel in Coroutines, der WebDAV-Server ruft aus eigenen Threads auf –
 * deshalb schützt eine gewöhnliche JVM-Sperre (keine Coroutine-Mutex, die WebDAV-Threads nicht
 * nutzen könnten) jeden Lese-Ändern-Schreiben-Zyklus des Index.
 */
class TrashManager {
    private val lock = Any()
    private val trashDirCache = HashMap<String, File>()
    private var recoveryNotice: String? = null

    /** Meldung, falls ein beschädigter Index gesichert und neu aufgebaut wurde; nur einmal abrufbar. */
    fun consumeRecoveryNotice(): String? = synchronized(lock) {
        recoveryNotice.also { recoveryNotice = null }
    }

    /** Verschiebt [source] in den Papierkorb von [root]. [source] muss unterhalb von [root.root] liegen. */
    fun moveToTrash(root: StorageRoot, source: File): Result<TrashEntry> {
        val sizeBytes = if (source.isDirectory) FileSizeCalculator.sizeOf(source) else source.length()
        return synchronized(lock) {
            try {
                val trashDir = trashDirFor(root)
                val id = UUID.randomUUID().toString()
                val entry = TrashEntry(
                    id = id,
                    originalPath = source.absolutePath,
                    originalName = source.name,
                    isDirectory = source.isDirectory,
                    sizeBytes = sizeBytes,
                    deletedAtMillis = System.currentTimeMillis(),
                    trashFile = File(trashDir, id),
                )
                // Erst der Index-Eintrag, dann das Umbenennen: stirbt der Prozess dazwischen, bleibt
                // höchstens ein Eintrag ohne Datei, den list() aussortiert – nie eine Datei ohne Eintrag.
                val index = loadIndex(trashDir)
                writeIndex(trashDir, index + entry.toJson())
                if (!source.renameTo(entry.trashFile)) {
                    writeIndex(trashDir, index)
                    return@synchronized Result.failure(IllegalStateException("Konnte ${source.name} nicht in den Papierkorb verschieben"))
                }
                Result.success(entry)
            } catch (e: IOException) {
                Result.failure(e)
            } catch (e: IllegalStateException) {
                Result.failure(e)
            } catch (e: SecurityException) {
                Result.failure(e)
            }
        }
    }

    fun list(root: StorageRoot): List<TrashEntry> = synchronized(lock) {
        val trashDir = trashDirFor(root)
        val index = loadIndex(trashDir)
        val kept = index.filter { File(trashDir, it.getString("id")).exists() }.toMutableList()
        val known = kept.mapTo(HashSet()) { it.getString("id") }
        val orphans = trashDir.listFiles().orEmpty().filter { it.name !in known && isTrashItemName(it.name) }
        kept += orphans.map { orphanJson(root, it) }
        if (kept.size != index.size || orphans.isNotEmpty()) writeIndex(trashDir, kept)
        kept.map { it.toTrashEntry(trashDir) }.sortedByDescending { it.deletedAtMillis }
    }

    fun listAll(roots: List<StorageRoot>): List<Pair<StorageRoot, TrashEntry>> =
        roots.flatMap { root -> list(root).map { root to it } }

    /** Verschiebt [entry] zurück an [TrashEntry.originalPath]. Existiert dort inzwischen etwas
     * anderes, wird NICHT überschrieben, sondern mit einem Zusatz im Namen wiederhergestellt –
     * lieber ein doppelter Name als stiller Datenverlust. */
    fun restore(root: StorageRoot, entry: TrashEntry): Result<File> = synchronized(lock) {
        var target = File(entry.originalPath)
        target.parentFile?.mkdirs()
        if (target.exists()) {
            target = uniqueSibling(target, suffix = " (wiederhergestellt)")
        }
        if (!entry.trashFile.renameTo(target)) {
            return@synchronized Result.failure(IllegalStateException("Konnte ${entry.originalName} nicht wiederherstellen"))
        }
        removeFromIndex(root, setOf(entry.id))
        Result.success(target)
    }

    fun deleteForever(root: StorageRoot, entry: TrashEntry): Result<Unit> = synchronized(lock) {
        if (entry.trashFile.exists() && !entry.trashFile.deleteRecursively()) {
            return@synchronized Result.failure(IllegalStateException("Konnte ${entry.originalName} nicht endgültig löschen"))
        }
        removeFromIndex(root, setOf(entry.id))
        Result.success(Unit)
    }

    /** Entfernt nur Einträge aus dem Index, deren Datei tatsächlich gelöscht wurde – was sich nicht
     * löschen ließ, bleibt sichtbar im Papierkorb statt als unsichtbarer Rest liegen zu bleiben. */
    fun emptyTrash(root: StorageRoot): Result<Unit> = synchronized(lock) {
        val deleted = HashSet<String>()
        var failed = 0
        for (entry in list(root)) {
            if (entry.trashFile.deleteRecursively()) deleted += entry.id else failed++
        }
        removeFromIndex(root, deleted)
        if (failed == 0) Result.success(Unit)
        else Result.failure(IllegalStateException("$failed Einträge konnten nicht gelöscht werden"))
    }

    /** Ob [file] innerhalb eines beliebigen Papierkorb-Ordners liegt (Browser blendet diese
     * Ordner aus, siehe [FileRepository.listDirectory]). */
    fun isTrashDirectory(file: File): Boolean = file.name == TRASH_DIR_NAME && file.isDirectory

    /** Ob [file] selbst ein Papierkorb-Ordner ist oder darin liegt – der WebDAV-Server verweigert
     * solche Pfade, sonst ließe sich der Papierkorb von außen direkt auslesen oder leeren. */
    fun isInsideTrash(file: File): Boolean =
        generateSequence(file) { it.parentFile }.any { it.name == TRASH_DIR_NAME }

    private fun trashDirFor(root: StorageRoot): File =
        trashDirCache.getOrPut(root.root.absolutePath) { File(root.root, TRASH_DIR_NAME) }.apply { mkdirs() }

    private fun indexFile(trashDir: File) = File(trashDir, INDEX_FILE_NAME)

    /** Ein unlesbarer Index wird nicht als leer behandelt: Er wird zur Sicherung umbenannt, und
     * list() nimmt die dann nicht mehr referenzierten Dateien als Einträge mit unbekanntem
     * Originalort wieder auf. */
    private fun loadIndex(trashDir: File): List<JSONObject> {
        val file = indexFile(trashDir)
        if (!file.exists()) return emptyList()
        return try {
            val array = JSONArray(file.readText())
            List(array.length()) { array.getJSONObject(it) }
        } catch (e: Exception) {
            val backup = File(trashDir, "$INDEX_FILE_NAME.defekt-${System.currentTimeMillis()}")
            file.renameTo(backup)
            recoveryNotice = "Der Papierkorb-Index war beschädigt und wurde neu aufgebaut. " +
                "Bei einigen Einträgen ist der ursprüngliche Ort unbekannt."
            emptyList()
        }
    }

    private fun writeIndex(trashDir: File, entries: List<JSONObject>) {
        val target = indexFile(trashDir)
        val temp = File(trashDir, "$INDEX_FILE_NAME.tmp")
        FileOutputStream(temp).use { out ->
            out.write(JSONArray(entries).toString().toByteArray(Charsets.UTF_8))
            out.fd.sync()
        }
        try {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: AtomicMoveNotSupportedException) {
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun removeFromIndex(root: StorageRoot, ids: Set<String>) {
        if (ids.isEmpty()) return
        val trashDir = trashDirFor(root)
        writeIndex(trashDir, loadIndex(trashDir).filter { it.optString("id") !in ids })
    }

    companion object {
        internal const val TRASH_DIR_NAME = ".dateimanager_papierkorb"
        private const val INDEX_FILE_NAME = ".trash_index.json"
        private const val RECOVERED_DIR_NAME = "Aus dem Papierkorb wiederhergestellt"

        private fun isTrashItemName(name: String): Boolean =
            try {
                UUID.fromString(name).toString() == name
            } catch (e: IllegalArgumentException) {
                false
            }

        private fun orphanJson(root: StorageRoot, file: File): JSONObject = TrashEntry(
            id = file.name,
            originalPath = File(File(root.root, RECOVERED_DIR_NAME), file.name).absolutePath,
            originalName = file.name,
            isDirectory = file.isDirectory,
            sizeBytes = FileSizeCalculator.sizeOf(file),
            deletedAtMillis = file.lastModified(),
            trashFile = file,
            originalUnknown = true,
        ).toJson()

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
            put("originalUnknown", originalUnknown)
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
                originalUnknown = optBoolean("originalUnknown", false),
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
