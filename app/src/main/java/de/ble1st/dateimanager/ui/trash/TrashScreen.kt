package de.ble1st.dateimanager.ui.trash

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.background
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Description
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.ble1st.dateimanager.R
import de.ble1st.dateimanager.data.StorageRoot
import de.ble1st.dateimanager.data.TrashEntry
import de.ble1st.dateimanager.ui.common.ConfirmDialog
import java.text.DateFormat
import java.util.Date

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TrashScreen(viewModel: TrashViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val snackbarHostState = remember { SnackbarHostState() }
    var confirmDeleteForever by remember { mutableStateOf<Pair<StorageRoot, TrashEntry>?>(null) }
    var confirmEmptyAll by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { viewModel.refresh() }
    LaunchedEffect(state.message) {
        state.message?.let { snackbarHostState.showSnackbar(it); viewModel.consumeMessage() }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.trash_title)) },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back)) } },
                actions = {
                    if (state.entries.isNotEmpty()) {
                        IconButton(onClick = { confirmEmptyAll = true }) {
                            Icon(Icons.Filled.DeleteSweep, contentDescription = stringResource(R.string.trash_empty_action))
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (state.entries.isEmpty()) {
            Box(modifier = Modifier.padding(padding).fillMaxSize()) {
                Text(
                    stringResource(R.string.trash_is_empty),
                    modifier = Modifier.padding(32.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(modifier = Modifier.padding(padding).fillMaxSize()) {
                items(state.entries, key = { it.second.id }) { (root, entry) ->
                    ListItem(
                        headlineContent = { Text(entry.originalName) },
                        leadingContent = {
                            Box(
                                modifier = Modifier
                                    .background(MaterialTheme.colorScheme.surfaceVariant, androidx.compose.foundation.shape.CircleShape)
                                    .padding(12.dp)
                            ) {
                                Icon(Icons.Filled.Description, contentDescription = null)
                            }
                        },
                        supportingContent = {
                            val deleted = DateFormat.getDateTimeInstance().format(Date(entry.deletedAtMillis))
                            Text(
                                if (entry.originalUnknown) stringResource(R.string.trash_origin_unknown, root.label, deleted)
                                else stringResource(R.string.trash_deleted_at, root.label, deleted),
                            )
                        },
                        trailingContent = {
                            androidx.compose.foundation.layout.Row {
                                IconButton(onClick = { viewModel.restore(root, entry) }) {
                                    Icon(Icons.Filled.RestoreFromTrash, contentDescription = stringResource(R.string.trash_restore, entry.originalName))
                                }
                                IconButton(onClick = { confirmDeleteForever = root to entry }) {
                                    Icon(Icons.Filled.DeleteForever, contentDescription = stringResource(R.string.trash_delete_forever_item, entry.originalName))
                                }
                            }
                        },
                    )
                }
            }
        }
    }

    confirmDeleteForever?.let { (root, entry) ->
        ConfirmDialog(
            title = stringResource(R.string.trash_delete_forever_title),
            message = stringResource(R.string.trash_delete_forever_message, entry.originalName),
            confirmLabel = stringResource(R.string.action_delete),
            onConfirm = { viewModel.deleteForever(root, entry); confirmDeleteForever = null },
            onDismiss = { confirmDeleteForever = null },
        )
    }
    if (confirmEmptyAll) {
        ConfirmDialog(
            title = stringResource(R.string.trash_empty_title),
            message = pluralStringResource(R.plurals.trash_empty_message, state.entries.size, state.entries.size),
            confirmLabel = stringResource(R.string.trash_empty_confirm),
            onConfirm = { viewModel.emptyAll(); confirmEmptyAll = false },
            onDismiss = { confirmEmptyAll = false },
        )
    }
}
