package com.example.webdavplayer.domain.exception

import java.security.cert.CertificateException

/**
 * 领域异常族（§4.2）。
 *
 * 设计目标：**让上层能区分失败原因**。历史上所有网络故障都被压成
 * `IllegalStateException("尚未连接")` 或伪装成 `CertUntrustedException`，
 * 导致「连接超时」文案被反复误报（用户可见症状）。
 *
 * 约定：data 层负责把 OkHttp / Sardine / JSSE 的原始异常翻译成本族成员，
 * UI 层只按类型渲染中文文案，不再靠 `message.contains("timeout")` 猜。
 */

/** 鉴权失败（401/403 或凭据错误）。 */
class AuthFailException(message: String = "authentication failed") : Exception(message)

/**
 * 服务器证书未被信任（自签证书首连确认流程触发）。
 *
 * 继承 [CertificateException]：它是在 `X509TrustManager.checkServerTrusted` 内部抛出的，
 * 只有 `CertificateException` 才是该方法的合法受检异常，JSSE 会把它稳定地包进
 * `SSLHandshakeException`，上层再沿 cause 链解包即可（见 `WebDavErrorMapper`）。
 */
class CertUntrustedException(
    val sha256Fingerprint: String,
    val issuer: String,
) : CertificateException("certificate not trusted: $issuer ($sha256Fingerprint)")

/** WebDAV 资源未找到（404）。 */
class WebDavNotFoundException(message: String = "resource not found") : Exception(message)

/**
 * 网络超时。[stage] 指明卡在哪一步，便于给出可操作提示：
 * - [Stage.CONNECT]：TCP 建连超时（地址/端口不通、被防火墙丢包）
 * - [Stage.HANDSHAKE]：TLS 握手超时
 * - [Stage.READ]：请求已发出但服务器迟迟不响应（服务器慢/路径错误导致挂起）
 * - [Stage.WRITE]：上传数据超时
 */
class NetworkTimeoutException(
    val stage: Stage,
    override val message: String = when (stage) {
        Stage.CONNECT -> "连接服务器超时"
        Stage.HANDSHAKE -> "建立加密连接超时"
        Stage.READ -> "服务器响应超时"
        Stage.WRITE -> "上传数据超时"
    },
    cause: Throwable? = null,
) : Exception(message, cause) {
    enum class Stage { CONNECT, HANDSHAKE, READ, WRITE }
}

/** 无法到达服务器：DNS 解析失败、连接被拒绝、网络不可用。 */
class NetworkUnreachableException(
    override val message: String,
    cause: Throwable? = null,
) : Exception(message, cause)

/** 服务器返回了非预期 HTTP 状态（非 401/403/404）。 */
class WebDavProtocolException(
    val statusCode: Int,
    override val message: String,
) : Exception(message)

/** 服务器地址格式不正确（缺 scheme、非法端口等）。 */
class InvalidServerUrlException(override val message: String) : Exception(message)
