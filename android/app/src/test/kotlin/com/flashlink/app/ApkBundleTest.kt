package com.flashlink.app
import org.junit.Test
import org.junit.Assert.*
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile

class ApkBundleTest {
    @Test fun archivesAllPartsWithDeterministicBytes() {
        val root = Files.createTempDirectory("flashlink-apk-set").toFile()
        try {
            val base = File(root,"source.apk").apply { writeBytes(byteArrayOf(1,2,3)) }
            val arm = File(root,"split_config.arm.apk").apply { writeBytes(byteArrayOf(4,5)) }
            val language = File(root,"split_config.en.apk").apply { writeBytes(byteArrayOf(6,7)) }
            val one = File(root,"one.apks"); val two = File(root,"two.apks")
            ApkBundle.write(one,base,listOf(language,arm))
            ApkBundle.write(two,base,listOf(arm,language))
            assertArrayEquals(one.readBytes(),two.readBytes())
            ZipFile(one).use { archive ->
                assertEquals(3,archive.size())
                for((name,source) in listOf("base.apk" to base,arm.name to arm,language.name to language)) {
                    assertArrayEquals(source.readBytes(),archive.getInputStream(archive.getEntry(name)).use { it.readBytes() })
                }
            }
        } finally { root.deleteRecursively() }
    }
    @Test fun duplicateNamesAreRejected() {
        val root = Files.createTempDirectory("flashlink-apk-duplicate").toFile()
        try {
            val base = File(root,"base.apk").apply { writeText("base") }
            assertTrue(runCatching { ApkBundle.write(File(root,"out.apks"),base,listOf(base)) }.isFailure)
        } finally { root.deleteRecursively() }
    }
}
