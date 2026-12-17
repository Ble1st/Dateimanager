package de.ble1st.dateimanager.data

import android.content.ContentResolver
import android.database.SQLException
import android.net.Uri
import android.provider.DocumentsContract
import android.util.Log

data class SafFileEntry(
    val uri: Uri,
    val name: String,
    val isDirectory: Boolean,
    val size: Long,
    val lastModified: Long
)

class SafManager(private val contentResolver: ContentResolver) {

    /**
     * Intent zum Anfordern von Zugriff auf einen Ordnerbaum (z.B. SD-Karte)
     */
    fun getOpenDocumentTreeIntent() = android.content.Intent(android.content.Intent.ACTION_OPEN_DOCUMENT_TREE).apply {
        flags = android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION or android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or android.content.Intent.FLAG_GRANT_PREFIX_URI_PERMISSION
    }

    /**
     * Listet Dateien über das Storage Access Framework (SAF) effizient auf.
     * Fallback für externe SD-Karten oder USB-OTG (via ACTION_OPEN_DOCUMENT_TREE).
     * Vermeidet DocumentFile.listFiles(), da dies für jede Datei eine eigene IPC-Query erzeugt.
     */
    fun listFilesFast(treeUri: Uri, documentId: String): List<SafFileEntry> {
        val childrenUri = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, documentId)
        
        val projection = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID,
            DocumentsContract.Document.COLUMN_DISPLAY_NAME,
            DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE,
            DocumentsContract.Document.COLUMN_LAST_MODIFIED
        )

        val results = mutableListOf<SafFileEntry>()
        try {
            contentResolver.query(childrenUri, projection, null, null, null)?.use { cursor ->
                val idIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DOCUMENT_ID)
                val nameIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_DISPLAY_NAME)
                val mimeIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_MIME_TYPE)
                val sizeIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_SIZE)
                val modifiedIndex = cursor.getColumnIndexOrThrow(DocumentsContract.Document.COLUMN_LAST_MODIFIED)

                while (cursor.moveToNext()) {
                    val childId = cursor.getString(idIndex)
                    val name = cursor.getString(nameIndex)
                    val mimeType = cursor.getString(mimeIndex)
                    val isDirectory = mimeType == DocumentsContract.Document.MIME_TYPE_DIR
                    val size = if (cursor.isNull(sizeIndex)) 0L else cursor.getLong(sizeIndex)
                    val lastModified = if (cursor.isNull(modifiedIndex)) 0L else cursor.getLong(modifiedIndex)

                    val childUri = DocumentsContract.buildDocumentUriUsingTree(treeUri, childId)
                    results.add(SafFileEntry(childUri, name ?: "Unbekannt", isDirectory, size, lastModified))
                }
            }
        } catch (e: SQLException) {
            Log.e("SafManager", "SAF-Abfrage fehlgeschlagen", e)
        } catch (e: IllegalArgumentException) {
            Log.e("SafManager", "SAF-Dokument ist nicht lesbar", e)
        } catch (e: SecurityException) {
            Log.e("SafManager", "Kein Zugriff auf den SAF-Baum", e)
        }
        return results
    }
}
