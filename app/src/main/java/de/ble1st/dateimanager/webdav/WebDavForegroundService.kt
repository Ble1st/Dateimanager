package de.ble1st.dateimanager.webdav

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import de.ble1st.dateimanager.DateimanagerApp
import de.ble1st.dateimanager.R
import de.ble1st.dateimanager.data.StorageRoot
import de.ble1st.dateimanager.data.StorageRoots
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * Hält den [WebDavServer] am Leben, solange die Freigabe aktiv ist – ein reiner Hintergrund-
 * Socket ohne Foreground-Service würde vom System jederzeit beendet werden, sobald die App nicht
 * mehr im Vordergrund ist. Die andauernde Benachrichtigung ist Pflicht (Android-Vorgabe für
 * Foreground-Services), zeigt aber gleichzeitig nützlich die Adresse an, unter der der Server
 * erreichbar ist.
 */
class WebDavForegroundService : Service() {
    private var server: WebDavServer? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopServer()
                return START_NOT_STICKY
            }
            else -> {
                val port = intent?.getIntExtra(EXTRA_PORT, DEFAULT_PORT) ?: DEFAULT_PORT
                val username = intent?.getStringExtra(EXTRA_USERNAME) ?: ""
                val password = intent?.getStringExtra(EXTRA_PASSWORD) ?: ""
                val sharedFolders = intent?.getStringArrayListExtra(EXTRA_SHARED_FOLDERS) ?: arrayListOf()
                startServer(port, username, password, sharedFolders)
            }
        }
        return START_STICKY
    }

    private fun startServer(port: Int, username: String, password: String, sharedFolderPaths: List<String>) {
        val app = application as DateimanagerApp
        val roots = resolveRoots(sharedFolderPaths)
        val newServer = WebDavServer(
            roots = roots,
            trashManager = app.trashManager,
            port = port,
            credentials = WebDavCredentials(username, password),
        )
        try {
            newServer.start()
            server = newServer
        } catch (e: Exception) {
            Log.e(TAG, "WebDAV-Server konnte nicht gestartet werden", e)
            stopSelf()
            return
        }
        startForeground(NOTIFICATION_ID, buildNotification(port))
        _isRunning.value = true
    }

    /** Leer -> kompletter Speicher wird freigegeben (bisheriges Verhalten). Sonst wird für jeden
     * gewählten Ordner eine eigene, synthetische [StorageRoot] gebaut – [WebDavServer] behandelt
     * jede Wurzel ohnehin nur als benannten, in sich abgeschlossenen Teilbaum, das funktioniert
     * für einen frei gewählten Unterordner genauso wie für ein echtes Speicher-Volume. Gleiche
     * Ordnernamen bekommen bei Kollision einen Zähler angehängt, weil der Server Wurzeln über
     * ihr Label auflöst ([WebDavServer.resolve]). */
    private fun resolveRoots(sharedFolderPaths: List<String>): List<StorageRoot> {
        if (sharedFolderPaths.isEmpty()) return StorageRoots.list(this)
        val usedLabels = HashSet<String>()
        return sharedFolderPaths.mapNotNull { path ->
            val dir = File(path)
            if (!dir.isDirectory) return@mapNotNull null
            var label = dir.name.ifBlank { "Ordner" }
            var suffix = 2
            while (!usedLabels.add(label)) {
                label = "${dir.name.ifBlank { "Ordner" }} ($suffix)"
                suffix++
            }
            StorageRoot(label = label, root = dir, isRemovable = false)
        }
    }

    private fun stopServer() {
        server?.stop()
        server = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        _isRunning.value = false
    }

    override fun onDestroy() {
        server?.stop()
        server = null
        _isRunning.value = false
        super.onDestroy()
    }

    private fun buildNotification(port: Int): Notification {
        val channel = NotificationChannel(CHANNEL_ID, "WebDAV-Freigabe", NotificationManager.IMPORTANCE_LOW)
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.createNotificationChannel(channel)

        val address = NetworkUtils.findLocalIpAddress()
        val text = if (address != null) {
            "Erreichbar unter http://$address:$port/"
        } else {
            "Läuft auf Port $port – keine Netzwerkadresse gefunden"
        }

        val stopIntent = Intent(this, WebDavForegroundService::class.java).setAction(ACTION_STOP)
        val stopPendingIntent = PendingIntent.getService(
            this, 0, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Dateien im Netzwerk freigegeben")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setOngoing(true)
            .addAction(0, "Beenden", stopPendingIntent)
            .build()
    }

    companion object {
        private const val TAG = "WebDavService"
        private const val CHANNEL_ID = "webdav_server"
        private const val NOTIFICATION_ID = 8801
        private const val DEFAULT_PORT = 6080

        const val ACTION_STOP = "de.ble1st.dateimanager.webdav.STOP"
        const val EXTRA_PORT = "port"
        const val EXTRA_USERNAME = "username"
        const val EXTRA_PASSWORD = "password"
        const val EXTRA_SHARED_FOLDERS = "shared_folders"

        // Prozessweiter, tatsächlicher Laufzustand des Servers – bewusst NICHT aus der
        // gespeicherten "enabled"-Einstellung abgeleitet, damit die Freigabe niemals von selbst
        // (App-Start, Bildschirm erneut öffnen, Prozess-Neustart) wieder anläuft, sondern nur durch
        // den expliziten Schalter in der App.
        private val _isRunning = MutableStateFlow(false)
        val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

        fun startIntent(context: android.content.Context, port: Int, username: String, password: String, sharedFolders: Set<String>): Intent =
            Intent(context, WebDavForegroundService::class.java)
                .putExtra(EXTRA_PORT, port)
                .putExtra(EXTRA_USERNAME, username)
                .putExtra(EXTRA_PASSWORD, password)
                .putStringArrayListExtra(EXTRA_SHARED_FOLDERS, ArrayList(sharedFolders))

        fun stopIntent(context: android.content.Context): Intent =
            Intent(context, WebDavForegroundService::class.java).setAction(ACTION_STOP)
    }
}
