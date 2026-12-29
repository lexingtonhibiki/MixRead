package io.mixread.source.local

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.util.regex.PatternSyntaxException
import kotlin.math.min

/**
 * Pure Kotlin/JDK streaming TXT book parser.
 *
 * - Detects UTF-8 BOM, strict UTF-8, UTF-16LE/BE, UTF-32LE/BE, and GB18030/GBK.
 * - Indexes chapter boundaries strictly by raw byte offsets in fixed-size chunks
 *   so 20 MB+ TXT files never get loaded into heap memory.
 * - Reads individual chapters with zero-copy byte-range random access.
 */
object TxtBookParser {

    private const val DETECTION_HEAD_BYTES = 64 * 1024
    private const val DETECTION_PROBE_BYTES = 16 * 1024
    private const val SCAN_BUFFER_BYTES = 256 * 1024
    private const val RULE_SAMPLE_MAX_BYTES = 512 * 1024
    private const val RULE_SAMPLE_MAX_LINES = 2_000
    private const val MAX_LINE_DECODE_BYTES = 1024
    private const val DEFAULT_FALLBACK_CHUNK_BYTES = 32 * 1024
    private const val DEFAULT_MAX_CHAPTER_BYTES = 4L * 1024 * 1024
    private const val DEFAULT_MIN_GAP_BYTES_STRONG = 120L
    private const val MAX_HEADING_CHARS = 80

    private val UTF32_LE: Charset = runCatching { Charset.forName("UTF-32LE") }.getOrElse { Charsets.UTF_8 }
    private val UTF32_BE: Charset = runCatching { Charset.forName("UTF-32BE") }.getOrElse { Charsets.UTF_8 }
    private val GB_FALLBACK: Charset = runCatching { Charset.forName("GB18030") }
        .recoverCatching { Charset.forName("GBK") }
        .getOrElse { Charsets.ISO_8859_1 }

    val DEFAULT_TOC_RULES: List<TxtTocRuleDef> = listOf(
        TxtTocRuleDef(
            id = "zh-chapter",
            name = "中文章节/回/节/卷/序章/番外",
            chapterPattern = """^[ 　\t]{0,4}(?:序章|楔子|引子|前言|正文(?!完|结)|终章|后记|尾声|番外(?:\s|[:：]|[〇零一二两三四五六七八九十百千万\d]|$)|第\s{0,4}[\d〇零一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]{1,10}\s{0,4}(?:章|回(?!合|来|事|去)|节(?!课)|卷|集(?![合和])|部(?![分赛游])|篇(?!张)|话)).{0,40}$""",
            priority = 10,
        ),
        TxtTocRuleDef(
            id = "en-chapter",
            name = "English Chapter/Part/Section/Prologue",
            chapterPattern = """^[ 　\t]{0,4}(?:(?:Chapter|Part|Section|Volume|Book|Episode|CHAPTER|PART|SECTION|VOLUME|BOOK|EPISODE)\s+(?:\d+|[IVXLCDM]+)\b|(?:Prologue|Epilogue|PROLOGUE|EPILOGUE)(?:\s|$|[:：—\-])).{0,60}$""",
            priority = 20,
        ),
        TxtTocRuleDef(
            id = "zh-num-sep",
            name = "中文数字加分隔符",
            chapterPattern = """^[ 　\t]{0,4}[零一二两三四五六七八九十百千万壹贰叁肆伍陆柒捌玖拾佰仟]{1,8}章?[、.．:：_—\-].{1,36}$""",
            priority = 30,
        ),
        TxtTocRuleDef(
            id = "body-prefix",
            name = "正文 标题",
            chapterPattern = """^[ 　\t]{0,4}正文[ 　\t]{1,4}\S.{0,30}$""",
            priority = 40,
        ),
        TxtTocRuleDef(
            id = "arabic-num-sep",
            name = "阿拉伯数字加分隔符",
            chapterPattern = """^[ 　\t]{0,4}\d{1,5}[、.．:：_—\-].{1,36}$""",
            priority = 50,
        ),
    )

