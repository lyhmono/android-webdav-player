package com.example.webdavplayer.domain.usecase

import com.example.webdavplayer.common.Result
import com.example.webdavplayer.domain.model.PlayableMedia
import com.example.webdavplayer.domain.model.PlaylistItem
import com.example.webdavplayer.domain.player.PlaylistController
import com.example.webdavplayer.domain.repository.MediaResolver
import com.example.webdavplayer.domain.repository.PlayerRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import javax.inject.Inject

/**
 * 播放某一项用例（§6 T08/T09 编排）。
 *
 * 流程：解析为 [com.example.webdavplayer.domain.model.PlayableMedia]
 * → 标记当前项 → PlayerRepository.prepare → play。
 *
 * 内核与进度由 PlayerRepository / PlaylistController 持有，UI 不直接碰内核。
 */
class PlayMediaUseCase @Inject constructor(
    private val playerRepository: PlayerRepository,
    private val playlistController: PlaylistController,
    private val mediaResolver: MediaResolver,
) {
    /**
     * @return [Result] 包含可播放媒体。
     */
    suspend operator fun invoke(
        item: PlaylistItem,
        shouldPlay: () -> Boolean = { true },
    ): Result<PlayableMedia> {
        return try {
            currentCoroutineContext().ensureActive()
            val media = mediaResolver.resolve(item)
            currentCoroutineContext().ensureActive()
            playlistController.setCurrent(item)
            currentCoroutineContext().ensureActive()
            playerRepository.prepare(media)
            currentCoroutineContext().ensureActive()
            if (shouldPlay()) playerRepository.play() else playerRepository.pause()
            Result.Success(media)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (failure: Throwable) {
            Result.Error(failure)
        }
    }
}
