package de.ble1st.dateimanager.ui.viewer

import de.ble1st.dateimanager.R
import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Zu groß zum bequemen Bearbeiten im Speicher – ab hier lieber die "Öffnen mit"-Alternative
 * anbieten statt die ganze Datei als String zu laden. */
private const val MAX_EDITABLE_BYTES = 5L * 1024 * 1024

data class TextEditorUiState(
    val loading: Boolean = true,
    val text: String = "",
    val isMarkdown: Boolean = false,
    val showPreview: Boolean = false,
    val dirty: Boolean = false,
    val tooLarge: Boolean = false,
    val message: String? = null,
)

class TextEditorViewModel(application: Application) : AndroidViewModel(application) {
    private val _uiState = MutableStateFlow(TextEditorUiState())
    val uiState: StateFlow<TextEditorUiState> = _uiState.asStateFlow()

    private lateinit var file: File

    fun load(path: String) {
        file = File(path)
        val markdown = file.extension.lowercase().let { it == "md" || it == "markdown" }
        if (file.length() > MAX_EDITABLE_BYTES) {
            _uiState.value = TextEditorUiState(loading = false, isMarkdown = markdown, tooLarge = true)
            return
        }
        viewModelScope.launch {
            val content = withContext(Dispatchers.IO) { file.readText() }
            _uiState.value = TextEditorUiState(loading = false, text = content, isMarkdown = markdown)
        }
    }

    fun onTextChange(text: String) {
        _uiState.value = _uiState.value.copy(text = text, dirty = true)
    }

    fun togglePreview() {
        _uiState.value = _uiState.value.copy(showPreview = !_uiState.value.showPreview)
    }

    fun save() {
        val text = _uiState.value.text
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { file.writeText(text) }
                _uiState.value = _uiState.value.copy(dirty = false, message = getApplication<android.app.Application>().getString(R.string.editor_saved))
            } catch (e: IOException) {
                _uiState.value = _uiState.value.copy(message = getApplication<android.app.Application>().getString(R.string.editor_save_failed, e.message.orEmpty()))
            } catch (e: SecurityException) {
                _uiState.value = _uiState.value.copy(message = getApplication<android.app.Application>().getString(R.string.editor_save_failed, e.message.orEmpty()))
            }
        }
    }

    fun consumeMessage() {
        _uiState.value = _uiState.value.copy(message = null)
    }
}
