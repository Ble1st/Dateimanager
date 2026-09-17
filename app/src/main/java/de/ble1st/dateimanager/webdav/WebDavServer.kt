package de.ble1st.dateimanager.webdav

import android.util.Base64
import android.util.Log
import de.ble1st.dateimanager.data.StorageRoot
import de.ble1st.dateimanager.data.TrashManager
import java.io.BufferedInputStream
import java.io.File
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

data class WebDavCredentials(val username: String, val password: String)

/**
 * Selbst geschriebener, minimaler WebDAV-Server (RFC 4918, "Class 1" + ein unechtes LOCK/UNLOCK
 * nur zur Kompatibilität) über einen rohen [ServerSocket] – bewusst ohne Drittanbieter-HTTP-Server
 * (NanoHTTPD o. ä.), das war ausdrücklicher Teil der Aufgabe ("selbst umgesetzt").
 *
 * Unterstützt: OPTIONS, GET, HEAD, PUT, DELETE, MKCOL, PROPFIND (Depth 0/1), MOVE, COPY,
 * LOCK/UNLOCK (Fake-Token, keine echte Sperrdurchsetzung – für den Hausgebrauch im eigenen
 * Netzwerk ausreichend, siehe Klassendoku in [WebDavForegroundService]).
 *
 * Läuft absichtlich nur über Klartext-HTTP mit Basic Auth – TLS von Hand zu implementieren wäre
 * für ein lokales Netzwerk unverhältnismäßig aufwendig; das Passwort ist damit für jeden im selben
 * WLAN mitlesbar. Nur im vertrauenswürdigen Heimnetz benutzen, niemals ins Internet weiterleiten.
 *
 * Löschungen über DELETE landen im selben Papierkorb wie in der App-UI, statt Dateien sofort
 * endgültig zu entfernen – dieselbe Sicherheitsnetz-Logik für alle Lösch-Wege.
 */
