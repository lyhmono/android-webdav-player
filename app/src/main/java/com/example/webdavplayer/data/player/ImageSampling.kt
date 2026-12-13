package com.example.webdavplayer.data.player

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream

/** 图片预览预算：不把整个响应放进 byte[]，ARGB_8888 目标像素最多约 16 MiB。 */
internal object ImageSampling {
    const val MAX_ENCODED_BYTES = 32L * 1024 * 1024
    const val MAX_EDGE = 2048
    const val MAX_PIXELS = 4_194_304L

    fun fits(width: Int, height: Int): Boolean =
        width > 0 && height > 0 && width <= MAX_EDGE && height <= MAX_EDGE &&
            width.toLong() * height <= MAX_PIXELS

    fun sampleSize(width: Int, height: Int): Int {
        if (width <= 0 || height <= 0) throw IOException("图片尺寸无效")
        var sample = 1
        while (!fits(
                ((width.toLong() + sample - 1) / sample).toInt(),
                ((height.toLong() + sample - 1) / sample).toInt(),
            )) {
            sample *= 2
        }
        return sample
    }

    fun copyLimited(input: InputStream, output: OutputStream, checkActive: () -> Unit) {
        val buffer = ByteArray(16 * 1024)
        var total = 0L
        while (true) {
            checkActive()
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            if (total > MAX_ENCODED_BYTES) throw IOException("图片文件过大")
            output.write(buffer, 0, count)
        }
        checkActive()
    }
}
