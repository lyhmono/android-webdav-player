package com.example.webdavplayer.data.remote

import com.example.webdavplayer.domain.model.AuthType
import com.example.webdavplayer.domain.model.ServerConfig
import com.example.webdavplayer.domain.model.TrustedCert
import com.example.webdavplayer.domain.repository.TrustedCertRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.Credentials
import okhttp3.OkHttpClient
import okhttp3.Request
import okio.Buffer
import okio.Source
import okio.Timeout
import org.junit.Assert.*
import org.junit.Test
import java.io.BufferedInputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.net.URI
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicReference
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class WebDavSecurityIntegrationTest {
    private val clients = CopyOnWriteArrayList<OkHttpClient>()

    @org.junit.After fun releaseClients() {
        var first: Throwable? = null
        clients.forEach { client ->
            try {
                client.dispatcher.cancelAll()
                client.connectionPool.evictAll()
                client.dispatcher.executorService.shutdownNow()
                check(client.dispatcher.executorService.awaitTermination(2, TimeUnit.SECONDS)) {
                    "HTTP fixture client executor failed to stop within 2 seconds"
                }
            } catch (error: Throwable) {
                if (first == null) first = error else first!!.addSuppressed(error)
            }
        }
        first?.let { throw it }
    }

    @Test(timeout = 15000) fun actualSessionRestrictsBasicToOriginalOriginAcrossRedirectAndArbitraryUri() = runBlocking {
        LoopbackServer().use { first -> LoopbackServer().use { second ->
            val seen = CopyOnWriteArrayList<Pair<String, String?>>()
            first.handler = { exchange ->
                seen += exchange.requestURI.path to exchange.requestHeaders.getFirst("Authorization")
                when (exchange.requestURI.path) {
                    "/same" -> exchange.redirect("${first.url}/ok")
                    "/cross" -> exchange.redirect("${second.url}/foreign")
                    else -> exchange.reply(200, "ok")
                }
            }
            val foreignAuth = AtomicReference<String?>("not-called")
            second.handler = { exchange -> foreignAuth.set(exchange.requestHeaders.getFirst("Authorization")); exchange.reply(200, "ok") }
            val session = session(first.url, AuthType.BASIC)
            val client = session.httpClient()
            client.newCall(Request.Builder().url("${first.url}/same").build()).execute().use { assertEquals(200, it.code) }
            client.newCall(Request.Builder().url("${first.url}/cross").build()).execute().use { assertEquals(200, it.code) }
            assertEquals(Credentials.basic("synthetic-user", "synthetic-password"), seen.first { it.first == "/ok" }.second)
            assertNull(foreignAuth.get())
            foreignAuth.set("not-called")
            client.newCall(Request.Builder().url("${second.url}/direct").header("Authorization", "Basic caller-supplied").build())
                .execute().use { assertEquals(200, it.code) }
            assertNull(foreignAuth.get())
        } }
    }

    @Test(timeout = 15000) fun propfindNamesRoundTripToActualGetRequestTargets() = runBlocking {
        LoopbackServer().use { server ->
            val names = listOf("A+B.mp4", "encoded%2Bplus.mp4", "A%20B.mp4", "literal%25.mp4", "%E4%B8%AD%E6%96%87.mp4")
            val requested = AtomicReference<String?>()
            server.handler = { exchange ->
                if (exchange.requestMethod == "PROPFIND") {
                    exchange.responseHeaders.set("Content-Type", "application/xml; charset=utf-8")
                    val responses = (listOf("/dav/") + names.map { "/dav/$it" }).joinToString("") { href ->
                        "<d:response><d:href>$href</d:href><d:propstat><d:prop><d:resourcetype/><d:getcontentlength>1</d:getcontentlength><d:getcontenttype>video/mp4</d:getcontenttype></d:prop><d:status>HTTP/1.1 200 OK</d:status></d:propstat></d:response>"
                    }
                    exchange.reply(207, "<?xml version=\"1.0\"?><d:multistatus xmlns:d=\"DAV:\">$responses</d:multistatus>")
                } else { requested.set(exchange.requestURI.rawPath); exchange.reply(200, "x") }
            }
            val session = session("${server.url}/dav")
            val listed = session.listDirectory("/")
            assertEquals(listOf("A+B.mp4", "encoded+plus.mp4", "A B.mp4", "literal%.mp4", "中文.mp4"), listed.map { it.name })
            val expectedTargets = listOf("/dav/A%2BB.mp4", "/dav/encoded%2Bplus.mp4", "/dav/A%20B.mp4", "/dav/literal%25.mp4", "/dav/%E4%B8%AD%E6%96%87.mp4")
            listed.zip(expectedTargets).forEach { (file, expected) ->
                session.openStream("/${file.name}").use { it.read(Buffer(), 1) }
                assertEquals(expected, requested.get())
            }
        }
    }

    @Test(timeout = 15000) fun encodedSeparatorsAndDotSegmentsAreRefusedBeforeAnOperationCanTargetAnotherResource() {
        listOf("/dav/A%2FB.mp4", "/dav/A%5CB.mp4", "/dav/%2e%2e", "/dav/%00bad").forEach { href ->
            try { WebDavPath.nameFromHref(href); fail("Expected unsafe href rejection") } catch (_: IllegalArgumentException) { }
        }
    }

    @Test(timeout = 15000) fun cancellationDuringStagingNeverSendsPut() = runBlocking {
        LoopbackServer().use { server ->
            val puts = AtomicInteger()
            server.handler = { exchange -> puts.incrementAndGet(); exchange.reply(201, "") }
            val session = session(server.url)
            val entered = CompletableDeferred<Unit>()
            val release = CountDownLatch(1)
            val source = object : Source {
                override fun read(sink: Buffer, byteCount: Long): Long {
                    entered.complete(Unit)
                    check(release.await(5, TimeUnit.SECONDS))
                    sink.writeUtf8("partial")
                    return 7
                }
                override fun timeout() = Timeout.NONE
                override fun close() = Unit
            }
            val job = launch(Dispatchers.IO) { session.upload("/cancelled.mp4", source, null) }
            try {
                withTimeout(5000) { entered.await() }
                job.cancel()
            } finally { release.countDown() }
            withTimeout(5000) { job.join() }
            assertTrue(job.isCancelled)
            assertEquals(0, puts.get())
        }
    }

    @Test(timeout = 15000) fun successfulUploadSendsExactStagedBytesAndWrongLengthSendsNothing() = runBlocking {
        LoopbackServer().use { server ->
            val bodies = CopyOnWriteArrayList<String>()
            server.handler = { exchange -> bodies += exchange.requestBody.bufferedReader().readText(); exchange.reply(201, "") }
            val session = session(server.url)
            session.upload("/ok.txt", Buffer().writeUtf8("synthetic payload"), 17)
            assertEquals(listOf("synthetic payload"), bodies)
            try { session.upload("/bad.txt", Buffer().writeUtf8("short"), 10); fail("Length mismatch expected") }
            catch (_: IllegalStateException) { }
            assertEquals(1, bodies.size)
        }
    }

    private suspend fun session(url: String, auth: AuthType = AuthType.NONE) = SardineWebDavClient(
        OkHttpClient.Builder()
            .addInterceptor { chain ->
                chain.withConnectTimeout(3, TimeUnit.SECONDS)
                    .withReadTimeout(3, TimeUnit.SECONDS)
                    .withWriteTimeout(3, TimeUnit.SECONDS)
                    .proceed(chain.request())
            }
            .build(), object : TrustedCertRepository {
            override fun observeAll() = kotlinx.coroutines.flow.flowOf(emptyList<TrustedCert>())
            override suspend fun getByServer(serverId: String): List<TrustedCert> = emptyList()
            override suspend fun getFingerprints(serverId: String): List<String> = emptyList()
            override suspend fun add(cert: TrustedCert) = Unit
            override suspend fun remove(id: String) = Unit
            override suspend fun removeByServer(serverId: String) = Unit
        },
    ).connect(ServerConfig("test", "test", url, "synthetic-user", "synthetic-password", auth, false, 0))
        .also { clients += it.httpClient() }
}

