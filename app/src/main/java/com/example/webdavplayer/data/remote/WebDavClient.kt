package com.example.webdavplayer.data.remote

import com.example.webdavplayer.domain.model.RemoteFile
import com.example.webdavplayer.domain.model.ServerConfig
import okhttp3.OkHttpClient
import okio.Source

/**
 * WebDAV 客户端抽象，屏蔽 Sardine、自签 SSL 和鉴权细节。
 *
 * [connect] 返回绑定服务器配置的 [WebDavSession]，后续操作保留该句柄，
 * 避免旧单例的“最近一次连接”状态被其他服务器请求覆盖。
 * 旧实现在配置或信任缓存未命中时额外探测，并可能将握手后的失败误报为证书错误。
 * 现在会话构建与网络验证分开：配置页通过 [verify] 检查连通性，仓库操作直接使用会话。
 */
interface WebDavClient {
    /**
     * 建立服务器会话。**不做任何网络 I/O**（纯本地构建客户端），因此不会超时、不会误报证书错误。
     * 同一配置重复调用会复用同一底层客户端。
     */
    suspend fun connect(config: ServerConfig): WebDavSession

    /**
     * 验证服务器可达性：连接并做一次 Depth=0 的 PROPFIND。
     *
     * 这是配置页「测试连接」和自签证书首连确认的唯一入口——只有这里才真的发起网络请求，
     * 失败时由 [WebDavErrorMapper] 翻译成精确的领域异常（超时 / DNS / 401 / 404 / 证书不受信任）。
     */
    suspend fun verify(config: ServerConfig)
}

/**
 * 一台服务器的操作句柄（不可变，可安全跨协程共享）。
 *
 * 约定：方法均应在 IO 线程调用（§8，禁止主线程 PROPFIND/上传）。
 */
interface WebDavSession {
    /** 归属的服务器 id。 */
    val serverId: String

    /** 构建此句柄时使用的配置快照。 */
    val config: ServerConfig

    /** 列举目录（Depth 默认 1，单层；§1.3）。 */
    suspend fun listDirectory(path: String, depth: Int = 1): List<RemoteFile>

    /** 打开流式输入（供内核边下边播；ExoPlayer 实际复用 [httpClient] 作 DataSource）。 */
    suspend fun openStream(path: String): Source

    /** 单文件上传（P0）。 */
    suspend fun upload(path: String, source: Source, size: Long?)

    /** 重命名（同目录内改名，[to] 为目标名称）。 */
    suspend fun rename(from: String, to: String)

    /** 移动（可跨目录，[from] 为完整相对路径，[to] 为目标目录相对路径，文件名取自 [from]）。 */
    suspend fun move(from: String, to: String)

    /** 删除文件或目录。 */
    suspend fun delete(path: String)

    /** 本服务器的 OkHttpClient（含自签信任 + 鉴权），供流式播放复用。 */
    fun httpClient(): OkHttpClient

    /** 流式播放专用客户端：读超时更宽松，避免大文件 seek 被误判超时。 */
    fun streamingHttpClient(): OkHttpClient
}
