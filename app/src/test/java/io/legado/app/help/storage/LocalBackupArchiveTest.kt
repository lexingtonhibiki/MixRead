package io.legado.app.help.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipException
import java.util.zip.ZipOutputStream

class LocalBackupArchiveTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val supportedNames = setOf("bookshelf.json", "bookSource.json")

    @Test
    fun acceptsOneRecognizedDataFileAndIgnoresMetadata() {
        val archive = archive("bookSource.json" to "[]", "README.txt" to "Metadata")
        val output = File(folder.root, "extracted")

        extractLocalBackupArchive(archive, output, supportedNames)

        assertEquals("[]", File(output, "bookSource.json").readText())
        assertEquals(listOf("bookSource.json"), output.list()?.toList())
    }

    @Test
    fun rejectsArchiveWithoutRecognizedData() {
        val archive = archive("README.txt" to "Metadata")
        val output = File(folder.root, "extracted")

        assertThrows(IllegalArgumentException::class.java) {
            extractLocalBackupArchive(archive, output, supportedNames)
        }
        assertFalse(output.exists())
    }

    @Test
    fun rejectsArchiveMissingTheEndOfCentralDirectory() {
        val archive = archive("bookshelf.json" to "[]")
        val output = File(folder.root, "extracted")
        val bytes = archive.readBytes()
        archive.writeBytes(bytes.copyOf(bytes.size - 22))

        assertThrows(ZipException::class.java) {
            extractLocalBackupArchive(archive, output, supportedNames)
        }
        assertFalse(output.exists())
    }

    private fun archive(vararg entries: Pair<String, String>): File {
        val file = folder.newFile("backup.zip")
        ZipOutputStream(file.outputStream()).use { zip ->
            for ((name, content) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.toByteArray())
                zip.closeEntry()
            }
        }
        return file
    }
}
