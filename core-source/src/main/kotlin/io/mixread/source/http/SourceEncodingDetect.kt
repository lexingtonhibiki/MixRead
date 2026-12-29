package io.mixread.source.http

import org.jsoup.Jsoup
import java.io.File
import java.nio.ByteBuffer
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction

/**
 * Pure-Kotlin charset detector avoiding ICU4J dependency.
 * Checks BOM -> HTML meta charset -> strict UTF-8 validation -> GB18030 fallback.
 */
@Suppress("unused")
object SourceEncodingDetect {

    private val headTagRegex = Regex("(?i)<head[^>]*>[\\s\\S]*?</head>")

    fun removeUtf8Bom(bytes: ByteArray): ByteArray {
        return if (
            bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) {
            bytes.copyOfRange(3, bytes.size)
        } else {
            bytes
        }
    }

    fun getHtmlEncode(bytes: ByteArray): String {
        if (bytes.isEmpty()) return "UTF-8"
        detectBom(bytes)?.let { return it }

        runCatching {
            val sampleLen = minOf(bytes.size, 8192)
            val asciiSample = String(bytes, 0, sampleLen, Charsets.ISO_8859_1)
            val headHtml = headTagRegex.find(asciiSample)?.value ?: asciiSample
            val doc = Jsoup.parseBodyFragment(headHtml)
            for (meta in doc.getElementsByTag("meta")) {
                val charsetAttr = meta.attr("charset").trim()
                if (charsetAttr.isNotEmpty() && isValidCharset(charsetAttr)) {
                    return charsetAttr
                }
                if (meta.attr("http-equiv").equals("content-type", ignoreCase = true)) {
                    val content = meta.attr("content")
                    val idx = content.indexOf("charset=", ignoreCase = true)
                    val candidate = if (idx >= 0) {
                        content.substring(idx + 8).substringBefore(';').trim().trim('"', '\'')
                    } else {
                        ""
                    }
                    if (candidate.isNotEmpty() && isValidCharset(candidate)) {
                        return candidate
                    }
                }
            }
        }

        return getEncode(bytes)
    }

    fun getEncode(bytes: ByteArray): String {
        if (bytes.isEmpty()) return "UTF-8"
        detectBom(bytes)?.let { return it }
        if (isValidUtf8(bytes)) return "UTF-8"
        return if (isValidCharset("GB18030")) "GB18030" else "UTF-8"
    }

    fun getEncode(file: File): String {
        if (!file.exists()) return "UTF-8"
        val sample = file.inputStream().use { input ->
            val buf = ByteArray(minOf(file.length().coerceAtLeast(0L).toInt(), 16 * 1024))
            val read = input.read(buf)
            if (read <= 0) ByteArray(0) else buf.copyOf(read)
        }
        return getEncode(sample)
    }

    fun detectBom(bytes: ByteArray): String? {
        if (bytes.size >= 3 &&
            bytes[0] == 0xEF.toByte() &&
            bytes[1] == 0xBB.toByte() &&
            bytes[2] == 0xBF.toByte()
        ) return "UTF-8"
        if (bytes.size >= 2) {
            if (bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte()) return "UTF-16LE"
            if (bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte()) return "UTF-16BE"
        }
        return null
    }

    private fun isValidCharset(name: String): Boolean =
        runCatching { Charset.isSupported(name) }.getOrDefault(false)

    private fun isValidUtf8(bytes: ByteArray): Boolean {
        return runCatching {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes))
            true
        }.getOrDefault(false)
    }
}
