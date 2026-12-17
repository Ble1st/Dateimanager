package de.ble1st.dateimanager.webdav

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.net.Inet4Address

/** Eine lokale Netzwerkadresse samt zugehörigem [Network] (für die Überwachung, ob es wegfällt). */
data class LanAddress(val network: Network, val address: Inet4Address)

object NetworkUtils {
    /**
     * IPv4-Adresse des WLAN- bzw. Ethernet-Netzes, an die der WebDAV-Server bindet – `null`, wenn
     * das Gerät gerade in keinem solchen Netz hängt. Bewusst NICHT "erstes aktives Interface":
     * das konnte auch das Mobilfunk-, VPN- oder Hotspot-Interface sein, und dort hat ein
     * Klartext-Server mit Vollzugriff auf den Speicher nichts verloren. Bewusst nur IPv4: im
     * Heimnetz reicht das, und eine (oft global routbare) IPv6-Adresse bliebe so unerreichbar.
     */
    fun findLanAddress(context: Context): LanAddress? {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return null
        @Suppress("DEPRECATION") // allNetworks: einfachster Weg, auch ein nicht-Standard-WLAN zu finden.
        val networks = try {
            cm.allNetworks.toList()
        } catch (e: SecurityException) {
            return null
        }
        for (network in networks) {
            val caps = cm.getNetworkCapabilities(network) ?: continue
            if (!isLanTransport(caps)) continue
            val address = cm.getLinkProperties(network)?.linkAddresses
                ?.map { it.address }
                ?.filterIsInstance<Inet4Address>()
                ?.firstOrNull { !it.isLoopbackAddress && !it.isLinkLocalAddress }
                ?: continue
            return LanAddress(network, address)
        }
        return null
    }

    fun isLanTransport(caps: NetworkCapabilities): Boolean =
        (caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) &&
            !caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
}
