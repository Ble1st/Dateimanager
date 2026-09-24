package de.ble1st.dateimanager.data


import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import de.ble1st.dateimanager.R

/**
 * Reiner Am-Leben-Halter: läuft nur, solange eine potenziell lange Dateioperation (Kopieren,
 * Verschieben, Packen, Entpacken) aktiv ist, damit deren Coroutine auf
 * [DateimanagerApp.applicationScope] nicht mit der Activity stirbt, wenn der Nutzer die App
 * während einer großen Operation in den Hintergrund schickt. Die eigentliche Arbeit läuft weiter
 * in [FileRepository]/[ArchiveManager] – dieser Dienst zeigt nur die Pflicht-Benachrichtigung.
 */
class FileOperationService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val label = intent?.getStringExtra(EXTRA_LABEL) ?: getString(R.string.fileop_running)
        startForeground(NOTIFICATION_ID, buildNotification(this, label, null))
        return START_NOT_STICKY
    }

    companion object {
        private const val CHANNEL_ID = "file_operations"
        private const val NOTIFICATION_ID = 8802
        private const val EXTRA_LABEL = "label"

        private fun ensureChannel(context: Context) {
            val channel = NotificationChannel(CHANNEL_ID, context.getString(R.string.fileop_channel), NotificationManager.IMPORTANCE_LOW)
            context.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }

        private fun buildNotification(context: Context, label: String, detail: String?): Notification {
            ensureChannel(context)
            return NotificationCompat.Builder(context, CHANNEL_ID)
                .setContentTitle(label)
                .setContentText(detail.orEmpty())
                .setSmallIcon(R.drawable.ic_launcher_foreground)
                .setOngoing(true)
                .setProgress(0, 0, true)
                .build()
        }

        fun start(context: Context, label: String) {
            context.startService(Intent(context, FileOperationService::class.java).putExtra(EXTRA_LABEL, label))
        }

        /** Aktualisiert die laufende Benachrichtigung direkt, ohne einen erneuten Service-Start –
         * die Notification-ID ist dieselbe wie bei [start], daher ersetzt das die bestehende. */
        fun updateProgress(context: Context, label: String, detail: String) {
            try {
                val notificationManager = context.getSystemService(NotificationManager::class.java)
                notificationManager.notify(NOTIFICATION_ID, buildNotification(context, label, detail))
            } catch (e: SecurityException) {
                // POST_NOTIFICATIONS wurde verweigert – die Operation läuft trotzdem weiter, nur
                // ohne sichtbaren Fortschritt in der Statusleiste.
            }
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, FileOperationService::class.java))
        }
    }
}
