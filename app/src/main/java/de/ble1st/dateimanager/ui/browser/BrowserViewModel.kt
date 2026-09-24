package de.ble1st.dateimanager.ui.browser

import android.Manifest
import android.app.Application
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.ble1st.dateimanager.DateimanagerApp
import de.ble1st.dateimanager.R
import de.ble1st.dateimanager.data.ArchiveType
import de.ble1st.dateimanager.data.ConflictResolution
import de.ble1st.dateimanager.data.FileEntry
import de.ble1st.dateimanager.data.FileRepository
import de.ble1st.dateimanager.data.FileSizeCalculator
import de.ble1st.dateimanager.data.StorageRoot
import de.ble1st.dateimanager.data.StorageRoots
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class ClipboardState(val files: List<File>, val cut: Boolean)

sealed class OperationStatus {
    data class Running(val label: String, val currentName: String) : OperationStatus()
}

data class SearchState(
    val active: Boolean = false,
    val query: String = "",
    val running: Boolean = false,
    val results: List<FileEntry> = emptyList(),
)

/** Ein Namenskonflikt beim Einfügen, der gerade im Dialog entschieden wird. */
data class ConflictPrompt(val name: String, val isDirectory: Boolean, val remaining: Int)

data class BrowserUiState(
    val hasFullAccess: Boolean = false,
    val roots: List<StorageRoot> = emptyList(),
    val currentRoot: StorageRoot? = null,
    val currentDir: File? = null,
    val entries: List<FileEntry> = emptyList(),
    /** Der aktuelle Ordner ließ sich nicht lesen – die Liste ist dann nicht wirklich leer. */
    val dirUnreadable: Boolean = false,
    /** Android/data bzw. Android/obb, auf die Android Dateimanagern den Zugriff verwehrt. */
    val dirProtectedAppData: Boolean = false,
    val conflict: ConflictPrompt? = null,
    val folderSizes: Map<String, Long> = emptyMap(),
    val selection: Set<File> = emptySet(),
    val clipboard: ClipboardState? = null,
    val isLoading: Boolean = false,
    val operation: OperationStatus? = null,
    val search: SearchState = SearchState(),
    val message: String? = null,
    val sortBy: de.ble1st.dateimanager.data.SortBy = de.ble1st.dateimanager.data.SortBy.NAME,
    val sortOrder: de.ble1st.dateimanager.data.SortOrder = de.ble1st.dateimanager.data.SortOrder.ASCENDING,
    val viewMode: de.ble1st.dateimanager.data.ViewMode = de.ble1st.dateimanager.data.ViewMode.LIST,
    val showPropertiesFor: FileEntry? = null,
) {
    /** Pfadstücke zwischen Volume-Wurzel und aktuellem Ordner, für die Breadcrumb-Leiste. */
    val breadcrumbs: List<File>
        get() {
            val root = currentRoot?.root ?: return emptyList()
            val dir = currentDir ?: return emptyList()
            val chain = ArrayList<File>()
            var cursor: File? = dir
            while (cursor != null && cursor.absolutePath.length >= root.absolutePath.length) {
                chain.add(0, cursor)
                if (cursor.absolutePath == root.absolutePath) break
                cursor = cursor.parentFile
            }
            return chain
        }

    val sortedEntries: List<FileEntry>
        get() {
            val comparator = when (sortBy) {
                de.ble1st.dateimanager.data.SortBy.NAME -> compareBy<FileEntry, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
                de.ble1st.dateimanager.data.SortBy.SIZE -> compareBy<FileEntry> { it.sizeBytes }
                de.ble1st.dateimanager.data.SortBy.DATE -> compareBy<FileEntry> { it.lastModifiedMillis }
            }
            val sorted = if (sortOrder == de.ble1st.dateimanager.data.SortOrder.ASCENDING) {
                entries.sortedWith(comparator)
            } else {
                entries.sortedWith(comparator.reversed())
            }
            return sorted.sortedByDescending { it.isDirectory }
        }
}

class BrowserViewModel(application: Application) : AndroidViewModel(application) {
    private val app get() = getApplication<DateimanagerApp>()

    private val _uiState = MutableStateFlow(BrowserUiState())
    val uiState: StateFlow<BrowserUiState> = _uiState.asStateFlow()

    private val folderSizeCache = mutableMapOf<String, Long>()
    private var searchJob: Job? = null
    