    data class DetectedEncoding(
        val charset: Charset,
        val bomLength: Int,
    )

    private data class CompiledRule(
        val def: TxtTocRuleDef,
        val regex: Regex,
        val isCustom: Boolean,
        val allowTightSpacing: Boolean,
    )

    private data class SampleLine(
        val startOffset: Long,
        val endOffset: Long,
        val text: String,
    )

    private data class HeadingHit(
        val startOffset: Long,
        val endOffset: Long,
        val title: String,
    )

    fun parse(
        file: File,
        sha256: String = "",
        titleOverride: String? = null,
        customRules: List<TxtTocRuleDef> = emptyList(),
        fallbackChunkBytes: Int = DEFAULT_FALLBACK_CHUNK_BYTES,
    ): LocalBookMeta {
        if (!file.isFile) {
            throw LocalBookException("TXT file does not exist: ${file.absolutePath}")
        }
        val encoding = detectEncoding(file)
        val chapters = indexChapters(
            file = file,
            encoding = encoding,
            customRules = customRules,
            fallbackChunkBytes = fallbackChunkBytes,
        )
        val resolvedTitle = titleOverride?.trim()?.takeIf { it.isNotEmpty() }
            ?: file.nameWithoutExtension.trim().ifEmpty { "未命名文本" }
        return LocalBookMeta(
            sha256 = sha256,
            format = LocalBookFormat.TXT,
            title = resolvedTitle,
            charsetName = encoding.charset.name(),
            localFilePath = file.absolutePath,
            fileSizeBytes = file.length(),
            chapters = chapters,
        )
    }

    fun detectCharset(file: File): Charset = detectEncoding(file).charset

    fun detectEncoding(file: File): DetectedEncoding {
        val fileLen = file.length()
        if (fileLen <= 0L) {
            return DetectedEncoding(Charsets.UTF_8, bomLength = 0)
        }
        RandomAccessFile(file, "r").use { raf ->
            val headSize = min(fileLen, DETECTION_HEAD_BYTES.toLong()).toInt()
            val head = ByteArray(headSize)
            raf.readFully(head)

            detectBom(head)?.let { return it }
            detectUtf16WithoutBom(head)?.let { return DetectedEncoding(it, bomLength = 0) }

            val headValidUtf8 = isStrictUtf8(head, trimLeadingCont = false, trimTrailingPartial = fileLen > headSize)
            if (!headValidUtf8) {
                return DetectedEncoding(GB_FALLBACK, bomLength = 0)
            }

            // If head was pure ASCII and the file is larger, probe mid/tail chunks so
            // GBK books with ASCII headers are still classified accurately.
            if (isPureAscii(head) && fileLen > headSize) {
                val tailStart = maxOf(headSize.toLong(), fileLen - DETECTION_PROBE_BYTES.toLong())
                val probeOffsets = buildList {
                    val mid = fileLen / 2L
                    if (mid >= headSize && mid + DETECTION_PROBE_BYTES < tailStart) {
                        add(mid)
                    }
                    if (tailStart < fileLen) {
                        add(tailStart)
                    }
                }
                for (offset in probeOffsets) {
                    val safeOffset = offset.coerceIn(0L, fileLen)
                    val len = min(DETECTION_PROBE_BYTES.toLong(), fileLen - safeOffset).toInt()
                    if (len <= 0) continue
                    val probe = ByteArray(len)
                    raf.seek(safeOffset)
                    raf.readFully(probe)
                    if (!isStrictUtf8(
                            probe,
                            trimLeadingCont = safeOffset > headSize.toLong(),
                            trimTrailingPartial = safeOffset + len < fileLen,
                        )
                    ) {
                        return DetectedEncoding(GB_FALLBACK, bomLength = 0)
                    }
                }
            }
            return DetectedEncoding(Charsets.UTF_8, bomLength = 0)
        }
    }

