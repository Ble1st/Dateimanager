package de.ble1st.dateimanager.data

import kotlinx.coroutines.runBlocking
import org.apache.commons.compress.archivers.zip.ZipArchiveEntry
import org.apache.commons.compress.archivers.zip.ZipArchiveOutputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.nio.charset.Charset

class ZipEntryNamesTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `eingebaute CP437-Tabelle stimmt mit dem JDK-Zeichensatz ueberein`() {
        val all = ByteArray(256) { it.toByte() }
        assertEquals(String(all, Charset.forName("IBM437")).substring(128), ZipEntryNames.cp437(all).substring(128))
    }

    @Test
    fun `entpackt Windows-Namen in CP437 ohne UTF-8-Flag`() {
        val names = extractWith(encoding = "IBM437", flag = false, name = "Übersicht.txt")
        assertEquals(listOf("Übersicht.txt"), names)
    }

    @Test
    fun `entpackt macOS-Namen in UTF-8 ohne Flag`() {
        val names = extractWith(encoding = "UTF-8", flag = false, name = "Grüße.txt")
        assertEquals(listOf("Grüße.txt"), names)
    }

    @Test
    fun `entpackt UTF-8-Namen mit gesetztem Flag`() {
        val names = extractWith(encoding = "UTF-8", flag = true, name = "日本語.txt")
        assertEquals(listOf("日本語.txt"), names)
    }

    private fun extractWith(encoding: String, flag: Boolean, name: String): List<String> {
        val archive = File(tempFolder.root, "test.zip")
        ZipArchiveOutputStream(archive).use { zip ->
            zip.setEncoding(encoding)
            zip.setUseLanguageEncodingFlag(flag)
            zip.setCreateUnicodeExtraFields(ZipArchiveOutputStream.UnicodeExtraFieldPolicy.NEVER)
            zip.putArchiveEntry(ZipArchiveEntry(name))
            zip.write("inhalt".toByteArray())
            zip.closeArchiveEntry()
        }
        val destination = tempFolder.newFolder("ziel")
        runBlocking { ArchiveManager().extract(archive, destination).getOrThrow() }
        val extracted = destination.list()!!.toList()
        assertTrue(extracted.all { File(destination, it).readText() == "inhalt" })
        return extracted
    }
}
