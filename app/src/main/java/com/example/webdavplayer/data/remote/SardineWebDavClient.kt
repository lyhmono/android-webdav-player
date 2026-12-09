package com.example.webdavplayer.data.remote

import com.example.webdavplayer.data.log.AppLogger
import com.example.webdavplayer.domain.exception.CertUntrustedException
import com.example.webdavplayer.domain.model.AuthType
import com.example.webdavplayer.domain.model.MediaTypeClassifier
import com.example.webdavplayer.domain.model.RemoteFile
import com.example.webdavplayer.domain.model.ServerConfig
import com.example.webdavplayer.domain.repository.TrustedCertRepository
import com.thegrizzlylabs.sardineandroid.DavResource
import com.thegrizzlylabs.sardineandroid.impl.OkHttpSardine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okio.Source
import okio.buffer
import okio.sink
import okio.source
import java.io.File
import java.net.URLConnection
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 基于 Sardine-Android 的 WebDAV 实现。
 *
 * [connect] 只构建或复用绑定服务器配置的会话，网络检查由 [verify] 执行。
 * 旧实现仅在配置/信任集合缓存未命中时额外探测，并在探测失败且记录过 TLS
 * 证书时将失败误报为 [CertUntrustedException]。现在按实际异常类型翻译错误，
 * 各操作使用自己的会话句柄，避免共享客户端与服务器配置在并发切换时串用。
 */
