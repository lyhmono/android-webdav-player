package com.example.webdavplayer.data.remote

import com.example.webdavplayer.domain.model.AuthType
import okhttp3.Authenticator
import okhttp3.Credentials
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.Request
import okhttp3.Response
import okhttp3.Route
import java.nio.charset.Charset
import java.security.MessageDigest
import java.util.UUID

internal fun HttpUrl.sameOrigin(other: HttpUrl): Boolean =
    scheme == other.scheme && host == other.host && port == other.port

/** Must be a network interceptor: application interceptors do not run again on redirects. */
class BasicAuthInterceptor(
    private val username: String,
    private val password: String,
    private val expectedOrigin: HttpUrl,
) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request().newBuilder().apply {
            if (expectedOrigin.sameOrigin(chain.request().url)) {
                header("Authorization", Credentials.basic(username, password))
            } else {
                removeHeader("Authorization")
            }
        }.build()
        return chain.proceed(request)
    }
}

/** Also constrain caller-supplied authentication headers (for example Media3 request headers). */
class OriginBoundAuthInterceptor(private val expectedOrigin: HttpUrl) : Interceptor {
    override fun intercept(chain: Interceptor.Chain): Response {
        val request = chain.request()
        return chain.proceed(if (expectedOrigin.sameOrigin(request.url)) request else {
            request.newBuilder().removeHeader("Authorization").build()
        })
    }
}

/** Digest implements MD5 with qop=auth or legacy no-qop only. Other challenges are refused. */
class WebDavAuthenticator(
    private val username: String,
    private val password: String,
    private val authType: AuthType,
    private val expectedOrigin: HttpUrl,
    private val newCnonce: () -> String = { UUID.randomUUID().toString().replace("-", "") },
) : Authenticator {
    override fun authenticate(route: Route?, response: Response): Request? {
        if (authType != AuthType.DIGEST || !expectedOrigin.sameOrigin(response.request.url)) return null
        if (response.request.header("Authorization") != null) return null
        // Bound retries even when another interceptor stripped an earlier header.
        var previous = response.priorResponse
        while (previous != null) {
            if (previous.code == 401) return null
            previous = previous.priorResponse
        }
        val challenge = response.challenges().firstOrNull { it.scheme.equals("Digest", true) } ?: return null
        val params = challenge.authParams
        val realm = params["realm"] ?: return null
        val nonce = params["nonce"]?.takeIf { it.isNotEmpty() } ?: return null
        val algorithm = params["algorithm"] ?: "MD5"
        if (!algorithm.equals("MD5", true)) return null
        if (params["userhash"]?.equals("false", true) == false) return null
        val charset: Charset = when {
            params["charset"] == null -> Charsets.ISO_8859_1
            params["charset"].equals("UTF-8", true) -> Charsets.UTF_8
            else -> return null
        }
        if (charset == Charsets.ISO_8859_1 && (username + password + realm).any { it.code > 255 }) return null
        val qop = params["qop"]
        if (qop != null && qop.split(',').none { it.trim().equals("auth", true) }) return null
        val uri = response.request.url.let { url ->
            url.encodedPath + (url.encodedQuery?.let { "?$it" } ?: "")
        }
        val nc = "00000001"
        val cnonce = newCnonce()
        val values = listOf(username, realm, nonce, uri, cnonce) + listOfNotNull(params["opaque"])
        if (values.any { value -> value.any { it < ' ' || it == '\u007f' } }) return null
        val ha1 = md5("$username:$realm:$password", charset)
        val ha2 = md5("${response.request.method}:$uri", charset)
        val digest = if (qop != null) md5("$ha1:$nonce:$nc:$cnonce:auth:$ha2", charset)
            else md5("$ha1:$nonce:$ha2", charset)
        val header = buildString {
            append("Digest username=${quote(username)}, realm=${quote(realm)}, nonce=${quote(nonce)}")
            append(", uri=${quote(uri)}, response=${quote(digest)}, algorithm=MD5")
            params["opaque"]?.let { append(", opaque=${quote(it)}") }
            if (qop != null) append(", qop=auth, nc=$nc, cnonce=${quote(cnonce)}")
        }
        return response.request.newBuilder().header("Authorization", header).build()
    }

    private fun quote(value: String): String = "\"" + value.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    private fun md5(value: String, charset: Charset): String = MessageDigest.getInstance("MD5")
        .digest(value.toByteArray(charset)).joinToString("") { "%02x".format(it) }
}
