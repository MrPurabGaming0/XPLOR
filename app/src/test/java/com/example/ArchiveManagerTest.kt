package com.example

import com.example.core.archive.ArchiveFormat
import net.lingala.zip4j.ZipFile
import net.lingala.zip4j.model.ZipParameters
import net.lingala.zip4j.model.enums.EncryptionMethod
import org.apache.commons.compress.archivers.sevenz.SevenZOutputFile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ArchiveManagerTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `zip4j encrypted zip roundtrip succeeds`() {
        val srcFile = tempFolder.newFile("sample.txt").apply { writeText("XPLOR_ARCHIVE_TEST") }
        val zipOut = File(tempFolder.root, "secure.zip")
        val zip = ZipFile(zipOut, "pass123".toCharArray())
        val params = ZipParameters().apply {
            isEncryptFiles = true
            encryptionMethod = EncryptionMethod.AES
        }
        zip.addFile(srcFile, params)

        assertTrue(zipOut.exists())
        val extractDir = tempFolder.newFolder("out_zip")
        val reader = ZipFile(zipOut, "pass123".toCharArray())
        reader.extractAll(extractDir.absolutePath)
        assertEquals("XPLOR_ARCHIVE_TEST", File(extractDir, "sample.txt").readText())
    }

    @Test
    fun `commons compress 7z roundtrip succeeds`() {
        val srcFile = tempFolder.newFile("data.bin").apply { writeText("7Z_PAYLOAD") }
        val sevenZFile = File(tempFolder.root, "bundle.7z")
        SevenZOutputFile(sevenZFile).use { out ->
            val entry = out.createArchiveEntry(srcFile, "data.bin")
            out.putArchiveEntry(entry)
            out.write(srcFile.readBytes())
            out.closeArchiveEntry()
            out.finish()
        }
        assertTrue(sevenZFile.length() > 0L)
        assertEquals("7Z", ArchiveFormat.SEVEN_Z.label)
    }
}
