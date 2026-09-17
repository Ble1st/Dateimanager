package de.ble1st.dateimanager.ui.share

import android.app.Application
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.ble1st.dateimanager.DateimanagerApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

data class ShareImportUiState(
    val running: Boolean = true,
    val saved: List<String> = emptyList(),
    val failed: List<String> = emptyList(),
)

/** Nimmt Dateien entgegen, die eine andere App über "Teilen" an den Dateimanager schickt (ACTION_SEND/
 * ACTION_SEND_MULTIPLE), und legt sie im Download-Ordner ab – die Gegenstelle zum bereits vorhandenen
 * "Teilen" aus dem Dateimanager heraus (siehe `BrowserViewModel.shareIntentFor`). */
class ShareImportViewModel(application: Application) : AndroidViewModel(application) {
    private val app get() = getApplication<DateimanagerApp>()
    private val _uiState = MutableStateFlow(ShareImportUiState())
    val uiState: StateFlow<ShareImportUiState> = _uiState.asStateFlow()

    fun import(uris: List<Uri>) {
        if (uris.isEmpty()) {
            _uiState.value = ShareImportUiState(running = false)
            return
        }
        viewModelScope.launch {
            val downloadDir = File(Environment.getExternalStorageDirectory(), "Download")
            val saved = mutableListOf<String>()
            val failed = mutableListOf<String>()
            withContext(Dispatchers.IO) {
                downloadDir.mkdirs()
                for (uri in uris) {
                    val name = displayNameFor(uri) ?: uri.lastPathSegment?.substringAfterLast('/') ?: "geteilte_datei"
                    val destination = app.fileRepository.uniqueDestination(downloadDir, name)
                    try {
                        app.contentResolver.openInputStream(uri)?.use { input ->
                            destination.outputStream().use { output -> input.copyTo(output) }
                        } ?: throw java.io.IOException("Kein Zugriff auf die Quelle")
                        saved += destination.name
                        app.mediaStoreNotifier.onChanged(listOf(destination.absolutePath))
                    } catch (e: Exception) {
                        destination.delete()
                        failed += name
                    }
                }
            }
            _uiState.value = ShareImportUiState(running = false, saved = saved, failed = failed)
        }
    }

    private fun displayNameFor(uri: Uri): String? {
        if (uri.scheme != "content") return uri.lastPathSegment
        return app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameIndex >= 0 && cursor.moveToFirst()) cursor.getString(nameIndex) else null
        }
    }
}
