package de.ble1st.dateimanager.webdav

import java.io.File
import java.io.InputStream
import java.io.OutputStream

/** Kleine Helfer zum Schreiben roher HTTP-Antworten auf einen Socket-[OutputStream]. */
object HttpResponses {
    private val STATUS_TEXT = mapOf(
        200 to "OK", 201 to "Created", 204 to "No Content", 207 to "Multi-Status",
        400 to "Bad Request", 401 to "Unauthorized", 403 to "Forbidden", 404 to "Not Found",
        405 to "Method Not Allowed", 409 to "Conflict", 411 to "Length Required",
        412 to "Precondition Failed", 429 to "Too Many Requests", 431 to "Request Header Fields Too Large",
        500 to "Internal Server Error", 501 to "Not Implemented",
    )

    fun send(output: OutputStream, status: Int, headers: Map<String, String>, body: ByteArray) {
        writeStatusAndHeaders(output, status, headers + ("Content-Length" to body.size.toString()))
        output.write(body)
        output.flush()
    }

    fun sendHeadOnly(output: OutputStream, status: Int, headers: Map<String, String>) {
        writeStatusAndHeaders(output, status, headers)
        output.flush()
    }

    fun sendUnauthorized(output: OutputStream) {
        send(
            output,
            401,
            mapOf("WWW-Authenticate" to "Basic realm=\"Dateimanager\""),
            ByteArray(0),
        )
    }

    fun sendFile(output: OutputStream, status: Int, headers: Map<String, String>, file: File) {
        writeStatusAndHeaders(output, status, headers)
        file.inputStream().use { it.copyTo(output, bufferSize = 64 * 1024) }
        output.flush()
    }

    /** Schreibt bis zu [length] Bytes aus [input] nach [destination] – Streaming statt vollständig
     * im Speicher zu puffern, damit auch große Uploads keinen OutOfMemoryError auslösen.
     * Liefert die tatsächlich empfangene Byte-Zahl; weniger als [length] heißt: Verbindung vorzeitig
     * beendet, der Aufrufer muss die Datei verwerfen. */
    fun receiveToFile(input: InputStream, length: Long, destination: File): Long {
        destination.outputStream().use { out ->
            val buffer = ByteArray(64 * 1024)
            var remaining = length
            while (remaining > 0) {
                val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                val read = input.read(buffer, 0, toRead)
                if (read == -1) break
                out.write(buffer, 0, read)
                remaining -= read
            }
            return length - remaining
        }
    }

    private fun writeStatusAndHeaders(output: OutputStream, status: Int, headers: Map<String, String>) {
        val statusText = STATUS_TEXT[status] ?: "Unknown"
        val builder = StringBuilder()
        builder.append("HTTP/1.1 $status $statusText\r\n")
        builder.append("Server: Dateimanager-WebDAV\r\n")
        builder.append("Connection: close\r\n")
        for ((key, value) in headers) {
            builder.append("$key: $value\r\n")
        }
        builder.append("\r\n")
        output.write(builder.toString().toByteArray(Charsets.UTF_8))
    }
}
