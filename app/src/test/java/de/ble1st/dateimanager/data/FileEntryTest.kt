package de.ble1st.dateimanager.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FileEntryTest {

    @Test
    fun `ArchiveType erkennt unterstuetzte Endungen unabhaengig von Gross-Kleinschreibung`() {
        assertEquals(ArchiveType.ZIP, ArchiveType.fromExtension("zip"))
        assertEquals(ArchiveType.ZIP, ArchiveType.fromExtension("ZIP"))
        assertEquals(ArchiveType.SEVEN_ZIP, ArchiveType.fromExtension("7z"))
        assertEquals(ArchiveType.RAR, ArchiveType.fromExtension("rar"))
    }

    @Test
    fun `ArchiveType liefert null fuer unbekannte Endung`() {
        assertNull(ArchiveType.fromExtension("txt"))
        assertNull(ArchiveType.fromExtension(""))
    }

    @Test
    fun `nur ZIP und 7z koennen erstellt werden, RAR nicht`() {
        assertEquals(true, ArchiveType.ZIP.canCreate)
        assertEquals(true, ArchiveType.SEVEN_ZIP.canCreate)
        assertEquals(false, ArchiveType.RAR.canCreate)
    }

    @Test
    fun `ViewerType erkennt Text-, Bild- und Videoendungen`() {
        assertEquals(ViewerType.TEXT, ViewerType.fromExtension("md"))
        assertEquals(ViewerType.TEXT, ViewerType.fromExtension("kt"))
        assertEquals(ViewerType.IMAGE, ViewerType.fromExtension("PNG"))
        assertEquals(ViewerType.VIDEO, ViewerType.fromExtension("mp4"))
    }

    @Test
    fun `ViewerType liefert null fuer unbekannte Endung`() {
        assertNull(ViewerType.fromExtension("apk"))
    }
}
