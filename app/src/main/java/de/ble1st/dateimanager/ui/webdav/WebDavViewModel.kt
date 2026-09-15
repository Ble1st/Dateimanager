package de.ble1st.dateimanager.ui.webdav

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.ble1st.dateimanager.DateimanagerApp
import de.ble1st.dateimanager.data.WebDavSettings
import de.ble1st.dateimanager.webdav.NetworkUtils
import de.ble1st.dateimanager.webdav.WebDavForegroundService
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class WebDavUiState(
    val settings: WebDavSettings = WebDavSettings(enabled = false, port = 0, username = "", password = ""),
    val running: Boolean = false,
    val localAddress: String? = null,
)

class WebDavViewModel(application: Application) : AndroidViewModel(application) {
    private val app get() = getApplication<DateimanagerApp>()
    private val _uiState = MutableStateFlow(WebDavUiState())
    val uiState: StateFlow<WebDavUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            app.preferencesStore.webDavSettings.collect { settings ->
                _uiState.value = _uiState.value.copy(settings = settings)
                if (settings.enabled && !_uiState.value.running) startService(settings)
            }
        }
        _uiState.value = _uiState.value.copy(localAddress = NetworkUtils.findLocalIpAddress())
    }

    fun setRunning(running: Boolean) {
        viewModelScope.launch {
            // Nur die Einstellung schreiben – der collect()-Block oben startet den Dienst dann
            // selbst anhand des neuen Flow-Werts. Würde hier zusätzlich direkt gestartet, laufen
            // zwei parallele startService()-Aufrufe gegen denselben Port (EADDRINUSE beim Bind).
            app.preferencesStore.setEnabled(running)
            if (!running) stopService()
        }
    }

    fun updateCredentials(port: Int, username: String, password: String) {
        viewModelScope.launch {
            app.preferencesStore.setCredentials(port, username, password)
            if (_uiState.value.running) {
                // Neustart mit den neuen Werten, damit eine Port-/Passwortänderung sofort greift.
                stopService()
                startService(_uiState.value.settings.copy(port = port, username = username, password = password))
            }
        }
    }

    private fun startService(settings: WebDavSettings) {
        val context = getApplication<Application>()
        context.startService(WebDavForegroundService.startIntent(context, settings.port, settings.username, settings.password))
        _uiState.value = _uiState.value.copy(running = true)
    }

    private fun stopService() {
        val context = getApplication<Application>()
        context.startService(WebDavForegroundService.stopIntent(context))
        _uiState.value = _uiState.value.copy(running = false)
    }
}
