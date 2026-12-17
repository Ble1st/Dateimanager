package de.ble1st.dateimanager.webdav

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import de.ble1st.dateimanager.DateimanagerApp
import de.ble1st.dateimanager.R
import de.ble1st.dateimanager.data.StorageRoot
import de.ble1st.dateimanager.data.StorageRoots
import java.io.IOException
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
 *
 * Bewusst START_NOT_STICKY: Mit START_STICKY startete das System den Dienst nach einem
 * Prozess-Ende mit `intent == null` neu – also ohne Zugangsdaten und ohne Ordnerauswahl, und der
 * Server gab daraufhin den kompletten Speicher mit leerem Benutzer/Passwort frei. Die Freigabe
 * läuft deshalb nur, solange sie ausdrücklich per Schalter gestartet wurde.
 *
 * Der Server bindet nur an die WLAN-/Ethernet-Adresse (siehe [NetworkUtils.findLanAddress]) und
 * stoppt sich selbst, sobald dieses Netz wegfällt oder die Adresse wechselt.
 */
class WebDavForegroundService : Service() {
    private var server: WebDavServer? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent == null) {
            // Neustart durch das System (sollte mit START_NOT_STICKY nicht mehr vorkommen) –
            // niemals ohne die ausdrücklich übergebenen Zugangsdaten weiterlaufen.
            Log.w(TAG, "Start ohne Intent (System-Neustart) – Freigabe wird nicht wieder aufgenommen")
            stopServer()
            return START_NOT_STICKY
        }
        when (intent.action) {
            ACTION_STOP -> stopServer()
            else -> {
                val port = intent.getIntExtra(EXTRA_PORT, DEFAULT_PORT)
                val credentials = WebDavCredentials(
                    username = intent.getStringExtra(EXTRA_USERNAME).orEmpty(),
                    password = intent.getStringExtra(EXTRA_PASSWORD).orEmpty(),
                )
                val sharedFolders = intent.getStringArrayListExtra(EXTRA_SHARED_FOLDERS) ?: arrayListOf()
                startServer(port, credentials, sharedFolders)
            }
        }
        return START_NOT_STICKY
    }

    private fun startServer(port: Int, credentials: WebDavCredentials, sharedFolderPaths: List<String>) {
        server?.stop()
        server = null
        if (!credentials.isUsable) {
            Log.w(TAG, "Start abgelehnt: Benutzername oder Passwort leer")
            fail(StartError.EMPTY_CREDENTIALS)
            return
        }
        val lan = NetworkUtils.findLanAddress(this)
        if (lan == null) {
            Log.w(TAG, "Start abgelehnt: kein WLAN/Ethernet verbunden")
            fail(StartError.NO_LAN)
            return
        }
        val app = application as DateimanagerApp
        val roots = resolveRoots(sharedFolderPaths)
        val newServer = WebDavServer(
            roots = roots,
            trashManager = app.trashManager,
            port = port,
            credentials = credentials,
            bindAddress = lan.address,
        )
        // Erst in den Vordergrund, dann lauschen: scheitert startForeground, soll auch kein
        // Socket offen bleiben.
        startForeground(NOTIFICATION_ID, buildNotification(lan.address.hostAddress, port))
        try {
            newServer.start()
            server = newServer
        } catch (e: IOException) {
            Log.e(TAG, "WebDAV-Server konnte nicht gestartet werden", e)
            fail(StartError.BIND_FAILED)
            return
        } catch (e: IllegalStateException) {
            Log.e(TAG, "WebDAV-Server ist bereits gestartet oder beendet", e)
            fail(StartError.BIND_FAILED)
            return
        }
        watchNetwork(lan)
        _lastError.value = null
        _address.value = "${lan.address.hostAddress}:$port"
        _isRunning.value = true
    }

    /** Stoppt den Server, sobald das WLAN/Ethernet, an das er gebunden ist, wegfällt oder seine
     * Adresse verliert – danach wäre er entweder tot oder (nach einem Netzwechsel) falsch gebunden. */
    private fun watchNetwork(lan: LanAddress) {
        unwatchNetwork()
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) {
                if (network == lan.network) {
                    Log.i(TAG, "Netz verloren – WebDAV-Freigabe wird beendet")
                    _lastError.value = StartError.NETWORK_LOST
                    stopServer()
                }
            }

            override fun onLinkPropertiesChanged(network: Network, linkProperties: LinkProperties) {
                if (network != lan.network) return
                if (linkProperties.linkAddresses.none { it.address == lan.address }) {
                    Log.i(TAG, "Adresse ${lan.address.hostAddress} entfallen – WebDAV-Freigabe wird beendet")
                    _lastError.value = StartError.NETWORK_LOST
                    stopServer()
                }
            }
        }
        // Ohne INTERNET-Anforderung: auch ein reines Heimnetz-WLAN ohne Internetzugang soll überwacht werden.
        val request = android.net.NetworkRequest.Builder()
            .addTransportType(android.net.NetworkCapabilities.TRANSPORT_WIFI)
            .addTransportType(android.net.NetworkCapabilities.TRANSPORT_ETHERNET)
            .removeCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .build()
        try {
            cm.registerNetworkCallback(request, callback)
            networkCallback = callback
        } catch (e: Exception) {
            Log.w(TAG, "Netzüberwachung konnte nicht registriert werden", e)
        }
    }

    private fun unwatchNetwork() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        networkCallback?.let { runCatching { cm.unregisterNetworkCallback(it) } }
        networkCallback = null
    }

    private fun fail(error: StartError) {
        _lastError.value = error
        stopServer()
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
        val fallbackLabel = getString(R.string.webdav_folder_fallback_label)
        return sharedFolderPaths.mapNotNull { path ->
            val dir = File(path)
            if (!dir.isDirectory) return@mapNotNull null
            var label = dir.name.ifBlank { fallbackLabel }
            var suffix = 2
            while (!usedLabels.add(label)) {
                label = "${dir.name.ifBlank { fallbackLabel }} ($suffix)"
                suffix++
            }
            StorageRoot(label = label, root = dir, isRemovable = false)
        }
    }

    private fun stopServer() {
        unwatchNetwork()
        server?.stop()
        server = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        _isRunning.value = false
        _address.value = null
    }

    override fun onDestroy() {
        unwatchNetwork()
        server?.stop()
        server = null
        _isRunning.value = false
        _address.value = null
        super.onDestroy()
    }

    private fun buildNotification(address: String?, port: Int): Notification {
        val channel = NotificationChannel(CHANNEL_ID, getString(R.string.webdav_channel_name), NotificationManager.IMPORTANCE_LOW)
        val notificationManager = getSystemService(NotificationManager::class.java)
        notificationManager.createNotificationChannel(channel)

        val text = if (address != null) {
            getString(R.string.webdav_notification_reachable, address, port)
        } else {
            getString(R.string.webdav_notification_no_address, port)
        }

        val stopIntent = Intent(this, WebDavForegroundService::class.java).setAction(ACTION_STOP)
        val stopPendingIntent = PendingIntent.getService(
            this, 0, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.webdav_notification_title))
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_launcher_foreground)
            .setOngoing(true)
            .addAction(0, getString(R.string.webdav_notification_stop), stopPendingIntent)
            .build()
    }

    /** Warum die Freigabe nicht (mehr) läuft – die UI zeigt dazu einen passenden Hinweis. */
    enum class StartError { EMPTY_CREDENTIALS, NO_LAN, BIND_FAILED, NETWORK_LOST }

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

        private val _lastError = MutableStateFlow<StartError?>(null)
        val lastError: StateFlow<StartError?> = _lastError.asStateFlow()

        /** "Adresse:Port", an die der laufende Server gebunden ist. */
        private val _address = MutableStateFlow<String?>(null)
        val address: StateFlow<String?> = _address.asStateFlow()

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
