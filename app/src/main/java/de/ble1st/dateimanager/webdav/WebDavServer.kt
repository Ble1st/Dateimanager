package de.ble1st.dateimanager.webdav

import android.util.Log
import de.ble1st.dateimanager.data.StorageRoot
import de.ble1st.dateimanager.data.TrashManager
import java.io.BufferedInputStream
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLEncoder
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.SynchronousQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

data class WebDavCredentials(val username: String, val password: String) {
    /** Leere Zugangsdaten sind nie gültig – sonst ließe `Authorization: Basic Og==` (":") jeden
     * herein, siehe [WebDavServer]-Konstruktor und [WebDavForegroundService.onStartCommand]. */
    val isUsable: Boolean get() = username.isNotEmpty() && password.isNotEmpty()
}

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
 * Deshalb bindet der Server nur an die übergebene [bindAddress] (die WLAN-/Ethernet-Adresse, siehe
 * [NetworkUtils.findLanAddress]) statt an alle Interfaces – über Mobilfunk (dort ist IPv6 oft
 * öffentlich erreichbar), VPN oder Hotspot ist er so nicht ansprechbar.
 *
 * Löschungen über DELETE – und jedes Überschreiben per PUT/COPY/MOVE – landen im selben
 * Papierkorb wie in der App-UI, statt Dateien sofort endgültig zu entfernen – dieselbe
 * Sicherheitsnetz-Logik für alle Lösch-Wege. Die freigegebenen Wurzeln selbst lassen sich über
 * WebDAV weder löschen noch überschreiben, verschieben oder kopieren.
 */
