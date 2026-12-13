package com.example.webdavplayer.data.remote

import com.example.webdavplayer.domain.exception.CertUntrustedException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.math.BigInteger
import java.security.Principal
import java.security.PublicKey
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.X509Certificate
import java.security.MessageDigest
import java.util.Date
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal

class SelfSignedTrustManagerTest {
    @Test
    fun trustedLeafIsAcceptedAfterSystemRejection() {
        val leaf = TestCertificate("pinned")
        val manager = manager(setOf(fingerprint(leaf)))

        manager.checkServerTrusted(arrayOf(leaf), "RSA")

        assertTrue(leaf.validityChecked)
    }

    @Test
    fun trustedIntermediateDoesNotAuthorizeAnotherLeaf() {
        val leaf = TestCertificate("untrusted")
        val intermediate = TestCertificate("intermediate")
        val manager = manager(setOf(fingerprint(intermediate)))

        val error = rejection { manager.checkServerTrusted(arrayOf(leaf, intermediate), "RSA") }

        assertEquals(fingerprint(leaf), error.sha256Fingerprint)
    }

    @Test
    fun expiredPinnedLeafIsRejected() {
        val leaf = TestCertificate("expired", expired = true)
        val manager = manager(setOf(fingerprint(leaf)))

        val error = rejection { manager.checkServerTrusted(arrayOf(leaf), "RSA") }

        assertEquals(fingerprint(leaf), error.sha256Fingerprint)
        assertTrue(leaf.validityChecked)
    }

    @Test
    fun disablingCustomTrustPreservesSystemRejection() {
        val leaf = TestCertificate("pinned")
        val original = CertificateException("system rejection")
        val manager = SelfSignedTrustManager(
            delegate = delegate { throw original },
            trustedFingerprints = setOf(fingerprint(leaf)),
            allowSelfSigned = false,
        )

        try {
            manager.checkServerTrusted(arrayOf(leaf), "RSA")
            fail("System rejection must be preserved")
        } catch (error: CertificateException) {
            assertSame(original, error)
        }
    }

    @Test
    fun normallyTrustedCertificateNeedsNoPinnedFingerprint() {
        val manager = SelfSignedTrustManager(delegate { }, emptySet(), false)

        manager.checkServerTrusted(arrayOf(TestCertificate("system trusted")), "RSA")
    }

    @Test
    fun emptyChainCannotReusePreviousTrustedLeaf() {
        val leaf = TestCertificate("pinned")
        val manager = manager(setOf(fingerprint(leaf)))
        manager.checkServerTrusted(arrayOf(leaf), "RSA")

        rejection { manager.checkServerTrusted(emptyArray(), "RSA") }
    }

    @Test
    fun concurrentCertificateRejectionCannotBorrowAnotherLeafFingerprint() {
        assertConcurrentRejection { CertificateException("system rejection") }
    }

    @Test
    fun concurrentUnexpectedDelegateFailureCannotBorrowAnotherLeafFingerprint() {
        assertConcurrentRejection { IllegalStateException("delegate failure") }
    }

    private fun assertConcurrentRejection(failure: () -> Exception) {
        val untrusted = TestCertificate("untrusted")
        val trusted = TestCertificate("trusted")
        val firstInDelegate = CountDownLatch(1)
        val resumeFirst = CountDownLatch(1)
        val manager = SelfSignedTrustManager(
            delegate = delegate { chain ->
                if (chain.firstOrNull() === untrusted) {
                    firstInDelegate.countDown()
                    check(resumeFirst.await(5, TimeUnit.SECONDS)) { "Timed out waiting for second handshake" }
                }
                throw failure()
            },
            trustedFingerprints = setOf(fingerprint(trusted)),
            allowSelfSigned = true,
        )
        val executor = Executors.newSingleThreadExecutor()
        try {
            val first = executor.submit<Throwable?> {
                runCatching { manager.checkServerTrusted(arrayOf(untrusted), "RSA") }.exceptionOrNull()
            }
            assertTrue("First handshake must enter delegate", firstInDelegate.await(5, TimeUnit.SECONDS))
            try {
                // The second handshake completes while the first is suspended inside system validation.
                manager.checkServerTrusted(arrayOf(trusted), "RSA")
            } finally {
                resumeFirst.countDown()
            }

            val error = first.get(5, TimeUnit.SECONDS)
            assertTrue("An untrusted concurrent leaf must be rejected: $error", error is CertUntrustedException)
            assertEquals(fingerprint(untrusted), (error as CertUntrustedException).sha256Fingerprint)
        } finally {
            resumeFirst.countDown()
            executor.shutdownNow()
        }
    }

