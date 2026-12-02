package io.legado.app.help.storage

import java.io.File
import java.util.zip.CRC32
import java.util.zip.CheckedInputStream
import java.util.zip.ZipFile

internal fun extractLocalBackupArchive(archive: File, destination: File, recognizedNames: Set<String>) {
    ZipFile(archive).use { zip ->
        val root = destination.canonicalFile.toPath()
        val entries = zip.entries().asSequence().filter { entry ->
            if (!File(destination, entry.name).canonicalFile.toPath().startsWith(root)) {
                throw SecurityException("备份 ZIP 中的路径超出临时目录")
            }
            !entry.isDirectory && entry.name in recognizedNames
        }.toList()
        require(entries.isNotEmpty()) { "ZIP 中没有可恢复的备份文件" }
        require(entries.map { it.name }.toSet().size == entries.size) { "备份 ZIP 中存在重复文件" }
        check(destination.mkdirs() || destination.isDirectory) { "无法创建恢复临时目录" }
        for (entry in entries) {
            val checksum = CRC32()
            val size = CheckedInputStream(zip.getInputStream(entry), checksum).use { input ->
                File(destination, entry.name).outputStream().use { input.copyTo(it) }
            }
            require(size == entry.size && checksum.value == entry.crc) { "备份 ZIP 数据校验失败" }
        }
    }
}