    init {
        viewModelScope.launch {
            app.preferencesStore.sortBy.collect { sortBy ->
                _uiState.value = _uiState.value.copy(sortBy = sortBy)
            }
        }
        viewModelScope.launch {
            app.preferencesStore.sortOrder.collect { sortOrder ->
                _uiState.value = _uiState.value.copy(sortOrder = sortOrder)
            }
        }
        viewModelScope.launch {
            app.preferencesStore.viewMode.collect { viewMode ->
                _uiState.value = _uiState.value.copy(viewMode = viewMode)
            }
        }
    }

    private class PendingPaste(
        val clipboard: ClipboardState,
        val destination: File,
        val conflicts: List<File>,
        val decisions: MutableMap<File, ConflictResolution> = LinkedHashMap(),
    )

    private var pendingPaste: PendingPaste? = null

    fun onPermissionChecked() {
        val granted = hasFullAccess()
        _uiState.value = _uiState.value.copy(hasFullAccess = granted)
        if (granted && _uiState.value.currentDir == null) {
            val roots = StorageRoots.list(getApplication())
            val first = roots.firstOrNull()
            _uiState.value = _uiState.value.copy(roots = roots)
            if (first != null) navigateTo(first, first.root)
        }
    }

    /** Unter Android 11 gibt es "Alle Dateien verwalten" noch nicht; dort gelten die klassischen
     * Speicherrechte, die zur Laufzeit angefragt werden müssen. */
    val usesRuntimeStoragePermission: Boolean
        get() = android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.R

    fun hasFullAccess(): Boolean =
        if (usesRuntimeStoragePermission) {
            LEGACY_STORAGE_PERMISSIONS.all {
                ContextCompat.checkSelfPermission(getApplication(), it) == PackageManager.PERMISSION_GRANTED
            }
        } else {
            Environment.isExternalStorageManager()
        }