    fun indexChapters(
        file: File,
        encoding: DetectedEncoding = detectEncoding(file),
        customRules: List<TxtTocRuleDef> = emptyList(),
        fallbackChunkBytes: Int = DEFAULT_FALLBACK_CHUNK_BYTES,
    ): List<LocalBookChapter> {
        val fileLen = file.length()
        val scanStart = encoding.bomLength.toLong().coerceAtMost(fileLen)
        if (fileLen <= scanStart) {
            return emptyList()
        }

        val unitSize = codeUnitByteSize(encoding.charset)
        val compiledCustom = compileRules(customRules, isCustom = true)
        val compiledBuiltIn = compileRules(DEFAULT_TOC_RULES, isCustom = false)

        val sampleLines = readSampleLines(file, encoding.charset, unitSize, scanStart, fileLen)
        if (sampleLines.all { it.text.isBlank() }) {
            // Check whether the entire file is within the sample window and blank.
            val sampleEnd = sampleLines.lastOrNull()?.endOffset ?: scanStart
            if (sampleEnd >= fileLen) {
                return emptyList()
            }
        }

        val selectedRule = selectBestRule(compiledCustom, sampleLines)
            ?: selectBestRule(compiledBuiltIn, sampleLines)

        return if (selectedRule != null) {
            indexWithRule(file, encoding.charset, unitSize, scanStart, fileLen, selectedRule)
        } else {
            indexByChunk(file, encoding.charset, unitSize, scanStart, fileLen, fallbackChunkBytes)
        }
    }

    fun indexChapters(
        file: File,
        charset: Charset,
        customRules: List<TxtTocRuleDef> = emptyList(),
        fallbackChunkBytes: Int = DEFAULT_FALLBACK_CHUNK_BYTES,
    ): List<LocalBookChapter> {
        val detected = detectEncoding(file)
        val bomLen = if (detected.charset == charset) detected.bomLength else 0
        return indexChapters(
            file = file,
            encoding = DetectedEncoding(charset, bomLen),
            customRules = customRules,
            fallbackChunkBytes = fallbackChunkBytes,
        )
    }

    fun readChapter(
        file: File,
        chapter: LocalBookChapter,
        charset: Charset = detectCharset(file),
        includeTitle: Boolean = false,
        maxChapterBytes: Long = DEFAULT_MAX_CHAPTER_BYTES,
    ): LocalChapterContent {
        val fileLen = file.length()
        val start = chapter.startOffset.coerceIn(0L, fileLen)
        val end = chapter.endOffset.coerceIn(start, fileLen)
        val byteLen = end - start
        if (byteLen > maxChapterBytes) {
            throw LocalBookException(
                "TXT chapter '${chapter.title}' exceeds max readable size ($byteLen > $maxChapterBytes bytes)"
            )
        }
        val bytes = ByteArray(byteLen.toInt())
        if (bytes.isNotEmpty()) {
            RandomAccessFile(file, "r").use { raf ->
                raf.seek(start)
                raf.readFully(bytes)
            }
        }
        var text = String(bytes, charset)
        if (text.startsWith('\uFEFF')) {
            text = text.substring(1)
        }
        text = text.replace("\r\n", "\n").replace('\r', '\n')

        if (!includeTitle && text.isNotEmpty()) {
            val nl = text.indexOf('\n')
            if (nl >= 0) {
                val firstLine = cleanTitle(text.substring(0, nl))
                if (firstLine == chapter.title) {
                    text = text.substring(nl + 1).trimStart('\n')
                }
            }
        }
        return LocalChapterContent(
            index = chapter.index,
            title = chapter.title,
            text = text.trimEnd(),
        )
    }

    private fun readSampleLines(
        file: File,
        charset: Charset,
        unitSize: Int,
        scanStart: Long,
        fileLen: Long,
    ): List<SampleLine> {
        val sampleLimit = min(fileLen, scanStart + RULE_SAMPLE_MAX_BYTES)
        val lines = ArrayList<SampleLine>(min(RULE_SAMPLE_MAX_LINES, 256))
        forEachLineByByteOffset(file, charset, unitSize, scanStart, sampleLimit) { start, end, text ->
            lines.add(SampleLine(start, end, text))
            lines.size < RULE_SAMPLE_MAX_LINES
        }
        return lines
    }