/** HTTP/1.1 fixture using only java.base APIs visible to Android unit-test compilation.
 * One request per connection; Connection: close avoids a persistent-connection worker pool.
 * Input, body allocation, socket reads, accept, and worker shutdown all have explicit bounds.
 */
private class LoopbackServer : AutoCloseable {
    private val server = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1")).apply { soTimeout = 200 }
    private val active = AtomicReference<Socket?>()
    private val failure = AtomicReference<Throwable?>()
    @Volatile private var closing = false
    @Volatile var handler: (LoopbackExchange) -> Unit = { it.reply(200, "") }
    val url: String get() = "http://127.0.0.1:${server.localPort}"
    private val worker = Thread({ serve() }, "webdav-test-loopback").apply { isDaemon = true; start() }

    private fun serve() {
        try {
            while (!closing) {
                val socket = try { server.accept() } catch (_: SocketTimeoutException) { continue }
                active.set(socket)
                try {
                    socket.use {
                        if (!closing) {
                            it.soTimeout = 3000
                            val exchange = LoopbackExchange.read(it)
                            handler(exchange)
                            check(exchange.replied) { "HTTP fixture handler did not send a response" }
                        }
                    }
                } finally { active.compareAndSet(socket, null) }
            }
        } catch (error: Throwable) {
            if (!closing) failure.compareAndSet(null, error)
        }
    }

    override fun close() {
        closing = true
        var cleanupError: Throwable? = null
        fun clean(block: () -> Unit) {
            try { block() } catch (error: Throwable) {
                if (cleanupError == null) cleanupError = error else cleanupError!!.addSuppressed(error)
            }
        }
        clean { server.close() }
        clean { active.getAndSet(null)?.close() }
        clean { worker.join(2000); check(!worker.isAlive) { "HTTP fixture worker failed to stop within 2 seconds" } }
        val error = failure.get()
        if (error != null) {
            cleanupError?.let { error.addSuppressed(it) }
            throw AssertionError("HTTP fixture failed", error)
        }
        cleanupError?.let { throw it }
    }
}

