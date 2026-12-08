package com.example.webdavplayer.data.remote

import com.example.webdavplayer.domain.exception.AuthFailException
import com.example.webdavplayer.domain.exception.CertUntrustedException
import com.example.webdavplayer.domain.exception.InvalidServerUrlException
import com.example.webdavplayer.domain.exception.NetworkTimeoutException
import com.example.webdavplayer.domain.exception.NetworkUnreachableException
import com.example.webdavplayer.domain.exception.WebDavNotFoundException
import com.example.webdavplayer.domain.exception.WebDavProtocolException
import com.thegrizzlylabs.sardineandroid.impl.SardineException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ConnectException
import java.net.MalformedURLException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/**
 * 按类型和状态码验证错误分类，覆盖握手后的读取超时与证书异常的区别。
 * 纯 JVM 用例只构造 JDK 与 Sardine 异常，不执行 Android 或真实网络请求。
 */
class WebDavErrorMapperTest {

    // ===== 幂等：领域异常不被二次包装 =====

    @Test
    fun translate_domainExceptionsAreReturnedAsIs() {
        val timeout = NetworkTimeoutException(NetworkTimeoutException.Stage.CONNECT)
        assertSame(timeout, WebDavErrorMapper.translate(timeout))

        val auth = AuthFailException("401")
        assertSame(auth, WebDavErrorMapper.translate(auth))

        val notFound = WebDavNotFoundException("404")
        assertSame(notFound, WebDavErrorMapper.translate(notFound))

        val protocol = WebDavProtocolException(503, "boom")
        assertSame(protocol, WebDavErrorMapper.translate(protocol))

        val invalid = InvalidServerUrlException("bad")
        assertSame(invalid, WebDavErrorMapper.translate(invalid))

        val cert = CertUntrustedException("aa", "issuer")
        assertSame(cert, WebDavErrorMapper.translate(cert))
    }

    // ===== HTTP 状态码 =====

    @Test
    fun translate_401And403BecomeAuthFail() {
        assertTrue(WebDavErrorMapper.translate(SardineException("unauth", 401, "Unauthorized")) is AuthFailException)
        assertTrue(WebDavErrorMapper.translate(SardineException("forbidden", 403, "Forbidden")) is AuthFailException)
    }

    @Test
    fun translate_404BecomesNotFound() {
        val mapped = WebDavErrorMapper.translate(SardineException("missing", 404, "Not Found"))
        assertTrue(mapped is WebDavNotFoundException)
    }

    @Test
    fun translate_5xxBecomesProtocolWithStatusCode() {
        val mapped = WebDavErrorMapper.translate(SardineException("server", 503, "Service Unavailable"))
        assertTrue(mapped is WebDavProtocolException)
        assertEquals(503, (mapped as WebDavProtocolException).statusCode)
    }

    @Test
    fun translate_other4xxBecomesProtocol() {
        val mapped = WebDavErrorMapper.translate(SardineException("conflict", 409, "Conflict"))
        assertTrue(mapped is WebDavProtocolException)
        assertEquals(409, (mapped as WebDavProtocolException).statusCode)
    }

    // ===== 超时阶段判定 =====

    @Test
    fun translate_connectTimeoutIsConnectStage() {
        val mapped = WebDavErrorMapper.translate(SocketTimeoutException("connect timed out"))
        assertTrue(mapped is NetworkTimeoutException)
        assertEquals(
            NetworkTimeoutException.Stage.CONNECT,
            (mapped as NetworkTimeoutException).stage,
        )
    }

    @Test
    fun translate_handshakeTimeoutIsHandshakeStage() {
        val mapped = WebDavErrorMapper.translate(SocketTimeoutException("handshake timed out"))
        assertEquals(
            NetworkTimeoutException.Stage.HANDSHAKE,
            (mapped as NetworkTimeoutException).stage,
        )
    }