class WebDavServer(
    private val roots: List<StorageRoot>,
    private val trashManager: TrashManager,
    private val port: Int,
    private val credentials: WebDavCredentials,
) {
    private var serverSocket: ServerSocket? = null
    private val running = AtomicBoolean(false)
    private val pool = Executors.newCachedThreadPool()
    private val authAttempts = AuthAttemptTracker()

    fun start() {
        if (running.getAndSet(true)) return
        val socket = ServerSocket(port)
        serverSocket = socket
        pool.execute {
            while (running.get()) {
                val client = try {
                    socket.accept()
                } catch (e: Exception) {
                    if (running.get()) Log.w(TAG, "accept() fehlgeschlagen", e)
                    null
                } ?: continue
                pool.execute { handleClient(client) }
            }
        }
    }

    fun stop() {
        if (!running.getAndSet(false)) return
        try {
            serverSocket?.close()
        } catch (e: Exception) {
            // Ignoriert – wir wollen ohnehin schließen.
        }
        pool.shutdownNow()
    }

    private fun handleClient(socket: Socket) {
        socket.use { s ->
            try {
                // Verhindert Slowloris-artige Ressourcenerschöpfung: eine geöffnete, aber inaktive
                // Verbindung blockiert sonst unbegrenzt einen Thread aus dem CachedThreadPool.
                s.soTimeout = SOCKET_TIMEOUT_MS
                val clientId = s.inetAddress?.hostAddress ?: "unbekannt"
                val input = BufferedInputStream(s.getInputStream(), 16 * 1024)
                val output = s.getOutputStream()
                val reader = HttpLineReader(input)

                val requestLine = try {
                    reader.readLine() ?: return
                } catch (e: HttpLineTooLongException) {
                    HttpResponses.send(output, 400, emptyMap(), ByteArray(0))
                    return
                }
                val parts = requestLine.split(" ")
                if (parts.size < 2) return
                val method = parts[0]
                val rawPath = parts[1]

                val headers = HashMap<String, String>()
                while (true) {
                    val line = try {
                        reader.readLine() ?: break
                    } catch (e: HttpLineTooLongException) {
                        HttpResponses.send(output, 400, emptyMap(), ByteArray(0))
                        return
                    }
                    if (line.isEmpty()) break
                    val idx = line.indexOf(':')
                    if (idx <= 0) continue
                    headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
                }

                if (authAttempts.isBlocked(clientId)) {
                    HttpResponses.send(output, 429, mapOf("Retry-After" to (AuthAttemptTracker.BLOCK_DURATION_MS / 1000).toString()), ByteArray(0))
                    return
                }
                if (!isAuthorized(headers["authorization"])) {
                    authAttempts.recordFailure(clientId)
                    HttpResponses.sendUnauthorized(output)
                    return
                }
                authAttempts.recordSuccess(clientId)

                val request = WebDavRequest(method, rawPath, headers, input)
                dispatch(request, output)
            } catch (e: Exception) {
                Log.w(TAG, "Anfrage fehlgeschlagen", e)
            }
        }
    }

    private fun isAuthorized(authorizationHeader: String?): Boolean {
        if (authorizationHeader == null || !authorizationHeader.startsWith("Basic ")) return false
        val decoded = try {
            String(Base64.decode(authorizationHeader.removePrefix("Basic ").trim(), Base64.DEFAULT), Charsets.UTF_8)
        } catch (e: Exception) {
            return false
        }
        val separator = decoded.indexOf(':')
        if (separator < 0) return false
        val user = decoded.substring(0, separator)
        val pass = decoded.substring(separator + 1)
        return user == credentials.username && pass == credentials.password
    }

    private fun dispatch(request: WebDavRequest, output: OutputStream) {
        when (request.method) {
            "OPTIONS" -> handleOptions(output)
            "PROPFIND" -> handlePropfind(request, output)
            "GET", "HEAD" -> handleGet(request, output, sendBody = request.method == "GET")
            "PUT" -> handlePut(request, output)
            "DELETE" -> handleDelete(request, output)
            "MKCOL" -> handleMkcol(request, output)
            "MOVE" -> handleCopyOrMove(request, output, move = true)
            "COPY" -> handleCopyOrMove(request, output, move = false)
            "LOCK" -> handleLock(request, output)
            "UNLOCK" -> HttpResponses.send(output, 204, emptyMap(), ByteArray(0))
            else -> HttpResponses.send(output, 405, mapOf("Allow" to ALLOWED_METHODS), ByteArray(0))
        }
    }

    private fun handleOptions(output: OutputStream) {
        HttpResponses.send(
            output, 200,
            mapOf("Allow" to ALLOWED_METHODS, "DAV" to "1,2"),
            ByteArray(0),
        )
    }

    private fun handleLock(request: WebDavRequest, output: OutputStream) {
        // Kein echtes Sperren, nur ein Token, das Clients zufriedenstellt, die vor dem Schreiben
        // ein LOCK erwarten (u. a. manche Windows-/macOS-WebDAV-Clients) – siehe Klassendoku.
        val token = "urn:uuid:${java.util.UUID.randomUUID()}"
        val body = """
            <?xml version="1.0" encoding="utf-8"?>
            <D:prop xmlns:D="DAV:">
              <D:lockdiscovery>
                <D:activelock>
                  <D:locktype><D:write/></D:locktype>
                  <D:lockscope><D:exclusive/></D:lockscope>
                  <D:depth>0</D:depth>
                  <D:timeout>Second-3600</D:timeout>
                  <D:locktoken><D:href>$token</D:href></D:locktoken>
                </D:activelock>
              </D:lockdiscovery>
            </D:prop>
        """.trimIndent().toByteArray(Charsets.UTF_8)
        HttpResponses.send(output, 200, mapOf("Lock-Token" to "<$token>", "Content-Type" to "application/xml; charset=utf-8"), body)
    }

    private fun handleGet(request: WebDavRequest, output: OutputStream, sendBody: Boolean) {
        val file = resolve(request.path) ?: return HttpResponses.send(output, 404, emptyMap(), ByteArray(0))
        if (!file.exists() || file.isDirectory) return HttpResponses.send(output, 404, emptyMap(), ByteArray(0))
        val headers = mapOf(
            "Content-Type" to MimeTypes.guess(file.name),
            "Content-Length" to file.length().toString(),
        )
        if (!sendBody) {
            HttpResponses.sendHeadOnly(output, 200, headers)
        } else {
            HttpResponses.sendFile(output, 200, headers, file)
        }
    }

    private fun handlePut(request: WebDavRequest, output: OutputStream) {
        val file = resolve(request.path) ?: return HttpResponses.send(output, 403, emptyMap(), ByteArray(0))
        val length = request.headers["content-length"]?.toLongOrNull()
        if (length == null) {
            // Ohne Content-Length wüssten wir nicht, wie viele Bytes zum Body gehören. Bisher wurde
            // hier stillschweigend length=0 angenommen – bei einem Chunked-Encoding-Client (das
            // dieser Server nicht unterstützt) entstand so eine leere Datei statt eines Fehlers
            // (stiller Datenverlust). Lieber ein klarer Fehler als falsche Daten.
            val isChunked = request.headers["transfer-encoding"]?.lowercase()?.contains("chunked") == true
            HttpResponses.send(output, if (isChunked) 501 else 411, emptyMap(), ByteArray(0))
            return
        }
        val existedBefore = file.exists()
        file.parentFile?.mkdirs()
        HttpResponses.receiveToFile(request.body, length, file)
        HttpResponses.send(output, if (existedBefore) 204 else 201, emptyMap(), ByteArray(0))
    }

    private fun handleDelete(request: WebDavRequest, output: OutputStream) {
        val file = resolve(request.path) ?: return HttpResponses.send(output, 404, emptyMap(), ByteArray(0))
        if (!file.exists()) return HttpResponses.send(output, 404, emptyMap(), ByteArray(0))
        val root = roots.firstOrNull { file.absolutePath.startsWith(it.root.absolutePath) }
        val result = if (root != null) trashManager.moveToTrash(root, file) else Result.failure(IllegalStateException("Kein Volume gefunden"))
        if (result.isSuccess) {
            HttpResponses.send(output, 204, emptyMap(), ByteArray(0))
        } else {
            HttpResponses.send(output, 500, emptyMap(), ByteArray(0))
        }
    }

    private fun handleMkcol(request: WebDavRequest, output: OutputStream) {
        val file = resolve(request.path) ?: return HttpResponses.send(output, 403, emptyMap(), ByteArray(0))
        if (file.exists()) return HttpResponses.send(output, 405, emptyMap(), ByteArray(0))
        if (file.mkdirs()) HttpResponses.send(output, 201, emptyMap(), ByteArray(0))
        else HttpResponses.send(output, 409, emptyMap(), ByteArray(0))
    }

    private fun handleCopyOrMove(request: WebDavRequest, output: OutputStream, move: Boolean) {
        val source = resolve(request.path) ?: return HttpResponses.send(output, 404, emptyMap(), ByteArray(0))
        val destinationHeader = request.headers["destination"] ?: return HttpResponses.send(output, 400, emptyMap(), ByteArray(0))
        val destinationPath = pathFromDestinationHeader(destinationHeader)
        val destination = resolve(destinationPath) ?: return HttpResponses.send(output, 403, emptyMap(), ByteArray(0))
        val overwrite = request.headers["overwrite"]?.uppercase() != "F"
        if (destination.exists() && !overwrite) return HttpResponses.send(output, 412, emptyMap(), ByteArray(0))
        if (destination.exists()) destination.deleteRecursively()
        destination.parentFile?.mkdirs()

        val ok = if (move) {
            source.renameTo(destination) || (source.copyRecursivelyTo(destination) && source.deleteRecursively())
        } else {
            source.copyRecursivelyTo(destination)
        }
        HttpResponses.send(output, if (ok) 201 else 500, emptyMap(), ByteArray(0))
    }

    private fun handlePropfind(request: WebDavRequest, output: OutputStream) {
        val depthHeader = request.headers["depth"] ?: "1"
        if (depthHeader == "infinity") {
            // Absichtlich abgelehnt statt den kompletten Baum zu serialisieren – RFC 4918 erlaubt
            // Servern ausdrücklich, das aus Ressourcengründen zu verweigern.
            HttpResponses.send(output, 403, emptyMap(), "<D:error xmlns:D=\"DAV:\"><D:propfind-finite-depth/></D:error>".toByteArray())
            return
        }
        if (request.path.isEmpty()) {
            val body = WebDavXml.buildRootMultistatus(roots)
            HttpResponses.send(output, 207, mapOf("Content-Type" to "application/xml; charset=utf-8"), body)
            return
        }
        val file = resolve(request.path) ?: return HttpResponses.send(output, 404, emptyMap(), ByteArray(0))
        if (!file.exists()) return HttpResponses.send(output, 404, emptyMap(), ByteArray(0))
        val children = if (depthHeader == "1" && file.isDirectory) {
            file.listFiles()?.filterNot { trashManager.isTrashDirectory(it) } ?: emptyList()
        } else {
            emptyList()
        }
        // buildMultistatus() encodiert jedes Pfadsegment selbst für den href – hier muss also der
        // dekodierte Pfad rein, sonst wird ein bereits kodiertes "%20" zu "%2520" doppelt kodiert.
        val decodedPath = URLDecoder.decode(request.path, "UTF-8")
        val body = WebDavXml.buildMultistatus(decodedPath, file, children)
        HttpResponses.send(output, 207, mapOf("Content-Type" to "application/xml; charset=utf-8"), body)
    }

    /** Löst einen URL-dekodierten WebDAV-Pfad (z. B. "/Interner%20Speicher/Bilder") gegen die
     * bekannten [StorageRoot]s auf. `null`, wenn der Pfad versucht, ein Volume zu verlassen. */
    private fun resolve(rawPath: String): File? {
        val decoded = URLDecoder.decode(rawPath, "UTF-8").trim('/')
        if (decoded.isEmpty()) return null
        val segments = decoded.split('/')
        val root = roots.firstOrNull { it.label == segments.first() } ?: return null
        var current = root.root
        for (segment in segments.drop(1)) {
            if (segment == "." || segment == "..") return null
            current = File(current, segment)
        }
        val canonicalRoot = root.root.canonicalFile
        val canonicalTarget = current.canonicalFile
        if (canonicalTarget != canonicalRoot && !canonicalTarget.path.startsWith(canonicalRoot.path + File.separator)) {
            return null
        }
        return current
    }

    private fun pathFromDestinationHeader(header: String): String {
        // "Destination" ist laut RFC eine absolute URL; uns interessiert nur der Pfad-Anteil danach.
        val schemeEnd = header.indexOf("://")
        val withoutScheme = if (schemeEnd >= 0) header.substring(schemeEnd + 3) else header
        val pathStart = withoutScheme.indexOf('/')
        return if (pathStart >= 0) withoutScheme.substring(pathStart) else "/"
    }

    private fun File.copyRecursivelyTo(destination: File): Boolean = try {
        if (isDirectory) {
            destination.mkdirs()
            listFiles()?.forEach { child -> child.copyRecursivelyTo(File(destination, child.name)) }
        } else {
            destination.parentFile?.mkdirs()
            inputStream().use { input -> destination.outputStream().use { out -> input.copyTo(out) } }
        }
        true
    } catch (e: Exception) {
        false
    }

    companion object {
        private const val TAG = "WebDavServer"
        private const val ALLOWED_METHODS = "OPTIONS, GET, HEAD, PUT, DELETE, MKCOL, PROPFIND, MOVE, COPY, LOCK, UNLOCK"

        /** Timeout für inaktive Verbindungen (Slowloris-Schutz), siehe [handleClient]. */
        private const val SOCKET_TIMEOUT_MS = 30_000

        fun encodeSegment(segment: String): String =
            URLEncoder.encode(segment, "UTF-8").replace("+", "%20")

        fun httpDate(millis: Long): String {
            val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
            format.timeZone = TimeZone.getTimeZone("GMT")
            return format.format(millis)
        }
    }
}

