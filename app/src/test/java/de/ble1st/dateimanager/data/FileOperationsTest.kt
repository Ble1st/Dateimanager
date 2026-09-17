package de.ble1st.dateimanager.data

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class FileOperationsTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private class RecordingNotifier : FileChangeNotifier {
        val paths = mutableListOf<String>()
        override fun onChanged(paths: Collection<String>) {
            this.paths += paths
        }
    }

    private fun repository(
        notifier: FileChangeNotifier = FileChangeNotifier.NONE,
        usableSpace: (File) -> Long = { Long.MAX_VALUE },
        rename: (File, File) -> Boolean = File::renameTo,
    ) = FileRepository(TrashManager(), notifier, usableSpace, rename)

    /** Simuliert ein anderes Volume: renameTo schlägt fehl, also muss kopiert und gelöscht werden. */
    private val noRename: (File, File) -> Boolean = { _, _ -> false }

    private fun File.write(text: String): File = apply {
        parentFile?.mkdirs()
        writeText(text)
    }

    /** Macht [dir] unlesbar; wird übersprungen, wenn der Test als root läuft und das nicht greift. */
    private fun makeUnreadable(dir: File) {
        dir.setReadable(false)
        assumeTrue("Unlesbarer Ordner lässt sich hier nicht simulieren", dir.listFiles() == null)
    }

    @Test
    fun `listDirectory liefert null fuer unlesbaren Ordner`() {
        val dir = tempFolder.newFolder("gesperrt")
        makeUnreadable(dir)
        try {
            assertNull(repository().listDirectory(dir))
        } finally {
            dir.setReadable(true)
        }
    }

    @Test
    fun `copy verweigert Ordner in den eigenen Unterordner`() = runBlocking {
        val source = tempFolder.newFolder("quelle")
        File(source, "a.txt").write("x")
        val inside = File(source, "unter").apply { mkdir() }

        val result = repository().copy(listOf(source), inside)

        assertTrue(result.isFailure)
        assertEquals(listOf("a.txt", "unter"), source.list()!!.sorted())
        assertTrue(inside.list()!!.isEmpty())
    }

    @Test
    fun `copy bricht ohne ausreichend Platz ab bevor etwas geschrieben wird`() = runBlocking {
        val source = File(tempFolder.root, "gross.bin").write("0123456789")
        val destination = tempFolder.newFolder("ziel")

        val result = repository(usableSpace = { 5L }).copy(listOf(source), destination)

        assertTrue(result.isFailure)
        assertTrue(result.exceptionOrNull()!!.message!!.contains("Speicherplatz"))
        assertTrue(destination.list()!!.isEmpty())
    }

    @Test
    fun `copy erhaelt das Aenderungsdatum`() = runBlocking {
        val source = File(tempFolder.root, "alt.txt").write("inhalt")
        source.setLastModified(1_000_000_000_000L)
        val destination = tempFolder.newFolder("ziel")

        repository().copy(listOf(source), destination).getOrThrow()

        assertEquals(1_000_000_000_000L, File(destination, "alt.txt").lastModified())
    }

    @Test
    fun `copy entfernt Teilkopie wenn ein Unterordner unlesbar ist`() = runBlocking {
        val source = tempFolder.newFolder("quelle")
        File(source, "ok.txt").write("ok")
        val locked = File(source, "gesperrt").apply { mkdir() }
        File(locked, "geheim.txt").write("x")
        makeUnreadable(locked)
        val destination = tempFolder.newFolder("ziel")
        try {
            val result = repository().copy(listOf(source), destination)

            assertTrue(result.isFailure)
            assertFalse(File(destination, "quelle").exists())
        } finally {
            locked.setReadable(true)
        }
    }

    @Test
    fun `copy in denselben Ordner legt ohne Nachfrage eine Kopie an`() = runBlocking {
        val dir = tempFolder.newFolder("ordner")
        val source = File(dir, "notiz.txt").write("x")
        var asked = false

        repository().copy(listOf(source), dir, resolveConflict = { asked = true; ConflictResolution.SKIP }).getOrThrow()

        assertFalse(asked)
        assertTrue(File(dir, "notiz (Kopie).txt").exists())
    }

    @Test
    fun `copy mit Ueberspringen laesst vorhandene Datei unveraendert`() = runBlocking {
        val source = File(tempFolder.root, "quelle/datei.txt").write("neu")
        val destination = tempFolder.newFolder("ziel")
        File(destination, "datei.txt").write("alt")

        repository().copy(listOf(source), destination, resolveConflict = { ConflictResolution.SKIP }).getOrThrow()

        assertEquals("alt", File(destination, "datei.txt").readText())
        assertEquals(listOf("datei.txt"), destination.list()!!.toList())
    }

    @Test
    fun `copy mit Ersetzen ueberschreibt vorhandene Datei ohne Reste`() = runBlocking {
        val source = File(tempFolder.root, "quelle/datei.txt").write("neu")
        val destination = tempFolder.newFolder("ziel")
        File(destination, "datei.txt").write("alt")

        repository().copy(listOf(source), destination, resolveConflict = { ConflictResolution.REPLACE }).getOrThrow()

        assertEquals("neu", File(destination, "datei.txt").readText())
        assertEquals(listOf("datei.txt"), destination.list()!!.toList())
    }

    @Test
    fun `copy mit Beide behalten legt Kopie neben die vorhandene Datei`() = runBlocking {
        val source = File(tempFolder.root, "quelle/datei.txt").write("neu")
        val destination = tempFolder.newFolder("ziel")
        File(destination, "datei.txt").write("alt")

        repository().copy(listOf(source), destination, resolveConflict = { ConflictResolution.KEEP_BOTH }).getOrThrow()

        assertEquals("alt", File(destination, "datei.txt").readText())
        assertEquals("neu", File(destination, "datei (Kopie).txt").readText())
    }

    @Test
    fun `move ueber Volumes kopiert vollstaendig und entfernt erst dann die Quelle`() = runBlocking {
        val source = tempFolder.newFolder("quelle")
        File(source, "a.txt").write("aaa")
        File(source, "sub/b.txt").write("bbbb").setLastModified(2_000_000_000_000L)
        val destination = tempFolder.newFolder("ziel")

        repository(rename = noRename).move(listOf(source), destination).getOrThrow()

        assertFalse(source.exists())
        assertEquals("aaa", File(destination, "quelle/a.txt").readText())
        val moved = File(destination, "quelle/sub/b.txt")
        assertEquals("bbbb", moved.readText())
        assertEquals(2_000_000_000_000L, moved.lastModified())
    }

    @Test
    fun `move ueber Volumes behaelt Quelle wenn ein Unterordner unlesbar ist`() = runBlocking {
        val source = tempFolder.newFolder("quelle")
        File(source, "a.txt").write("aaa")
        val locked = File(source, "gesperrt").apply { mkdir() }
        File(locked, "wichtig.txt").write("nicht verlieren")
        makeUnreadable(locked)
        val destination = tempFolder.newFolder("ziel")
        try {
            val result = repository(rename = noRename).move(listOf(source), destination)

            assertTrue(result.isFailure)
            assertTrue(File(source, "a.txt").exists())
            assertFalse(File(destination, "quelle").exists())
        } finally {
            locked.setReadable(true)
        }
        assertEquals("nicht verlieren", File(locked, "wichtig.txt").readText())
    }

    @Test
    fun `move ueber Volumes prueft den freien Platz`() = runBlocking {
        val source = File(tempFolder.root, "quelle/gross.bin").write("0123456789")
        val destination = tempFolder.newFolder("ziel")

        val result = repository(usableSpace = { 3L }, rename = noRename).move(listOf(source), destination)

        assertTrue(result.isFailure)
        assertTrue(source.exists())
        assertTrue(destination.list()!!.isEmpty())
    }

    @Test
    fun `move mit Ersetzen ersetzt vorhandenen Ordner`() = runBlocking {
        val source = File(tempFolder.root, "quelle/ordner/neu.txt").write("neu").parentFile!!
        val destination = tempFolder.newFolder("ziel")
        File(destination, "ordner/alt.txt").write("alt")

        repository(rename = noRename).move(listOf(source), destination, resolveConflict = { ConflictResolution.REPLACE }).getOrThrow()

        assertFalse(source.exists())
        assertEquals(listOf("neu.txt"), File(destination, "ordner").list()!!.toList())
        assertEquals(listOf("ordner"), destination.list()!!.toList())
    }

    @Test
    fun `move in denselben Ordner veraendert nichts`() = runBlocking {
        val dir = tempFolder.newFolder("ordner")
        val source = File(dir, "datei.txt").write("x")

        repository().move(listOf(source), dir).getOrThrow()

        assertEquals(listOf("datei.txt"), dir.list()!!.toList())
    }

    @Test
    fun `move meldet alte und neue Pfade an den MediaStore`() = runBlocking {
        val notifier = RecordingNotifier()
        val source = File(tempFolder.root, "quelle/foto.jpg").write("x")
        val destination = tempFolder.newFolder("ziel")

        repository(notifier).move(listOf(source), destination).getOrThrow()

        assertTrue(source.absolutePath in notifier.paths)
        assertTrue(File(destination, "foto.jpg").absolutePath in notifier.paths)
    }

    @Test
    fun `rename nur in Gross-Kleinschreibung funktioniert`() = runBlocking {
        val dir = tempFolder.newFolder("ordner")
        val file = File(dir, "foto.JPG").write("x")

        val renamed = repository().rename(file, "foto.jpg").getOrThrow()

        assertEquals("foto.jpg", renamed.name)
        assertEquals(listOf("foto.jpg"), dir.list()!!.toList())
    }

    @Test
    fun `rename lehnt vorhandenen anderen Namen ab`() = runBlocking {
        val dir = tempFolder.newFolder("ordner")
        val file = File(dir, "a.txt").write("a")
        File(dir, "b.txt").write("b")

        assertTrue(repository().rename(file, "b.txt").isFailure)
        assertEquals("a", file.readText())
    }

    @Test
    fun `createDirectory lehnt Pfadanteile ab und bleibt im Zielordner`() = runBlocking {
        val parent = tempFolder.newFolder("eltern")

        assertTrue(repository().createDirectory(parent, "a/../../x").isFailure)
        assertTrue(repository().createDirectory(parent, "..").isFailure)
        assertFalse(File(tempFolder.root, "x").exists())
    }

    @Test
    fun `fileNameError erkennt ungueltige Namen`() {
        assertEquals(null, FileRepository.fileNameError("Urlaub 2026.jpg"))
        assertTrue(FileRepository.fileNameError("") != null)
        assertTrue(FileRepository.fileNameError(".") != null)
        assertTrue(FileRepository.fileNameError("a/b") != null)
        assertTrue(FileRepository.fileNameError("zeile\numbruch") != null)
        assertTrue(FileRepository.fileNameError("x".repeat(256)) != null)
    }

    @Test
    fun `isProtectedAppDataDir erkennt Android-data und obb`() {
        val root = File("/storage/emulated/0")
        assertTrue(FileRepository.isProtectedAppDataDir(root, File(root, "Android/data")))
        assertTrue(FileRepository.isProtectedAppDataDir(root, File(root, "Android/obb/com.beispiel")))
        assertFalse(FileRepository.isProtectedAppDataDir(root, File(root, "Android/media")))
        assertFalse(FileRepository.isProtectedAppDataDir(root, File(root, "Download")))
    }
}
