package de.ble1st.dateimanager.data

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileSizeCalculatorTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `sizeOf liefert Dateigroesse fuer einzelne Datei`() {
        val file = tempFolder.newFile("test.txt")
        file.writeText("12345")

        assertEquals(5L, FileSizeCalculator.sizeOf(file))
    }

    @Test
    fun `sizeOf summiert rekursiv ueber Unterordner`() {
        val root = tempFolder.newFolder("ordner")
        File(root, "a.txt").writeText("123")
        val sub = File(root, "unterordner").apply { mkdir() }
        File(sub, "b.txt").writeText("1234567")

        assertEquals(10L, FileSizeCalculator.sizeOf(root))
    }

    @Test
    fun `sizeOf liefert 0 fuer leeren Ordner`() {
        val root = tempFolder.newFolder("leer")
        assertEquals(0L, FileSizeCalculator.sizeOf(root))
    }
}
