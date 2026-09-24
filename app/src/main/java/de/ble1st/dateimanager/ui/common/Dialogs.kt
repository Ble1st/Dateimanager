package de.ble1st.dateimanager.ui.common

import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import de.ble1st.dateimanager.R
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import de.ble1st.dateimanager.data.ArchiveType
import de.ble1st.dateimanager.data.ConflictResolution

/** Wiederverwendbarer Ein-Feld-Dialog: neuer Ordner, neue Datei, Umbenennen, Archivname – alle
 * vier brauchen nur "ein Textfeld + Bestätigen/Abbrechen", daher ein gemeinsamer Baustein statt
 * vier fast identischer Composables. */
@Composable
fun TextInputDialog(
    title: String,
    label: String,
    initialValue: String = "",
    confirmLabel: String = "",
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var value by remember { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = value,
                onValueChange = { value = it },
                label = { Text(label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(onClick = { if (value.isNotBlank()) onConfirm(value) }, enabled = value.isNotBlank()) {
                Text(confirmLabel)
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun ConfirmDialog(
    title: String,
    message: String,
    confirmLabel: String = "",
    onConfirm: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirmLabel.ifEmpty { stringResource(android.R.string.ok) }) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun CompressDialog(
    defaultName: String,
    onConfirm: (name: String, type: ArchiveType) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember { mutableStateOf(defaultName) }
    var type by remember { mutableStateOf(ArchiveType.ZIP) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dialog_create_archive)) },
        text = {
            Column {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    label = { Text(stringResource(R.string.dialog_name)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                ArchiveType.entries.filter { it.name != "RAR" }.forEach { candidate ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(selected = type == candidate, onClick = { type = candidate }, role = Role.RadioButton)
                            .padding(vertical = 4.dp),
                    ) {
                        // onClick = null: die ganze Zeile ist das Bedienelement, sonst meldet TalkBack zwei.
                        RadioButton(selected = type == candidate, onClick = null, modifier = Modifier.padding(top = 12.dp))
                        Text(
                            text = stringResource(if (candidate == ArchiveType.ZIP) R.string.archive_type_zip else R.string.archive_type_7z),
                            modifier = Modifier.padding(start = 8.dp, top = 12.dp),
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { if (name.isNotBlank()) onConfirm(name, type) }, enabled = name.isNotBlank()) {
                Text(stringResource(R.string.action_create))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.action_cancel)) } },
    )
}

/** Fragt, was mit einem Element passieren soll, dessen Name im Zielordner schon existiert. */
@Composable
fun ConflictDialog(
    name: String,
    isDirectory: Boolean,
    remaining: Int,
    onResolve: (resolution: ConflictResolution, applyToAll: Boolean) -> Unit,
    onCancel: () -> Unit,
) {
    var applyToAll by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onCancel,
        title = { Text(stringResource(R.string.conflict_title, name)) },
        text = {
            Column {
                if (isDirectory) {
                    Text(
                        stringResource(R.string.conflict_folder_hint),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (remaining > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .toggleable(value = applyToAll, onValueChange = { applyToAll = it }, role = Role.Checkbox)
                            .padding(vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = applyToAll, onCheckedChange = null)
                        Text(stringResource(R.string.conflict_apply_all, remaining), modifier = Modifier.padding(start = 8.dp))
                    }
                }
                TextButton(onClick = { onResolve(ConflictResolution.KEEP_BOTH, applyToAll) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.conflict_keep_both))
                }
                TextButton(onClick = { onResolve(ConflictResolution.REPLACE, applyToAll) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.conflict_replace))
                }
                TextButton(onClick = { onResolve(ConflictResolution.SKIP, applyToAll) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.conflict_skip))
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onCancel) { Text(stringResource(R.string.action_cancel)) } },
    )
}

@Composable
fun ProgressDialog(label: String, detail: String) {
    AlertDialog(
        onDismissRequest = {},
        confirmButton = {},
        title = { Text(label) },
        text = {
            Column {
                CircularProgressIndicator(modifier = Modifier.padding(bottom = 12.dp))
                if (detail.isNotBlank()) Text(detail, style = MaterialTheme.typography.bodySmall)
            }
        },
    )
}
