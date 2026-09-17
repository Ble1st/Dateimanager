package de.ble1st.dateimanager.webdav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.ByteArrayInputStream

class HttpLineReaderTest {

    @Test
    fun `liest eine einfache Zeile bis LF`() {
        val reader = HttpLineReader(ByteArrayInputStream("GET / HTTP/1.1\n".toByteArray()))
        assertEquals("GET / HTTP/1.1", reader.readLine())
    }

    @Test
    fun `entfernt ein vorangehendes CR`() {
        val reader = HttpLineReader(ByteArrayInputStream("Host: example\r\n".toByteArray()))
        assertEquals("Host: example", reader.readLine())
    }

    @Test
    fun `liefert null am Stream-Ende ohne Daten`() {
        val reader = HttpLineReader(ByteArrayInputStream(ByteArray(0)))
        assertNull(reader.readLine())
    }

    @Test
    fun `bricht bei Ueberschreiten der maximalen Zeilenlaenge ab statt unbegrenzt zu puffern`() {
        // Regressionstest für den OOM-DoS: ein Client, der beliebig viele Bytes ohne "\n" schickt,
        // darf den internen Puffer nicht unbegrenzt wachsen lassen.
        val overlong = "a".repeat(20) + "\n"
        val reader = HttpLineReader(ByteArrayInputStream(overlong.toByteArray()), maxLineLength = 10)
        assertThrows(HttpLineTooLongException::class.java) { reader.readLine() }
    }

    @Test
    fun `laesst Zeilen bis zur Grenze durch`() {
        val reader = HttpLineReader(ByteArrayInputStream("1234567890\n".toByteArray()), maxLineLength = 10)
        assertEquals("1234567890", reader.readLine())
    }
}
