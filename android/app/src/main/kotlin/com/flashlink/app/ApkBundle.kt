package com.flashlink.app

import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** A complete APK set, not a misleading base-only APK. No private app data. */
internal object ApkBundle {
    const val MAX_BYTES = 1_000_000_000L
    fun write(output: File, base: File, splits: List<File>) {
        val parts = listOf("base.apk" to base) + splits.sortedBy { it.name }.map { it.name to it }
        require(parts.map { it.first }.distinct().size == parts.size)
        require(parts.all { (name,file) -> name.endsWith(".apk") && '/' !in name && '\\' !in name && file.isFile && file.canRead() })
        val sizes = parts.map { it.second.length() }
        require(sizes.fold(0L) { n,size -> Math.addExact(n,size) } <= MAX_BYTES) { "APK set exceeds the 1 GB sharing limit" }
        ZipOutputStream(output.outputStream().buffered()).use { archive ->
            archive.setLevel(0)
            parts.forEachIndexed { index,(name,file) ->
                val entry = ZipEntry(name).apply { time = 0L }
                archive.putNextEntry(entry)
                val copied = file.inputStream().buffered().use { it.copyTo(archive,262144) }
                check(copied == sizes[index] && file.length() == sizes[index]) { "Application changed while exporting" }
                archive.closeEntry()
            }
        }
    }
}
