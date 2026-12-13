package com.example.webdavplayer.ui.downloads

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.webdavplayer.common.Result
import com.example.webdavplayer.domain.model.CachedMedia
import com.example.webdavplayer.domain.repository.CacheRepository
import com.example.webdavplayer.domain.repository.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class DownloadsViewModel @Inject constructor(
    private val cacheRepository: CacheRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    /** 已下载文件列表（按下载时间倒序）。 */
    val downloads = cacheRepository.observeAll()
        .catch { failure ->
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            _error.value = "读取离线列表失败，原数据已保留"
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 当前下载目录路径；null = 默认（cacheDir）。 */
    val downloadDir = settingsRepository.observeDownloadDir()
        .catch { failure ->
            if (failure is kotlinx.coroutines.CancellationException) throw failure
            _error.value = "读取下载目录失败，请重试"
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    private val _recovering = MutableStateFlow<Set<String>>(emptySet())
    val recovering = _recovering.asStateFlow()

    fun consumeError() { _error.value = null }

    /** Old indexes lack a trustworthy location; an explicit download establishes one. */
    fun redownload(item: CachedMedia) {
        if (item.id in _recovering.value) return
        _recovering.value += item.id
        viewModelScope.launch {
            try {
                when (cacheRepository.download(item.serverId, item.path)) {
                    is Result.Success -> Unit
                    is Result.Error -> _error.value = "重新下载失败，请确认服务器可用后重试"
                }
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _error.value = "重新下载失败，请重试"
            } finally {
                _recovering.value -= item.id
            }
        }
    }

    fun delete(id: String) {
        viewModelScope.launch {
            try {
                cacheRepository.delete(id)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _error.value = "移除本地副本失败，请重试"
            }
        }
    }

    fun setDownloadDir(path: String?) {
        viewModelScope.launch {
            try {
                settingsRepository.setDownloadDir(path)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _error.value = "设置下载目录失败，请重试"
            }
        }
    }
}