    @Test
    fun hostnameMismatchRequiresExpectedHostAndConfirmedSessionLeaf() {
        val pinned = TestCertificate("pinned")
        val manager = manager(setOf(fingerprint(pinned)))
        val standard = javax.net.ssl.HostnameVerifier { _, _ -> false }
        val verifier = ServerHostnameVerifier("dav.example", manager, standard)
        assertTrue(verifier.verify("dav.example", session(pinned)))
        org.junit.Assert.assertFalse(verifier.verify("elsewhere.example", session(pinned)))
        org.junit.Assert.assertFalse(verifier.verify("dav.example", session(TestCertificate("other"))))
        org.junit.Assert.assertFalse(verifier.verify("dav.example", session(TestCertificate("pinned", expired = true))))
    }

    @Test
    fun systemAcceptedWrongHostStillNeedsAConfirmedFingerprint() {
        val leaf = TestCertificate("system-trusted-wrong-host")
        val manager = SelfSignedTrustManager(delegate { }, emptySet(), true)
        manager.checkServerTrusted(arrayOf(leaf), "RSA")
        val verifier = ServerHostnameVerifier("dav.example", manager, javax.net.ssl.HostnameVerifier { _, _ -> false })
        org.junit.Assert.assertFalse(verifier.verify("dav.example", session(leaf)))
    }

    @Test
    fun successfulStandardHostnameCheckStillWorksWithoutPin() {
        val manager = SelfSignedTrustManager(delegate { }, emptySet(), true)
        val verifier = ServerHostnameVerifier("dav.example", manager, javax.net.ssl.HostnameVerifier { _, _ -> true })
        assertTrue(verifier.verify("dav.example", session(TestCertificate("valid-host"))))
    }

    private fun session(leaf: X509Certificate): javax.net.ssl.SSLSession = java.lang.reflect.Proxy.newProxyInstance(
        javaClass.classLoader, arrayOf(javax.net.ssl.SSLSession::class.java),
    ) { _, method, _ ->
        if (method.name == "getPeerCertificates") arrayOf<java.security.cert.Certificate>(leaf)
        else throw UnsupportedOperationException(method.name)
    } as javax.net.ssl.SSLSession

    private fun manager(trusted: Set<String>): SelfSignedTrustManager = SelfSignedTrustManager(
        delegate = delegate { throw CertificateException("system rejection") },
        trustedFingerprints = trusted,
        allowSelfSigned = true,
    )

    private fun delegate(check: (Array<out X509Certificate>) -> Unit): X509TrustManager =
        object : X509TrustManager {
            override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) = check(chain)
            override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }

    private fun rejection(block: () -> Unit): CertUntrustedException {
        try {
            block()
        } catch (error: CertUntrustedException) {
            return error
        }
        throw AssertionError("Expected an untrusted certificate rejection")
    }

    private fun fingerprint(cert: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(cert.encoded).joinToString("") { "%02x".format(it) }

    /** Only identity and validity are used by the custom-trust contract; no crypto provider is required. */
    private class TestCertificate(private val name: String, private val expired: Boolean = false) : X509Certificate() {
        var validityChecked = false
            private set

        override fun checkValidity() {
            validityChecked = true
            if (expired) throw CertificateExpiredException("expired test certificate")
        }
        override fun checkValidity(date: Date) = checkValidity()
        override fun getEncoded(): ByteArray = name.toByteArray(Charsets.UTF_8)
        override fun getIssuerX500Principal(): X500Principal = X500Principal("CN=$name")
        override fun getSubjectX500Principal(): X500Principal = issuerX500Principal
        override fun getIssuerDN(): Principal = issuerX500Principal
        override fun getSubjectDN(): Principal = subjectX500Principal
        override fun getVersion(): Int = 3
        override fun getSerialNumber(): BigInteger = BigInteger.ONE
        override fun getNotBefore(): Date = Date(0)
        override fun getNotAfter(): Date = Date(Long.MAX_VALUE)
        override fun getTBSCertificate(): ByteArray = encoded
        override fun getSignature(): ByteArray = byteArrayOf()
        override fun getSigAlgName(): String = "test"
        override fun getSigAlgOID(): String = "1.2.3"
        override fun getSigAlgParams(): ByteArray? = null
        override fun getIssuerUniqueID(): BooleanArray? = null
        override fun getSubjectUniqueID(): BooleanArray? = null
        override fun getKeyUsage(): BooleanArray? = null
        override fun getBasicConstraints(): Int = -1
        override fun verify(key: PublicKey) = Unit
        override fun verify(key: PublicKey, sigProvider: String) = Unit
        override fun getPublicKey(): PublicKey = throw UnsupportedOperationException("Not used by trust contract")
        override fun hasUnsupportedCriticalExtension(): Boolean = false
        override fun getCriticalExtensionOIDs(): Set<String>? = null
        override fun getNonCriticalExtensionOIDs(): Set<String>? = null
        override fun getExtensionValue(oid: String): ByteArray? = null
        override fun toString(): String = name
    }
}
