package com.example.webdavplayer.domain.usecase

import com.example.webdavplayer.domain.model.PlaylistItem
import com.example.webdavplayer.domain.repository.PlaylistRepository
import com.example.webdavplayer.domain.repository.SettingsRepository
import javax.inject.Inject

/** 先写入目标队列再切换归属，避免下载入口短暂暴露目标服务器的旧队列。 */
class ReplacePlaybackQueueUseCase @Inject constructor(
    private val playlistRepository: PlaylistRepository,
    private val settingsRepository: SettingsRepository,
) {
    suspend operator fun invoke(item: PlaylistItem) {
        playlistRepository.addItems(listOf(item), replace = true)
        settingsRepository.setCurrentServerId(item.serverId)
    }
}
