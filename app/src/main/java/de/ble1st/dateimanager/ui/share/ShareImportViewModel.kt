package de.ble1st.dateimanager.ui.share

import android.app.Application
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.ble1st.dateimanager.DateimanagerApp
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Eine geteilte Datei, die auf die Bestätigung des Nutzers wartet. */
data class PendingShare(val uri: Uri, val displayName: String)

sealed interface ShareImportUiState {
    /** Namen werden gerade ermittelt. */
    data object Preparing : ShareImportUiState

    /** Wartet auf "Speichern" – nichts wird ohne ausdrückliche Bestätigung geschrieben. */
    data class AwaitingConfirmation(val items: List<PendingShare>, val rejectedCount: Int) : ShareImportUiState

    data object Running : ShareImportUiState

    data class Done(val saved: List<String>, val failed: List<String>, val rejectedCount: Int) : ShareImportUiState
}

/**
 * Welche geteilten URIs der Import überhaupt anfasst. Nur `content://` einer FREMDEN App:
 *  * `file://` wird abgelehnt – damit könnte eine andere App den Dateimanager dazu bringen, dessen
 *    eigene private Dateien (/data/data/…, u. a. das WebDAV-Passwort) zu lesen und nach Download zu
 *    kopieren ("Confused Deputy").
 *  * `content://` mit einer Authority dieser App (der eigene FileProvider) wird aus demselben Grund
 *    abgelehnt – der Dateimanager hat auf seinen eigenen Provider immer Zugriff.
 * Rein über Strings, damit es ohne Android-Laufzeit im Unit-Test prüfbar ist.
 */
internal object ShareUriPolicy {
    fun isAcceptable(scheme: String?, authority: String?, ownAuthorities: Set<String>): Boolean {
        if (!scheme.equals("content", ignoreCase = true)) return false
        if (authority.isNullOrBlank()) return false
        return authority !in ownAuthorities
    }
}

/** Nimmt Dateien entgegen, die eine andere App über "Teilen" an den Dateimanager schickt (ACTION_SEND/
 * ACTION_SEND_MULTIPLE), und legt sie nach Bestätigung im Download-Ordner ab – die Gegenstelle zum
 * bereits vorhandenen "Teilen" aus dem Dateimanager heraus (siehe `BrowserViewModel.shareIntentFor`). */
class ShareImportViewModel(application: Application) : AndroidViewModel(application) {
    private val app get() = getApplication<DateimanagerApp>()
    private val _uiState = MutableStateFlow<ShareImportUiState>(ShareImportUiState.Preparing)
    val uiState: StateFlow<ShareImportUiState> = _uiState.asStateFlow()
    private var prepared = false

    /** Prüft die URIs und ermittelt ihre Anzeigenamen – schreibt noch nichts. Idempotent, damit eine
     * Konfigurationsänderung (Drehen) den Dialog nicht neu aufbaut. */
    fun prepare(uris: List<Uri>) {
        if (prepared) return
        prepared = true
        viewModelScope.launch {
            val own = ownAuthorities()
            val (accepted, rejected) = uris.partition { ShareUriPolicy.isAcceptable(it.scheme, it.authority, own) }
            rejected.forEach { Log.w(TAG, "Geteilte URI abgelehnt (Schema ${it.scheme}, Authority ${it.authority})") }
            val items = withContext(Dispatchers.IO) {
                accepted.map { uri ->
                    val name = runCatching { displayNameFor(uri) }.getOrNull()
                        ?: uri.lastPathSegment?.substringAfterLast('/')
                        ?: FALLBACK_NAME
                    PendingShare(uri, name)
                }
            }
            _uiState.value = if (items.isEmpty()) {
                ShareImportUiState.Done(emptyList(), emptyList(), rejected.size)
            } else {
                ShareImportUiState.AwaitingConfirmation(items, rejected.size)
            }
        }
    }

    fun confirm() {
        val pending = _uiState.value as? ShareImportUiState.AwaitingConfirmation ?: return
        _uiState.value = ShareImportUiState.Running
        viewModelScope.launch {
            val downloadDir = File(Environment.getExternalStorageDirectory(), Environment.DIRECTORY_DOWNLOADS)
            val saved = mutableListOf<String>()
            val failed = mutableListOf<String>()
            withContext(Dispatchers.IO) {
                downloadDir.mkdirs()
                for (item in pending.items) {
                    // uniqueDestination bereinigt den Namen (kein "../", keine Pfadtrenner) – der
                    // Anzeigename kommt von der fremden App und ist nicht vertrauenswürdig.
                    val destination = app.fileRepository.uniqueDestination(downloadDir, item.displayName)
                    try {
                        app.contentResolver.openInputStream(item.uri)?.use { input ->
                            destination.outputStream().use { output -> input.copyTo(output) }
                        } ?: throw java.io.IOException("Kein Zugriff auf die Quelle")
                        saved += destination.name
                        app.mediaStoreNotifier.onChanged(listOf(destination.absolutePath))
                    } catch (e: IOException) {
                        Log.w(TAG, "Import von ${item.displayName} fehlgeschlagen", e)
                        destination.delete()
                        failed += item.displayName
                    } catch (e: SecurityException) {
                        Log.w(TAG, "Kein Zugriff auf die Quelle von ${item.displayName}", e)
                        destination.delete()
                        failed += item.displayName
                    }
                }
            }
            _uiState.value = ShareImportUiState.Done(saved, failed, pending.rejectedCount)
        }
    }

    /** Alle Content-Provider-Authorities dieser App (nicht nur der FileProvider – auch z. B.
     * androidx.startup), damit keiner davon als "fremde Quelle" durchgeht. */
    private fun ownAuthorities(): Set<String> {
        val result = mutableSetOf("${app.packageName}.fileprovider")
        try {
            @Suppress("DEPRECATION")
            val info = app.packageManager.getPackageInfo(app.packageName, PackageManager.GET_PROVIDERS)
            info.providers?.forEach { provider ->
                provider.authority?.split(';')?.mapTo(result) { it.trim() }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Eigene Provider nicht ermittelbar – nur der FileProvider wird ausgeschlossen", e)
        }
        return result
    }

    private fun displayNameFor(uri: Uri): String? =
        app.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
            val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
            if (nameIndex >= 0 && cursor.moveToFirst()) cursor.getString(nameIndex) else null
        }

    private companion object {
        const val TAG = "ShareImport"
        const val FALLBACK_NAME = "geteilte_datei"
    }
}
