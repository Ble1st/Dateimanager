package de.ble1st.dateimanager.ui.browser

import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.core.app.ActivityCompat
import de.ble1st.dateimanager.ui.common.ConflictDialog
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.FolderOff
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.NoteAdd
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Unarchive
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import de.ble1st.dateimanager.data.FileEntry
import de.ble1st.dateimanager.data.viewerType
import de.ble1st.dateimanager.ui.common.CompressDialog
import de.ble1st.dateimanager.ui.common.ConfirmDialog
import de.ble1st.dateimanager.ui.common.ProgressDialog
import de.ble1st.dateimanager.ui.common.TextInputDialog
import java.text.DateFormat
import java.util.Date

private fun formatSize(bytes: Long): String {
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BrowserScreen(
    viewModel: BrowserViewModel,
    onOpenTrash: () -> Unit,
    onOpenSharing: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenViewer: (FileEntry) -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val context = LocalContext.current
    val snackbarHostState = remember { SnackbarHostState() }

    // Berechtigung nach Rückkehr aus den Systemeinstellungen erneut prüfen.
    val lifecycleOwner = LocalLifecycleOwner.current
    LaunchedEffect(Unit) { viewModel.onPermissionChecked() }
    LaunchedEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) viewModel.onPermissionChecked()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
    }

    LaunchedEffect(state.message) {
        state.message?.let {
            snackbarHostState.showSnackbar(it)
            viewModel.consumeMessage()
        }
    }

    var showNewFolderDialog by remember { mutableStateOf(false) }
    var showNewFileDialog by remember { mutableStateOf(false) }
    var showFabMenu by remember { mutableStateOf(false) }
    var showCompressDialog by remember { mutableStateOf(false) }
    var entryToRename by remember { mutableStateOf<FileEntry?>(null) }
    var entryToDeleteForeverConfirm by remember { mutableStateOf<FileEntry?>(null) }

    BackHandler(enabled = state.search.active) { viewModel.closeSearch() }
    BackHandler(enabled = state.selection.isNotEmpty()) { viewModel.clearSelection() }

    val activity = LocalActivity.current
    var storagePermissionAsked by rememberSaveable { mutableStateOf(false) }
    val storagePermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        viewModel.onPermissionChecked()
    }

    if (!state.hasFullAccess) {
        PermissionRequestScreen(
            runtimePermission = viewModel.usesRuntimeStoragePermission,
            onGrant = {
                if (!viewModel.usesRuntimeStoragePermission) {
                    context.startActivity(viewModel.permissionRequestIntent())
                } else {
                    // Nach einer Ablehnung mit "Nicht mehr fragen" zeigt Android keinen Dialog mehr –
                    // dann bleibt nur der Weg über die App-Einstellungen.
                    val permanentlyDenied = storagePermissionAsked && activity != null &&
                        BrowserViewModel.LEGACY_STORAGE_PERMISSIONS.none {
                            ActivityCompat.shouldShowRequestPermissionRationale(activity, it)
                        }
                    if (permanentlyDenied) {
                        context.startActivity(viewModel.permissionRequestIntent())
                    } else {
                        storagePermissionAsked = true
                        storagePermissionLauncher.launch(BrowserViewModel.LEGACY_STORAGE_PERMISSIONS)
                    }
                }
            },
        )
        return
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (state.selection.isNotEmpty()) {
                SelectionTopBar(
                    count = state.selection.size,
                    onClose = viewModel::clearSelection,
                    onCopy = viewModel::copySelectionToClipboard,
                    onCut = viewModel::cutSelectionToClipboard,
                    onDelete = viewModel::deleteSelectionToTrash,
                    onShare = { context.startActivity(viewModel.shareIntentFor(state.entries.filter { it.file in state.selection })) },
                    onCompress = { showCompressDialog = true },
                )
            } else if (state.search.active) {
                SearchTopBar(
                    query = state.search.query,
                    onQueryChange = viewModel::updateSearchQuery,
                    onClose = viewModel::closeSearch,
                )
            } else {
                BrowserTopBar(
                    title = state.currentRoot?.label ?: "Dateimanager",
                    breadcrumbs = state.breadcrumbs,
                    onCrumbClick = { file -> state.currentRoot?.let { viewModel.navigateTo(it, file) } },
                    onOpenTrash = onOpenTrash,
                    onOpenSharing = onOpenSharing,
                    onOpenSearch = viewModel::openSearch,
                    onOpenSettings = onOpenSettings,
                )
            }
        },
        floatingActionButton = {
            Box {
                ExtendedFloatingActionButton(onClick = { showFabMenu = true }, icon = { Icon(Icons.Filled.Add, null) }, text = { Text("Neu") })
                DropdownMenu(expanded = showFabMenu, onDismissRequest = { showFabMenu = false }) {
                    DropdownMenuItem(
                        text = { Text("Ordner") },
                        leadingIcon = { Icon(Icons.Filled.CreateNewFolder, null) },
                        onClick = { showFabMenu = false; showNewFolderDialog = true },
                    )
                    DropdownMenuItem(
                        text = { Text("Datei") },
                        leadingIcon = { Icon(Icons.Filled.NoteAdd, null) },
                        onClick = { showFabMenu = false; showNewFileDialog = true },
                    )
                    if (state.clipboard != null) {
                        DropdownMenuItem(
                            text = { Text("Einfügen (${state.clipboard!!.files.size})") },
                            leadingIcon = { Icon(Icons.Filled.ContentPaste, null) },
                            onClick = { showFabMenu = false; viewModel.pasteClipboard() },
                        )
                    }
                }
            }
        },
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize()) {
            if (state.search.active) {
                when {
                    state.search.running -> Box(modifier = Modifier.fillMaxSize()) {
                        Text("Suche…", modifier = Modifier.padding(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    state.search.query.isBlank() -> Box(modifier = Modifier.fillMaxSize()) {
                        Text("Dateinamen eingeben.", modifier = Modifier.padding(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    state.search.results.isEmpty() -> Box(modifier = Modifier.fillMaxSize()) {
                        Text("Keine Treffer.", modifier = Modifier.padding(32.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    else -> LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(state.search.results, key = { it.file.absolutePath }) { entry ->
                            val root = state.currentRoot
                            val relativePath = root?.let { entry.file.parentFile?.absolutePath?.removePrefix(it.root.absolutePath)?.trim('/') }
                            FileRow(
                                entry = entry,
                                selected = false,
                                selectionActive = false,
                                subtitleOverride = listOfNotNull(root?.label, relativePath?.takeIf { it.isNotEmpty() }).joinToString(" / "),
                                onClick = {
                                    viewModel.revealSearchResult(entry)
                                    when {
                                        entry.isDirectory -> Unit
                                        entry.viewerType != null -> onOpenViewer(entry)
                                        else -> context.startActivity(viewModel.openIntentFor(entry))
                                    }
                                },
                                onLongClick = {},
                                onRename = {},
                                onShare = { context.startActivity(viewModel.shareIntentFor(listOf(entry))) },
                                onDeleteToTrash = {},
                                onExtract = { viewModel.extractArchive(entry) },
                            )
                        }
                    }
                }
            } else {
                if (state.roots.size > 1) {
                    RootSelectorRow(
                        roots = state.roots,
                        selected = state.currentRoot,
                        onSelect = viewModel::switchRoot,
                    )
                }
                if (state.entries.isEmpty()) {
                    val emptyText = when {
                        state.dirProtectedAppData && state.dirUnreadable ->
                            "Android sperrt diesen Ordner: Auf Android/data und Android/obb dürfen Dateimanager seit Android 11 nicht mehr zugreifen."
                        state.dirUnreadable -> "Dieser Ordner kann nicht gelesen werden – der App fehlt dafür die Berechtigung."
                        else -> "Dieser Ordner ist leer."
                    }
                    Box(modifier = Modifier.fillMaxSize()) {
                        Text(
                            emptyText,
                            modifier = Modifier.padding(32.dp),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    LazyColumn(modifier = Modifier.fillMaxSize()) {
                        items(state.entries, key = { it.file.absolutePath }) { entry ->
                            FileRow(
                                entry = entry,
                                selected = entry.file in state.selection,
                                selectionActive = state.selection.isNotEmpty(),
                                subtitleOverride = if (entry.isDirectory) state.folderSizes[entry.file.absolutePath]?.let { "Ordner · ${formatSize(it)}" } else null,
                                onClick = {
                                    when {
                                        state.selection.isNotEmpty() -> viewModel.toggleSelection(entry)
                                        entry.isDirectory -> viewModel.navigateInto(entry)
                                        entry.viewerType != null -> onOpenViewer(entry)
                                        else -> context.startActivity(viewModel.openIntentFor(entry))
                                    }
                                },
                                onLongClick = { viewModel.toggleSelection(entry) },
                                onRename = { entryToRename = entry },
                                onShare = { context.startActivity(viewModel.shareIntentFor(listOf(entry))) },
                                onDeleteToTrash = { viewModel.toggleSelection(entry); viewModel.deleteSelectionToTrash() },
                                onExtract = { viewModel.extractArchive(entry) },
                            )
                        }
                    }
                }
            }
        }
    }

    if (showNewFolderDialog) {
        TextInputDialog(
            title = "Neuer Ordner",
            label = "Name",
            confirmLabel = "Erstellen",
            onConfirm = { name -> showNewFolderDialog = false; viewModel.createFolder(name) },
            onDismiss = { showNewFolderDialog = false },
        )
    }
    if (showNewFileDialog) {
        TextInputDialog(
            title = "Neue Datei",
            label = "Dateiname",
            confirmLabel = "Erstellen",
            onConfirm = { name -> showNewFileDialog = false; viewModel.createFile(name) },
            onDismiss = { showNewFileDialog = false },
        )
    }
    entryToRename?.let { entry ->
        TextInputDialog(
            title = "Umbenennen",
            label = "Neuer Name",
            initialValue = entry.name,
            confirmLabel = "Speichern",
            onConfirm = { name -> entryToRename = null; viewModel.rename(entry, name) },
            onDismiss = { entryToRename = null },
        )
    }
    if (showCompressDialog) {
        CompressDialog(
            defaultName = "Archiv",
            onConfirm = { name, type -> showCompressDialog = false; viewModel.compressSelection(name, type) },
            onDismiss = { showCompressDialog = false },
        )
    }
    state.conflict?.let { conflict ->
        ConflictDialog(
            name = conflict.name,
            isDirectory = conflict.isDirectory,
            remaining = conflict.remaining,
            onResolve = viewModel::resolveConflict,
            onCancel = viewModel::cancelPaste,
        )
    }
    state.operation?.let { op ->
        if (op is OperationStatus.Running) ProgressDialog(label = op.label, detail = op.currentName)
    }
}

@Composable
private fun PermissionRequestScreen(runtimePermission: Boolean, onGrant: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxSize().padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
    ) {
        Icon(Icons.Filled.FolderOff, contentDescription = null, modifier = Modifier.size(64.dp))
        Text(
            "Voller Dateizugriff nötig",
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(top = 16.dp, bottom = 8.dp),
        )
        Text(
            if (runtimePermission) {
                "Dateimanager braucht Zugriff auf den Speicher, um Ordner außerhalb der eigenen App anzuzeigen und zu bearbeiten."
            } else {
                "Dateimanager braucht die Berechtigung \"Alle Dateien verwalten\", um Ordner außerhalb der eigenen App anzuzeigen und zu bearbeiten."
            },
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        TextButton(onClick = onGrant, modifier = Modifier.padding(top = 24.dp)) {
            Text("Berechtigung erteilen")
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BrowserTopBar(
    title: String,
    breadcrumbs: List<java.io.File>,
    onCrumbClick: (java.io.File) -> Unit,
    onOpenTrash: () -> Unit,
    onOpenSharing: () -> Unit,
    onOpenSearch: () -> Unit,
    onOpenSettings: () -> Unit,
) {
    Column {
        LargeTopAppBar(
            title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            actions = {
                IconButton(onClick = onOpenSearch) { Icon(Icons.Filled.Search, contentDescription = "Suchen") }
                IconButton(onClick = onOpenSharing) { Icon(Icons.Filled.Share, contentDescription = "Netzwerkfreigabe") }
                IconButton(onClick = onOpenTrash) { Icon(Icons.Filled.Delete, contentDescription = "Papierkorb") }
                IconButton(onClick = onOpenSettings) { Icon(Icons.Filled.Settings, contentDescription = "Einstellungen") }
            },
            colors = TopAppBarDefaults.topAppBarColors(),
        )
        if (breadcrumbs.size > 1) {
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp),
            ) {
                breadcrumbs.forEachIndexed { index, file ->
                    TextButton(onClick = { onCrumbClick(file) }) { Text(file.name.ifEmpty { "/" }) }
                    if (index != breadcrumbs.lastIndex) Icon(Icons.Filled.ChevronRight, contentDescription = null)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SearchTopBar(query: String, onQueryChange: (String) -> Unit, onClose: () -> Unit) {
    val focusRequester = remember { FocusRequester() }
    LargeTopAppBar(
        title = {
            TextField(
                value = query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth().focusRequester(focusRequester),
                placeholder = { Text("Dateien suchen…") },
                singleLine = true,
                colors = TextFieldDefaults.colors(
                    focusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                    unfocusedIndicatorColor = androidx.compose.ui.graphics.Color.Transparent,
                ),
            )
        },
        navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Suche schließen") } },
    )
    LaunchedEffect(Unit) { focusRequester.requestFocus() }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SelectionTopBar(
    count: Int,
    onClose: () -> Unit,
    onCopy: () -> Unit,
    onCut: () -> Unit,
    onDelete: () -> Unit,
    onShare: () -> Unit,
    onCompress: () -> Unit,
) {
    LargeTopAppBar(
        title = { Text("$count ausgewählt") },
        navigationIcon = { IconButton(onClick = onClose) { Icon(Icons.Filled.Close, contentDescription = "Auswahl beenden") } },
        actions = {
            IconButton(onClick = onCopy) { Icon(Icons.Filled.ContentCopy, contentDescription = "Kopieren") }
            IconButton(onClick = onCut) { Icon(Icons.Filled.ContentCut, contentDescription = "Ausschneiden") }
            IconButton(onClick = onCompress) { Icon(Icons.Filled.Archive, contentDescription = "Packen") }
            IconButton(onClick = onShare) { Icon(Icons.Filled.Share, contentDescription = "Teilen") }
            IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, contentDescription = "In den Papierkorb") }
        },
    )
}

@Composable
private fun RootSelectorRow(
    roots: List<de.ble1st.dateimanager.data.StorageRoot>,
    selected: de.ble1st.dateimanager.data.StorageRoot?,
    onSelect: (de.ble1st.dateimanager.data.StorageRoot) -> Unit,
) {
    Row(modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(8.dp)) {
        roots.forEach { root ->
            val isSelected = root == selected
            TextButton(onClick = { onSelect(root) }) {
                Text(root.label, color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun FileRow(
    entry: FileEntry,
    selected: Boolean,
    selectionActive: Boolean,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onRename: () -> Unit,
    onShare: () -> Unit,
    onDeleteToTrash: () -> Unit,
    onExtract: () -> Unit,
    subtitleOverride: String? = null,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val subtitle = subtitleOverride
        ?: if (entry.isDirectory) "Ordner" else "${formatSize(entry.sizeBytes)} · ${DateFormat.getDateInstance().format(Date(entry.lastModifiedMillis))}"

    ListItem(
        headlineContent = { Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        supportingContent = { Text(subtitle) },
        leadingContent = {
            Box(
                modifier = Modifier
                    .background(MaterialTheme.colorScheme.surfaceVariant, androidx.compose.foundation.shape.CircleShape)
                    .padding(12.dp)
            ) {
                Icon(
                    if (entry.isDirectory) Icons.Filled.Folder else Icons.Filled.Description,
                    contentDescription = null,
                )
            }
        },
        trailingContent = {
            Box {
                IconButton(onClick = { menuExpanded = true }) { Icon(Icons.Filled.MoreVert, contentDescription = "Mehr") }
                DropdownMenu(expanded = menuExpanded, onDismissRequest = { menuExpanded = false }) {
                    DropdownMenuItem(text = { Text("Umbenennen") }, onClick = { menuExpanded = false; onRename() })
                    DropdownMenuItem(text = { Text("Teilen") }, onClick = { menuExpanded = false; onShare() })
                    if (entry.archiveType != null) {
                        DropdownMenuItem(
                            text = { Text("Entpacken") },
                            leadingIcon = { Icon(Icons.Filled.Unarchive, null) },
                            onClick = { menuExpanded = false; onExtract() },
                        )
                    }
                    DropdownMenuItem(text = { Text("In den Papierkorb") }, onClick = { menuExpanded = false; onDeleteToTrash() })
                }
            }
        },
        modifier = Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick),
        colors = if (selected) {
            androidx.compose.material3.ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
        } else {
            androidx.compose.material3.ListItemDefaults.colors()
        },
    )
}
