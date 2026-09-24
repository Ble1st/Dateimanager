package de.ble1st.dateimanager.ui.share

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.ble1st.dateimanager.MainActivity
import de.ble1st.dateimanager.R
import de.ble1st.dateimanager.ui.common.applySecureWindow
import de.ble1st.dateimanager.ui.theme.DateimanagerTheme

/** Empfängt Dateien, die eine andere App über den "Teilen"-Dialog an den Dateimanager schickt, und
 * legt sie nach Bestätigung im Download-Ordner ab. Eine eigene, sehr kleine Activity statt das in
 * [MainActivity] mitzuschleppen, weil der Anwendungsfall (kurz bestätigen, fertig) nichts mit der
 * Navigation im Hauptbildschirm zu tun hat.
 *
 * Die Activity ist exportiert – jede App kann sie starten. Deshalb wird erst gespeichert, wenn der
 * Nutzer ausdrücklich bestätigt, und nur Inhalte fremder Apps (siehe [ShareUriPolicy]). */
class ShareImportActivity : ComponentActivity() {
    private val viewModel: ShareImportViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySecureWindow()
        enableEdgeToEdge()
        viewModel.prepare(extractUris(intent))
        setContent {
            DateimanagerTheme {
                val state by viewModel.uiState.collectAsStateWithLifecycle()
                ShareImportContent(
                    state = state,
                    onConfirm = viewModel::confirm,
                    onOpenFiles = {
                        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        finish()
                    },
                    onClose = { finish() },
                )
            }
        }
    }

    private fun extractUris(intent: Intent?): List<Uri> = when (intent?.action) {
        Intent.ACTION_SEND ->
            IntentCompat.getParcelableExtra(intent, Intent.EXTRA_STREAM, Uri::class.java)?.let { listOf(it) } ?: emptyList()
        Intent.ACTION_SEND_MULTIPLE ->
            IntentCompat.getParcelableArrayListExtra(intent, Intent.EXTRA_STREAM, Uri::class.java) ?: emptyList()
        else -> emptyList()
    }
}

@Composable
private fun ShareImportContent(
    state: ShareImportUiState,
    onConfirm: () -> Unit,
    onOpenFiles: () -> Unit,
    onClose: () -> Unit,
) {
    Scaffold { padding ->
        Column(
            modifier = Modifier
                .padding(padding)
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(modifier = Modifier.widthIn(max = 560.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                when (state) {
                    ShareImportUiState.Preparing, ShareImportUiState.Running -> {
                        CircularProgressIndicator()
                        Text(
                            stringResource(if (state == ShareImportUiState.Running) R.string.share_saving else R.string.share_preparing),
                            modifier = Modifier.padding(top = 16.dp),
                        )
                    }
                    is ShareImportUiState.AwaitingConfirmation -> {
                        Text(
                            pluralStringResource(R.plurals.share_confirm_title, state.items.size, state.items.size),
                            style = MaterialTheme.typography.titleLarge,
                            modifier = Modifier.padding(bottom = 16.dp),
                        )
                        state.items.forEach { item ->
                            StatusRow(icon = Icons.Filled.Description, iconDescription = null, text = item.displayName)
                        }
                        RejectedHint(state.rejectedCount)
                        Row(modifier = Modifier.padding(top = 24.dp)) {
                            TextButton(onClick = onClose) { Text(stringResource(R.string.action_cancel)) }
                            Button(onClick = onConfirm, modifier = Modifier.padding(start = 8.dp)) {
                                Text(stringResource(R.string.share_confirm_save))
                            }
                        }
                    }
                    is ShareImportUiState.Done -> {
                        if (state.saved.isEmpty() && state.failed.isEmpty()) {
                            Text(stringResource(R.string.share_nothing_received))
                            RejectedHint(state.rejectedCount)
                            TextButton(onClick = onClose, modifier = Modifier.padding(top = 24.dp)) {
                                Text(stringResource(R.string.action_close))
                            }
                        } else {
                            Text(
                                stringResource(if (state.failed.isEmpty()) R.string.share_saved else R.string.share_partially_saved),
                                style = MaterialTheme.typography.titleLarge,
                                modifier = Modifier.padding(bottom = 16.dp),
                            )
                            state.saved.forEach { name ->
                                StatusRow(
                                    icon = Icons.Filled.CheckCircle,
                                    iconDescription = stringResource(R.string.share_status_saved),
                                    text = name,
                                    tintSuccess = true,
                                )
                            }
                            state.failed.forEach { name ->
                                StatusRow(
                                    icon = Icons.Filled.Error,
                                    iconDescription = stringResource(R.string.share_status_failed),
                                    text = stringResource(R.string.share_failed_item, name),
                                    tintError = true,
                                )
                            }
                            RejectedHint(state.rejectedCount)
                            Row(modifier = Modifier.padding(top = 24.dp)) {
                                TextButton(onClick = onOpenFiles) { Text(stringResource(R.string.share_open_app)) }
                                TextButton(onClick = onClose) { Text(stringResource(R.string.action_close)) }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RejectedHint(rejectedCount: Int) {
    if (rejectedCount <= 0) return
    Text(
        pluralStringResource(R.plurals.share_rejected, rejectedCount, rejectedCount),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.error,
        modifier = Modifier.padding(top = 12.dp),
    )
}

@Composable
private fun StatusRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    iconDescription: String?,
    text: String,
    tintSuccess: Boolean = false,
    tintError: Boolean = false,
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
        Icon(
            icon,
            // Status nicht nur über Farbe: der Screenreader sagt "Gespeichert"/"Fehlgeschlagen".
            contentDescription = iconDescription,
            tint = when {
                tintError -> MaterialTheme.colorScheme.error
                tintSuccess -> MaterialTheme.colorScheme.primary
                else -> MaterialTheme.colorScheme.onSurfaceVariant
            },
            modifier = Modifier.size(20.dp),
        )
        Text(text, modifier = Modifier.padding(start = 8.dp))
    }
}

@Preview(showBackground = true)
@Composable
private fun ShareImportConfirmPreview() {
    DateimanagerTheme {
        ShareImportContent(
            state = ShareImportUiState.AwaitingConfirmation(
                items = listOf(PendingShare(Uri.EMPTY, "Urlaub.jpg"), PendingShare(Uri.EMPTY, "Rechnung.pdf")),
                rejectedCount = 1,
            ),
            onConfirm = {}, onOpenFiles = {}, onClose = {},
        )
    }
}

@Preview(showBackground = true)
@Composable
private fun ShareImportDonePreview() {
    DateimanagerTheme {
        ShareImportContent(
            state = ShareImportUiState.Done(saved = listOf("Urlaub.jpg"), failed = listOf("kaputt.zip"), rejectedCount = 0),
            onConfirm = {}, onOpenFiles = {}, onClose = {},
        )
    }
}
