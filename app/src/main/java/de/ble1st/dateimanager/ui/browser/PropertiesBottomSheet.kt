package de.ble1st.dateimanager.ui.browser

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import de.ble1st.dateimanager.data.FileEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.security.MessageDigest

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PropertiesBottomSheet(entry: FileEntry, onDismiss: () -> Unit) {
    val coroutineScope = rememberCoroutineScope()
    var hash by remember { mutableStateOf<String?>(null) }
    var isCalculating by remember { mutableStateOf(false) }

    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(modifier = Modifier.padding(16.dp).fillMaxWidth()) {
            Text(text = "Eigenschaften", style = MaterialTheme.typography.titleLarge)
            Spacer(modifier = Modifier.height(16.dp))
            
            Text("Name: ${entry.name}", style = MaterialTheme.typography.bodyLarge)
            Spacer(modifier = Modifier.height(8.dp))
            
            Text("Pfad: ${entry.file.absolutePath}", style = MaterialTheme.typography.bodyMedium)
            Spacer(modifier = Modifier.height(8.dp))

            val perms = buildString {
                if (entry.file.canRead()) append("R") else append("-")
                if (entry.file.canWrite()) append("W") else append("-")
                if (entry.file.canExecute()) append("X") else append("-")
            }
            Text("Berechtigungen: $perms", style = MaterialTheme.typography.bodyMedium)
            Spacer(modifier = Modifier.height(16.dp))

            if (hash != null) {
                Text("SHA-256:", style = MaterialTheme.typography.labelMedium)
                Text(hash!!, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace)
            } else if (isCalculating) {
                Text("Berechne SHA-256...", style = MaterialTheme.typography.bodyMedium)
            } else if (!entry.isDirectory) {
                Button(onClick = {
                    isCalculating = true
                    coroutineScope.launch {
                        val result = withContext(Dispatchers.IO) {
                            try {
                                val md = MessageDigest.getInstance("SHA-256")
                                entry.file.inputStream().use { input ->
                                    val buffer = ByteArray(8192)
                                    var read: Int
                                    while (input.read(buffer).also { read = it } != -1) {
                                        md.update(buffer, 0, read)
                                    }
                                }
                                md.digest().joinToString("") { "%02x".format(it) }
                            } catch (e: Exception) {
                                "Fehler: ${e.message}"
                            }
                        }
                        hash = result
                        isCalculating = false
                    }
                }) {
                    Text("SHA-256 berechnen")
                }
            }
            
            Spacer(modifier = Modifier.height(32.dp))
        }
    }
}
