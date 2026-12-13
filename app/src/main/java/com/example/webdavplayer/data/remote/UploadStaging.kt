package com.example.webdavplayer.data.remote

import com.thegrizzlylabs.sardineandroid.impl.SardineException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.asRequestBody
import okhttp3.Response
import okio.Buffer
import okio.Source
import okio.buffer
import okio.sink
import java.io.File
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Bounded-memory staging; cancellation observed after every blocking read and before starting PUT. */
internal suspend fun uploadStaged(
    client: OkHttpClient,
    url: String,
    source: Source,
    expectedSize: Long?,
    contentType: String,
) {
    currentCoroutineContext().ensureActive()
    val temp = File.createTempFile("upload_", ".bin")
    try {
        temp.sink().buffer().use { sink ->
            val buffer = Buffer()
            var copied = 0L
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = source.read(buffer, 64L * 1024)
                currentCoroutineContext().ensureActive()
                if (count == -1L) break
                if (count == 0L) continue
                sink.write(buffer, count)
                copied += count
            }
            if (expectedSize != null && expectedSize >= 0) {
                check(copied == expectedSize) { "上传源长度与声明长度不一致，尚未发送远端请求" }
            }
        }
        currentCoroutineContext().ensureActive()
        val request = Request.Builder().url(url).put(temp.asRequestBody(contentType.toMediaType())).build()
        client.newCall(request).awaitUpload().use { response ->
            if (!response.isSuccessful) throw SardineException("PUT failed", response.code, response.message)
        }
    } finally {
        temp.delete()
    }
}

private suspend fun Call.awaitUpload(): Response = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    if (!continuation.isActive) return@suspendCancellableCoroutine
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            if (continuation.isActive) continuation.resumeWithException(e)
        }
        override fun onResponse(call: Call, response: Response) {
            continuation.resume(response) { response.close() }
        }
    })
}
