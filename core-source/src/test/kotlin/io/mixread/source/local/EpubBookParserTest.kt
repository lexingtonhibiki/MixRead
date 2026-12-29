package io.mixread.source.local

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset
import java.nio.charset.StandardCharsets
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class EpubBookParserTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun parsesMinimalValidEpub2WithChineseNcxEntitiesCoverAndInlineImages() {
        val fakeCover = byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3)
        val fakeFig = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 4, 5, 6)
        val epubBytes = buildZip(
            "mimetype" to "application/epub+zip".toByteArray(Charsets.US_ASCII),
            "META-INF/container.xml" to """
                <?xml version="1.0" encoding="UTF-8"?>
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles>
                    <rootfile full-path="OEBPS/content.opf" media-type="application/oebps-package+xml"/>
                  </rootfiles>
                </container>
            """.trimIndent().toByteArray(Charsets.UTF_8),
            "OEBPS/content.opf" to """
                <?xml version="1.0" encoding="UTF-8"?>
                <package xmlns="http://www.idpf.org/2007/opf" version="2.0" unique-identifier="uid">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>山海夜行录</dc:title>
                    <dc:creator>林深</dc:creator>
                    <dc:language>zh-CN</dc:language>
                    <dc:publisher>纸韵社</dc:publisher>
                    <dc:description>&lt;p&gt;一部中文&amp;nbsp;EPUB2 测试书&lt;/p&gt;</dc:description>
                    <meta name="cover" content="cover-img"/>
                  </metadata>
                  <manifest>
                    <item id="ncx" href="toc.ncx" media-type="application/x-dtbncx+xml"/>
                    <item id="cover-img" href="Images/cover.jpg" media-type="image/jpeg"/>
                    <item id="fig1" href="Images/map.png" media-type="image/png"/>
                    <item id="ch1" href="Text/ch1.xhtml" media-type="application/xhtml+xml"/>
                    <item id="ch2" href="Text/ch2.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine toc="ncx">
                    <itemref idref="ch1"/>
                    <itemref idref="ch2"/>
                  </spine>
                </package>
            """.trimIndent().toByteArray(Charsets.UTF_8),
            "OEBPS/toc.ncx" to """
                <?xml version="1.0" encoding="UTF-8"?>
                <ncx xmlns="http://www.daisy.org/z3986/2005/ncx/" version="2005-1">
                  <navMap>
                    <navPoint id="n1" playOrder="1">
                      <navLabel><text>第一章 雨夜归人</text></navLabel>
                      <content src="Text/ch1.xhtml"/>
                    </navPoint>
                    <navPoint id="n2" playOrder="2">
                      <navLabel><text>第二章 古寺灯影</text></navLabel>
                      <content src="Text/ch2.xhtml#sec1"/>
                    </navPoint>
                  </navMap>
                </ncx>
            """.trimIndent().toByteArray(Charsets.UTF_8),
            "OEBPS/Text/ch1.xhtml" to """
                <?xml version="1.0" encoding="UTF-8"?>
                <html xmlns="http://www.w3.org/1999/xhtml">
                  <head><title>ignored</title><style>p { color: red; }</style></head>
                  <body>
                    <h1>第一章 雨夜归人</h1>
                    <p>窗外雨声&mdash;&mdash;&ldquo;你好&rdquo;&nbsp;&#x4e2d;文实体。</p>
                    <p>第一行<br/>第二行</p>
                    <img src="../Images/map.png" alt="古镇地图"/>
                    <script>alert('skip me');</script>
                  </body>
                </html>
            """.trimIndent().toByteArray(Charsets.UTF_8),
            "OEBPS/Text/ch2.xhtml" to """
                <html xmlns="http://www.w3.org/1999/xhtml">
                  <body><p id="sec1">灯火摇曳。</p></body>
                </html>
            """.trimIndent().toByteArray(Charsets.UTF_8),
            "OEBPS/Images/cover.jpg" to fakeCover,
            "OEBPS/Images/map.png" to fakeFig,
        )
        val file = writeBytes("sample_v2.epub", epubBytes)

        val meta = EpubBookParser.parse(file, sha256 = "deadbeef")
        assertEquals(LocalBookFormat.EPUB, meta.format)
        assertEquals("山海夜行录", meta.title)
        assertEquals("林深", meta.author)
        assertEquals("zh-CN", meta.language)
        assertEquals("纸韵社", meta.publisher)
        assertEquals("一部中文 EPUB2 测试书", meta.description)
        assertEquals("OEBPS/Images/cover.jpg", meta.coverEntryPath)
        assertEquals(listOf("第一章 雨夜归人", "第二章 古寺灯影"), meta.chapters.map { it.title })

        val coverBytes = EpubBookParser.readCoverBytes(file, meta.coverEntryPath!!)
        assertArrayEquals(fakeCover, coverBytes)

        val ch1 = EpubBookParser.readChapter(file, meta.chapters[0])
        assertEquals(
            "窗外雨声——“你好” 中文实体。\n第一行\n第二行",
            ch1.text,
        )
        assertFalse(ch1.text.contains("alert"))
        assertFalse(ch1.text.contains("color: red"))
        assertEquals(1, ch1.images.size)
        assertEquals("OEBPS/Images/map.png", ch1.images[0].resolvedZipPath)
        assertEquals("古镇地图", ch1.images[0].alt)

        val ch1WithTitle = EpubBookParser.readChapter(file, meta.chapters[0], includeTitle = true)
        assertTrue(ch1WithTitle.text.startsWith("第一章 雨夜归人\n"))
    }

    @Test
    fun parsesMinimalValidEpub3WithNavXhtmlAndSvgImage() {
        val fakeCover = byteArrayOf(1, 3, 5, 7)
        val epubBytes = buildZip(
            "mimetype" to "application/epub+zip".toByteArray(Charsets.US_ASCII),
            "META-INF/container.xml" to """
                <container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container">
                  <rootfiles><rootfile full-path="EPUB/package.opf"/></rootfiles>
                </container>
            """.trimIndent().toByteArray(Charsets.UTF_8),
            "EPUB/package.opf" to """
                <package xmlns="http://www.idpf.org/2007/opf" version="3.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>星辰航路</dc:title>
                    <dc:creator>周航</dc:creator>
                  </metadata>
                  <manifest>
                    <item id="nav" href="nav.xhtml" media-type="application/xhtml+xml" properties="nav"/>
                    <item id="cov" href="img/cover.png" media-type="image/png" properties="cover-image"/>
                    <item id="art" href="img/ship.png" media-type="image/png"/>
                    <item id="c1" href="text/c1.xhtml" media-type="application/xhtml+xml"/>
                    <item id="c2" href="text/c2.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine>
                    <itemref idref="nav" linear="no"/>
                    <itemref idref="c1"/>
                    <itemref idref="c2"/>
                  </spine>
                </package>
            """.trimIndent().toByteArray(Charsets.UTF_8),
            "EPUB/nav.xhtml" to """
                <html xmlns="http://www.w3.org/1999/xhtml" xmlns:epub="http://www.idpf.org/2007/ops">
                  <body>
                    <nav epub:type="toc">
                      <ol>
                        <li><a href="text/c1.xhtml#s1">节标题（应被无锚点覆盖）</a></li>
                        <li><a href="text/c1.xhtml">第一章 离港</a></li>
                        <li><a href="text/c2.xhtml">第二章 深空</a></li>
                      </ol>
                    </nav>
                  </body>
                </html>
            """.trimIndent().toByteArray(Charsets.UTF_8),
            "EPUB/text/c1.xhtml" to """
                <html xmlns="http://www.w3.org/1999/xhtml" xmlns:xlink="http://www.w3.org/1999/xlink">
                  <body>
                    <p>引擎点火完成。</p>
                    <svg><image xlink:href="../img/ship.png"/></svg>
                  </body>
                </html>
            """.trimIndent().toByteArray(Charsets.UTF_8),
            "EPUB/text/c2.xhtml" to """
                <html xmlns="http://www.w3.org/1999/xhtml">
                  <body><p>前方是无垠星海。</p></body>
                </html>
            """.trimIndent().toByteArray(Charsets.UTF_8),
            "EPUB/img/cover.png" to fakeCover,
            "EPUB/img/ship.png" to byteArrayOf(9, 8, 7),
        )
        val file = writeBytes("sample_v3.epub", epubBytes)
        val meta = EpubBookParser.parse(file)
        assertEquals("星辰航路", meta.title)
        assertEquals("EPUB/img/cover.png", meta.coverEntryPath)
        assertEquals(listOf("第一章 离港", "第二章 深空"), meta.chapters.map { it.title })

        val ch1 = EpubBookParser.readChapter(file, meta.chapters[0])
        assertEquals("引擎点火完成。", ch1.text)
        assertEquals(1, ch1.images.size)
        assertEquals("EPUB/img/ship.png", ch1.images[0].resolvedZipPath)
    }

    @Test
    fun decodesGbkDeclaredEpubXml() {
        val gbk = Charset.forName("GBK")
        val epubBytes = buildZip(
            "META-INF/container.xml" to """
                <?xml version="1.0" encoding="UTF-8"?>
                <container><rootfiles><rootfile full-path="content.opf"/></rootfiles></container>
            """.trimIndent().toByteArray(Charsets.UTF_8),
            "content.opf" to """
                <?xml version="1.0" encoding="GBK"?>
                <package version="2.0">
                  <metadata xmlns:dc="http://purl.org/dc/elements/1.1/">
                    <dc:title>旧版编码书</dc:title>
                  </metadata>
                  <manifest>
                    <item id="c1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                  </manifest>
                  <spine><itemref idref="c1"/></spine>
                </package>
            """.trimIndent().toByteArray(gbk),
            "ch1.xhtml" to """
                <?xml version="1.0" encoding="GBK"?>
                <html><body><p>你好，老朋友。</p></body></html>
            """.trimIndent().toByteArray(gbk),
        )
        val file = writeBytes("gbk.epub", epubBytes)
        val meta = EpubBookParser.parse(file)
        assertEquals("旧版编码书", meta.title)
        val ch1 = EpubBookParser.readChapter(file, meta.chapters[0])
        assertEquals("你好，老朋友。", ch1.text)
    }

    @Test
    fun rejectsZipSlipEntriesAndEscapingPaths() {
        val maliciousNames = listOf(
            "../evil.txt",
            "OEBPS/../../etc/passwd",
            "%2e%2e/evil.txt",
            "%252e%252e%252fevil.txt",
            "OEBPS\\..\\..\\windows\\system32\\cmd.exe",
            "/etc/passwd",
        )
        for ((idx, badName) in maliciousNames.withIndex()) {
            val badZip = writeBytes(
                "bad_$idx.epub",
                buildZip(
                    "META-INF/container.xml" to "<container><rootfiles><rootfile full-path=\"content.opf\"/></rootfiles></container>".toByteArray(),
                    badName to "pwn".toByteArray(),
                ),
            )
            assertThrowsSecurity("Should reject Zip Slip entry: $badName") {
                EpubBookParser.parse(badZip)
            }
        }

        // Also reject root-escaping href inside chapter <img>.
        val badImgEpub = writeBytes(
            "bad_img.epub",
            buildZip(
                "META-INF/container.xml" to "<container><rootfiles><rootfile full-path=\"OEBPS/content.opf\"/></rootfiles></container>".toByteArray(),
                "OEBPS/content.opf" to """
                    <package><metadata/><manifest>
                      <item id="c1" href="ch1.xhtml" media-type="application/xhtml+xml"/>
                    </manifest><spine><itemref idref="c1"/></spine></package>
                """.trimIndent().toByteArray(),
                "OEBPS/ch1.xhtml" to "<html><body><p>ok</p><img src=\"../../etc/passwd\"/></body></html>".toByteArray(),
            ),
        )
        val meta = EpubBookParser.parse(badImgEpub)
        assertThrowsSecurity("Should reject archive-escaping image src") {
            EpubBookParser.readChapter(badImgEpub, meta.chapters[0])
        }
    }

    @Test
    fun rejectsZipBombByCompressionRatioAndSizeLimits() {
        val hugeRepetitive = ByteArray(1024 * 1024) { 'A'.code.toByte() } // compresses >500x
        val bombZip = writeBytes(
            "bomb.epub",
            buildZip(
                "META-INF/container.xml" to "<container><rootfiles><rootfile full-path=\"content.opf\"/></rootfiles></container>".toByteArray(),
                "content.opf" to """
                    <package><metadata/><manifest>
                      <item id="c1" href="bomb.xhtml" media-type="application/xhtml+xml"/>
                    </manifest><spine><itemref idref="c1"/></spine></package>
                """.trimIndent().toByteArray(),
                "bomb.xhtml" to hugeRepetitive,
            ),
        )
        val meta = EpubBookParser.parse(bombZip)
        assertThrowsSecurity("Should reject high compression ratio zip bomb") {
            EpubBookParser.readChapter(bombZip, meta.chapters[0])
        }

        // Single-entry byte limit enforcement.
        assertThrowsSecurity("Should reject entry exceeding maxSingleEntryBytes") {
            EpubBookParser.readChapter(
                bombZip,
                meta.chapters[0],
                limits = EpubBookParser.Limits(maxSingleEntryBytes = 4096, maxCompressionRatio = 10_000.0),
            )
        }

        // Max entry count enforcement.
        assertThrowsSecurity("Should reject archive exceeding maxEntries") {
            EpubBookParser.parse(bombZip, limits = EpubBookParser.Limits(maxEntries = 2))
        }
    }

    @Test
    fun missingContainerThrowsLocalBookException() {
        val zip = writeBytes("not_epub.zip", buildZip("hello.txt" to "hi".toByteArray()))
        try {
            EpubBookParser.parse(zip)
            fail("Expected LocalBookException")
        } catch (e: LocalBookException) {
            assertNotNull(e.message)
        }
    }

    private fun assertThrowsSecurity(message: String, block: () -> Unit) {
        try {
            block()
            fail(message)
        } catch (_: ZipSecurityException) {
            // expected
        }
    }

    private fun buildZip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out, StandardCharsets.UTF_8).use { zos ->
            zos.setLevel(Deflater.BEST_COMPRESSION)
            for ((name, data) in entries) {
                zos.putNextEntry(ZipEntry(name))
                zos.write(data)
                zos.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun writeBytes(name: String, bytes: ByteArray): File {
        val f = tempFolder.newFile(name)
        f.writeBytes(bytes)
        return f
    }
}