class WebDavServer(
    private val roots: List<StorageRoot>,
    private val trashManager: TrashManager,
    private val port: Int,
    private val credentials: WebDavCredentials,
    private val bindAddress: InetAddress,
) {
    init {
        require(credentials.isUsable) { "WebDAV-Server ohne Benutzername/Passwort wird nicht gestartet" }
    }

    private var serverSocket: ServerSocket? = null
    private val running = AtomicBoolean(false)

    /** Feste Obergrenze statt CachedThreadPool: sonst könnte jeder im Netz – noch vor der
     * Anmeldung – mit vielen offenen Verbindungen beliebig viele Threads erzwingen. Überzählige
     * Verbindungen werden sofort geschlossen (SynchronousQueue puffert nichts). */
    private val pool = ThreadPoolExecutor(
        0, MAX_CONNECTIONS, 30L, TimeUnit.SECONDS, SynchronousQueue(),
    )
    private val authAttempts = AuthAttemptTracker()
    private var acceptThread: Thread? = null

    /** Tatsächlich gebundener Port (bei `port = 0` vom System gewählt – nur für Tests relevant). */
    val localPort: Int get() = serverSocket?.localPort ?: -1

    fun start() {
        if (running.getAndSet(true)) return
        val socket = ServerSocket(port, BACKLOG, bindAddress)
        serverSocket = socket
        Log.i(TAG, "WebDAV-Server lauscht auf ${bindAddress.hostAddress}:${socket.localPort}")
        acceptThread = Thread({
            while (running.get()) {
                val client = try {
                    socket.accept()
                } catch (e: IOException) {
                    if (running.get()) Log.w(TAG, "accept() fehlgeschlagen", e)
                    null
                } ?: continue
                try {
                    pool.execute { handleClient(client) }
                } catch (e: RejectedExecutionException) {
                    Log.w(TAG, "Verbindungslimit ($MAX_CONNECTIONS) erreicht – ${client.inetAddress?.hostAddress} abgewiesen")
                    runCatching { client.close() }
                }
            }
        }, "WebDavAccept").apply { isDaemon = true; start() }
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
                // Verbindung blockiert sonst unbegrenzt einen Thread aus dem Pool.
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

                val headers = when (val parsed = readHeaders(reader)) {
                    null -> {
                        // Zu viele/zu große Kopfzeilen – noch vor der Anmeldung abgewiesen, damit
                        // ein anonymer Client den Speicher nicht mit endlosen Headern füllen kann.
                        HttpResponses.send(output, 431, emptyMap(), ByteArray(0))
                        return
                    }
                    else -> parsed
                }

                if (authAttempts.isBlocked(clientId)) {
                    HttpResponses.send(output, 429, mapOf("Retry-After" to (AuthAttemptTracker.BLOCK_DURATION_MS / 1000).toString()), ByteArray(0))
                    return
                }
                if (!isAuthorized(headers["authorization"])) {
                    authAttempts.recordFailure(clientId)
                    Log.w(TAG, "Anmeldung von $clientId abgelehnt ($method)")
                    HttpResponses.sendUnauthorized(output)
                    return
                }
                authAttempts.recordSuccess(clientId)

                val request = WebDavRequest(method, rawPath, headers, input)
                Log.d(TAG, "$clientId $method ${request.path}")
                dispatch(request, output)
            } catch (e: Exception) {
                Log.w(TAG, "Anfrage fehlgeschlagen", e)
            }
        }
    }

    /** Liest die Kopfzeilen bis zur Leerzeile. `null`, wenn [MAX_HEADER_LINES] oder
     * [MAX_HEADER_BYTES] überschritten werden (oder eine einzelne Zeile zu lang ist). */
    private fun readHeaders(reader: HttpLineReader): Map<String, String>? {
        val headers = HashMap<String, String>()
        var lines = 0
        var bytes = 0
        while (true) {
            val line = try {
                reader.readLine() ?: break
            } catch (e: HttpLineTooLongException) {
                return null
            }
            if (line.isEmpty()) break
            lines++
            bytes += line.length
            if (lines > MAX_HEADER_LINES || bytes > MAX_HEADER_BYTES) return null
            val idx = line.indexOf(':')
            if (idx <= 0) continue
            headers[line.substring(0, idx).trim().lowercase()] = line.substring(idx + 1).trim()
        }
        return headers
    }

    private fun isAuthorized(authorizationHeader: String?): Boolean =
        isAuthorized(authorizationHeader, credentials)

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
        val token = "urn:uuid:${UUID.randomUUID()}"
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
        val file = resolve(request.path)?.file ?: return HttpResponses.send(output, 404, emptyMap(), ByteArray(0))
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
        val target = resolve(request.path) ?: return HttpResponses.send(output, 403, emptyMap(), ByteArray(0))
        if (target.isRoot) return HttpResponses.send(output, 403, emptyMap(), ByteArray(0))
        val file = target.file
        if (file.isDirectory) return HttpResponses.send(output, 405, emptyMap(), ByteArray(0))
        val length = request.headers["content-length"]?.toLongOrNull()
        if (length == null || length < 0) {
            // Ohne Content-Length wüssten wir nicht, wie viele Bytes zum Body gehören. Bisher wurde
            // hier stillschweigend length=0 angenommen – bei einem Chunked-Encoding-Client (das
            // dieser Server nicht unterstützt) entstand so eine leere Datei statt eines Fehlers
            // (stiller Datenverlust). Lieber ein klarer Fehler als falsche Daten.
            val isChunked = request.headers["transfer-encoding"]?.lowercase()?.contains("chunked") == true
            HttpResponses.send(output, if (isChunked) 501 else 411, emptyMap(), ByteArray(0))
            return
        }
        val parent = file.parentFile ?: return HttpResponses.send(output, 409, emptyMap(), ByteArray(0))
        parent.mkdirs()
        // Erst vollständig in eine Temp-Datei daneben, dann umbenennen: bricht der Upload ab, bleibt
        // die bisherige Datei unverändert und es entsteht keine abgeschnittene Datei, die der Client
        // für vollständig hält.
        val temp = File(parent, ".${file.name}.upload-${UUID.randomUUID()}.part")
        val received = try {
            HttpResponses.receiveToFile(request.body, length, temp)
        } catch (e: Exception) {
            temp.delete()
            throw e
        }
        if (received != length) {
            temp.delete()
            Log.w(TAG, "PUT ${request.path}: nur $received von $length Bytes empfangen – verworfen")
            return HttpResponses.send(output, 400, emptyMap(), ByteArray(0))
        }
        val existedBefore = file.exists()
        if (existedBefore) {
            val trashed = trashManager.moveToTrash(target.root, file)
            if (trashed.isFailure) {
                temp.delete()
                Log.w(TAG, "PUT ${request.path}: alte Fassung ließ sich nicht in den Papierkorb legen", trashed.exceptionOrNull())
                return HttpResponses.send(output, 500, emptyMap(), ByteArray(0))
            }
        }
        if (!temp.renameTo(file)) {
            temp.delete()
            return HttpResponses.send(output, 500, emptyMap(), ByteArray(0))
        }
        HttpResponses.send(output, if (existedBefore) 204 else 201, emptyMap(), ByteArray(0))
    }

    private fun handleDelete(request: WebDavRequest, output: OutputStream) {
        val target = resolve(request.path) ?: return HttpResponses.send(output, 404, emptyMap(), ByteArray(0))
        if (target.isRoot) return HttpResponses.send(output, 403, emptyMap(), ByteArray(0))
        if (!target.file.exists()) return HttpResponses.send(output, 404, emptyMap(), ByteArray(0))
        val result = trashManager.moveToTrash(target.root, target.file)
        if (result.isSuccess) {
            HttpResponses.send(output, 204, emptyMap(), ByteArray(0))
        } else {
            Log.w(TAG, "DELETE ${request.path} fehlgeschlagen", result.exceptionOrNull())
            HttpResponses.send(output, 500, emptyMap(), ByteArray(0))
        }
    }

    private fun handleMkcol(request: WebDavRequest, output: OutputStream) {
        val file = resolve(request.path)?.file ?: return HttpResponses.send(output, 403, emptyMap(), ByteArray(0))
        if (file.exists()) return HttpResponses.send(output, 405, emptyMap(), ByteArray(0))
        if (file.mkdirs()) HttpResponses.send(output, 201, emptyMap(), ByteArray(0))
        else HttpResponses.send(output, 409, emptyMap(), ByteArray(0))
    }

    private fun handleCopyOrMove(request: WebDavRequest, output: OutputStream, move: Boolean) {
        val source = resolve(request.path) ?: return HttpResponses.send(output, 404, emptyMap(), ByteArray(0))
        val destinationHeader = request.headers["destination"] ?: return HttpResponses.send(output, 400, emptyMap(), ByteArray(0))
        val destinationPath = pathFromDestinationHeader(destinationHeader)
        val destination = resolve(destinationPath) ?: return HttpResponses.send(output, 403, emptyMap(), ByteArray(0))
        // Eine freigegebene Wurzel ist weder Quelle noch Ziel: als Ziel mit "Overwrite: T" hätte das
        // bisher die komplette Freigabe (im Zweifel den ganzen internen Speicher) endgültig gelöscht.
        if (source.isRoot || destination.isRoot) return HttpResponses.send(output, 403, emptyMap(), ByteArray(0))
        if (!source.file.exists()) return HttpResponses.send(output, 404, emptyMap(), ByteArray(0))
        // Ziel gleich Quelle oder innerhalb der Quelle: Kopieren würde sich endlos selbst enthalten.
        if (isSameOrInside(destination.file, source.file)) return HttpResponses.send(output, 403, emptyMap(), ByteArray(0))
        val overwrite = request.headers["overwrite"]?.uppercase() != "F"
        val destinationExisted = destination.file.exists()
        if (destinationExisted && !overwrite) return HttpResponses.send(output, 412, emptyMap(), ByteArray(0))
        if (destinationExisted) {
            // Überschreiben über den Papierkorb statt deleteRecursively() – ein versehentliches
            // Überschreiben per Client bleibt so wiederherstellbar.
            val trashed = trashManager.moveToTrash(destination.root, destination.file)
            if (trashed.isFailure) {
                Log.w(TAG, "${request.method}: Ziel ließ sich nicht in den Papierkorb legen", trashed.exceptionOrNull())
                return HttpResponses.send(output, 500, emptyMap(), ByteArray(0))
            }
        }
        destination.file.parentFile?.mkdirs()

        val ok = if (move) {
            source.file.renameTo(destination.file) ||
                (source.file.copyRecursivelyTo(destination.file) && trashManager.moveToTrash(source.root, source.file).isSuccess)
        } else {
            source.file.copyRecursivelyTo(destination.file)
        }
        HttpResponses.send(output, if (!ok) 500 else if (destinationExisted) 204 else 201, emptyMap(), ByteArray(0))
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
        val file = resolve(request.path)?.file ?: return HttpResponses.send(output, 404, emptyMap(), ByteArray(0))
        if (!file.exists()) return HttpResponses.send(output, 404, emptyMap(), ByteArray(0))
        val children = if (depthHeader == "1" && file.isDirectory) {
            file.listFiles()?.filterNot { trashManager.isTrashDirectory(it) } ?: emptyList()
        } else {
            emptyList()
        }
        // buildMultistatus() encodiert jedes Pfadsegment selbst für den href – hier muss also der
        // dekodierte Pfad rein, sonst wird ein bereits kodiertes "%20" zu "%2520" doppelt kodiert.
        val decodedPath = WebDavPaths.percentDecode(request.path) ?: return HttpResponses.send(output, 400, emptyMap(), ByteArray(0))
        val body = WebDavXml.buildMultistatus(decodedPath, file, children)
        HttpResponses.send(output, 207, mapOf("Content-Type" to "application/xml; charset=utf-8"), body)
    }

    /** Aufgelöster Pfad samt zugehöriger Freigabe-Wurzel. [isRoot] = der Pfad zeigt auf die Wurzel selbst. */
    private class Resolved(val root: StorageRoot, val file: File, val isRoot: Boolean)

    /** Löst einen URL-kodierten WebDAV-Pfad (z. B. "/Interner%20Speicher/Bilder") gegen die
     * bekannten [StorageRoot]s auf. `null`, wenn der Pfad ungültig kodiert ist, ein Volume
     * verlassen will oder in einen Papierkorb-Ordner zeigt. */
    private fun resolve(rawPath: String): Resolved? {
        val decoded = WebDavPaths.percentDecode(rawPath)?.trim('/') ?: return null
        if (decoded.isEmpty()) return null
        val segments = decoded.split('/')
        val root = roots.firstOrNull { it.label == segments.first() } ?: return null
        var current = root.root
        for (segment in segments.drop(1)) {
            if (segment.isEmpty() || segment == "." || segment == ".." || segment.contains('\u0000')) return null
            current = File(current, segment)
        }
        val canonicalRoot = root.root.canonicalFile
        val canonicalTarget = current.canonicalFile
        if (canonicalTarget != canonicalRoot && !canonicalTarget.path.startsWith(canonicalRoot.path + File.separator)) {
            return null
        }
        if (trashManager.isInsideTrash(canonicalTarget)) return null
        return Resolved(root, current, isRoot = canonicalTarget == canonicalRoot)
    }

    private fun pathFromDestinationHeader(header: String): String {
        // "Destination" ist laut RFC eine absolute URL; uns interessiert nur der Pfad-Anteil danach.
        val schemeEnd = header.indexOf("://")
        val withoutScheme = if (schemeEnd >= 0) header.substring(schemeEnd + 3) else header
        val pathStart = withoutScheme.indexOf('/')
        return if (pathStart >= 0) withoutScheme.substring(pathStart).substringBefore('?') else "/"
    }

    private fun File.copyRecursivelyTo(destination: File): Boolean = try {
        if (isDirectory) {
            destination.mkdirs()
            listFiles()?.forEach { child ->
                if (!child.copyRecursivelyTo(File(destination, child.name))) throw java.io.IOException("Kopieren von ${child.name} fehlgeschlagen")
            }
        } else {
            destination.parentFile?.mkdirs()
            inputStream().use { input -> destination.outputStream().use { out -> input.copyTo(out) } }
        }
        true
    } catch (e: Exception) {
        Log.w(TAG, "Kopieren nach ${destination.name} fehlgeschlagen", e)
        false
    }

    companion object {
        private const val TAG = "WebDavServer"
        private const val ALLOWED_METHODS = "OPTIONS, GET, HEAD, PUT, DELETE, MKCOL, PROPFIND, MOVE, COPY, LOCK, UNLOCK"

        /** Timeout für inaktive Verbindungen (Slowloris-Schutz), siehe [handleClient]. */
        private const val SOCKET_TIMEOUT_MS = 30_000

        /** Gleichzeitige Verbindungen – für Dateimanager/Explorer im Heimnetz mehr als genug. */
        internal const val MAX_CONNECTIONS = 16
        private const val BACKLOG = 50

        /** Obergrenzen für den Kopfbereich einer Anfrage, siehe [readHeaders]. */
        internal const val MAX_HEADER_LINES = 100
        internal const val MAX_HEADER_BYTES = 64 * 1024

        fun encodeSegment(segment: String): String =
            URLEncoder.encode(segment, "UTF-8").replace("+", "%20")

        fun httpDate(millis: Long): String {
            val format = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US)
            format.timeZone = TimeZone.getTimeZone("GMT")
            return format.format(millis)
        }

        /** Prüft einen Basic-Auth-Header gegen [credentials]. Leere Zugangsdaten sind nie gültig;
         * der Vergleich läuft zeitkonstant, damit sich das Passwort nicht über Antwortzeiten
         * Zeichen für Zeichen erraten lässt. */
        internal fun isAuthorized(authorizationHeader: String?, credentials: WebDavCredentials): Boolean {
            if (!credentials.isUsable) return false
            if (authorizationHeader == null || !authorizationHeader.startsWith("Basic ")) return false
            val decoded = try {
                String(Base64.getDecoder().decode(authorizationHeader.removePrefix("Basic ").trim()), Charsets.UTF_8)
            } catch (e: Exception) {
                return false
            }
            val separator = decoded.indexOf(':')
            if (separator < 0) return false
            val user = decoded.substring(0, separator)
            val pass = decoded.substring(separator + 1)
            val userOk = MessageDigest.isEqual(user.toByteArray(Charsets.UTF_8), credentials.username.toByteArray(Charsets.UTF_8))
            val passOk = MessageDigest.isEqual(pass.toByteArray(Charsets.UTF_8), credentials.password.toByteArray(Charsets.UTF_8))
            return userOk and passOk
        }

        /** Ob [candidate] gleich [ancestor] ist oder darunter liegt (kanonisch verglichen). */
        internal fun isSameOrInside(candidate: File, ancestor: File): Boolean {
            val c = candidate.canonicalFile.path
            val a = ancestor.canonicalFile.path
            return c == a || c.startsWith(a + File.separator)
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

/** Pfad-Dekodierung nach RFC 3986 – bewusst NICHT [java.net.URLDecoder]: der dekodiert nach
 * HTML-Formularregeln und macht aus "+" ein Leerzeichen, womit Dateien mit "+" im Namen per WebDAV
 * unerreichbar waren. */
internal object WebDavPaths {
    /** Dekodiert %XX-Sequenzen als UTF-8; `null` bei kaputter Kodierung. "+" bleibt "+". */
    fun percentDecode(value: String): String? {
        if (value.indexOf('%') < 0) return value
        val out = java.io.ByteArrayOutputStream(value.length)
        var i = 0
        while (i < value.length) {
            val c = value[i]
            if (c == '%') {
                if (i + 2 >= value.length) return null
                val hi = Character.digit(value[i + 1], 16)
                val lo = Character.digit(value[i + 2], 16)
                if (hi < 0 || lo < 0) return null
                out.write((hi shl 4) or lo)
                i += 3
            } else {
                val bytes = c.toString().toByteArray(Charsets.UTF_8)
                out.write(bytes, 0, bytes.size)
                i++
            }
        }
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(out.toByteArray()))
                .toString()
        } catch (e: java.nio.charset.CharacterCodingException) {
            null
        }
    }
}

