package de.ble1st.dateimanager.webdav

import java.io.IOException
import java.io.InputStream

/** Wird geworfen, wenn eine Zeile die maximal erlaubte Länge überschreitet, ohne dass ein
 * Zeilenende gefunden wurde – siehe Klassendoku von [HttpLineReader]. */
class HttpLineTooLongException(maxLength: Int) :
    IOException("HTTP-Zeile überschreitet die maximale Länge von $maxLength Bytes")

/**
 * Liest eine HTTP-Kopfzeile Byte für Byte, OHNE über das Zeilenende hinaus zu puffern. Ein
 * gewöhnlicher [java.io.BufferedReader] würde beim Lesen der Kopfzeilen oft schon Teile des
 * nachfolgenden Anfrage-Bodys (z. B. bei PUT die hochgeladenen Dateibytes) mit in seinen internen
 * Puffer ziehen und "verschlucken" – dieser Reader liest exakt so viele Bytes vom Socket, wie zur
 * aktuellen Zeile gehören, damit der Body danach unverändert byte-genau vom selben [InputStream]
 * weitergelesen werden kann.
 *
 * [maxLineLength] begrenzt das Zeilenwachstum: ohne diese Grenze könnte ein Client, der beliebig
 * viele Bytes ohne "\n" schickt, den Server per unbegrenzt wachsendem [StringBuilder] in einen
 * OutOfMemoryError treiben (DoS) – und das noch VOR der Basic-Auth-Prüfung, also auch ohne gültige
 * Zugangsdaten.
 */
class HttpLineReader(private val input: InputStream, private val maxLineLength: Int = DEFAULT_MAX_LINE_LENGTH) {
    /** Liest eine Zeile bis "\n" (ein optionales vorangehendes "\r" wird entfernt). `null` = Stream-Ende. */
    fun readLine(): String? {
        val buffer = StringBuilder()
        var readAny = false
        while (true) {
            val b = input.read()
            if (b == -1) {
                return if (readAny) buffer.toString() else null
            }
            readAny = true
            if (b == '\n'.code) {
                if (buffer.isNotEmpty() && buffer.last() == '\r') buffer.deleteCharAt(buffer.length - 1)
                return buffer.toString()
            }
            if (buffer.length >= maxLineLength) throw HttpLineTooLongException(maxLineLength)
            buffer.append(b.toChar())
        }
    }

    companion object {
        const val DEFAULT_MAX_LINE_LENGTH = 8 * 1024
    }
}
