package com.example.webdavplayer.domain.model

/**
 * 可播放媒体（传递给 PlayerEngine，§4.2）。
 *
 * @param uri 绝对流式地址（baseUrl + 规范化相对路径）
 * @param headers 流式请求头（Basic 鉴权头由上层预置；Digest 由共享 OkHttp 拦截器处理）
 * @param name 展示名
 * @param mediaType 媒体类型
 * @param serverId 归属服务器（身份标识，不用于二次读取配置）
 * @param serverConfig URI 与凭据所属的不可变解析快照，本地文件可为空
 * @param trustSelfSigned 是否跳过 TLS 校验（仅 libVLC 内核需要此开关）
 */
data class PlayableMedia(
    val uri: String,
    val headers: Map<String, String>,
    val name: String,
    val mediaType: MediaType,
    val serverId: String,
    val trustSelfSigned: Boolean = false,
    /** URI 与凭据必须来自这份不可变解析快照；本地缓存无需服务器。 */
    val serverConfig: ServerConfig? = null,
)
