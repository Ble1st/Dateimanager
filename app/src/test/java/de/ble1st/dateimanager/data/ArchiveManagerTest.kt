package de.ble1st.dateimanager.data

import org.junit.Assert.assertThrows
import org.junit.Test
import java.io.IOException

/** Testet den Zip-Bomb-Wächter [ExtractionGuard] isoliert – mit kleinen, testfreundlichen Grenzen
 * statt der echten Produktionswerte (mehrere Gigabyte lassen sich in einem Unit-Test schlecht
 * erzeugen). Die eigentlichen extract*()-Methoden von [ArchiveManager] verdrahten denselben
 * Wächter nur noch mit den echten Grenzwerten. */
class ArchiveManagerTest {

    @Test
    fun `laesst normale Groessen unterhalb beider Grenzen durch`() {
        val guard = ExtractionGuard(archiveSizeOnDisk = 1_000, maxTotalBytes = 10_000, maxRatio = 100)
        guard.track(5_000)
        guard.track(2_000)
        // Kein Wurf bis hierher erwartet – wenn wir hier ankommen, war es erfolgreich.
    }

    @Test
    fun `bricht ab wenn die absolute Gesamtgroesse ueberschritten wird`() {
        val guard = ExtractionGuard(archiveSizeOnDisk = 1_000_000, maxTotalBytes = 500, maxRatio = 1_000_000)
        guard.track(300)
        assertThrows(IOException::class.java) { guard.track(300) }
    }

    @Test
    fun `bricht ab wenn das Kompressionsverhaeltnis zur Archivgroesse ueberschritten wird`() {
        // Archiv ist 100 Bytes groß, erlaubtes Verhältnis 10x -> ab 1001 entpackten Bytes verdächtig.
        val guard = ExtractionGuard(archiveSizeOnDisk = 100, maxTotalBytes = Long.MAX_VALUE, maxRatio = 10)
        guard.track(500)
        assertThrows(IOException::class.java) { guard.track(600) }
    }

    @Test
    fun `verwendet mindestens 1 Byte als Archivgroesse um Division mit 0 zu vermeiden`() {
        val guard = ExtractionGuard(archiveSizeOnDisk = 0, maxTotalBytes = Long.MAX_VALUE, maxRatio = 10)
        guard.track(10)
        assertThrows(IOException::class.java) { guard.track(1) }
    }
}
