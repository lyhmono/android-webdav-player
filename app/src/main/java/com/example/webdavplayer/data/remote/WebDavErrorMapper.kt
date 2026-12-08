package com.example.webdavplayer.data.remote

import com.example.webdavplayer.domain.exception.AuthFailException
import com.example.webdavplayer.domain.exception.CertUntrustedException
import com.example.webdavplayer.domain.exception.InvalidServerUrlException
import com.example.webdavplayer.domain.exception.NetworkTimeoutException
import com.example.webdavplayer.domain.exception.NetworkUnreachableException
import com.example.webdavplayer.domain.exception.WebDavNotFoundException
import com.example.webdavplayer.domain.exception.WebDavProtocolException
import com.thegrizzlylabs.sardineandroid.impl.SardineException
import java.net.ConnectException
import java.net.MalformedURLException
import java.net.NoRouteToHostException
import java.net.PortUnreachableException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.net.UnknownServiceException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/**
 * 网络/WebDAV 异常 → 领域异常的统一翻译器（纯 Kotlin，可在 JVM 单测中直接验证）。
 * 旧探测在记录过 TLS 证书后可能把 HTTP 或读取失败改写成证书错误；
 * 此处按类型和状态码分类，避免 UI 仅靠错误消息猜测原因。
 */
object WebDavErrorMapper {

    /**
     * 把任意异常翻译成领域异常。
     *
     * @param lastSeenCert 最近一次 TLS 握手看到的证书（仅用于「握手确实发生了但证书不被信任」的场景）
     */
    fun translate(error: Throwable, lastSeenCert: CertTrustManagerCert? = null): Throwable {
        // 已经是领域异常：原样返回（保持幂等，避免二次包装）
        when (error) {
            is CertUntrustedException,
            is AuthFailException,
            is WebDavNotFoundException,
            is NetworkTimeoutException,
            is NetworkUnreachableException,
            is WebDavProtocolException,
            is InvalidServerUrlException,
            -> return error
        }

        // 证书不被信任：JSSE 会把它包进 SSLHandshakeException / SSLException
        findCause<CertUntrustedException>(error)?.let { return it }

        when (error) {
            is SardineException -> return fromStatus(error)
            is SSLPeerUnverifiedException -> {
                // 主机名与证书不匹配
                return CertUntrustedException(
                    sha256Fingerprint = lastSeenCert?.sha256.orEmpty(),
                    issuer = lastSeenCert?.issuer.orEmpty(),
                )
            }
            is SSLHandshakeException -> {
                // 握手失败但不是「指纹未信任」：可能是协议版本/证书链损坏
                return NetworkUnreachableException(
                    "无法与服务器建立加密连接：${error.message ?: "TLS 握手失败"}",
                    error,
                )
            }
            is SSLException -> return NetworkUnreachableException(
                "加密连接异常：${error.message ?: "TLS 错误"}",
                error,
            )
            is SocketTimeoutException -> return fromTimeout(error)
            is UnknownHostException -> return NetworkUnreachableException(
                "无法解析服务器地址：${error.message ?: "域名不存在"}。请检查地址拼写或 DNS。",
                error,
            )
            is ConnectException,
            is NoRouteToHostException,
            is PortUnreachableException,
            -> return NetworkUnreachableException(
                "无法连接到服务器（${error.message ?: "连接被拒绝"}）。请确认服务已启动、端口正确，且手机与服务器在同一网络。",
                error,
            )
            is MalformedURLException -> return InvalidServerUrlException(
                "服务器地址格式不正确：${error.message ?: "请以 http:// 或 https:// 开头"}",
            )
            is UnknownServiceException -> return InvalidServerUrlException(
                "服务器地址协议不受支持：${error.message ?: "仅支持 http/https"}",
            )
        }

        // 兜底：沿 cause 链再找一次超时/证书（OkHttp 有时会二次包装）
        findCause<SocketTimeoutException>(error)?.let { return fromTimeout(it) }
        findCause<CertUntrustedException>(error)?.let { return it }

        return error
    }

    /** HTTP 状态码 → 领域异常。 */
    fun fromStatus(error: SardineException): Throwable = when (error.statusCode) {
        401, 403 -> AuthFailException(
            "认证失败（HTTP ${error.statusCode}）：用户名或密码不正确，或该账号无此路径的访问权限",
        )
        404 -> WebDavNotFoundException(
            "路径不存在（HTTP 404）：请检查 WebDAV 根路径是否填写正确",
        )
        in 500..599 -> WebDavProtocolException(
            error.statusCode,
            "服务器内部错误（HTTP ${error.statusCode}）：请稍后重试或检查服务端日志",
        )
        in 400..499 -> WebDavProtocolException(
            error.statusCode,
            "请求被服务器拒绝（HTTP ${error.statusCode} ${error.responsePhrase.orEmpty()}）",
        )
        else -> WebDavProtocolException(
            error.statusCode,
            "服务器返回异常状态（HTTP ${error.statusCode} ${error.responsePhrase.orEmpty()}）",
        )
    }

    /** 超时 → 带阶段信息的领域异常。 */
    fun fromTimeout(error: SocketTimeoutException): NetworkTimeoutException {
        val msg = (error.message ?: "").lowercase()
        val stage = when {
            msg.contains("connect") -> NetworkTimeoutException.Stage.CONNECT
            msg.contains("handshake") -> NetworkTimeoutException.Stage.HANDSHAKE
            msg.contains("write") -> NetworkTimeoutException.Stage.WRITE
            else -> NetworkTimeoutException.Stage.READ
        }
        return NetworkTimeoutException(stage, cause = error)
    }

    private inline fun <reified T : Throwable> findCause(error: Throwable): T? {
        var current: Throwable? = error
        var depth = 0
        while (current != null && depth < 8) {
            if (current is T) return current
            current = current.cause
            depth++
        }
        return null
    }
}

/** 证书信息的只读投影（避免 domain 层依赖 trust manager 实现类）。 */
data class CertTrustManagerCert(
    val sha256: String,
    val issuer: String,
)
