package com.example.webdavplayer.ui.playlist

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.webdavplayer.domain.model.PlayMode
import com.example.webdavplayer.domain.model.PlaylistItem
import com.example.webdavplayer.domain.repository.PlaylistRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Repository failures stay visible; an unread queue must never look like a writable empty queue. */
@HiltViewModel
class PlaylistViewModel @Inject constructor(
    private val playlistRepository: PlaylistRepository,
) : ViewModel() {
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private val _readFailed = MutableStateFlow(false)
    val readFailed = _readFailed.asStateFlow()

    val items: StateFlow<List<PlaylistItem>> = playlistRepository.observeItems()
        .reportReadFailure()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val mode: StateFlow<PlayMode> = playlistRepository.observeMode()
        .reportReadFailure()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), PlayMode.SEQUENTIAL)

    fun removeItem(id: String) = runOperation { playlistRepository.removeItem(id) }

    fun clear(serverId: String) = runOperation { playlistRepository.clearServer(serverId) }

    fun setMode(mode: PlayMode) = runOperation { playlistRepository.setMode(mode) }

    fun reorder(from: Int, to: Int) = runOperation { playlistRepository.reorder(from, to) }

    fun clearError() {
        if (!_readFailed.value) _error.value = null
    }

    private fun <T> Flow<T>.reportReadFailure(): Flow<T> = catch { failure ->
        if (failure is CancellationException) throw failure
        _readFailed.value = true
        _error.value = "读取播放队列失败，原数据已保留。请重新启动应用后重试。"
    }

    private fun runOperation(block: suspend () -> Unit) = viewModelScope.launch {
        if (_readFailed.value) return@launch
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            _error.value = "队列操作未完成，请重试。"
        }
    }
}
