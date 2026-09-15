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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.IntentCompat
import de.ble1st.dateimanager.MainActivity
import de.ble1st.dateimanager.ui.theme.DateimanagerTheme

/** Empfängt Dateien, die eine andere App über den "Teilen"-Dialog an den Dateimanager schickt, und
 * legt sie im Download-Ordner ab. Eine eigene, sehr kleine Activity statt das in [MainActivity]
 * mitzuschleppen, weil der Anwendungsfall (kurz bestätigen, fertig) nichts mit der Navigation im
 * Hauptbildschirm zu tun hat. */
class ShareImportActivity : ComponentActivity() {
    private val viewModel: ShareImportViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        viewModel.import(extractUris(intent))
        setContent {
            DateimanagerTheme {
                ShareImportScreen(
                    viewModel = viewModel,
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

@androidx.compose.runtime.Composable
private fun ShareImportScreen(
    viewModel: ShareImportViewModel,
    onOpenFiles: () -> Unit,
    onClose: () -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    Scaffold { padding ->
        Column(
            modifier = Modifier.padding(padding).fillMaxSize().padding(32.dp),
            verticalArrangement = Arrangement.Center,
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            if (state.running) {
                CircularProgressIndicator()
                Text("Wird in Download gespeichert…", modifier = Modifier.padding(top = 16.dp))
            } else if (state.saved.isEmpty() && state.failed.isEmpty()) {
                Text("Keine Datei zum Speichern erhalten.")
                TextButton(onClick = onClose, modifier = Modifier.padding(top = 24.dp)) { Text("Schließen") }
            } else {
                Text(
                    if (state.failed.isEmpty()) "In Download gespeichert" else "Teilweise gespeichert",
                    style = MaterialTheme.typography.titleLarge,
                    modifier = Modifier.padding(bottom = 16.dp),
                )
                state.saved.forEach { name ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                        Icon(Icons.Filled.CheckCircle, contentDescription = null, tint = Color(0xFF2E7D32), modifier = Modifier.size(20.dp))
                        Text(name, modifier = Modifier.padding(start = 8.dp))
                    }
                }
                state.failed.forEach { name ->
                    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                        Icon(Icons.Filled.Error, contentDescription = null, tint = MaterialTheme.colorScheme.error, modifier = Modifier.size(20.dp))
                        Text("$name (fehlgeschlagen)", modifier = Modifier.padding(start = 8.dp))
                    }
                }
                Row(modifier = Modifier.padding(top = 24.dp)) {
                    TextButton(onClick = onOpenFiles) { Text("Dateimanager öffnen") }
                    TextButton(onClick = onClose) { Text("Schließen") }
                }
            }
        }
    }
}
