package de.ble1st.dateimanager.webdav

import de.ble1st.dateimanager.data.StorageRoot
import de.ble1st.dateimanager.data.TrashManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.net.InetAddress
import java.net.Socket
import java.util.Base64

/** Echte Anfragen über Loopback gegen den Server – deckt die Audit-Befunde K1, K2, H3 und M8 ab. */
class WebDavServerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private lateinit var rootDir: File
    private lateinit var trash: TrashManager
    private lateinit var server: WebDavServer
    private val credentials = WebDavCredentials("nutzer", "geheim")

    @Before
    fun setUp() {
        rootDir = tempFolder.newFolder("speicher")
        trash = TrashManager()
        server = WebDavServer(
            roots = listOf(StorageRoot("Speicher", rootDir, isRemovable = false)),
            trashManager = trash,
            port = 0,
            credentials = credentials,
            bindAddress = InetAddress.getLoopbackAddress(),
        )
        server.start()
    }

    @After
    fun tearDown() {
        server.stop()
    }

    /** Schickt eine rohe Anfrage und liefert den Statuscode der Antwort. */
    private fun request(
        method: String,
        path: String,
        headers: Map<String, String> = emptyMap(),
        body: ByteArray = ByteArray(0),
        auth: Boolean = true,
        extraHeaderLines: List<String> = emptyList(),
    ): Int {
        Socket(InetAddress.getLoopbackAddress(), server.localPort).use { socket ->
            socket.soTimeout = 10_000
            val sb = StringBuilder("$method $path HTTP/1.1\r\nHost: localhost\r\nConnection: close\r\n")
            if (auth) {
                val token = Base64.getEncoder().encodeToString("${credentials.username}:${credentials.password}".toByteArray())
                sb.append("Authorization: Basic $token\r\n")
            }
            headers.forEach { (k, v) -> sb.append("$k: $v\r\n") }
            extraHeaderLines.forEach { sb.append(it).append("\r\n") }
            sb.append("\r\n")
            val out = socket.getOutputStream()
            out.write(sb.toString().toByteArray(Charsets.UTF_8))
            out.write(body)
            out.flush()
            socket.shutdownOutput()
            val statusLine = socket.getInputStream().bufferedReader().readLine() ?: error("keine Antwort")
            return statusLine.split(" ")[1].toInt()
        }
    }

    // --- K1 ---

    @Test(expected = IllegalArgumentException::class)
    fun `Server mit leeren Zugangsdaten startet nicht`() {
        WebDavServer(emptyList(), TrashManager(), 0, WebDavCredentials("", ""), InetAddress.getLoopbackAddress())
    }

    @Test
    fun `Basic-Header mit leerem Benutzer und Passwort wird abgelehnt`() {
        assertFalse(WebDavServer.isAuthorized("Basic Og==", WebDavCredentials("", "")))
        assertFalse(WebDavServer.isAuthorized("Basic Og==", credentials))
    }

    @Test
    fun `richtige Zugangsdaten werden akzeptiert, falsche nicht`() {
        val good = Base64.getEncoder().encodeToString("nutzer:geheim".toByteArray())
        val bad = Base64.getEncoder().encodeToString("nutzer:falsch".toByteArray())
        assertTrue(WebDavServer.isAuthorized("Basic $good", credentials))
        assertFalse(WebDavServer.isAuthorized("Basic $bad", credentials))
        assertFalse(WebDavServer.isAuthorized(null, credentials))
    }

    @Test
    fun `Anfrage ohne Anmeldung ergibt 401`() {
        assertEquals(401, request("PROPFIND", "/", mapOf("Depth" to "0"), auth = false))
    }

    // --- K2 ---

    @Test
    fun `DELETE auf die Freigabe-Wurzel ist verboten`() {
        File(rootDir, "a.txt").writeText("x")
        assertEquals(403, request("DELETE", "/Speicher"))
        assertEquals(403, request("DELETE", "/Speicher/"))
        assertTrue(File(rootDir, "a.txt").exists())
    }

    @Test
    fun `COPY und MOVE auf die Wurzel als Ziel sind verboten`() {
        File(rootDir, "a.txt").writeText("x")
        val dest = mapOf("Destination" to "http://localhost/Speicher", "Overwrite" to "T")
        assertEquals(403, request("COPY", "/Speicher/a.txt", dest))
        assertEquals(403, request("MOVE", "/Speicher/a.txt", dest))
        assertTrue(File(rootDir, "a.txt").exists())
    }

    @Test
    fun `Wurzel als Quelle von MOVE ist verboten`() {
        assertEquals(403, request("MOVE", "/Speicher", mapOf("Destination" to "http://localhost/Speicher/neu")))
        assertTrue(rootDir.isDirectory)
    }

    @Test
    fun `COPY eines Ordners in sich selbst ist verboten`() {
        File(rootDir, "ordner").mkdirs()
        assertEquals(403, request("COPY", "/Speicher/ordner", mapOf("Destination" to "http://localhost/Speicher/ordner/kopie")))
        assertFalse(File(rootDir, "ordner/kopie").exists())
    }

    @Test
    fun `Ueberschreiben per COPY legt das alte Ziel in den Papierkorb`() {
        File(rootDir, "quelle.txt").writeText("neu")
        File(rootDir, "ziel.txt").writeText("alt")
        assertEquals(204, request("COPY", "/Speicher/quelle.txt", mapOf("Destination" to "http://localhost/Speicher/ziel.txt")))
        assertEquals("neu", File(rootDir, "ziel.txt").readText())
        val trashed = trash.list(StorageRoot("Speicher", rootDir, isRemovable = false))
        assertEquals(listOf("ziel.txt"), trashed.map { it.originalName })
    }

    @Test
    fun `DELETE einer Datei landet im Papierkorb`() {
        File(rootDir, "weg.txt").writeText("x")
        assertEquals(204, request("DELETE", "/Speicher/weg.txt"))
        assertFalse(File(rootDir, "weg.txt").exists())
        assertEquals(1, trash.list(StorageRoot("Speicher", rootDir, isRemovable = false)).size)
    }

    @Test
    fun `Papierkorb ist ueber WebDAV nicht erreichbar`() {
        File(rootDir, "weg.txt").writeText("x")
        request("DELETE", "/Speicher/weg.txt")
        assertEquals(404, request("PROPFIND", "/Speicher/${TrashManager.TRASH_DIR_NAME}", mapOf("Depth" to "1")))
    }

    // --- H3 ---

    @Test
    fun `zu viele Kopfzeilen ergeben 431`() {
        val lines = (1..WebDavServer.MAX_HEADER_LINES + 1).map { "X-Fuell-$it: a" }
        assertEquals(431, request("PROPFIND", "/", extraHeaderLines = lines))
    }

    @Test
    fun `Tracker merkt sich hoechstens MAX_TRACKED_CLIENTS Adressen`() {
        val tracker = AuthAttemptTracker()
        repeat(AuthAttemptTracker.MAX_TRACKED_CLIENTS + 500) { tracker.recordFailure("10.1.${it / 256}.${it % 256}") }
        assertEquals(AuthAttemptTracker.MAX_TRACKED_CLIENTS, tracker.trackedCount())
    }

    // --- M8 ---

    @Test
    fun `PUT legt Datei an und ueberschreibt ueber den Papierkorb`() {
        assertEquals(201, request("PUT", "/Speicher/neu.txt", mapOf("Content-Length" to "3"), "abc".toByteArray()))
        assertEquals("abc", File(rootDir, "neu.txt").readText())
        assertEquals(204, request("PUT", "/Speicher/neu.txt", mapOf("Content-Length" to "2"), "xy".toByteArray()))
        assertEquals("xy", File(rootDir, "neu.txt").readText())
        assertEquals(1, trash.list(StorageRoot("Speicher", rootDir, isRemovable = false)).size)
    }

    @Test
    fun `abgebrochener PUT hinterlaesst keine Datei`() {
        // Content-Length verspricht 100 Bytes, es kommen aber nur 5 – danach schließt der Client.
        assertEquals(400, request("PUT", "/Speicher/kaputt.bin", mapOf("Content-Length" to "100"), "12345".toByteArray()))
        assertFalse(File(rootDir, "kaputt.bin").exists())
        assertTrue(rootDir.listFiles().orEmpty().none { it.name.endsWith(".part") })
    }

    @Test
    fun `PUT auf die Wurzel ist verboten`() {
        assertEquals(403, request("PUT", "/Speicher", mapOf("Content-Length" to "1"), "a".toByteArray()))
    }

    // --- M9 ---

    @Test
    fun `Dateien mit Plus im Namen sind erreichbar`() {
        File(rootDir, "a+b.txt").writeText("plus")
        assertEquals(200, request("GET", "/Speicher/a+b.txt"))
        assertEquals(200, request("GET", "/Speicher/a%2Bb.txt"))
    }
}
