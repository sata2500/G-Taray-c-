package com.gtarayici.browser.downloads.manager

import java.io.File
import java.io.RandomAccessFile
import kotlin.random.Random
import kotlinx.coroutines.CancellationException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class FileCopyTest {
    private fun temp(bytes: ByteArray? = null): File = File.createTempFile("filecopy", ".bin").apply {
        deleteOnExit()
        bytes?.let { writeBytes(it) }
    }

    @Test
    fun copiesTheWholeFileInChunksAndReportsProgress() {
        // Parça boyutuna tam bölünmeyen bir boyut: son parça da yazılmalı.
        val data = Random(7).nextBytes(1_000_003)
        val source = temp(data)
        val target = temp()
        val reports = mutableListOf<Float>()
        val copied = RandomAccessFile(target, "rw").use { FileCopy.copy(source, it.channel, { f -> reports += f }, chunkBytes = 64 * 1024) }
        assertEquals(data.size.toLong(), copied)
        assertArrayEquals(data, target.readBytes())
        assertEquals(1f, reports.last(), 0f)
        assertTrue("ilerleme geri gitmemeli: $reports", reports.zipWithNext().all { (a, b) -> b > a })
        assertTrue("her parçada bildirilmeli: ${reports.size}", reports.size >= 10)
    }

    @Test
    fun emptyFileStillReportsDone() {
        val target = temp()
        val reports = mutableListOf<Float>()
        val copied = RandomAccessFile(target, "rw").use { FileCopy.copy(temp(ByteArray(0)), it.channel, { f -> reports += f }) }
        assertEquals(0L, copied)
        assertEquals(listOf(1f), reports)
    }

    @Test
    fun stopsWhenCancelled() {
        val source = temp(ByteArray(512 * 1024))
        val target = temp()
        var chunks = 0
        try {
            RandomAccessFile(target, "rw").use { FileCopy.copy(source, it.channel, isActive = { chunks++ < 2 }, chunkBytes = 64 * 1024) }
            fail("durdurulmalıydı")
        } catch (_: CancellationException) {
        }
        assertEquals(2L * 64 * 1024, target.length())
    }
}
