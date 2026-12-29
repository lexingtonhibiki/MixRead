package io.mixread.source.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class LocalBookImporterTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun importsAndDeduplicatesTxtBySha256() {
        val targetDir = tempFolder.newFolder("private_books")
        val content = "第一章 遇见\n微风拂面。\n\n第二章 离别\n烟波浩渺。\n".toByteArray(Charsets.UTF_8)

        val first = LocalBookImporter.importFromStream(
            input = ByteArrayInputStream(content),
            displayName = "春日札记.txt",
            targetDir = targetDir,
        )
        assertFalse(first.deduplicated)
        assertEquals(LocalBookFormat.TXT, first.meta.format)
        assertEquals("春日札记", first.meta.title)
        assertEquals("${first.meta.sha256}.txt", first.copiedFile.name)
        assertEquals("烟波浩渺。", LocalBookImporter.readChapter(first.meta, first.meta.chapters[1]).text)

        val second = LocalBookImporter.importFromStream(
            input = ByteArrayInputStream(content),
            displayName = "renamed_copy.txt",
            targetDir = targetDir,
        )
        assertTrue(second.deduplicated)
        assertEquals(first.meta.sha256, second.meta.sha256)
        assertEquals(first.copiedFile.canonicalPath, second.copiedFile.canonicalPath)
        assertEquals(1, targetDir.listFiles()?.size ?: 0)
    }

    @Test
    fun detectsExtensionlessEpubByMagicBytesAndSanitizesTraversalDisplayName() {
        val targetDir = tempFolder.newFolder("epub_books")
        val epubBytes = buildMinimalEpub("无后缀书名测试")

        val result = LocalBookImporter.importFromStream(
            input = ByteArrayInputStream(epubBytes),
            displayName = "../../evil:book?.bin",
            targetDir = targetDir,
        )
        assertFalse(result.deduplicated)
        assertEquals(LocalBookFormat.EPUB, result.meta.format)
        assertEquals("无后缀书名测试", result.meta.title)
        assertTrue(result.copiedFile.canonicalPath.startsWith(targetDir.canonicalPath))
        assertEquals("欢迎阅读。", LocalBookImporter.readChapter(result.meta, result.meta.chapters[0]).text)

        // Reuse via existingBySha256 registry even in a different directory.
        val otherDir = tempFolder.newFolder("other_dir")
        val dedup = LocalBookImporter.importFromStream(
            input = ByteArrayInputStream(epubBytes),
            displayName = "same.epub",
            targetDir = otherDir,
            existingBySha256 = mapOf(result.meta.sha256 to result.copiedFile),
        )
        assertTrue(dedup.deduplicated)
        assertEquals(result.copiedFile.canonicalPath, dedup.copiedFile.canonicalPath)
        assertEquals(0, otherDir.listFiles()?.size ?: 0)
    }

    @Test
    fun rejectsMaliciousZipSlipAndOversizedOrEmptyStreamsWithoutLeavingFiles() {
        val targetDir = tempFolder.newFolder("clean_dir")
        val badZip = ByteArrayOutputStream().apply {
            ZipOutputStream(this, StandardCharsets.UTF_8).use { zos ->
                zos.putNextEntry(ZipEntry("../pwn.txt"))
                zos.write("nope".toByteArray())
                zos.closeEntry()
            }
        }.toByteArray()

        try {
            LocalBookImporter.importFromStream(ByteArrayInputStream(badZip), "evil.epub", targetDir)
            fail("Expected ZipSecurityException")
        } catch (_: ZipSecurityException) {
            // expected
        }
        assertEquals("Malicious import must leave no files behind", 0, targetDir.listFiles()?.size ?: 0)

        try {
            LocalBookImporter.importFromStream(ByteArrayInputStream(ByteArray(0)), "empty.txt", targetDir)
            fail("Expected LocalBookException")
        } catch (_: LocalBookException) {
            // expected
        }
        assertEquals(0, targetDir.listFiles()?.size ?: 0)

        try {
            LocalBookImporter.importFromStream(
                input = ByteArrayInputStream("0123456789abcdef".toByteArray()),
                displayName = "big.txt",
                targetDir = targetDir,
                maxImportBytes = 8L,
            )
            fail("Expected LocalBookException")
        } catch (_: LocalBookException) {
            // expected
        }
        assertEquals(0, targetDir.listFiles()?.size ?: 0)
    }

    private fun buildMinimalEpub(title: String): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out, StandardCharsets.UTF_8).use { zos ->
            fun add(path: String, text: String) {
                zos.putNextEntry(ZipEntry(path))
                zos.write(text.toByteArray(Charsets.UTF_8))
                zos.closeEntry()
            }
            add("META-INF/container.xml", "<container><rootfiles><rootfile full-path=\"content.opf\"/></rootfiles></container>")
            add(
                "content.opf",
                """
                <package version="2.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/"><dc:title>$title</dc:title></metadata>
                  <manifest><item id="c1" href="ch1.xhtml" media-type="application/xhtml+xml"/></manifest>
                  <spine><itemref idref="c1"/></spine>
                </package>
                """.trimIndent(),
            )
            add("ch1.xhtml", "<html><body><p>欢迎阅读。</p></body></html>")
        }
        return out.toByteArray()
    }
}
