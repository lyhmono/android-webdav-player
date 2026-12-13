package com.example.webdavplayer.data.remote

import java.security.cert.X509Certificate
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSession

/** A confirmed leaf may override a name mismatch only for this immutable configuration's host. */
internal class ServerHostnameVerifier(
    private val expectedHost: String,
    private val trustManager: SelfSignedTrustManager,
    private val standard: HostnameVerifier,
) : HostnameVerifier {
    override fun verify(hostname: String, session: SSLSession): Boolean {
        if (standard.verify(hostname, session)) return true
        if (!hostname.equals(expectedHost, ignoreCase = true)) return false
        val leaf = try {
            session.peerCertificates.firstOrNull() as? X509Certificate
        } catch (_: SSLPeerUnverifiedException) { null } ?: return false
        return trustManager.isApprovedLeaf(leaf)
    }
}