/**
 * Einfaches Rate-Limiting gegen Brute-Force auf die Basic-Auth: nach [MAX_FAILED_ATTEMPTS]
 * fehlgeschlagenen Versuchen in Folge wird die anfragende IP-Adresse für [BLOCK_DURATION_MS]
 * gesperrt. Bewusst simpel (kein Sliding-Window, kein persistenter Zustand über Prozessneustarts
 * hinweg) – für ein Heimnetz-Gerät reicht das, um automatisiertes Durchprobieren spürbar
 * auszubremsen, ohne den Server komplex zu machen.
 *
 * Die Zahl der gemerkten Adressen ist auf [MAX_TRACKED_CLIENTS] begrenzt (älteste fliegen zuerst
 * raus) – sonst könnte ein Client mit ständig wechselnden (IPv6-)Adressen die Map endlos füllen.
 */
internal class AuthAttemptTracker(private val clock: () -> Long = System::currentTimeMillis) {
    private data class State(var failures: Int = 0, var blockedUntil: Long = 0L)

    private val states = object : LinkedHashMap<String, State>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, State>?): Boolean =
            size > MAX_TRACKED_CLIENTS
    }

    @Synchronized
    fun isBlocked(clientId: String): Boolean {
        val state = states[clientId] ?: return false
        return clock() < state.blockedUntil
    }

    @Synchronized
    fun recordFailure(clientId: String) {
        val state = states.getOrPut(clientId) { State() }
        state.failures++
        if (state.failures >= MAX_FAILED_ATTEMPTS) {
            state.blockedUntil = clock() + BLOCK_DURATION_MS
            state.failures = 0
        }
    }

    @Synchronized
    fun recordSuccess(clientId: String) {
        states.remove(clientId)
    }

    @Synchronized
    fun trackedCount(): Int = states.size

    companion object {
        const val MAX_FAILED_ATTEMPTS = 5
        const val BLOCK_DURATION_MS = 30_000L
        const val MAX_TRACKED_CLIENTS = 1024
    }
}
