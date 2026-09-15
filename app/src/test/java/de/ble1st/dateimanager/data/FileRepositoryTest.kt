package de.ble1st.dateimanager.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileRepositoryTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var repository: FileRepository

    @Before
    fun setUp() {
        repository = FileRepository(TrashManager())
    }

    @Test
    fun `uniqueDestination gibt Originalnamen zurueck wenn er frei ist`() {
        val dir = tempFolder.newFolder("ziel")
        val destination = repository.uniqueDestination(dir, "foto.jpg")
        assertEquals("foto.jpg", destination.name)
    }

    @Test
    fun `uniqueDestination haengt Kopie an bei erster Kollision`() {
        val dir = tempFolder.newFolder("ziel")
        File(dir, "foto.jpg").createNewFile()
        val destination = repository.uniqueDestination(dir, "foto.jpg")
        assertEquals("foto (Kopie).jpg", destination.name)
    }

    @Test
    fun `uniqueDestination zaehlt bei mehrfacher Kollision hoch`() {
        val dir = tempFolder.newFolder("ziel")
        File(dir, "foto.jpg").createNewFile()
        File(dir, "foto (Kopie).jpg").createNewFile()
        File(dir, "foto (Kopie 2).jpg").createNewFile()
        val destination = repository.uniqueDestination(dir, "foto.jpg")
        assertEquals("foto (Kopie 3).jpg", destination.name)
    }

    @Test
    fun `uniqueDestination funktioniert ohne Dateiendung`() {
        val dir = tempFolder.newFolder("ziel")
        File(dir, "Ordner").mkdir()
        val destination = repository.uniqueDestination(dir, "Ordner")
        assertEquals("Ordner (Kopie)", destination.name)
    }

    @Test
    fun `search findet Datei anhand von Teilstring, unabhaengig von Gross-Kleinschreibung`() {
        val root = tempFolder.newFolder("root")
        File(root, "Rechnung.pdf").createNewFile()
        File(root, "notizen.txt").createNewFile()

        val results = repository.search(root, "rechnung")

        assertEquals(1, results.size)
        assertEquals("Rechnung.pdf", results.first().name)
    }

    @Test
    fun `search durchsucht Unterordner rekursiv`() {
        val root = tempFolder.newFolder("root")
        val sub = File(root, "unterordner").apply { mkdir() }
        File(sub, "geheim.txt").createNewFile()

        val results = repository.search(root, "geheim")

        assertEquals(1, results.size)
        assertEquals("geheim.txt", results.first().name)
    }

    @Test
    fun `search ignoriert den Papierkorb-Ordner`() {
        val root = tempFolder.newFolder("root")
        val trash = File(root, ".dateimanager_papierkorb").apply { mkdir() }
        File(trash, "geloescht.txt").createNewFile()

        val results = repository.search(root, "geloescht")

        assertTrue(results.isEmpty())
    }

    @Test
    fun `search bricht bei Erreichen des Limits ab`() {
        val root = tempFolder.newFolder("root")
        repeat(10) { index -> File(root, "treffer$index.txt").createNewFile() }

        val results = repository.search(root, "treffer", limit = 3)

        assertEquals(3, results.size)
    }

    @Test
    fun `search liefert leeres Ergebnis ohne Treffer`() {
        val root = tempFolder.newFolder("root")
        File(root, "sonstwas.txt").createNewFile()

        assertFalse(repository.search(root, "nichtvorhanden").isNotEmpty())
    }
}
