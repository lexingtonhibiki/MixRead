package io.mixread.core.lexicon

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.util.zip.GZIPInputStream

/**
 * Shared bounded GZIP and strict UTF-8 / BOM helpers (pure JVM, zero Android dependency).
 */
object MixReadGzipUtils {
    const val DEFAULT_MAX_COMPRESSED_BYTES = 1_048_576
    const val DEFAULT_MAX_DECOMPRESSED_BYTES = 2_097_152

    private val UTF8_BOM = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())

    fun isGzip(bytes: ByteArray): Boolean =
        bytes.size >= 2 &&
            (bytes[0].toInt() and 0xFF) == 0x1F &&
            (bytes[1].toInt() and 0xFF) == 0x8B

    /** Strictly strips a leading 3-byte UTF-8 BOM only when `bytes.size >= 3`. */
    fun stripUtf8Bom(bytes: ByteArray): ByteArray =
        if (bytes.size >= 3 &&
            bytes[0] == UTF8_BOM[0] &&
            bytes[1] == UTF8_BOM[1] &&
            bytes[2] == UTF8_BOM[2]
        ) {
            bytes.copyOfRange(3, bytes.size)
        } else {
            bytes
        }

    fun decompressBounded(
        bytes: ByteArray,
        maxCompressedBytes: Int = DEFAULT_MAX_COMPRESSED_BYTES,
        maxDecompressedBytes: Int = DEFAULT_MAX_DECOMPRESSED_BYTES,
    ): ByteArray {
        require(bytes.size in 1..maxCompressedBytes) {
            "压缩文件大小超出限制（最大 ${maxCompressedBytes / 1024} KB）"
        }
        require(isGzip(bytes)) { "文件不是有效的 GZIP 格式" }
        GZIPInputStream(ByteArrayInputStream(bytes)).use { input ->
            val out = ByteArrayOutputStream(minOf(bytes.size * 4, maxDecompressedBytes))
            val buffer = ByteArray(8192)
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                total += read
                if (total > maxDecompressedBytes) {
                    throw IllegalArgumentException(
                        "解压后数据超出限制（最大 ${maxDecompressedBytes / 1024} KB），已拦截防止炸弹文件",
                    )
                }
                out.write(buffer, 0, read)
            }
            return out.toByteArray()
        }
    }

    fun readBoundedStream(
        input: InputStream,
        maxBytes: Int = DEFAULT_MAX_DECOMPRESSED_BYTES,
    ): ByteArray {
        val out = ByteArrayOutputStream(minOf(16 * 1024, maxBytes))
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val read = input.read(buffer)
            if (read <= 0) break
            total += read
            if (total > maxBytes) {
                throw IllegalArgumentException("输入数据超出大小限制（最大 ${maxBytes / 1024} KB）")
            }
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    fun decodeUtf8Strict(bytes: ByteArray): String {
        val stripped = stripUtf8Bom(bytes)
        val decoder = Charsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
        val text = decoder.decode(ByteBuffer.wrap(stripped)).toString()
        return if (text.startsWith('\uFEFF')) text.substring(1) else text
    }
}