    private fun compileRules(rules: List<TxtTocRuleDef>, isCustom: Boolean): List<CompiledRule> {
        return rules
            .filter { it.enabled && it.chapterPattern.isNotBlank() }
            .sortedBy { it.priority }
            .mapNotNull { def ->
                val regex = try {
                    Regex(def.chapterPattern)
                } catch (_: PatternSyntaxException) {
                    return@mapNotNull null
                }
                val allowTight = isCustom || def.id == "zh-chapter" || def.id == "en-chapter"
                CompiledRule(def = def, regex = regex, isCustom = isCustom, allowTightSpacing = allowTight)
            }
    }

    private fun selectBestRule(rules: List<CompiledRule>, sampleLines: List<SampleLine>): CompiledRule? {
        if (rules.isEmpty() || sampleLines.isEmpty()) return null

        // Pass 1: Strong confidence (>= 2 headings separated by >= DEFAULT_MIN_GAP_BYTES_STRONG bytes).
        var bestStrong: CompiledRule? = null
        var bestStrongCount = 1
        for (rule in rules) {
            val count = countMatches(rule, sampleLines, minGapBytes = DEFAULT_MIN_GAP_BYTES_STRONG)
            if (count > bestStrongCount) {
                bestStrongCount = count
                bestStrong = rule
            }
        }
        if (bestStrong != null) return bestStrong

        // Pass 2: Explicit chapter rules or custom rules on short stories where chapters
        // may be closer together than 120 bytes (still require non-empty body between matches).
        var bestShort: CompiledRule? = null
        var bestShortCount = 1
        for (rule in rules) {
            if (!rule.allowTightSpacing) continue
            val count = countMatches(rule, sampleLines, minGapBytes = 1L, requireBodyBetween = true)
            if (count > bestShortCount) {
                bestShortCount = count
                bestShort = rule
            }
        }
        if (bestShort != null) return bestShort

        // Pass 3: Single explicit heading (e.g., short excerpt containing only "第一章 ...").
        for (rule in rules) {
            if (!rule.allowTightSpacing) continue
            if (countMatches(rule, sampleLines, minGapBytes = 0L) == 1) {
                return rule
            }
        }
        return null
    }

    private fun countMatches(
        rule: CompiledRule,
        sampleLines: List<SampleLine>,
        minGapBytes: Long,
        requireBodyBetween: Boolean = false,
    ): Int {
        var count = 0
        var lastMatchEnd = -1L
        var sawBodySinceLast = false
        for (line in sampleLines) {
            val trimmed = cleanTitle(line.text)
            if (trimmed.isEmpty()) continue
            val matches = trimmed.length <= MAX_HEADING_CHARS && rule.regex.containsMatchIn(line.text)
            if (matches) {
                val gapOk = lastMatchEnd < 0L || (line.startOffset - lastMatchEnd) >= minGapBytes
                val bodyOk = !requireBodyBetween || lastMatchEnd < 0L || sawBodySinceLast
                if (gapOk && bodyOk) {
                    count++
                    lastMatchEnd = line.endOffset
                    sawBodySinceLast = false
                }
            } else if (lastMatchEnd >= 0L) {
                sawBodySinceLast = true
            }
        }
        return count
    }

