package de.ble1st.dateimanager.ui.webdav

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.ble1st.dateimanager.DateimanagerApp
import de.ble1st.dateimanager.data.StorageRoot
import de.ble1st.dateimanager.data.StorageRoots
import de.ble1st.dateimanager.data.WebDavSettings
import de.ble1st.dateimanager.webdav.WebDavForegroundService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

data class WebDavUiState(
    val settings: WebDavSettings = WebDavSettings(enabled = false, port = 0, username = "", password = ""),
    val running: Boolean = false,
    /** "Adresse:Port" des laufenden Servers (nur WLAN/Ethernet, siehe NetworkUtils.findLanAddress). */
    val boundAddress: String? = null,
    val error: WebDavForegroundService.StartError? = null,
    val folderPicker: FolderPickerState? = null,
)

/** Zustand des einfachen Ordner-Auswahldialogs für die Freigabe-Umfang-Funktion – bewusst kein
 * Wiederverwenden von [de.ble1st.dateimanager.ui.browser.BrowserViewModel], das trägt Auswahl-
 * /Zwischenablage-/Suchlogik mit sich, die hier nicht gebraucht wird. */
data class FolderPickerState(
    val root: StorageRoot,
    val currentDir: File,
    val subfolders: List<File>,
)

class WebDavViewModel(application: Application) : AndroidViewModel(application) {
    private val app get() = getApplication<DateimanagerApp>()
    private val _uiState = MutableStateFlow(WebDavUiState())
    val uiState: StateFlow<WebDavUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            app.preferencesStore.webDavSettings.collect { settings ->
                _uiState.value = _uiState.value.copy(settings = settings)
            }
        }
        viewModelScope.launch {
            // Der tatsächliche Laufzustand kommt ausschließlich vom Dienst selbst – die
            // gespeicherte "enabled"-Einstellung wird hier bewusst NICHT zum automatischen
            // (Wieder-)Starten benutzt, die Freigabe soll nur per Schalter in der App an-/ausgehen.
            WebDavForegroundService.isRunning.collect { running ->
                _uiState.value = _uiState.value.copy(running = running)
            }
        }
        viewModelScope.launch {
            WebDavForegroundService.address.collect { address ->
                _uiState.value = _uiState.value.copy(boundAddress = address)
            }
        }
        viewModelScope.launch {
            WebDavForegroundService.lastError.collect { error ->
                _uiState.value = _uiState.value.copy(error = error)
            }
        }
    }

    fun setRunning(running: Boolean) {
        viewModelScope.launch {
            app.preferencesStore.setEnabled(running)
            if (running) startService(_uiState.value.settings) else stopService()
        }
    }

    fun updateCredentials(port: Int, username: String, password: String) {
        // Leere Zugangsdaten würden vom Server ohnehin abgelehnt (siehe WebDavCredentials.isUsable) –
        // die UI verhindert das Speichern bereits, hier nur die letzte Schranke.
        if (username.isEmpty() || password.isEmpty() || port !in 1..65535) return
        viewModelScope.launch {
            app.preferencesStore.setCredentials(port, username, password)
            if (_uiState.value.running) {
                // Neustart mit den neuen Werten, damit eine Port-/Passwortänderung sofort greift.
                stopService()
                startService(_uiState.value.settings.copy(port = port, username = username, password = password))
            }
        }
    }

    fun addSharedFolder(path: String) {
        viewModelScope.launch {
            val updated = _uiState.value.settings.sharedFolders + path
            app.preferencesStore.setSharedFolders(updated)
            restartIfRunning(updated)
        }
    }

    fun removeSharedFolder(path: String) {
        viewModelScope.launch {
            val updated = _uiState.value.settings.sharedFolders - path
            app.preferencesStore.setSharedFolders(updated)
            restartIfRunning(updated)
        }
    }

    private fun restartIfRunning(sharedFolders: Set<String>) {
        if (!_uiState.value.running) return
        stopService()
        startService(_uiState.value.settings.copy(sharedFolders = sharedFolders))
    }

    fun openFolderPicker() {
        val root = StorageRoots.list(getApplication()).firstOrNull() ?: return
        pickerNavigateTo(root, root.root)
    }

    fun pickerNavigateInto(dir: File) {
        val root = _uiState.value.folderPicker?.root ?: return
        pickerNavigateTo(root, dir)
    }

    /** true = konnte nach oben navigieren, false = war schon an der Volume-Wurzel. */
    fun pickerNavigateUp(): Boolean {
        val picker = _uiState.value.folderPicker ?: return false
        if (picker.currentDir.absolutePath == picker.root.root.absolutePath) return false
        val parent = picker.currentDir.parentFile ?: return false
        pickerNavigateTo(picker.root, parent)
        return true
    }

    private fun pickerNavigateTo(root: StorageRoot, dir: File) {
        val subfolders = dir.listFiles { f -> f.isDirectory && !f.name.startsWith(".") }
            ?.sortedBy { it.name.lowercase() } ?: emptyList()
        _uiState.value = _uiState.value.copy(folderPicker = FolderPickerState(root, dir, subfolders))
    }

    fun pickerConfirmCurrentFolder() {
        val picker = _uiState.value.folderPicker ?: return
        addSharedFolder(picker.currentDir.absolutePath)
        closeFolderPicker()
    }

    fun closeFolderPicker() {
        _uiState.value = _uiState.value.copy(folderPicker = null)
    }

    private fun startService(settings: WebDavSettings) {
        val context = getApplication<Application>()
        context.startService(
            WebDavForegroundService.startIntent(context, settings.port, settings.username, settings.password, settings.sharedFolders),
        )
        // "running" meldet der Dienst selbst (isRunning) – er kann den Start z. B. mangels WLAN ablehnen.
    }

    private fun stopService() {
        val context = getApplication<Application>()
        context.startService(WebDavForegroundService.stopIntent(context))
        _uiState.value = _uiState.value.copy(running = false)
    }
}
