package com.example.webdavplayer.domain.repository

import com.example.webdavplayer.domain.model.EngineType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * 轻量偏好仓库（§8 / T11）。
 * 用 DataStore 持久化当前播放内核选择，供 PlayerRepository 读取。
 *
 * C5（P1）：扩展 `currentServerId` —— 记住“当前服务器”，重启后仍指向最后使用的服务器，
 * 并在切换时驱动播放列表按归属过滤（§7 / T12）。接口向后兼容，既有方法不变。
 */
interface SettingsRepository {
    /** Implementations must surface read failures instead of emitting defaults. */
    fun observeAppearancePreferences(): Flow<com.example.webdavplayer.domain.model.AppearancePreferences> =
        kotlinx.coroutines.flow.flow { throw UnsupportedOperationException("Appearance preferences unavailable") }
    suspend fun getAppearancePreferences(): com.example.webdavplayer.domain.model.AppearancePreferences =
        throw UnsupportedOperationException("Appearance preferences unavailable")
    /** Each update preserves the other appearance field and unrelated settings atomically. */
    suspend fun setThemeMode(value: com.example.webdavplayer.domain.model.ThemeMode): com.example.webdavplayer.domain.model.AppearancePreferences =
        throw UnsupportedOperationException("Appearance preferences unavailable")
    suspend fun setColorPalette(value: com.example.webdavplayer.domain.model.ColorPalette): com.example.webdavplayer.domain.model.AppearancePreferences =
        throw UnsupportedOperationException("Appearance preferences unavailable")
    suspend fun getPlaybackPreferences(): com.example.webdavplayer.domain.model.PlaybackPreferences =
        com.example.webdavplayer.domain.model.PlaybackPreferences(engineType = getEngineType())
    fun observePlaybackPreferences(): Flow<com.example.webdavplayer.domain.model.PlaybackPreferences> =
        observeEngineType().map { com.example.webdavplayer.domain.model.PlaybackPreferences(engineType = it) }
    suspend fun setPlaybackPreferences(preferences: com.example.webdavplayer.domain.model.PlaybackPreferences) {
        setEngineType(preferences.engineType)
    }

    fun observeEngineType(): Flow<EngineType>
    fun getEngineType(): EngineType
    suspend fun setEngineType(type: EngineType)

    /** 观察当前服务器 id（可能为 null：尚未选择）。 */
    fun observeCurrentServerId(): Flow<String?>

    /** 读取当前服务器 id（同步，用于非挂起上下文）。 */
    fun getCurrentServerId(): String?

    /** 写入当前服务器 id（null 表示清除）。 */
    suspend fun setCurrentServerId(id: String?)

    /** 观察下载目录（绝对路径）。默认 null = app 私有缓存目录。 */
    fun observeDownloadDir(): Flow<String?>

    /** 读取下载目录（同步，用于非挂起上下文）；null = 默认（cacheDir）。 */
    fun getDownloadDir(): String?

    /** 写入下载目录（null = 恢复默认 cacheDir）。 */
    suspend fun setDownloadDir(path: String?)
}
