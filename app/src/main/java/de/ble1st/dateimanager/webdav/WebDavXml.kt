package de.ble1st.dateimanager.webdav

import de.ble1st.dateimanager.data.StorageRoot
import java.io.File

/** Baut die "multistatus"-XML-Antworten für PROPFIND. Eigene, sehr kleine Implementierung statt
 * einer XML-Bibliothek – das WebDAV-PROPFIND-Format, das gängige Clients tatsächlich brauchen
 * (resourcetype, getcontentlength, getlastmodified, displayname), ist überschaubar genug, um es
 * direkt als Text zusammenzusetzen. */
object WebDavXml {
    private const val HEADER = """<?xml version="1.0" encoding="utf-8"?>"""

    fun buildRootMultistatus(roots: List<StorageRoot>): ByteArray {
        val responses = StringBuilder()
        responses.append(collectionResponse(href = "/", displayName = "Dateimanager", lastModifiedMillis = System.currentTimeMillis()))
        for (root in roots) {
            val href = "/" + WebDavServer.encodeSegment(root.label) + "/"
            responses.append(collectionResponse(href = href, displayName = root.label, lastModifiedMillis = root.root.lastModified()))
        }
        return wrap(responses.toString())
    }

    fun buildMultistatus(requestPath: String, file: File, children: List<File>): ByteArray {
        val selfHref = hrefFor(requestPath, file.isDirectory)
        val responses = StringBuilder()
        responses.append(resourceResponse(selfHref, file))
        for (child in children) {
            val childPath = if (requestPath.isEmpty()) child.name else "$requestPath/${child.name}"
            responses.append(resourceResponse(hrefFor(childPath, child.isDirectory), child))
        }
        return wrap(responses.toString())
    }

    private fun hrefFor(path: String, isDirectory: Boolean): String {
        val encoded = path.split('/').filter { it.isNotEmpty() }.joinToString("/") { WebDavServer.encodeSegment(it) }
        val base = "/$encoded"
        return if (isDirectory) "$base/" else base
    }

    private fun resourceResponse(href: String, file: File): String = if (file.isDirectory) {
        collectionResponse(href, file.name, file.lastModified())
    } else {
        StringBuilder().apply {
            append("<D:response>\n")
            append("<D:href>${xmlEscape(href)}</D:href>\n")
            append("<D:propstat><D:prop>\n")
            append("<D:displayname>${xmlEscape(file.name)}</D:displayname>\n")
            append("<D:resourcetype/>\n")
            append("<D:getcontentlength>${file.length()}</D:getcontentlength>\n")
            append("<D:getcontenttype>${MimeTypes.guess(file.name)}</D:getcontenttype>\n")
            append("<D:getlastmodified>${WebDavServer.httpDate(file.lastModified())}</D:getlastmodified>\n")
            append("</D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat>\n")
            append("</D:response>\n")
        }.toString()
    }

    private fun collectionResponse(href: String, displayName: String, lastModifiedMillis: Long): String =
        StringBuilder().apply {
            append("<D:response>\n")
            append("<D:href>${xmlEscape(href)}</D:href>\n")
            append("<D:propstat><D:prop>\n")
            append("<D:displayname>${xmlEscape(displayName)}</D:displayname>\n")
            append("<D:resourcetype><D:collection/></D:resourcetype>\n")
            append("<D:getlastmodified>${WebDavServer.httpDate(lastModifiedMillis)}</D:getlastmodified>\n")
            append("</D:prop><D:status>HTTP/1.1 200 OK</D:status></D:propstat>\n")
            append("</D:response>\n")
        }.toString()

    private fun wrap(responses: String): ByteArray =
        "$HEADER\n<D:multistatus xmlns:D=\"DAV:\">\n$responses</D:multistatus>\n".toByteArray(Charsets.UTF_8)

    private fun xmlEscape(value: String): String = value
        .replace("&", "&amp;")
        .replace("<", "&lt;")
        .replace(">", "&gt;")
        .replace("\"", "&quot;")
}
