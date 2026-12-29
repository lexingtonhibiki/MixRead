package io.mixread.source.local

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.charset.Charset

class TxtBookParserTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun utf8WithBomIndexesChineseChaptersAndReadsRandomlyWithoutBomLeak() {
        val text = buildString {
            append("这是一段简短的开篇简介。\n\n")
            append("序章 风起云涌\n")
            append("山雨欲来风满楼。\n")
            append("主角推开了木门。\n\n")
            append("第一章 初入江湖\n")
            append("长街尽头灯火通明。\n")
            append("他握紧手中的长剑。\n\n")
            append("第二回 客栈夜话\n")
            append("雨声淅沥，茶香袅袅。\n\n")
            append("番外：十年后\n")
            append("故人重逢，一笑泯恩仇。\n")
        }
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val file = writeBytes("novel_utf8_bom.txt", bom + text.toByteArray(Charsets.UTF_8))

        val meta = TxtBookParser.parse(file, sha256 = "abc")
        assertEquals("UTF-8", meta.charsetName)
        assertEquals(
            listOf("前言", "序章 风起云涌", "第一章 初入江湖", "第二回 客栈夜话", "番外：十年后"),
            meta.chapters.map { it.title },
        )
        assertEquals(3L, meta.chapters.first().startOffset)

        val ch2 = TxtBookParser.readChapter(file, meta.chapters[2], Charsets.UTF_8)
        assertEquals("长街尽头灯火通明。\n他握紧手中的长剑。", ch2.text)
        assertFalse(ch2.text.contains('\uFEFF'))

        val ch2WithTitle = TxtBookParser.readChapter(file, meta.chapters[2], Charsets.UTF_8, includeTitle = true)
        assertTrue(ch2WithTitle.text.startsWith("第一章 初入江湖\n"))

