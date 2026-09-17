package de.ble1st.dateimanager

import android.app.Application
import de.ble1st.dateimanager.data.ArchiveManager
import de.ble1st.dateimanager.data.FileRepository
import de.ble1st.dateimanager.data.MediaStoreNotifier
import de.ble1st.dateimanager.data.PreferencesStore
import de.ble1st.dateimanager.data.TrashManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/** Hält die wenigen, app-weit einmaligen Objekte – bewusst ohne DI-Framework (Hilt/Koin) für ein
 * Projekt dieser Größe, das wäre reine Zeremonie. */
class DateimanagerApp : Application() {
    val trashManager by lazy { TrashManager() }
    val mediaStoreNotifier by lazy { MediaStoreNotifier(this) }
    val fileRepository by lazy { FileRepository(trashManager, mediaStoreNotifier) }
    val archiveManager by lazy { ArchiveManager() }
    val preferencesStore by lazy { PreferencesStore(this) }

    /** Läuft unabhängig von jeder Activity/jedem ViewModel weiter – große Dateioperationen hängen
     * sich hieran statt an viewModelScope, damit sie nicht abbrechen, sobald der Nutzer die App in
     * den Hintergrund schickt und die Activity zerstört wird (siehe `FileOperationService`). */
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        applicationScope.launch {
            preferencesStore.ensureDefaults()
        }
    }
}
