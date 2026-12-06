package com.example.webdavplayer.data.player

import android.content.Context
import androidx.media3.common.util.UnstableApi
import com.example.webdavplayer.domain.model.EngineType
import com.example.webdavplayer.domain.model.PlaybackPreferences
import com.example.webdavplayer.domain.player.PlayerEngine
import javax.inject.Inject
import javax.inject.Singleton

/** 当前发行版唯一可用内核为 Media3；历史类型已在偏好层安全迁移。 */
@UnstableApi
@Singleton
open class PlayerEngineFactory @Inject constructor(
    private val streamingSource: WebDavStreamingSource,
) {
    open fun create(
        type: EngineType,
        context: Context,
        preferences: PlaybackPreferences = PlaybackPreferences(engineType = type),
    ): PlayerEngine = ExoPlayerEngine(
        context,
        streamingSource,
        preferences.copy(engineType = EngineType.MEDIA3),
    )
}