class WebDavRequest(
    val method: String,
    rawPath: String,
    val headers: Map<String, String>,
    val body: java.io.InputStream,
) {
    /** Der Pfadanteil der Request-URL ohne führenden/folgenden Slash und ohne Query-String. */
    val path: String = rawPath.substringBefore('?').trim('/')
}

/**
 * Einfaches Rate-Limiting gegen Brute-Force auf die Basic-Auth: nach [MAX_FAILED_ATTEMPTS]
 * fehlgeschlagenen Versuchen in Folge wird die anfragende IP-Adresse für [BLOCK_DURATION_MS]
 * gesperrt. Bewusst simpel (kein Sliding-Window, kein persistenter Zustand über Prozessneustarts
 * hinweg) – für ein Heimnetz-Gerät reicht das, um automatisiertes Durchprobieren spürbar
 * auszubremsen, ohne den Server komplex zu machen.
 */
internal class AuthAttemptTracker {
    private data class State(var failures: Int = 0, var blockedUntil: Long = 0L)

    private val states = java.util.concurrent.ConcurrentHashMap<String, State>()

    @Synchronized
    fun isBlocked(clientId: String): Boolean {
        val state = states[clientId] ?: return false
        return System.currentTimeMillis() < state.blockedUntil
    }

    @Synchronized
    fun recordFailure(clientId: String) {
        val state = states.getOrPut(clientId) { State() }
        state.failures++
        if (state.failures >= MAX_FAILED_ATTEMPTS) {
            state.blockedUntil = System.currentTimeMillis() + BLOCK_DURATION_MS
            state.failures = 0
        }
    }

    @Synchronized
    fun recordSuccess(clientId: String) {
        states.remove(clientId)
    }

    companion object {
        const val MAX_FAILED_ATTEMPTS = 5
        const val BLOCK_DURATION_MS = 30_000L
    }
}
