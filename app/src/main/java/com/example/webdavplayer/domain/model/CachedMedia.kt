package com.example.webdavplayer.domain.model

/** 离线缓存文件（领域模型，纯 Kotlin）。 */
data class CachedMedia(
    val id: String,            // "$serverId:$path"
    val serverId: String,
    val path: String,
    val name: String,
    val size: Long,
    val downloadedAt: Long,
    /** 实际落盘绝对路径；null 表示历史记录的位置未知，不能按新下载根推导。 */
    val localPath: String? = null,
)
