package com.example.webdavplayer.ui.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import com.example.webdavplayer.domain.model.CachedMedia
import com.example.webdavplayer.domain.model.EngineType
import com.example.webdavplayer.domain.model.BufferProfile
import com.example.webdavplayer.domain.model.PlaybackPreferences
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import com.example.webdavplayer.domain.model.TrustedCert
import com.example.webdavplayer.domain.repository.CacheRepository
import com.example.webdavplayer.domain.repository.SettingsRepository
import com.example.webdavplayer.domain.usecase.ManageServerUseCase
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.collect
import javax.inject.Inject

/** 设置页 ViewModel：内核选择 + 已信任证书管理 + 离线缓存管理（P2）。 */
@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val manageServer: ManageServerUseCase,
    private val settingsRepository: SettingsRepository,
    private val cacheRepository: CacheRepository,
) : ViewModel() {

    private val _playbackPreferences = MutableStateFlow(PlaybackPreferences())
    val playbackPreferences = _playbackPreferences.asStateFlow()
    private val _isLoading = MutableStateFlow(true)
    val isLoading = _isLoading.asStateFlow()
    val isLoadingPlaybackPreferences = isLoading
    private val _isSaving = MutableStateFlow(false)
    val isSaving = _isSaving.asStateFlow()
    val isSavingPlaybackPreferences = isSaving
    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage = _errorMessage.asStateFlow()

    private val _readFailed = MutableStateFlow(false)
    val readFailed = _readFailed.asStateFlow()
    private var readJob: Job? = null

    init { retryLoadPlaybackPreferences() }

    fun retryLoadPlaybackPreferences() {
        if (readJob?.isActive == true) return
        _isLoading.value = true
        _readFailed.value = false
        readJob = viewModelScope.launch {
            try {
                settingsRepository.observePlaybackPreferences().collect {
                    _playbackPreferences.value = it
                    _isLoading.value = false
                    _readFailed.value = false
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _isLoading.value = false
                _readFailed.value = true
                _errorMessage.value = "读取播放设置失败，请点击重试"
            }
        }
    }

    fun clearError() { _errorMessage.value = null }

    fun setPlaybackPreferences(preferences: PlaybackPreferences) {
        if (_isLoading.value || _isSaving.value || _readFailed.value) return
        _isSaving.value = true
        viewModelScope.launch {
            try {
                settingsRepository.setPlaybackPreferences(preferences)
                _playbackPreferences.value = preferences
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _errorMessage.value = "保存播放设置失败，请重试"
            } finally {
                _isSaving.value = false
            }
        }
    }

    fun setBufferProfile(value: BufferProfile) = setPlaybackPreferences(_playbackPreferences.value.copy(bufferProfile = value))
    fun setDecoderFallback(value: Boolean) = setPlaybackPreferences(_playbackPreferences.value.copy(decoderFallbackEnabled = value))
    fun setDefaultSpeed(value: Float) {
        if (!value.isFinite() || value !in PlaybackPreferences.MIN_SPEED..PlaybackPreferences.MAX_SPEED) {
            _errorMessage.value = "播放倍速必须在 0.25 至 3.0 之间"
            return
        }
        setPlaybackPreferences(_playbackPreferences.value.copy(defaultSpeed = value))
    }
    fun updateBufferProfile(value: BufferProfile) = setBufferProfile(value)
    fun updateDecoderFallback(value: Boolean) = setDecoderFallback(value)
    fun updateDefaultSpeed(value: Float) = setDefaultSpeed(value)

    val engineType: StateFlow<EngineType> = settingsRepository.observeEngineType()
        .reportFailure("读取播放设置失败，请重试")
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), EngineType.MEDIA3)

    val certs: StateFlow<List<TrustedCert>> = manageServer.observeCerts()
        .reportFailure("读取证书失败，原数据已保留")
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 离线缓存列表（按下载时间倒序）。 */
    val cachedMedia: StateFlow<List<CachedMedia>> = cacheRepository.observeAll()
        .reportFailure("读取离线列表失败，原数据已保留")
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** 当前下载目录路径；null = 默认（app 私有 cacheDir）。 */
    val downloadDir: StateFlow<String?> = settingsRepository.observeDownloadDir()
        .reportFailure("读取下载目录失败，请重试")
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun removeCert(id: String) = runOperation("删除证书失败") { manageServer.removeCert(id) }

    /** 删除指定缓存（清理本地文件 + Room 记录）。 */
    fun deleteCache(id: String) = runOperation("删除缓存失败") { cacheRepository.delete(id) }

    /** 设置下载目录（null = 恢复默认 cacheDir）。 */
    fun setDownloadDir(path: String?) = runOperation("设置下载目录失败") { settingsRepository.setDownloadDir(path) }

    private fun <T> Flow<T>.reportFailure(message: String): Flow<T> = catch { error ->
        if (error is CancellationException) throw error
        _errorMessage.value = message
    }

    private fun runOperation(message: String, block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            _errorMessage.value = message
        }
    }
}
