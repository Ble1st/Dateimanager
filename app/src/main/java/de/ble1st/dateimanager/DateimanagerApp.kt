package de.ble1st.dateimanager

import android.app.Application
import de.ble1st.dateimanager.data.ArchiveManager
import de.ble1st.dateimanager.data.FileRepository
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
    val fileRepository by lazy { FileRepository(trashManager) }
    val archiveManager by lazy { ArchiveManager() }
    val preferencesStore by lazy { PreferencesStore(this) }

    private val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        applicationScope.launch {
            preferencesStore.ensureDefaults()
        }
    }
}
