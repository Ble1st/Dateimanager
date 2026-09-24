package de.ble1st.dateimanager.ui.common

import android.app.Activity
import android.view.WindowManager
import de.ble1st.dateimanager.BuildConfig

/**
 * Setzt [WindowManager.LayoutParams.FLAG_SECURE] – aber nur im Release-Build. Dateinamen,
 * Vorschaubilder und das WebDAV-Passwort landen sonst als Vorschaubild in den "Zuletzt verwendet"-Apps
 * und lassen sich per Screenrecorder/ADB mitschneiden. Im Debug-Build bleibt es aus, damit Screenshots
 * für UI/UX-Checks möglich sind (siehe SECURITY_NOTICE_FLAG_SECURE.txt im Suite-Verzeichnis) – über
 * BuildConfig statt auskommentiertem Code, damit es vor einem Release nicht vergessen werden kann.
 */
fun Activity.applySecureWindow() {
    if (BuildConfig.DEBUG) return
    window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
}