    private fun indexWithRule(
        file: File,
        charset: Charset,
        unitSize: Int,
        scanStart: Long,
        fileLen: Long,
        rule: CompiledRule,
    ): List<LocalBookChapter> {
        val headings = ArrayList<HeadingHit>()
        var firstNonBlankOffset = -1L
        var pendingBodySinceLastHeading = false

        forEachLineByByteOffset(file, charset, unitSize, scanStart, fileLen) { start, end, text ->
            val cleaned = cleanTitle(text)
            if (cleaned.isNotEmpty()) {
                if (firstNonBlankOffset < 0L) {
                    firstNonBlankOffset = start
                }
                val isHeading = cleaned.length <= MAX_HEADING_CHARS && rule.regex.containsMatchIn(text)
                if (isHeading) {
                    // Collapse consecutive duplicate TOC-style lines with no body between them
                    // only when the exact previous heading has no body at all AND this looks like
                    // a pure table-of-contents block? Keep explicit distinct headings separated by
                    // body; if back-to-back with no body, still allow only if the text differs?
                    // Actually, keeping all distinct headings except exact duplicate adjacent lines
                    // prevents losing short chapters while avoiding "第一章\n第一章".
                    val prev = headings.lastOrNull()
                    if (prev == null || pendingBodySinceLastHeading || prev.title != cleaned) {
                        headings.add(HeadingHit(start, end, cleaned))
                        pendingBodySinceLastHeading = false
                    }
                } else {
                    pendingBodySinceLastHeading = true
                }
            }
            true
        }

        if (headings.isEmpty()) {
            return indexByChunk(file, charset, unitSize, scanStart, fileLen, DEFAULT_FALLBACK_CHUNK_BYTES)
        }

        val chapters = ArrayList<LocalBookChapter>(headings.size + 1)
        var nextIndex = 0
        if (firstNonBlankOffset in scanStart until headings.first().startOffset) {
            chapters.add(
                LocalBookChapter(
                    index = nextIndex++,
                    title = "前言",
                    startOffset = scanStart,
                    endOffset = headings.first().startOffset,
                )
            )
        }
        for (i in headings.indices) {
            val current = headings[i]
            val endOffset = if (i + 1 < headings.size) headings[i + 1].startOffset else fileLen
            chapters.add(
                LocalBookChapter(
                    index = nextIndex++,
                    title = current.title,
                    startOffset = current.startOffset,
                    endOffset = endOffset,
                )
            )
        }
        return chapters
    }

    private fun indexByChunk(
        file: File,
        charset: Charset,
        unitSize: Int,
        scanStart: Long,
        fileLen: Long,
        fallbackChunkBytes: Int,
    ): List<LocalBookChapter> {
        val targetBytes = fallbackChunkBytes.coerceAtLeast(4 * 1024).toLong()
        val chapters = ArrayList<LocalBookChapter>()
        var chunkStart = scanStart
        var lastLineEnd = scanStart
        var chunkHasContent = false

        forEachLineByByteOffset(file, charset, unitSize, scanStart, fileLen) { _, end, text ->
            if (text.isNotBlank()) chunkHasContent = true
            lastLineEnd = end
            if (chunkHasContent && (end - chunkStart) >= targetBytes) {
                val index = chapters.size
                chapters.add(
                    LocalBookChapter(
                        index = index,
                        title = "第 ${index + 1} 节",
                        startOffset = chunkStart,
                        endOffset = end,
                    )
                )
                chunkStart = end
                chunkHasContent = false
            }
            true
        }

        if (chunkHasContent && lastLineEnd > chunkStart) {
            val index = chapters.size
            val title = if (chapters.isEmpty()) "全文" else "第 ${index + 1} 节"
            chapters.add(
                LocalBookChapter(
                    index = index,
                    title = title,
                    startOffset = chunkStart,
                    endOffset = fileLen,
                )
            )
        }
        return chapters
    }

