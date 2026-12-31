package com.m5devs.libreshare.export

import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class DownloadsExporterTest {

    @get:Rule
    val temporaryFolder = TemporaryFolder()

    @Test
    fun copiesFileIntoDownloadsFolder() {
        val source = temporaryFolder.newFile("source.bin").apply { writeBytes(BYTES) }
        val directory = File(temporaryFolder.root, "LibreShare")

        val target = DownloadsExporter.exportToDirectory(source, "holiday.jpg", directory)

        assertEquals("holiday.jpg", target.name)
        assertEquals(directory, target.parentFile)
        assertArrayEquals(BYTES, target.readBytes())
        assertTrue(source.exists())
    }

    @Test
    fun doesNotOverwriteExistingFile() {
        val source = temporaryFolder.newFile("source.bin").apply { writeBytes(BYTES) }
        val directory = File(temporaryFolder.root, "LibreShare")
        val first = DownloadsExporter.exportToDirectory(source, "holiday.jpg", directory)

        val second = DownloadsExporter.exportToDirectory(source, "holiday.jpg", directory)

        assertEquals("holiday (1).jpg", second.name)
        assertArrayEquals(BYTES, first.readBytes())
        assertArrayEquals(BYTES, second.readBytes())
    }

    @Test
    fun keepsPrivateCopyWhenDirectoryCannotBeCreated() {
        val source = temporaryFolder.newFile("source.bin").apply { writeBytes(BYTES) }
        val blocker = temporaryFolder.newFile("blocked")
        val directory = File(blocker, "LibreShare")

        val failure = runCatching {
            DownloadsExporter.exportToDirectory(source, "holiday.jpg", directory)
        }

        assertTrue(failure.isFailure)
        assertArrayEquals(BYTES, source.readBytes())
    }

    private companion object {
        val BYTES = byteArrayOf(1, 2, 3, 4, 5)
    }
}
