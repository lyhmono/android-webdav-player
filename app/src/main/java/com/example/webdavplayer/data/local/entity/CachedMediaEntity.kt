package com.example.webdavplayer.data.local.entity

import androidx.room.Entity
import androidx.room.PrimaryKey
import com.example.webdavplayer.domain.model.CachedMedia

/**
 * 离线缓存元数据实体（Room 真相源）。
 *
 * 新记录保存实际绝对路径；历史记录缺少路径时保留为 null，不按当前设置猜测位置。
 */
@Entity(tableName = "cached_media")
data class CachedMediaEntity(
    /** `"$serverId:$path"` — 与 [com.example.webdavplayer.domain.model.PlaylistItem] id 同源。 */
    @PrimaryKey val id: String,
    val serverId: String,
    val path: String,
    val name: String,
    val size: Long,
    val downloadedAt: Long,
    val localPath: String? = null,
)

fun CachedMediaEntity.toDomain(): CachedMedia = CachedMedia(
    id = id,
    serverId = serverId,
    path = path,
    name = name,
    size = size,
    downloadedAt = downloadedAt,
    localPath = localPath,
)

fun CachedMedia.toEntity(): CachedMediaEntity = CachedMediaEntity(
    id = id,
    serverId = serverId,
    path = path,
    name = name,
    size = size,
    downloadedAt = downloadedAt,
    localPath = localPath,
)