    fun permissionRequestIntent(): Intent {
        val uri = Uri.parse("package:${getApplication<Application>().packageName}")
        return if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.R) {
            Intent(android.provider.Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, uri)
        } else {
            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS, uri)
        }
    }

    fun navigateTo(root: StorageRoot, dir: File) {
        _uiState.value = _uiState.value.copy(currentRoot = root, currentDir = dir, selection = emptySet())
        loadEntries(root, dir)
    }

    private fun loadEntries(root: StorageRoot, dir: File) {
        val listing = app.fileRepository.listDirectory(dir)
        val entries = listing.orEmpty()
        val protectedAppData = FileRepository.isProtectedAppDataDir(root.root, dir)
        _uiState.value = _uiState.value.copy(
            entries = entries,
            dirUnreadable = listing == null || (protectedAppData && entries.isEmpty()),
            dirProtectedAppData = protectedAppData,
        )
        computeFolderSizes(entries)
    }

    fun navigateInto(entry: FileEntry) {
        val root = _uiState.value.currentRoot ?: return
        if (entry.isDirectory) navigateTo(root, entry.file)
    }

    /** true = konnte nach oben navigieren, false = war schon an der Volume-Wurzel. */
    fun navigateUp(): Boolean {
        val state = _uiState.value
        val root = state.currentRoot ?: return false
        val dir = state.currentDir ?: return false
        if (dir.absolutePath == root.root.absolutePath) return false
        val parent = dir.parentFile ?: return false
        navigateTo(root, parent)
        return true
    }

    fun switchRoot(root: StorageRoot) {
        navigateTo(root, root.root)
    }

    fun refresh() {
        val state = _uiState.value
        val root = state.currentRoot ?: return
        val dir = state.currentDir ?: return
        loadEntries(root, dir)
    }

    /** Berechnet die Ordnergrößen der aktuellen Ansicht im Hintergrund nach und nach, statt das
     * Listing selbst darauf warten zu lassen – eine rekursive Größenermittlung kann bei großen
     * Ordnern spürbar dauern, die Namen/Anzahl sollen aber sofort sichtbar sein. */
    private fun computeFolderSizes(entries: List<FileEntry>) {
        val missing = entries.filter { it.isDirectory && it.file.absolutePath !in folderSizeCache }
        if (missing.isEmpty()) return
        viewModelScope.launch {
            for (entry in missing) {
                val size = withContext(Dispatchers.IO) { FileSizeCalculator.sizeOf(entry.file) }
                folderSizeCache[entry.file.absolutePath] = size
                _uiState.value = _uiState.value.copy(folderSizes = folderSizeCache.toMap())
            }
        }
    }

    fun toggleSelection(entry: FileEntry) {
        val current = _uiState.value.selection
        val updated = if (current.contains(entry.file)) current - entry.file else current + entry.file
        _uiState.value = _uiState.value.copy(selection = updated)
    }

    fun clearSelection() {
        _uiState.value = _uiState.value.copy(selection = emptySet())
    }

    fun consumeMessage() {
        _uiState.value = _uiState.value.copy(message = null)
    }

    fun setSortBy(sortBy: de.ble1st.dateimanager.data.SortBy) {
        viewModelScope.launch { app.preferencesStore.setSortBy(sortBy) }
    }

    fun setSortOrder(sortOrder: de.ble1st.dateimanager.data.SortOrder) {
        viewModelScope.launch { app.preferencesStore.setSortOrder(sortOrder) }
    }

    fun setViewMode(viewMode: de.ble1st.dateimanager.data.ViewMode) {
        viewModelScope.launch { app.preferencesStore.setViewMode(viewMode) }
    }

    fun showProperties(entry: FileEntry) {
        _uiState.value = _uiState.value.copy(showPropertiesFor = entry)
    }

    fun hideProperties() {
        _uiState.value = _uiState.value.copy(showPropertiesFor = null)
    }

    fun openSearch() {
        _uiState.value = _uiState.value.copy(search = SearchState(active = true))
    }

    fun closeSearch() {
        searchJob?.cancel()
        _uiState.value = _uiState.value.copy(search = SearchState(active = false))
    }

    /** Sucht mit kurzer Verzögerung (Tippen soll nicht bei jedem Zeichen einen vollen
     * Verzeichnisbaum-Durchlauf auslösen) rekursiv unterhalb des aktuellen Volumes. */
    fun updateSearchQuery(query: String) {
        searchJob?.cancel()
        val root = _uiState.value.currentRoot?.root
        _uiState.value = _uiState.value.copy(search = _uiState.value.search.copy(query = query, results = emptyList()))
        if (query.isBlank() || root == null) return
        _uiState.value = _uiState.value.copy(search = _uiState.value.search.copy(running = true))
        searchJob = viewModelScope.launch {
            delay(300)
            val results = withContext(Dispatchers.Default) { app.fileRepository.search(root, query) }
            _uiState.value = _uiState.value.copy(search = _uiState.value.search.copy(running = false, results = results))
        }
    }

    /** Verlässt die Suche und springt in den Ordner des Treffers (bzw. hinein, falls es selbst
     * einer ist) – das eigentliche Öffnen einer Datei entscheidet weiter die aufrufende
     * Compose-Seite genau wie bei einem normalen Listeneintrag. */
    fun revealSearchResult(entry: FileEntry) {
        val root = _uiState.value.currentRoot ?: return
        val dir = if (entry.isDirectory) entry.file else entry.file.parentFile ?: return
        navigateTo(root, dir)
        closeSearch()
    }

    fun createFolder(name: String) = runFileOp(str(R.string.op_creating_folder)) {
        val dir = _uiState.value.currentDir ?: return@runFileOp
        app.fileRepository.createDirectory(dir, name)
            .onFailure { setMessage(it.message ?: str(R.string.error_generic)) }
        refresh()
    }

    fun createFile(name: String) = runFileOp(str(R.string.op_creating_file)) {
        val dir = _uiState.value.currentDir ?: return@runFileOp
        app.fileRepository.createFile(dir, name)
            .onFailure { setMessage(it.message ?: str(R.string.error_generic)) }
        refresh()
    }

    fun rename(entry: FileEntry, newName: String) = runFileOp(str(R.string.op_renaming)) {
        app.fileRepository.rename(entry.file, newName)
            .onFailure { setMessage(it.message ?: str(R.string.error_generic)) }
        refresh()
    }

    fun deleteSelectionToTrash() {
        val state = _uiState.value
        val selected = state.selection.toList()
        if (selected.isEmpty()) return
        runBackgroundFileOp(str(R.string.op_trashing)) {
            app.fileRepository.deleteToTrash(selected, state.roots)
                .onFailure { setMessage(it.message ?: str(R.string.error_generic)) }
            _uiState.value = _uiState.value.copy(selection = emptySet())
            refresh()
        }
    }

    fun copySelectionToClipboard() {
        val selected = _uiState.value.selection.toList()
        if (selected.isEmpty()) return
        _uiState.value = _uiState.value.copy(clipboard = ClipboardState(selected, cut = false), selection = emptySet())
    }

    fun cutSelectionToClipboard() {
        val selected = _uiState.value.selection.toList()
        if (selected.isEmpty()) return
        _uiState.value = _uiState.value.copy(clipboard = ClipboardState(selected, cut = true), selection = emptySet())
    }

    fun pasteClipboard() {
        val state = _uiState.value
        val clipboard = state.clipboard ?: return
        val destination = state.currentDir ?: return
        // Kopien in denselben Ordner werden ohne Nachfrage als " (Kopie)" angelegt, Verschieben an
        // denselben Ort ist ein No-op – nur echte Konflikte mit fremden Dateien landen im Dialog.
        val conflicts = clipboard.files.filter { source ->
            File(destination, source.name).exists() && source.parentFile?.canonicalFile != destination.canonicalFile
        }
        val pending = PendingPaste(clipboard, destination, conflicts)
        if (conflicts.isEmpty()) runPaste(pending) else {
            pendingPaste = pending
            showNextConflict(pending)
        }
    }

    /** [applyToAll] übernimmt die Entscheidung für diesen und alle noch offenen Konflikte. */
    fun resolveConflict(resolution: ConflictResolution, applyToAll: Boolean) {
        val pending = pendingPaste ?: return
        val open = pending.conflicts.drop(pending.decisions.size)
        val decided = if (applyToAll) open else open.take(1)
        decided.forEach { pending.decisions[it] = resolution }
        if (pending.decisions.size >= pending.conflicts.size) {
            pendingPaste = null
            _uiState.value = _uiState.value.copy(conflict = null)
            runPaste(pending)
        } else {
            showNextConflict(pending)
        }
    }

    fun cancelPaste() {
        pendingPaste = null
        _uiState.value = _uiState.value.copy(conflict = null)
    }

    private fun showNextConflict(pending: PendingPaste) {
        val next = pending.conflicts[pending.decisions.size]
        _uiState.value = _uiState.value.copy(
            conflict = ConflictPrompt(
                name = next.name,
                isDirectory = File(pending.destination, next.name).isDirectory,
                remaining = pending.conflicts.size - pending.decisions.size,
            ),
        )
    }

    private fun runPaste(pending: PendingPaste) {
        val clipboard = pending.clipboard
        val decisions = pending.decisions.toMap()
        val resolver = { source: File -> decisions[source] ?: ConflictResolution.KEEP_BOTH }
        runBackgroundFileOp(str(if (clipboard.cut) R.string.op_moving else R.string.op_copying)) {
            val result = if (clipboard.cut) {
                app.fileRepository.move(clipboard.files, pending.destination, resolver) { reportProgress(str(R.string.op_moving), it) }
            } else {
                app.fileRepository.copy(clipboard.files, pending.destination, resolver) { reportProgress(str(R.string.op_copying), it) }
            }
            result.onFailure { setMessage(it.message ?: str(R.string.error_generic)) }
            // Nach einem fehlgeschlagenen Verschieben liegen die Quellen noch da – die Zwischenablage
            // bleibt dann erhalten, damit der Nutzer es erneut versuchen kann.
            if (clipboard.cut && result.isSuccess) _uiState.value = _uiState.value.copy(clipboard = null)
            refresh()
        }
    }

    fun extractArchive(entry: FileEntry) {
        val destination = _uiState.value.currentDir ?: return
        val targetDir = File(destination, entry.file.nameWithoutExtension)
        runBackgroundFileOp(str(R.string.op_extracting)) {
            app.archiveManager.extract(entry.file, targetDir) { name -> reportName(str(R.string.op_extracting), name) }
                .onFailure { setMessage(it.message ?: str(R.string.error_extract_failed)) }
            app.mediaStoreNotifier.onChanged(app.mediaStoreNotifier.snapshot(listOf(targetDir)))
            refresh()
        }
    }

    fun compressSelection(archiveName: String, type: ArchiveType) {
        val state = _uiState.value
        val selected = state.selection.toList()
        val destination = state.currentDir ?: return
        if (selected.isEmpty()) return
        val extension = when (type) {
            ArchiveType.ZIP -> "zip"
            ArchiveType.SEVEN_ZIP -> "7z"
            ArchiveType.RAR -> "rar"
        }
        val target = File(destination, if (archiveName.endsWith(".$extension")) archiveName else "$archiveName.$extension")
        runBackgroundFileOp(str(R.string.op_compressing)) {
            app.archiveManager.compress(selected, target, type) { name -> reportName(str(R.string.op_compressing), name) }
                .onSuccess { app.mediaStoreNotifier.onChanged(listOf(target.absolutePath)) }
                .onFailure { setMessage(it.message ?: str(R.string.error_compress_failed)) }
            _uiState.value = _uiState.value.copy(selection = emptySet())
            refresh()
        }
    }

    /** Teilen immer über den System-Auswahldialog: ohne Chooser springt Android bei einer als
     * Standard gemerkten App direkt dorthin, und der Nutzer sieht nicht, wohin die Dateien gehen. */
    fun shareIntentFor(entries: List<FileEntry>): Intent {
        val context = getApplication<Application>()
        val uris = ArrayList<Uri>()
        for (entry in entries) {
            uris.add(FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", entry.file))
        }
        val send = Intent().apply {
            action = if (uris.size > 1) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND
            type = if (entries.size == 1) de.ble1st.dateimanager.webdav.MimeTypes.guess(entries.first().name) else "*/*"
            if (uris.size > 1) putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris) else putExtra(Intent.EXTRA_STREAM, uris.first())
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(send, str(R.string.share_chooser_title))
    }

    fun openIntentFor(entry: FileEntry): Intent {
        val context = getApplication<Application>()
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", entry.file)
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, de.ble1st.dateimanager.webdav.MimeTypes.guess(entry.name))
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    /** Startet [intent] und meldet per Snackbar statt Absturz, wenn keine App den Dateityp öffnen
     * kann ([ActivityNotFoundException]) oder die Datei außerhalb der FileProvider-Pfade liegt. */
    fun launch(context: android.content.Context, intent: () -> Intent) {
        val built = try {
            intent()
        } catch (e: IllegalArgumentException) {
            android.util.Log.w(TAG, "Datei nicht über den FileProvider erreichbar", e)
            setMessage(str(R.string.error_not_shareable))
            return
        }
        try {
            context.startActivity(built)
        } catch (e: android.content.ActivityNotFoundException) {
            android.util.Log.w(TAG, "Keine App für ${built.action} ${built.type}", e)
            setMessage(str(R.string.error_no_app))
        }
    }

    private fun str(id: Int): String = getApplication<Application>().getString(id)

    private fun reportProgress(label: String, progress: de.ble1st.dateimanager.data.FileOpProgress) {
        if (progress is de.ble1st.dateimanager.data.FileOpProgress.Running) {
            reportName(label, progress.currentName)
        }
    }

    private fun reportName(label: String, name: String) {
        _uiState.value = _uiState.value.copy(operation = OperationStatus.Running(label, name))
        de.ble1st.dateimanager.data.FileOperationService.updateProgress(getApplication(), label, name)
    }

    private fun setMessage(message: String) {
        _uiState.value = _uiState.value.copy(message = message)
    }

    private fun runFileOp(label: String, block: suspend () -> Unit) {
        _uiState.value = _uiState.value.copy(operation = OperationStatus.Running(label, ""))
        viewModelScope.launch {
            block()
            _uiState.value = _uiState.value.copy(operation = null)
        }
    }

    /** Wie [runFileOp], hängt die eigentliche Arbeit aber an [DateimanagerApp.applicationScope]
     * statt an viewModelScope und umrahmt sie mit einem kurzlebigen Vordergrunddienst
     * ([de.ble1st.dateimanager.data.FileOperationService]) – für potenziell lang laufende
     * Operationen (Kopieren/Verschieben/Packen/Entpacken), die nicht abbrechen sollen, nur weil der
     * Nutzer währenddessen die App in den Hintergrund schickt und die Activity zerstört wird. */
    private fun runBackgroundFileOp(label: String, block: suspend () -> Unit) {
        _uiState.value = _uiState.value.copy(operation = OperationStatus.Running(label, ""))
        val context = getApplication<Application>()
        de.ble1st.dateimanager.data.FileOperationService.start(context, label)
        app.applicationScope.launch {
            try {
                block()
            } finally {
                _uiState.value = _uiState.value.copy(operation = null)
                de.ble1st.dateimanager.data.FileOperationService.stop(context)
            }
        }
    }

    companion object {
        private const val TAG = "BrowserViewModel"
        val LEGACY_STORAGE_PERMISSIONS = arrayOf(
            Manifest.permission.READ_EXTERNAL_STORAGE,
            Manifest.permission.WRITE_EXTERNAL_STORAGE,
        )
    }
}
