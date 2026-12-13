package com.example.webdavplayer.data.remote

import com.example.webdavplayer.domain.model.AuthType
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import org.junit.Assert.*
import org.junit.Test

class WebDavAuthenticatorTest {
    private val origin = "https://dav.example".toHttpUrl()
    private val authenticator = WebDavAuthenticator("Mufasa", "Circle Of Life", AuthType.DIGEST, origin) { "0a4f113b" }

    @Test fun rfc2617Md5AuthVectorMatchesExactly() {
        val result = authenticator.authenticate(null, challenge(
            "Digest realm=\"testrealm@host.com\", qop=\"auth,auth-int\", nonce=\"dcd98b7102dd2f0e8b11d0f600bfb0c093\", opaque=\"5ccc069c403ebaf9f0171e9517f40e41\"",
            "https://dav.example/dir/index.html",
        ))!!
        val header = result.header("Authorization")!!
        assertTrue(header.contains("response=\"6629fae49393a05397450978507c4ef1\""))
        assertTrue(header.contains("qop=auth, nc=00000001, cnonce=\"0a4f113b\""))
    }

    @Test fun unsupportedAlgorithmsAndQopNeverSendAnInventedDigest() {
        listOf("SHA-256", "MD5-sess", "SHA-512-256").forEach { algorithm ->
            assertNull(authenticator.authenticate(null, challenge("Digest realm=\"r\",nonce=\"n\",algorithm=$algorithm,qop=auth")))
        }
        assertNull(authenticator.authenticate(null, challenge("Digest realm=\"r\",nonce=\"n\",qop=\"auth-int\"")))
        assertNull(authenticator.authenticate(null, challenge("Digest realm=\"r\",nonce=\"n\",qop=\"\"")))
    }

    @Test fun lowerCaseSchemeIsParsedAndQueryIsIncludedInRequestTarget() {
        val result = authenticator.authenticate(null, challenge("digest realm=\"r\",nonce=\"n\",qop=auth", "https://dav.example/video?part=1%2B2"))!!
        assertTrue(result.header("Authorization")!!.contains("uri=\"/video?part=1%2B2\""))
        // Expected digest from independent Python hashlib calculation, including encoded query bytes.
        assertTrue(result.header("Authorization")!!.contains("response=\"34fcefe1814bbdafc6d175e83f9a6159\""))
    }

    @Test fun noQopChallengeOmitsQopNcAndCnonce() {
        val result = authenticator.authenticate(null, challenge("Digest realm=\"r\",nonce=\"n\""))!!
        val header = result.header("Authorization")!!
        assertFalse(header.contains("qop=")); assertFalse(header.contains("nc=")); assertFalse(header.contains("cnonce="))
    }

    @Test fun foreignSchemeHostPortAndRepeated401AreRefused() {
        listOf("http://dav.example/", "https://other.example/", "https://dav.example:8443/").forEach { url ->
            assertNull(authenticator.authenticate(null, challenge("Digest realm=\"r\",nonce=\"n\"", url)))
        }
        val response = challenge("Digest realm=\"r\",nonce=\"n\"")
        val tried = response.request.newBuilder().header("Authorization", "Digest attempted").build()
        assertNull(authenticator.authenticate(null, response.newBuilder().request(tried).build()))
        assertNull(authenticator.authenticate(null, response.newBuilder().priorResponse(response).build()))
    }

    private fun challenge(header: String, url: String = "https://dav.example/"): Response = Response.Builder()
        .request(Request.Builder().url(url).build()).protocol(Protocol.HTTP_1_1).code(401).message("Unauthorized")
        .header("WWW-Authenticate", header).build()
}
