package de.ble1st.dateimanager.ui.webdav

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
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
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebDavScreen(viewModel: WebDavViewModel, onBack: () -> Unit) {
    val state by viewModel.uiState.collectAsState()
    var editing by remember { mutableStateOf(false) }
    var port by remember(state.settings.port) { mutableStateOf(state.settings.port.toString()) }
    var username by remember(state.settings.username) { mutableStateOf(state.settings.username) }
    var password by remember(state.settings.password) { mutableStateOf(state.settings.password) }

    Scaffold(
        topBar = {
            LargeTopAppBar(
                title = { Text("Freigabe im Netzwerk") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.Filled.ArrowBack, contentDescription = "Zurück") } },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
        ) {
            Text(
                "Gibt den gesamten Speicher per WebDAV im lokalen Netzwerk frei – erreichbar von jedem WebDAV-fähigen Programm (z. B. dem Dateimanager unter Windows/macOS/Linux).",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            Card(modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                    ) {
                        Text(if (state.running) "Server läuft" else "Server gestoppt", style = MaterialTheme.typography.titleMedium)
                        Switch(checked = state.running, onCheckedChange = { viewModel.setRunning(it) })
                    }
                    if (state.running) {
                        val address = state.localAddress
                        Text(
                            if (address != null) "webdav://$address:${state.settings.port}/" else "Keine Netzwerkadresse gefunden",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(top = 8.dp),
                        )
                        Text(
                            "Benutzername: ${state.settings.username}",
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.padding(top = 4.dp),
                        )
                    }
                }
            }

            Text("Zugangsdaten", style = MaterialTheme.typography.titleMedium)
            Text(
                "Nur unverschlüsseltes HTTP – ausschließlich im eigenen, vertrauenswürdigen Netzwerk verwenden, niemals ins Internet weiterleiten.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(vertical = 8.dp),
            )

            OutlinedTextField(
                value = port,
                onValueChange = { port = it.filter(Char::isDigit) },
                label = { Text("Port") },
                singleLine = true,
                enabled = editing,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            )
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text("Benutzername") },
                singleLine = true,
                enabled = editing,
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
            )
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("Passwort") },
                singleLine = true,
                enabled = editing,
                visualTransformation = if (editing) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth(),
            )

            Row(modifier = Modifier.padding(top = 12.dp)) {
                if (editing) {
                    TextButton(onClick = {
                        editing = false
                        viewModel.updateCredentials(port.toIntOrNull() ?: state.settings.port, username, password)
                    }) { Text("Speichern") }
                    TextButton(onClick = {
                        editing = false
                        port = state.settings.port.toString(); username = state.settings.username; password = state.settings.password
                    }) { Text("Abbrechen") }
                } else {
                    TextButton(onClick = { editing = true }) { Text("Bearbeiten") }
                }
            }

            Text("Freigabe-Umfang", style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 24.dp))
            Text(
                if (state.settings.sharedFolders.isEmpty()) {
                    "Kein Ordner ausgewählt – der komplette Speicher wird freigegeben."
                } else {
                    "Nur die folgenden Ordner sind von außen erreichbar, nicht der restliche Speicher."
                },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(top = 4.dp, bottom = 8.dp),
            )
            state.settings.sharedFolders.sorted().forEach { path ->
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 2.dp),
                    horizontalArrangement = androidx.compose.foundation.layout.Arrangement.SpaceBetween,
                ) {
                    Text(path, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(end = 8.dp))
                    IconButton(onClick = { viewModel.removeSharedFolder(path) }) {
                        Icon(Icons.Filled.Close, contentDescription = "Entfernen")
                    }
                }
            }
            TextButton(onClick = { viewModel.openFolderPicker() }) { Text("Ordner hinzufügen") }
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
                    TextButton(onClick = { onNavigateUp() }) { Text(".. (nach oben)") }
                }
                LazyColumn(modifier = Modifier.height(300.dp)) {
                    items(picker.subfolders) { folder ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onNavigateInto(folder) }
                                .padding(vertical = 8.dp),
                            verticalAlignment = androidx.compose.ui.Alignment.CenterVertically
                        ) {
                            androidx.compose.foundation.layout.Box(
                                modifier = Modifier
                                    .padding(end = 12.dp)
                                    .background(MaterialTheme.colorScheme.surfaceVariant, androidx.compose.foundation.shape.CircleShape)
                                    .padding(8.dp)
                            ) {
                                Icon(Icons.Filled.Folder, contentDescription = null, modifier = Modifier.size(20.dp))
                            }
                            Text(folder.name, style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text("Diesen Ordner freigeben") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Abbrechen") } },
    )
}
