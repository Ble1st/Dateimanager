package de.ble1st.dateimanager.ui.webdav

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LargeTopAppBar
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.ble1st.dateimanager.R
import de.ble1st.dateimanager.webdav.WebDavForegroundService

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebDavScreen(viewModel: WebDavViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var editing by remember { mutableStateOf(false) }
    var port by remember(state.settings.port) { mutableStateOf(state.settings.port.toString()) }
    var username by remember(state.settings.username) { mutableStateOf(state.settings.username) }
    var password by remember(state.settings.password) { mutableStateOf(state.settings.password) }

    // Benachrichtigungsrecht erst hier, beim Einschalten der Freigabe, erfragen – vorher ist nicht
    // erkennbar, wofür die App es braucht. Das Ergebnis ist für den Start egal: ohne Recht fehlt
    // nur die Laufzeit-Benachrichtigung, der Server läuft trotzdem.
    val notificationPermissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        viewModel.setRunning(true)
    }
    val startSharing = {
        val needsPermission = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.setRunning(true)
        }
    }

    Scaffold(
        topBar = {
            LargeTopAppBar(
                title = { Text(stringResource(R.string.webdav_title)) },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = stringResource(R.string.action_back))
                    }
                },
            )
        },
    ) { padding ->
        Box(modifier = Modifier.padding(padding), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier
                    .widthIn(max = 720.dp)
                    .padding(16.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                Text(
                    stringResource(R.string.webdav_intro),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                Card(modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        val statusText = stringResource(if (state.running) R.string.webdav_running else R.string.webdav_stopped)
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(statusText, style = MaterialTheme.typography.titleMedium)
                            Switch(
                                checked = state.running,
                                onCheckedChange = { on -> if (on) startSharing() else viewModel.setRunning(false) },
                            )
                        }
                        if (state.running) {
                            val address = state.boundAddress
                            Text(
                                if (address != null) "webdav://$address/" else stringResource(R.string.webdav_no_address),
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                            Text(
                                stringResource(R.string.webdav_username_value, state.settings.username),
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                        state.error?.takeIf { !state.running }?.let { error ->
                            Text(
                                stringResource(error.messageRes()),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                                modifier = Modifier.padding(top = 8.dp),
                            )
                        }
                    }
                }

                Text(stringResource(R.string.webdav_credentials), style = MaterialTheme.typography.titleMedium)
                Text(
                    stringResource(R.string.webdav_cleartext_warning),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(vertical = 8.dp),
                )

                val portValue = port.toIntOrNull()
                val portValid = portValue != null && portValue in 1..65535
                OutlinedTextField(
                    value = port,
                    onValueChange = { port = it.filter(Char::isDigit).take(5) },
                    label = { Text(stringResource(R.string.webdav_port)) },
                    singleLine = true,
                    enabled = editing,
                    isError = editing && !portValid,
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                )
                OutlinedTextField(
                    value = username,
                    onValueChange = { username = it },
                    label = { Text(stringResource(R.string.webdav_username)) },
                    singleLine = true,
                    enabled = editing,
                    isError = editing && username.isEmpty(),
                    modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text(stringResource(R.string.webdav_password)) },
                    singleLine = true,
                    enabled = editing,
                    isError = editing && password.isEmpty(),
                    supportingText = if (editing && (username.isEmpty() || password.isEmpty())) {
                        { Text(stringResource(R.string.webdav_credentials_required)) }
                    } else {
                        null
                    },
                    visualTransformation = if (editing) VisualTransformation.None else PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth(),
                )

                Row(modifier = Modifier.padding(top = 12.dp)) {
                    if (editing) {
                        TextButton(
                            enabled = portValid && username.isNotEmpty() && password.isNotEmpty(),
                            onClick = {
                                editing = false
                                viewModel.updateCredentials(portValue ?: state.settings.port, username, password)
                            },
                        ) { Text(stringResource(R.string.action_save)) }
                        TextButton(onClick = {
                            editing = false
                            port = state.settings.port.toString(); username = state.settings.username; password = state.settings.password
                        }) { Text(stringResource(R.string.action_cancel)) }
                    } else {
                        TextButton(onClick = { editing = true }) { Text(stringResource(R.string.action_edit)) }
                    }
                }

                Text(
                    stringResource(R.string.webdav_scope),
                    style = MaterialTheme.typography.titleMedium,
                    modifier = Modifier.padding(top = 24.dp),
                )
                Text(
                    stringResource(
                        if (state.settings.sharedFolders.isEmpty()) R.string.webdav_scope_everything else R.string.webdav_scope_selected,
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
                )
                state.settings.sharedFolders.sorted().forEach { path ->
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(path, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f).padding(end = 8.dp))
                        IconButton(onClick = { viewModel.removeSharedFolder(path) }) {
                            Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.webdav_remove_folder, path))
                        }
                    }
                }
                TextButton(onClick = { viewModel.openFolderPicker() }) { Text(stringResource(R.string.webdav_add_folder)) }
            }
        }
    }

    state.folderPicker?.let { picker ->
        FolderPickerDialog(
            picker = picker,
            onNavigateInto = viewModel::pickerNavigateInto,
            onNavigateUp = viewModel::pickerNavigateUp,
            onConfirm = viewModel::pickerConfirmCurrentFolder,
            onDismiss = viewModel::closeFolderPicker,
        )
    }
}

private fun WebDavForegroundService.StartError.messageRes(): Int = when (this) {
    WebDavForegroundService.StartError.EMPTY_CREDENTIALS -> R.string.webdav_error_empty_credentials
    WebDavForegroundService.StartError.NO_LAN -> R.string.webdav_error_no_lan
    WebDavForegroundService.StartError.BIND_FAILED -> R.string.webdav_error_bind
    WebDavForegroundService.StartError.NETWORK_LOST -> R.string.webdav_error_network_lost
}

@Composable
private fun FolderPickerDialog(
    picker: FolderPickerState,
    onNavigateInto: (java.io.File) -> Unit,
    onNavigateUp: () -> Boolean,
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(picker.currentDir.name.ifBlank { picker.root.label }) },
        text = {
            Column {
                if (picker.currentDir.absolutePath != picker.root.root.absolutePath) {
                    TextButton(onClick = { onNavigateUp() }) { Text(stringResource(R.string.folder_picker_up)) }
                }
                LazyColumn(modifier = Modifier.height(300.dp)) {
                    items(picker.subfolders, key = { it.absolutePath }) { folder ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(role = Role.Button) { onNavigateInto(folder) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .padding(end = 12.dp)
                                    .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape)
                                    .padding(8.dp),
                            ) {
                                Icon(Icons.Filled.Folder, contentDescription = null, modifier = Modifier.size(20.dp))
                            }
                            Text(folder.name, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(stringResource(R.string.folder_picker_confirm)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}
