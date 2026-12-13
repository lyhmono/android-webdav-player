package com.example.webdavplayer.data.player

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.*
import org.junit.Test

class ImageSamplingTest {
    @Test fun highResolutionAndExtremeAspectImagesFitBudget() {
        listOf(12000 to 9000, Int.MAX_VALUE to 1, 1 to Int.MAX_VALUE, 2048 to 2048).forEach { (width, height) ->
            val sample = ImageSampling.sampleSize(width, height)
            assertTrue(sample > 0 && (sample and (sample - 1)) == 0)
            assertTrue(ImageSampling.fits(
                ((width.toLong() + sample - 1) / sample).toInt(),
                ((height.toLong() + sample - 1) / sample).toInt(),
            ))
        }
        assertEquals(8, ImageSampling.sampleSize(12000, 9000))
    }

    @Test fun invalidBoundsAreRejectedBeforeDecode() {
        listOf(0 to 10, 10 to -1).forEach { (width, height) ->
            try { ImageSampling.sampleSize(width, height); fail("invalid bounds") } catch (_: IOException) { }
        }
    }

    @Test fun streamCopyRejectsOversizeWithoutPublishingExtraBytes() {
        var remaining = ImageSampling.MAX_ENCODED_BYTES + 1
        val input = object : InputStream() {
            override fun read(): Int = error("bulk reads expected")
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (remaining == 0L) return -1
                return minOf(length.toLong(), remaining).toInt().also { remaining -= it }
            }
        }
        var written = 0L
        val output = object : java.io.OutputStream() {
            override fun write(value: Int) { written++ }
            override fun write(buffer: ByteArray, offset: Int, length: Int) { written += length }
        }
        try { ImageSampling.copyLimited(input, output) {}; fail("oversize stream") } catch (_: IOException) { }
        assertEquals(ImageSampling.MAX_ENCODED_BYTES, written)
    }

    @Test fun cancellationStopsBeforeAnyReadOrWrite() {
        val output = ByteArrayOutputStream()
        val cancellation = java.util.concurrent.CancellationException("cancelled")
        try {
            ImageSampling.copyLimited(ByteArrayInputStream(byteArrayOf(1)), output) { throw cancellation }
            fail("cancelled copy")
        } catch (error: java.util.concurrent.CancellationException) { assertSame(cancellation, error) }
        assertEquals(0, output.size())
    }
}
