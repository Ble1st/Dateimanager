package de.ble1st.dateimanager.data

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.security.SecureRandom

enum class SortBy { NAME, SIZE, DATE }
enum class SortOrder { ASCENDING, DESCENDING }
enum class ViewMode { LIST, GRID }

private val Context.dataStore by preferencesDataStore(name = "dateimanager_settings")

data class WebDavSettings(
    val enabled: Boolean,
    val port: Int,
    val username: String,
    val password: String,
    // Leer = kompletter Speicher wird freigegeben (bisheriges Verhalten, abwärtskompatibel).
    // Nicht leer = nur diese absoluten Ordnerpfade werden als WebDAV-Wurzeln exponiert – die
    // GrapheneOS-inspirierte Idee dahinter: die Freigabe soll standardmäßig nicht mehr Zugriff
    // gewähren als der Nutzer explizit ausgewählt hat, statt immer den ganzen internen Speicher.
    val sharedFolders: Set<String> = emptySet(),
)

enum class ThemeMode { SYSTEM, LIGHT, DARK }

/** Persistiert die WebDAV-Server-Einstellungen. Läuft rein lokal (DataStore), das Passwort geht
 * nie über einen anderen Kanal als die WebDAV-Basic-Auth selbst. */
class PreferencesStore(private val context: Context) {
    private object Keys {
        val ENABLED = booleanPreferencesKey("webdav_enabled")
        val PORT = intPreferencesKey("webdav_port")
        val USERNAME = stringPreferencesKey("webdav_username")
        val PASSWORD = stringPreferencesKey("webdav_password")
        val SHARED_FOLDERS = stringSetPreferencesKey("webdav_shared_folders")
        val THEME_MODE = stringPreferencesKey("theme_mode")
        val SORT_BY = stringPreferencesKey("sort_by")
        val SORT_ORDER = stringPreferencesKey("sort_order")
        val VIEW_MODE = stringPreferencesKey("view_mode")
    }

    val themeMode: Flow<ThemeMode> = context.dataStore.data.map { prefs ->
        prefs[Keys.THEME_MODE]?.let { raw -> runCatching { ThemeMode.valueOf(raw) }.getOrNull() } ?: ThemeMode.SYSTEM
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.dataStore.edit { it[Keys.THEME_MODE] = mode.name }
    }

    val sortBy: Flow<SortBy> = context.dataStore.data.map { prefs ->
        prefs[Keys.SORT_BY]?.let { runCatching { SortBy.valueOf(it) }.getOrNull() } ?: SortBy.NAME
    }
    suspend fun setSortBy(sortBy: SortBy) {
        context.dataStore.edit { it[Keys.SORT_BY] = sortBy.name }
    }

    val sortOrder: Flow<SortOrder> = context.dataStore.data.map { prefs ->
        prefs[Keys.SORT_ORDER]?.let { runCatching { SortOrder.valueOf(it) }.getOrNull() } ?: SortOrder.ASCENDING
    }
    suspend fun setSortOrder(sortOrder: SortOrder) {
        context.dataStore.edit { it[Keys.SORT_ORDER] = sortOrder.name }
    }

    val viewMode: Flow<ViewMode> = context.dataStore.data.map { prefs ->
        prefs[Keys.VIEW_MODE]?.let { runCatching { ViewMode.valueOf(it) }.getOrNull() } ?: ViewMode.LIST
    }
    suspend fun setViewMode(viewMode: ViewMode) {
        context.dataStore.edit { it[Keys.VIEW_MODE] = viewMode.name }
    }

    val webDavSettings: Flow<WebDavSettings> = context.dataStore.data.map { prefs ->
        WebDavSettings(
            enabled = prefs[Keys.ENABLED] ?: false,
            port = prefs[Keys.PORT] ?: DEFAULT_PORT,
            username = prefs[Keys.USERNAME] ?: DEFAULT_USERNAME,
            // Nur ein Platzhalter für den kurzen Moment vor dem ersten ensureDefaults()-Lauf beim
            // App-Start (siehe DateimanagerApp) – niemals das tatsächlich genutzte Passwort.
            password = prefs[Keys.PASSWORD] ?: "",
            sharedFolders = prefs[Keys.SHARED_FOLDERS] ?: emptySet(),
        )
    }

    /** Erzeugt beim allerersten Start ein zufälliges Passwort und persistiert die Standardwerte,
     * statt sie bei jedem Prozessneustart neu (und damit inkonsistent) zu erfinden. Muss vor dem
     * ersten Serverstart einmal gelaufen sein – siehe [de.ble1st.dateimanager.DateimanagerApp]. */
    suspend fun ensureDefaults() {
        context.dataStore.edit { prefs ->
            if (prefs[Keys.PORT] == null) prefs[Keys.PORT] = DEFAULT_PORT
            if (prefs[Keys.USERNAME] == null) prefs[Keys.USERNAME] = DEFAULT_USERNAME
            if (prefs[Keys.PASSWORD] == null) prefs[Keys.PASSWORD] = generateRandomPassword()
        }
    }

    suspend fun setEnabled(enabled: Boolean) {
        context.dataStore.edit { it[Keys.ENABLED] = enabled }
    }

    suspend fun setCredentials(port: Int, username: String, password: String) {
        context.dataStore.edit { prefs ->
            prefs[Keys.PORT] = port
            prefs[Keys.USERNAME] = username
            prefs[Keys.PASSWORD] = password
        }
    }

    suspend fun setSharedFolders(paths: Set<String>) {
        context.dataStore.edit { it[Keys.SHARED_FOLDERS] = paths }
    }

    companion object {
        const val DEFAULT_PORT = 6080
        const val DEFAULT_USERNAME = "dateimanager"

        // Kein festes Standardpasswort ("admin", "1234") – wer den Server nie konfiguriert, soll
        // trotzdem kein Allerwelts-Passwort im lokalen Netz stehen haben. SecureRandom statt
        // kotlin.random.Random (nicht kryptographisch) und 16 statt 8 Zeichen für spürbar mehr
        // Entropie (~78 statt ~40 Bit bei 32 möglichen Zeichen je Position).
        private val PASSWORD_ALPHABET = "abcdefghijkmnpqrstuvwxyz23456789"
        private const val PASSWORD_LENGTH = 16
        private val secureRandom = SecureRandom()

        private fun generateRandomPassword(): String = (1..PASSWORD_LENGTH)
            .map { PASSWORD_ALPHABET[secureRandom.nextInt(PASSWORD_ALPHABET.length)] }
            .joinToString("")
    }
}
