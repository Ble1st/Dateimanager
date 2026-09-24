package de.ble1st.dateimanager.webdav

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class WebDavPathsTest {

    @Test
    fun `Plus bleibt Plus`() {
        assertEquals("a+b.txt", WebDavPaths.percentDecode("a+b.txt"))
    }

    @Test
    fun `kodiertes Plus und Leerzeichen werden dekodiert`() {
        assertEquals("a+b c.txt", WebDavPaths.percentDecode("a%2Bb%20c.txt"))
    }

    @Test
    fun `UTF-8-Umlaute werden dekodiert`() {
        assertEquals("Übersicht", WebDavPaths.percentDecode("%C3%9Cbersicht"))
    }

    @Test
    fun `kaputte Kodierung ergibt null`() {
        assertNull(WebDavPaths.percentDecode("abc%2"))
        assertNull(WebDavPaths.percentDecode("abc%zz"))
        assertNull(WebDavPaths.percentDecode("%C3"))
    }
}
