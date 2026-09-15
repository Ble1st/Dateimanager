package de.ble1st.dateimanager.webdav

import java.io.InputStream

/**
 * Liest eine HTTP-Kopfzeile Byte für Byte, OHNE über das Zeilenende hinaus zu puffern. Ein
 * gewöhnlicher [java.io.BufferedReader] würde beim Lesen der Kopfzeilen oft schon Teile des
 * nachfolgenden Anfrage-Bodys (z. B. bei PUT die hochgeladenen Dateibytes) mit in seinen internen
 * Puffer ziehen und "verschlucken" – dieser Reader liest exakt so viele Bytes vom Socket, wie zur
 * aktuellen Zeile gehören, damit der Body danach unverändert byte-genau vom selben [InputStream]
 * weitergelesen werden kann.
 */
class HttpLineReader(private val input: InputStream) {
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
            buffer.append(b.toChar())
        }
    }
}
