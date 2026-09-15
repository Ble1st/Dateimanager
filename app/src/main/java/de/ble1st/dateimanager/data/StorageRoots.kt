package de.ble1st.dateimanager.data

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import java.io.File

/** Eine einzelne Speicher-Wurzel (interner Speicher, SD-Karte, USB-Stick). Jede Wurzel bekommt
 * ihren eigenen Papierkorb (siehe [TrashManager]) – Verschieben in den Papierkorb ist damit immer
 * ein Rename auf demselben Volume, nie ein teurer/gefährlicher Kopiervorgang über Volumes hinweg. */
data class StorageRoot(val label: String, val root: File, val isRemovable: Boolean)

object StorageRoots {

    fun list(context: Context): List<StorageRoot> {
        val storageManager = context.getSystemService(Context.STORAGE_SERVICE) as? StorageManager
        if (storageManager != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val volumes = storageManager.storageVolumes
            val result = volumes.mapNotNull { volume ->
                val dir = volume.directory ?: return@mapNotNull null
                val label = if (volume.isPrimary) "Interner Speicher" else (volume.getDescription(context) ?: dir.name)
                StorageRoot(label = label, root = dir, isRemovable = volume.isRemovable)
            }
            if (result.isNotEmpty()) return result
        }
        // Fallback für ältere Android-Versionen ohne StorageVolume.directory (API < 30).
        @Suppress("DEPRECATION")
        val primary = Environment.getExternalStorageDirectory()
        return listOf(StorageRoot(label = "Interner Speicher", root = primary, isRemovable = false))
    }
}