    @Test
    fun translate_readTimeoutIsReadStageByDefault() {
        // OkHttp 的读超时文案是 "timeout" / "Read timed out"，都不含 connect/handshake/write。
        val mapped = WebDavErrorMapper.translate(SocketTimeoutException("timeout"))
        assertEquals(
            NetworkTimeoutException.Stage.READ,
            (mapped as NetworkTimeoutException).stage,
        )
    }

    @Test
    fun translate_wrappedTimeoutIsFoundThroughCauseChain() {
        val wrapped = IOException("wrapper", SocketTimeoutException("connect timed out"))
        val mapped = WebDavErrorMapper.translate(wrapped)
        assertEquals(
            NetworkTimeoutException.Stage.CONNECT,
            (mapped as NetworkTimeoutException).stage,
        )
    }

    // ===== DNS / 连接 / URL =====

    @Test
    fun translate_unknownHostBecomesUnreachable() {
        val mapped = WebDavErrorMapper.translate(UnknownHostException("nope.local"))
        assertTrue(mapped is NetworkUnreachableException)
    }

    @Test
    fun translate_connectExceptionBecomesUnreachable() {
        val mapped = WebDavErrorMapper.translate(ConnectException("Connection refused"))
        assertTrue(mapped is NetworkUnreachableException)
    }

    @Test
    fun translate_malformedUrlBecomesInvalidUrl() {
        val mapped = WebDavErrorMapper.translate(MalformedURLException("no protocol"))
        assertTrue(mapped is InvalidServerUrlException)
    }

    // ===== TLS =====

    @Test
    fun translate_nestedCertUntrustedIsUnwrapped() {
        // JSSE 会把 checkServerTrusted 抛出的 CertUntrustedException 包进 SSLHandshakeException。
        val original = CertUntrustedException("f00d", "CN=self-signed")
        val wrapped = SSLHandshakeException("handshake failed").apply { initCause(original) }
        assertSame(original, WebDavErrorMapper.translate(wrapped))
    }

    @Test
    fun translate_peerUnverifiedBecomesCertUntrustedWithLastSeenCert() {
        val mapped = WebDavErrorMapper.translate(
            SSLPeerUnverifiedException("hostname mismatch"),
            CertTrustManagerCert(sha256 = "abc123", issuer = "CN=other"),
        )
        assertTrue(mapped is CertUntrustedException)
        assertEquals("abc123", (mapped as CertUntrustedException).sha256Fingerprint)
        assertEquals("CN=other", mapped.issuer)
    }

    @Test
    fun translate_plainHandshakeFailureIsNotReportedAsCertProblem() {
        // 关键回归：握手失败但没有「指纹未信任」时，旧实现会误报成证书问题。
        val mapped = WebDavErrorMapper.translate(SSLHandshakeException("protocol version"))
        assertTrue(mapped is NetworkUnreachableException)
        assertTrue(mapped !is CertUntrustedException)
    }

    @Test
    fun translate_timeoutAfterCertificateWasSeenRemainsTimeout() {
        val mapped = WebDavErrorMapper.translate(
            SocketTimeoutException("Read timed out"),
            CertTrustManagerCert("valid-cert", "CN=valid-server"),
        )
        assertTrue(mapped is NetworkTimeoutException)
        assertEquals(NetworkTimeoutException.Stage.READ, (mapped as NetworkTimeoutException).stage)
    }

    @Test
    fun translate_httpErrorsAfterCertificateWasSeenKeepTheirStatusMeaning() {
        val certificate = CertTrustManagerCert("valid-cert", "CN=valid-server")
        assertTrue(
            WebDavErrorMapper.translate(SardineException("unauth", 401, "Unauthorized"), certificate)
                is AuthFailException,
        )
        assertTrue(
            WebDavErrorMapper.translate(SardineException("missing", 404, "Not Found"), certificate)
                is WebDavNotFoundException,
        )
    }

    // ===== 兜底 =====

    @Test
    fun translate_unknownErrorIsPassedThrough() {
        val original = IllegalStateException("something else")
        assertSame(original, WebDavErrorMapper.translate(original))
    }
}