private class LoopbackHeaders {
    private val values = mutableMapOf<String, String>()
    fun set(name: String, value: String) { values[name.lowercase(Locale.ROOT)] = value }
    fun getFirst(name: String): String? = values[name.lowercase(Locale.ROOT)]
    fun entries(): Set<Map.Entry<String, String>> = values.entries
}

private class LoopbackExchange(
    private val socket: Socket,
    val requestMethod: String,
    val requestURI: URI,
    val requestHeaders: LoopbackHeaders,
    val requestBody: ByteArrayInputStream,
) {
    val responseHeaders = LoopbackHeaders()
    var replied = false
        private set

    fun redirect(location: String) { responseHeaders.set("Location", location); reply(302, "") }
    fun reply(code: Int, body: String) {
        check(!replied)
        val bytes = body.toByteArray(Charsets.UTF_8)
        val reason = when (code) { 200 -> "OK"; 201 -> "Created"; 207 -> "Multi-Status"; 302 -> "Found"; else -> "Test" }
        responseHeaders.set("Content-Length", bytes.size.toString())
        responseHeaders.set("Connection", "close")
        val header = buildString {
            append("HTTP/1.1 $code $reason\r\n")
            responseHeaders.entries().forEach { (name, value) ->
                require(name.none { it == '\r' || it == '\n' } && value.none { it == '\r' || it == '\n' })
                append("$name: $value\r\n")
            }
            append("\r\n")
        }
        socket.getOutputStream().apply {
            write(header.toByteArray(Charsets.ISO_8859_1)); write(bytes); flush()
        }
        replied = true
    }

    companion object {
        private const val MAX_LINE = 8192
        private const val MAX_HEADERS = 64
        private const val MAX_BODY = 1024 * 1024

        fun read(socket: Socket): LoopbackExchange {
            val input = BufferedInputStream(socket.getInputStream())
            val requestLine = line(input).split(' ')
            require(requestLine.size == 3 && requestLine[2] == "HTTP/1.1") { "Invalid fixture request line" }
            val headers = LoopbackHeaders()
            var terminated = false
            repeat(MAX_HEADERS) {
                if (!terminated) {
                    val header = line(input)
                    if (header.isEmpty()) terminated = true else {
                        val colon = header.indexOf(':')
                        require(colon > 0) { "Invalid fixture header" }
                        val name = header.substring(0, colon)
                        require(headers.getFirst(name) == null) { "Duplicate fixture request header" }
                        headers.set(name, header.substring(colon + 1).trim())
                    }
                }
            }
            require(terminated) { "Too many fixture request headers" }
            if (headers.getFirst("Expect").equals("100-continue", true)) {
                socket.getOutputStream().apply { write("HTTP/1.1 100 Continue\r\n\r\n".toByteArray(Charsets.US_ASCII)); flush() }
            }
            val transfer = headers.getFirst("Transfer-Encoding")
            val length = headers.getFirst("Content-Length")
            require(transfer == null || length == null) { "Ambiguous request body framing" }
            val body = ByteArrayOutputStream()
            if (transfer != null) {
                require(transfer.equals("chunked", true)) { "Unsupported fixture body framing" }
                var chunks = 0
                while (true) {
                    require(++chunks <= 1024) { "Too many fixture chunks" }
                    val count = line(input).substringBefore(';').toInt(16)
                    require(count >= 0 && count <= MAX_BODY - body.size()) { "Fixture request body too large" }
                    if (count == 0) {
                        var trailerEnd = false
                        repeat(MAX_HEADERS) { if (!trailerEnd && line(input).isEmpty()) trailerEnd = true }
                        require(trailerEnd) { "Too many fixture trailers" }
                        break
                    }
                    copyExactly(input, body, count)
                    require(line(input).isEmpty()) { "Invalid fixture chunk terminator" }
                }
            } else if (length != null) {
                val count = length.toInt()
                require(count in 0..MAX_BODY) { "Fixture request body too large" }
                copyExactly(input, body, count)
            }
            return LoopbackExchange(socket, requestLine[0], URI(requestLine[1]), headers, ByteArrayInputStream(body.toByteArray()))
        }

        private fun line(input: BufferedInputStream): String {
            val bytes = ByteArrayOutputStream()
            while (bytes.size() < MAX_LINE) {
                val value = input.read()
                if (value < 0) throw EOFException("Fixture request ended before CRLF")
                if (value == 13) {
                    require(input.read() == 10) { "Invalid fixture HTTP line ending" }
                    return bytes.toString(Charsets.ISO_8859_1.name())
                }
                require(value != 10) { "Bare LF in fixture HTTP line" }
                bytes.write(value)
            }
            error("Fixture HTTP line too long")
        }

        private fun copyExactly(input: BufferedInputStream, output: ByteArrayOutputStream, count: Int) {
            var remaining = count
            val buffer = ByteArray(minOf(8192, maxOf(count, 1)))
            while (remaining > 0) {
                val read = input.read(buffer, 0, minOf(buffer.size, remaining))
                if (read < 0) throw EOFException("Fixture request body truncated")
                output.write(buffer, 0, read)
                remaining -= read
            }
        }
    }
}
