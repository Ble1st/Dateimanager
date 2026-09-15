package de.ble1st.dateimanager.webdav

import java.net.Inet4Address
import java.net.NetworkInterface

object NetworkUtils {
    /** Erste nicht-lokale IPv4-Adresse eines aktiven Netzwerk-Interfaces (WLAN, Ethernet, USB-
     * Tethering) – funktioniert unabhängig davon, worüber das Gerät gerade im lokalen Netz hängt,
     * anders als eine reine [android.net.wifi.WifiManager]-Abfrage. */
    fun findLocalIpAddress(): String? {
        return try {
            NetworkInterface.getNetworkInterfaces().asSequence()
                .filter { it.isUp && !it.isLoopback }
                .flatMap { it.inetAddresses.asSequence() }
                .filterIsInstance<Inet4Address>()
                .firstOrNull()
                ?.hostAddress
        } catch (e: Exception) {
            null
        }
    }
}
