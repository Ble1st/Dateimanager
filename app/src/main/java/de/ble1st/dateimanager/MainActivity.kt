package de.ble1st.dateimanager

import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import de.ble1st.dateimanager.data.ThemeMode
import de.ble1st.dateimanager.ui.common.applySecureWindow
import de.ble1st.dateimanager.ui.nav.AppNavHost
import de.ble1st.dateimanager.ui.theme.DateimanagerTheme

class MainActivity : ComponentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applySecureWindow()
        enableEdgeToEdge()
        // Das Benachrichtigungsrecht wird nicht mehr beim ersten Start erfragt, sondern erst beim
        // Einschalten der WebDAV-Freigabe (siehe WebDavScreen) – vorher ist nicht erkennbar, wozu.
        val app = application as DateimanagerApp
        setContent {
            val themeMode by app.preferencesStore.themeMode.collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
            val darkTheme = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            // Symbolfarbe der Systemleisten an das in der App gewählte Farbschema koppeln – sonst
            // stünden bei "Dunkel" in der App und hellem System dunkle Symbole auf dunklem Grund.
            DisposableEffect(darkTheme) {
                val style = if (darkTheme) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
                onDispose {}
            }
            DateimanagerTheme(darkTheme = darkTheme) {
                AppNavHost()
            }
        }
    }
}
