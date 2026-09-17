package de.ble1st.dateimanager.data

import android.content.Context
import android.media.MediaScannerConnection
import android.os.Build
import java.io.File

/** Meldet Änderungen am Dateisystem weiter, damit Galerie-/Musik-Apps sie sofort sehen. */
interface FileChangeNotifier {
    /** Pfade, die nach einer Änderung neu gescannt werden müssen. Muss VOR dem Löschen/Verschieben
     * aufgerufen werden, damit auch später nicht mehr vorhandene Einträge erfasst sind. */
    fun snapshot(files: Collection<File>): List<String> = files.map { it.absolutePath }

    fun onChanged(paths: Collection<String>)

    companion object {
        val NONE = object : FileChangeNotifier {
            override fun onChanged(paths: Collection<String>) = Unit
        }
    }
}

class MediaStoreNotifier(private val context: Context) : FileChangeNotifier {

    // Ab Android 10 scannt MediaProvider einen übergebenen Ordner rekursiv und räumt dabei auch
    // Einträge verschwundener Dateien darunter ab. Der alte Scanner (Android 8/9) kennt nur
    // einzelne Dateien, daher dort jede Datei einzeln (gedeckelt, sonst wird der Aufruf riesig).
    override fun snapshot(files: Collection<File>): List<String> {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) return super.snapshot(files)
        val paths = ArrayList<String>()
        fun walk(file: File) {
            if (paths.size >= LEGACY_PATH_LIMIT) return
            paths += file.absolutePath
            if (file.isDirectory) file.listFiles()?.forEach(::walk)
        }
        files.forEach(::walk)
        return paths
    }

    override fun onChanged(paths: Collection<String>) {
        if (paths.isEmpty()) return
        MediaScannerConnection.scanFile(context, paths.distinct().toTypedArray(), null, null)
    }

    private companion object {
        const val LEGACY_PATH_LIMIT = 5_000
    }
}