        val preface = TxtBookParser.readChapter(file, meta.chapters[0], Charsets.UTF_8)
        assertEquals("这是一段简短的开篇简介。", preface.text)
        assertFalse(preface.text.contains('\uFEFF'))
    }

    @Test
    fun gbkAndAsciiHeaderGbkAreDetectedAndDecodedAccurately() {
        val gbk = Charset.forName("GBK")
        val content = buildString {
            append("第一章 青山依旧\r\n")
            append("夕阳西下，断肠人在天涯。\r\n".repeat(10))
            append("第二章 几度夕阳红\r\n")
            append("江水东流，英雄如梦。\r\n".repeat(10))
        }
        val file = writeBytes("gbk_novel.txt", content.toByteArray(gbk))

        val detected = TxtBookParser.detectCharset(file)
        assertTrue("Expected GB18030 or GBK, got ${detected.name()}", detected.name().startsWith("GB"))

        val meta = TxtBookParser.parse(file)
        assertEquals(listOf("第一章 青山依旧", "第二章 几度夕阳红"), meta.chapters.map { it.title })
        val ch1 = TxtBookParser.readChapter(file, meta.chapters[0], detected)
        assertTrue(ch1.text.contains("夕阳西下，断肠人在天涯。"))
        assertFalse(ch1.text.contains("\r"))

        // GBK file with >64KB pure ASCII preface before Chinese GBK bytes.
        val asciiHeader = ("Intro line for English preface.\n").repeat(2_200) // ~70 KB
        val gbkBody = "第一章 远方来客\n中文正文测试。\n第二章 尾声\n再见。\n"
        val out = ByteArrayOutputStream()
        out.write(asciiHeader.toByteArray(Charsets.US_ASCII))
        out.write(gbkBody.toByteArray(gbk))
        val mixedFile = writeBytes("ascii_then_gbk.txt", out.toByteArray())
        val mixedDetected = TxtBookParser.detectCharset(mixedFile)
        assertTrue("Expected GB18030/GBK for ASCII-prefixed GBK, got ${mixedDetected.name()}", mixedDetected.name().startsWith("GB"))
    }

    @Test
    fun utf16LeAndBeWithBomParseProperly() {
        val content = "第一章 晨雾\n鸟鸣山更幽。\n\n第二章 暮色\n明月松间照。\n"
        val leBom = byteArrayOf(0xFF.toByte(), 0xFE.toByte())
        val beBom = byteArrayOf(0xFE.toByte(), 0xFF.toByte())

        val leFile = writeBytes("utf16le.txt", leBom + content.toByteArray(Charsets.UTF_16LE))
        val leMeta = TxtBookParser.parse(leFile)
        assertEquals("UTF-16LE", leMeta.charsetName)
        assertEquals(listOf("第一章 晨雾", "第二章 暮色"), leMeta.chapters.map { it.title })
        assertEquals("明月松间照。", TxtBookParser.readChapter(leFile, leMeta.chapters[1], Charsets.UTF_16LE).text)

        val beFile = writeBytes("utf16be.txt", beBom + content.toByteArray(Charsets.UTF_16BE))
        val beMeta = TxtBookParser.parse(beFile)
        assertEquals("UTF-16BE", beMeta.charsetName)
        assertEquals(listOf("第一章 晨雾", "第二章 暮色"), beMeta.chapters.map { it.title })
        assertEquals("鸟鸣山更幽。", TxtBookParser.readChapter(beFile, beMeta.chapters[0], Charsets.UTF_16BE).text)
    }

    @Test
    fun englishChaptersAndCustomRulesWorkWithInvalidRegexIgnored() {
        val english = """
            Prologue
            Before the storm arrived, the harbor slept quietly.

            Chapter 1: Departure
            She packed two coats and a faded notebook.

            Chapter 2: Open Water
            By noon the coastline had vanished behind gray mist.
        """.trimIndent()
        val enFile = writeBytes("english.txt", english.toByteArray(Charsets.UTF_8))
        val enMeta = TxtBookParser.parse(enFile)
        assertEquals(listOf("Prologue", "Chapter 1: Departure", "Chapter 2: Open Water"), enMeta.chapters.map { it.title })

        val custom = """
            ### 启程
            第一段正文。
            ### 抵达
            第二段正文。
        """.trimIndent()
        val customFile = writeBytes("custom.txt", custom.toByteArray(Charsets.UTF_8))
        val rules = listOf(
            TxtTocRuleDef(id = "bad", name = "Broken", chapterPattern = "[unclosed(", priority = 1),
            TxtTocRuleDef(id = "hash", name = "Hash Heading", chapterPattern = "^###\\s+.+$", priority = 2),
        )
        val customMeta = TxtBookParser.parse(customFile, customRules = rules)
        assertEquals(listOf("### 启程", "### 抵达"), customMeta.chapters.map { it.title })
        assertEquals("第二段正文。", TxtBookParser.readChapter(customFile, customMeta.chapters[1], Charsets.UTF_8).text)
    }

    @Test
    fun shortStoryWithoutChaptersProducesSingleChapterAndLongTextChunksCleanly() {
        val shortStory = "那年冬天雪下得很大。\n我们围在炉边听老人讲过去的事。\n火光摇曳，夜很安静。"
        val shortFile = writeBytes("short_story.txt", shortStory.toByteArray(Charsets.UTF_8))
        val shortMeta = TxtBookParser.parse(shortFile)
        assertEquals(1, shortMeta.chapters.size)
        assertEquals("全文", shortMeta.chapters[0].title)
        assertEquals(shortStory, TxtBookParser.readChapter(shortFile, shortMeta.chapters[0], Charsets.UTF_8).text)

        val longParagraph = "无章回的长篇随笔段落，包含多字节中文字符，确保按行安全分块。\n"
        val longText = longParagraph.repeat(200) // ~18 KB UTF-8
        val longFile = writeBytes("long_no_headings.txt", longText.toByteArray(Charsets.UTF_8))
        val longMeta = TxtBookParser.parse(longFile, fallbackChunkBytes = 4 * 1024)
        assertTrue("Expected >= 3 virtual chunks, got ${longMeta.chapters.size}", longMeta.chapters.size >= 3)
        val rebuilt = longMeta.chapters.joinToString("\n") {
            TxtBookParser.readChapter(longFile, it, Charsets.UTF_8).text
        }
        assertEquals(longText.trimEnd(), rebuilt)
        assertFalse(rebuilt.contains('\uFFFD'))
    }

    @Test
    fun streamingIndexHandlesMultiMegabyteFileAccurately() {
        val file = tempFolder.newFile("big_2mb.txt")
        val chapterCount = 120
        val lineBody = "这是一段用于测试流式字节偏移索引的中文小说正文内容，绝不整本读入内存。\n".repeat(180)
        file.bufferedWriter(Charsets.UTF_8).use { writer ->
            for (i in 1..chapterCount) {
                writer.write("第${i}章 章节标题${i}\n")
                writer.write(lineBody)
            }
        }
        assertTrue("File should exceed 2 MB", file.length() > 2L * 1024 * 1024)

        val meta = TxtBookParser.parse(file)
        assertEquals(chapterCount, meta.chapters.size)
        assertEquals("第1章 章节标题1", meta.chapters.first().title)
        assertEquals("第60章 章节标题60", meta.chapters[59].title)
        assertEquals("第120章 章节标题120", meta.chapters.last().title)

        val mid = TxtBookParser.readChapter(file, meta.chapters[59], Charsets.UTF_8)
        assertTrue(mid.text.startsWith("这是一段用于测试流式字节偏移索引"))
        assertFalse(mid.text.contains('\uFFFD'))
    }

    @Test
    fun emptyAndWhitespaceFilesReturnNoChapters() {
        val empty = writeBytes("empty.txt", ByteArray(0))
        val blanks = writeBytes("blanks.txt", "   \n\t\r\n  ".toByteArray(Charsets.UTF_8))
        assertTrue(TxtBookParser.parse(empty).chapters.isEmpty())
        assertTrue(TxtBookParser.parse(blanks).chapters.isEmpty())
    }

    private fun writeBytes(name: String, bytes: ByteArray): File {
        val f = tempFolder.newFile(name)
        f.writeBytes(bytes)
        return f
    }
}