@Singleton
class SardineWebDavClient @Inject constructor(
    private val baseClient: OkHttpClient,
    private val trustedCertRepository: TrustedCertRepository,
) : WebDavClient {

    /** 同一配置的会话缓存（按 serverId + 配置内容 + 信任集）。 */
    private val sessions = mutableMapOf<String, Session>()

    /** 串行化会话缓存读写。 */
    private val sessionMutex = Mutex()

    override suspend fun connect(config: ServerConfig): WebDavSession {
        val fingerprints = trustedCertRepository.getFingerprints(config.id).toSet()
        val key = buildKey(config, fingerprints)
        sessionMutex.withLock {
            sessions[key]?.let { return it }
            // 会话客户端和诊断元信息使用同一个信任管理器实例。
            val trustManager = buildTrustManager(config, fingerprints)
            val session = Session(
                serverId = config.id,
                config = config,
                client = buildClient(config, trustManager),
                trustManager = trustManager,
            )
            // 同一服务器的旧配置会话已失效：清掉，避免缓存无限增长。
            sessions.entries.removeAll { it.value.serverId == config.id }
            sessions[key] = session
            AppLogger.i(
                "WebDav",
                "已建立会话：${config.name.ifBlank { config.baseUrl }} " +
                    "(auth=${config.authType}, selfSigned=${config.trustSelfSigned}, " +
                    "trustedCerts=${fingerprints.size})",
            )
            return session
        }
    }

    override suspend fun verify(config: ServerConfig) {
        val session = connect(config)
        session.listDirectory("/", 0)
    }

    private fun buildTrustManager(
        config: ServerConfig,
        fingerprints: Set<String>,
    ): SelfSignedTrustManager = SelfSignedTrustManager(
        delegate = SelfSignedTrustManager.systemDefault(),
        trustedFingerprints = fingerprints,
        allowSelfSigned = config.trustSelfSigned,
    )

    private fun buildClient(config: ServerConfig, trustManager: SelfSignedTrustManager): OkHttpClient {
        val builder = baseClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .writeTimeout(WRITE_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .callTimeout(0, TimeUnit.MILLISECONDS)

        when (config.authType) {
            AuthType.BASIC -> builder.addInterceptor(
                BasicAuthInterceptor(config.username, config.encryptedPassword),
            )
            AuthType.DIGEST -> builder.authenticator(
                WebDavAuthenticator(config.username, config.encryptedPassword, AuthType.DIGEST),
            )
            AuthType.NONE -> { /* 无鉴权 */ }
        }

        val sslContext = SelfSignedTrustManager.buildSslContext(trustManager)
        builder.sslSocketFactory(sslContext.socketFactory, trustManager)
        if (config.trustSelfSigned) {
            // 自签场景：主机名常与证书 CN 不一致，信任由指纹校验承担。
            builder.hostnameVerifier { _, _ -> true }
        }
        return builder.build()
    }

    /** 会话缓存键：配置内容 + 信任集。 */
    private fun buildKey(config: ServerConfig, fingerprints: Set<String>): String = buildString {
        append(config.id).append('|')
        append(config.baseUrl).append('|')
        append(config.path).append('|')
        append(config.username).append('|')
        append(config.authType).append('|')
        append(config.trustSelfSigned).append('|')
        append(config.encryptedPassword).append('|')
        append(fingerprints.sorted().joinToString(","))
    }

    /**
     * 单台服务器的会话实现：持有自己的配置、客户端和信任管理器。
     * 不可变 + 无共享可变状态，因此可以被浏览 / 下载 / 播放同时使用。
     */
    private inner class Session(
        override val serverId: String,
        override val config: ServerConfig,
        private val client: OkHttpClient,
        private val trustManager: SelfSignedTrustManager,
    ) : WebDavSession {

        override suspend fun listDirectory(path: String, depth: Int): List<RemoteFile> =
            withContext(Dispatchers.IO) {
                val url = resolve(path)
                val resources = guard("PROPFIND $url") {
                    OkHttpSardine(client).list(url, depth)
                }
                val parent = WebDavPath.normalize(path)
                resources.asSequence()
                    .drop(1) // 首个元素是目录自身
                    .map { mapResource(it, serverId, parent) }
                    .toList()
            }

        override suspend fun openStream(path: String): Source = withContext(Dispatchers.IO) {
            val url = resolve(path)
            val input = guard("GET $url") { OkHttpSardine(client).get(url) }
            input.source()
        }

        override suspend fun upload(path: String, source: Source, size: Long?) =
            withContext(Dispatchers.IO) {
                val url = resolve(path)
                val contentType = guessContentType(path)
                guard("PUT $url") {
                    // Sardine 的 put 只接受 byte[] 或 File。大文件直接落临时文件再上传，
                    // 避免旧实现 `Buffer().writeAll(source).readByteArray()` 把整个视频读进内存
                    // 造成 OOM（旧实现等于把内容复制两遍：Buffer + ByteArray）。
                    val temp = File.createTempFile("upload_", ".bin")
                    try {
                        temp.sink().buffer().use { sink -> sink.writeAll(source) }
                        OkHttpSardine(client).put(url, temp, contentType)
                    } finally {
                        temp.delete()
                    }
                }
            }

        override suspend fun rename(from: String, to: String) = withContext(Dispatchers.IO) {
            val parent = WebDavPath.parentOf(from)
            val targetName = WebDavPath.nameOf(to) // to 为目标名称
            val toPath = if (parent == "/") "/$targetName" else "$parent/$targetName"
            guard("MOVE $from -> $toPath") {
                OkHttpSardine(client).move(resolve(from), resolve(toPath))
            }
        }

        override suspend fun move(from: String, to: String) = withContext(Dispatchers.IO) {
            // [to] 为目标目录相对路径，文件名取自 [from]
            val name = WebDavPath.nameOf(from)
            val dest = if (to == "/") "/$name" else "$to/$name"
            guard("MOVE $from -> $dest") {
                OkHttpSardine(client).move(resolve(from), resolve(dest))
            }
        }

        override suspend fun delete(path: String) = withContext(Dispatchers.IO) {
            guard("DELETE $path") { OkHttpSardine(client).delete(resolve(path)) }
        }

        override fun httpClient(): OkHttpClient = client

        override fun streamingHttpClient(): OkHttpClient = client.newBuilder()
            .readTimeout(STREAM_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
            .build()

        private fun resolve(path: String): String =
            WebDavPath.join(WebDavPath.resolveRoot(config.baseUrl, config.path), path)

        /**
         * 统一执行 + 错误翻译。
         *
         * 这是「连接超时」误报的直接修复点：异常先经 [WebDavErrorMapper] 精确分类，
         * 只有**确认**是证书不受信任才抛 [CertUntrustedException]；
         * 其它情况保留原始原因，绝不再一律伪装成证书问题。
         */
        private inline fun <T> guard(label: String, block: () -> T): T {
            return try {
                block()
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Throwable) {
                val info = trustManager.lastSeenCert?.let {
                    CertTrustManagerCert(it.sha256, it.issuer)
                }
                val mapped = WebDavErrorMapper.translate(error, info)
                AppLogger.e(
                    "WebDav",
                    "$label 失败：${mapped.javaClass.simpleName}: ${mapped.message}" +
                        (error.message?.let { "（原始：$it）" } ?: ""),
                )
                throw mapped
            }
        }
    }

    private fun mapResource(res: DavResource, serverId: String, parentPath: String): RemoteFile {
        val href = res.href?.toString() ?: ""
        // 目录 href 常以 '/' 结尾（/dav/xxx/ 或完整 URL），直接取最后一段会得到空串并退回整个 href，
        // 导致把 /dav 前缀拼进浏览路径（/dav/dav/...）；且名称是 URL 编码（%XX）会显示乱码。
        // 统一处理：去末尾斜杠 -> URL 解码 -> 取最后一段作为显示名。
        val decodedHref = runCatching {
            java.net.URLDecoder.decode(href.trimEnd('/'), Charsets.UTF_8.name())
        }.getOrDefault(href.trimEnd('/'))
        val name = decodedHref.substringAfterLast('/').ifEmpty { decodedHref }
        val contentType = res.contentType ?: ""
        return RemoteFile(
            id = "$serverId:$parentPath/$name",
            serverId = serverId,
            parentPath = parentPath,
            name = name,
            isDirectory = res.isDirectory,
            size = res.contentLength,
            contentType = contentType,
            lastModified = res.modified?.time ?: 0L,
            eTag = res.etag ?: "",
            mediaType = MediaTypeClassifier.classify(contentType, name),
        )
    }

    private fun guessContentType(path: String): String =
        URLConnection.guessContentTypeFromName(path) ?: "application/octet-stream"

    private companion object {
        const val CONNECT_TIMEOUT_SECONDS = 30L
        const val READ_TIMEOUT_SECONDS = 60L
        const val WRITE_TIMEOUT_SECONDS = 60L
        const val STREAM_READ_TIMEOUT_SECONDS = 180L
    }
}
