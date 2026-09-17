package de.ble1st.dateimanager.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.UUID
import kotlin.concurrent.thread

class TrashManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun root() = StorageRoot("Test", tempFolder.root, isRemovable = false)

    private fun trashDir() = File(tempFolder.root, ".dateimanager_papierkorb")

    @Test
    fun `verschieben und wiederherstellen stellt Datei am Originalort wieder her`() {
        val manager = TrashManager()
        val file = tempFolder.newFile("notiz.txt").apply { writeText("inhalt") }

        manager.moveToTrash(root(), file).getOrThrow()
        assertFalse(file.exists())
        val entry = manager.list(root()).single()
        assertEquals("notiz.txt", entry.originalName)

        val restored = manager.restore(root(), entry).getOrThrow()
        assertEquals(file.absolutePath, restored.absolutePath)
        assertEquals("inhalt", restored.readText())
        assertTrue(manager.list(root()).isEmpty())
    }

    @Test
    fun `beschaedigter Index wird gesichert und Dateien bleiben sichtbar`() {
        val manager = TrashManager()
        manager.moveToTrash(root(), tempFolder.newFile("a.txt")).getOrThrow()
        File(trashDir(), ".trash_index.json").writeText("{kaputt")

        val entries = manager.list(root())

        assertEquals(1, entries.size)
        assertTrue(entries.single().originalUnknown)
        assertNotNull(manager.consumeRecoveryNotice())
        assertTrue(trashDir().list()!!.any { it.startsWith(".trash_index.json.defekt-") })
    }

    @Test
    fun `Datei ohne Indexeintrag wird wieder aufgenommen`() {
        val manager = TrashManager()
        manager.list(root())
        val orphan = File(trashDir(), UUID.randomUUID().toString()).apply { writeText("verwaist") }

        val entry = manager.list(root()).single()

        assertEquals(orphan.name, entry.id)
        assertTrue(entry.originalUnknown)
    }

    @Test
    fun `gleichzeitiges Loeschen aus mehreren Threads verliert keinen Indexeintrag`() {
        val manager = TrashManager()
        val files = (1..40).map { tempFolder.newFile("datei$it.txt") }

        files.chunked(10).map { chunk ->
            thread { chunk.forEach { manager.moveToTrash(root(), it).getOrThrow() } }
        }.forEach { it.join() }

        val entries = manager.list(root())
        assertEquals(40, entries.size)
        assertTrue(entries.none { it.originalUnknown })
        assertFalse(File(trashDir(), ".trash_index.json.tmp").exists())
    }

    @Test
    fun `leeren entfernt alle Eintraege`() {
        val manager = TrashManager()
        manager.moveToTrash(root(), tempFolder.newFile("a.txt")).getOrThrow()
        manager.moveToTrash(root(), tempFolder.newFolder("ordner")).getOrThrow()

        manager.emptyTrash(root()).getOrThrow()

        assertTrue(manager.list(root()).isEmpty())
    }
}