    /**
     * Streams lines across [rangeStart, rangeEnd) with exact raw byte offsets and bounded heap.
     * Oversized single lines are decoded up to [MAX_LINE_DECODE_BYTES] for heading inspection
     * while preserving their true end byte offset.
     */
    private fun forEachLineByByteOffset(
        file: File,
        charset: Charset,
        unitSize: Int,
        rangeStart: Long,
        rangeEnd: Long,
        onLine: (startOffset: Long, endOffset: Long, text: String) -> Boolean,
    ) {
        if (rangeEnd <= rangeStart) return
        val isBigEndian = charset == Charsets.UTF_16BE || charset == UTF32_BE
        RandomAccessFile(file, "r").use { raf ->
            raf.seek(rangeStart)
            val buf = ByteArray(SCAN_BUFFER_BYTES)
            val lineOut = ByteArrayOutputStream(256)
            var fileOffset = rangeStart
            var lineStart = rangeStart
            var lineTruncated = false
            var carryLen = 0
            var keepGoing = true

            while (keepGoing && fileOffset + carryLen < rangeEnd) {
                val remaining = rangeEnd - (fileOffset + carryLen)
                val toRead = min((buf.size - carryLen).toLong(), remaining).toInt()
                if (toRead <= 0) break
                val read = raf.read(buf, carryLen, toRead)
                if (read <= 0) break

                val total = carryLen + read
                val alignedTotal = (total / unitSize) * unitSize
                var i = 0
                while (i < alignedTotal) {
                    val code = readAsciiUnit(buf, i, unitSize, isBigEndian)
                    if (code == '\n'.code) {
                        val lineEnd = fileOffset + i + unitSize
                        val decoded = decodeCandidate(lineOut.toByteArray(), charset, unitSize, lineTruncated)
                        lineOut.reset()
                        lineTruncated = false
                        keepGoing = onLine(lineStart, lineEnd, decoded)
                        lineStart = lineEnd
                        if (!keepGoing) break
                    } else if (code != '\r'.code) {
                        if (lineOut.size() < MAX_LINE_DECODE_BYTES) {
                            val remainCap = MAX_LINE_DECODE_BYTES - lineOut.size()
                            if (remainCap >= unitSize) {
                                lineOut.write(buf, i, unitSize)
                            } else {
                                lineTruncated = true
                            }
                        } else {
                            lineTruncated = true
                        }
                    }
                    i += unitSize
                }

                fileOffset += alignedTotal
                carryLen = total - alignedTotal
                if (carryLen > 0) {
                    System.arraycopy(buf, alignedTotal, buf, 0, carryLen)
                }
            }

            if (keepGoing && (lineOut.size() > 0 || lineStart < rangeEnd)) {
                val decoded = decodeCandidate(lineOut.toByteArray(), charset, unitSize, lineTruncated)
                if (decoded.isNotEmpty() || lineStart < rangeEnd) {
                    onLine(lineStart, rangeEnd, decoded)
                }
            }
        }
    }

    private fun readAsciiUnit(buf: ByteArray, offset: Int, unitSize: Int, isBigEndian: Boolean): Int {
        return when (unitSize) {
            1 -> buf[offset].toInt() and 0xFF
            2 -> {
                val b0 = buf[offset].toInt() and 0xFF
                val b1 = buf[offset + 1].toInt() and 0xFF
                if (isBigEndian) {
                    if (b0 == 0) b1 else -1
                } else {
                    if (b1 == 0) b0 else -1
                }
            }
            4 -> {
                val b0 = buf[offset].toInt() and 0xFF
                val b1 = buf[offset + 1].toInt() and 0xFF
                val b2 = buf[offset + 2].toInt() and 0xFF
                val b3 = buf[offset + 3].toInt() and 0xFF
                if (isBigEndian) {
                    if (b0 == 0 && b1 == 0 && b2 == 0) b3 else -1
                } else {
                    if (b1 == 0 && b2 == 0 && b3 == 0) b0 else -1
                }
            }
            else -> buf[offset].toInt() and 0xFF
        }
    }

    private fun decodeCandidate(raw: ByteArray, charset: Charset, unitSize: Int, truncated: Boolean): String {
        if (raw.isEmpty()) return ""
        val effectiveLen = if (truncated && unitSize == 1 && charset == Charsets.UTF_8) {
            trimIncompleteUtf8Tail(raw, raw.size)
        } else {
            raw.size
        }
        return String(raw, 0, effectiveLen, charset)
    }

    private fun codeUnitByteSize(charset: Charset): Int = when (charset) {
        Charsets.UTF_16LE, Charsets.UTF_16BE, Charsets.UTF_16 -> 2
        UTF32_LE, UTF32_BE -> 4
        else -> 1
    }

