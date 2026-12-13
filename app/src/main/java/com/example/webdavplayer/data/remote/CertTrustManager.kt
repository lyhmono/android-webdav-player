package com.example.webdavplayer.data.remote

import com.example.webdavplayer.domain.exception.CertUntrustedException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * 自签证书信任管理器（§1.4 / §8）。
 *
 * - 正常 CA 签发的证书：委托系统默认 [X509TrustManager]。
 * - 若系统不信任（自签/私有 CA）且 `allowSelfSigned=true`：
 *   检查**叶证书**的 SHA-256 指纹是否命中 [trustedFingerprints]（永久信任库）；
 *   命中则放行，否则抛出 [CertUntrustedException]（携带指纹+颁发者供确认弹窗）。
 * - `lastSeenCert` 仅保留诊断信息；信任判断与拒绝异常使用本次调用的局部证书信息。
 *
 * ## 本轮修复
 *
 * 1. **只按叶证书匹配指纹**。旧实现用 `chain.any { sha256(it) in trustedFingerprints }`，
 *    只要链上任意一张（例如某个中间 CA）被信任过就整链放行——攻击者可以复用一张
 *    已知受信的中间证书来伪造服务端身份。改为只比对 `chain[0]`（叶证书），
 *    并额外要求指纹对应的正是本次握手的服务端叶证书。
 * 2. **命中指纹时仍校验有效期**。旧实现命中即 `return`，完全跳过 `checkValidity()`，
 *    过期/尚未生效的证书也会被放行。现在命中后必须 `leaf.checkValidity()`。
 * 3. 抛出的 [CertUntrustedException] 现在继承 [CertificateException]，
 *    这是 `checkServerTrusted` 声明的受检异常，JSSE 会稳定地把它包进
 *    `SSLHandshakeException`，上层沿 cause 链即可准确识别（旧实现继承 `Exception`，
 *    在部分 JSSE 实现里会被改写成泛化的 `SSLException`，导致错误类型丢失）。
 */
class SelfSignedTrustManager(
    private val delegate: X509TrustManager,
    private val trustedFingerprints: Set<String>,
    private val allowSelfSigned: Boolean,
) : X509TrustManager {

    data class CertInfo(
        val sha256: String,
        val issuer: String,
        val subject: String,
    )

    /** 最近一次握手呈现的证书信息（供确认弹窗）。 */
    @Volatile
    var lastSeenCert: CertInfo? = null
        private set

    override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) {
        delegate.checkClientTrusted(chain, authType)
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = delegate.acceptedIssuers

    override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
        val leaf = chain.firstOrNull()
        // Keep the identity local: another handshake may overwrite diagnostic metadata.
        val leafInfo = leaf?.let {
            CertInfo(
                sha256 = sha256(it),
                issuer = it.issuerX500Principal.name,
                subject = it.subjectX500Principal.name,
            )
        }
        lastSeenCert = leafInfo

        if (!allowSelfSigned) {
            delegate.checkServerTrusted(chain, authType)
            return
        }

        try {
            delegate.checkServerTrusted(chain, authType)
        } catch (rejected: Exception) {
            if (leaf == null || leafInfo == null || leafInfo.sha256 !in trustedFingerprints) {
                throw CertUntrustedException(
                    sha256Fingerprint = leafInfo?.sha256.orEmpty(),
                    issuer = leafInfo?.issuer.orEmpty(),
                ).apply { initCause(rejected) }
            }
            try {
                leaf.checkValidity()
            } catch (invalid: CertificateException) {
                throw CertUntrustedException(
                    sha256Fingerprint = leafInfo.sha256,
                    issuer = leafInfo.issuer,
                ).apply { initCause(invalid) }
            }
        }
    }

    /** Hostname exceptions must check the actual session leaf, never lastSeenCert diagnostics. */
    fun isApprovedLeaf(leaf: X509Certificate): Boolean {
        if (!allowSelfSigned || sha256(leaf) !in trustedFingerprints) return false
        return try { leaf.checkValidity(); true } catch (_: CertificateException) { false }
    }

    private fun sha256(cert: X509Certificate): String {
        val md = MessageDigest.getInstance("SHA-256")
        return md.digest(cert.encoded).joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** 获取系统默认 X509 信任管理器。 */
        fun systemDefault(): X509TrustManager {
            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
            tmf.init(null as KeyStore?)
            return tmf.trustManagers.first { it is X509TrustManager } as X509TrustManager
        }

        /** 基于信任管理器构建 SSLContext。 */
        fun buildSslContext(
            trustManager: X509TrustManager,
        ): SSLContext = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustManager), SecureRandom())
        }
    }
}
