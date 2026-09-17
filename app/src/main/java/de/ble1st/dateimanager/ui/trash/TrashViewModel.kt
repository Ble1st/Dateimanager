package de.ble1st.dateimanager.ui.trash

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import de.ble1st.dateimanager.DateimanagerApp
import de.ble1st.dateimanager.data.StorageRoot
import de.ble1st.dateimanager.data.StorageRoots
import de.ble1st.dateimanager.data.TrashEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class TrashUiState(
    val entries: List<Pair<StorageRoot, TrashEntry>> = emptyList(),
    val message: String? = null,
)

class TrashViewModel(application: Application) : AndroidViewModel(application) {
    private val app get() = getApplication<DateimanagerApp>()
    private val _uiState = MutableStateFlow(TrashUiState())
    val uiState: StateFlow<TrashUiState> = _uiState.asStateFlow()

    fun refresh() {
        viewModelScope.launch {
            val roots = StorageRoots.list(getApplication())
            val entries = withContext(Dispatchers.IO) { app.trashManager.listAll(roots) }
            val notice = app.trashManager.consumeRecoveryNotice()
            _uiState.value = _uiState.value.copy(entries = entries, message = notice ?: _uiState.value.message)
        }
    }

    fun restore(root: StorageRoot, entry: TrashEntry) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { app.trashManager.restore(root, entry) }
            result
                .onSuccess { restored ->
                    app.mediaStoreNotifier.onChanged(app.mediaStoreNotifier.snapshot(listOf(restored)))
                }
                .onFailure { _uiState.value = _uiState.value.copy(message = it.message) }
            refresh()
        }
    }

    fun deleteForever(root: StorageRoot, entry: TrashEntry) {
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) { app.trashManager.deleteForever(root, entry) }
            result.onFailure { _uiState.value = _uiState.value.copy(message = it.message) }
            refresh()
        }
    }

    fun emptyAll() {
        viewModelScope.launch {
            val roots = StorageRoots.list(getApplication())
            val failure = withContext(Dispatchers.IO) {
                roots.map { app.trashManager.emptyTrash(it) }.firstNotNullOfOrNull { it.exceptionOrNull() }
            }
            failure?.let { _uiState.value = _uiState.value.copy(message = it.message) }
            refresh()
        }
    }

    fun consumeMessage() {
        _uiState.value = _uiState.value.copy(message = null)
    }
}