    private fun detectBom(bytes: ByteArray): DetectedEncoding? {
        if (bytes.size >= 4) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            val b2 = bytes[2].toInt() and 0xFF
            val b3 = bytes[3].toInt() and 0xFF
            if (b0 == 0xFF && b1 == 0xFE && b2 == 0x00 && b3 == 0x00) {
                return DetectedEncoding(UTF32_LE, 4)
            }
            if (b0 == 0x00 && b1 == 0x00 && b2 == 0xFE && b3 == 0xFF) {
                return DetectedEncoding(UTF32_BE, 4)
            }
        }
        if (bytes.size >= 3) {
            if ((bytes[0].toInt() and 0xFF) == 0xEF &&
                (bytes[1].toInt() and 0xFF) == 0xBB &&
                (bytes[2].toInt() and 0xFF) == 0xBF
            ) {
                return DetectedEncoding(Charsets.UTF_8, 3)
            }
        }
        if (bytes.size >= 2) {
            val b0 = bytes[0].toInt() and 0xFF
            val b1 = bytes[1].toInt() and 0xFF
            if (b0 == 0xFF && b1 == 0xFE) return DetectedEncoding(Charsets.UTF_16LE, 2)
            if (b0 == 0xFE && b1 == 0xFF) return DetectedEncoding(Charsets.UTF_16BE, 2)
        }
        return null
    }

    private fun detectUtf16WithoutBom(bytes: ByteArray): Charset? {
        val sampleLen = (bytes.size / 2) * 2
        if (sampleLen < 4) return null
        val pairs = sampleLen / 2
        var evenNull = 0
        var oddNull = 0
        var i = 0
        while (i < sampleLen) {
            if (bytes[i].toInt() == 0) evenNull++
            if (bytes[i + 1].toInt() == 0) oddNull++
            i += 2
        }
        val evenRatio = evenNull.toDouble() / pairs
        val oddRatio = oddNull.toDouble() / pairs
        return when {
            oddRatio > 0.25 && evenRatio < 0.05 -> Charsets.UTF_16LE
            evenRatio > 0.25 && oddRatio < 0.05 -> Charsets.UTF_16BE
            else -> null
        }
    }

    private fun isPureAscii(bytes: ByteArray): Boolean {
        for (b in bytes) {
            if ((b.toInt() and 0x80) != 0) return false
        }
        return true
    }

    private fun isStrictUtf8(
        bytes: ByteArray,
        trimLeadingCont: Boolean,
        trimTrailingPartial: Boolean,
    ): Boolean {
        var start = 0
        if (trimLeadingCont) {
            var skipped = 0
            while (start < bytes.size && skipped < 3 && (bytes[start].toInt() and 0xC0) == 0x80) {
                start++
                skipped++
            }
        }
        val end = if (trimTrailingPartial) trimIncompleteUtf8Tail(bytes, bytes.size) else bytes.size
        if (end <= start) return true
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        return try {
            decoder.decode(ByteBuffer.wrap(bytes, start, end - start))
            true
        } catch (_: Exception) {
            false
        }
    }

    private fun trimIncompleteUtf8Tail(bytes: ByteArray, length: Int): Int {
        if (length <= 0) return 0
        var i = length - 1
        var contCount = 0
        while (i >= 0 && contCount < 3 && (bytes[i].toInt() and 0xC0) == 0x80) {
            i--
            contCount++
        }
        if (i < 0) return length
        val lead = bytes[i].toInt() and 0xFF
        val expected = when (lead) {
            in 0xC2..0xDF -> 2
            in 0xE0..0xEF -> 3
            in 0xF0..0xF4 -> 4
            else -> return length
        }
        return if (length - i < expected) i else length
    }

    private fun cleanTitle(raw: String): String {
        return raw.removePrefix("\uFEFF")
            .replace('\u00A0', ' ')
            .replace('\u3000', ' ')
            .trim()
    }
}
