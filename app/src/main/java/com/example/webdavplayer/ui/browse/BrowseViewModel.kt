package com.example.webdavplayer.ui.browse

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.PagingData
import com.example.webdavplayer.common.Result
import com.example.webdavplayer.data.network.NetworkMonitor
import com.example.webdavplayer.data.remote.WebDavPath
import com.example.webdavplayer.domain.model.PlaylistItem
import com.example.webdavplayer.domain.model.RemoteFile
import com.example.webdavplayer.domain.repository.CacheRepository
import com.example.webdavplayer.domain.repository.PlaylistRepository
import com.example.webdavplayer.domain.usecase.AddDirVideosToPlaylistUseCase
import com.example.webdavplayer.domain.usecase.BrowseDirectoryUseCase
import com.example.webdavplayer.domain.usecase.PlayMediaUseCase
import com.example.webdavplayer.domain.usecase.RenameMoveDeleteUseCase
import com.example.webdavplayer.domain.usecase.UploadFileUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.launch
import okio.Source
import javax.inject.Inject

/**
 * 浏览页 ViewModel（§6 T06 / T07）。
 * 目录分页流来自 Room；刷新/增删改走对应 UseCase。
 */
@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class BrowseViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val browseUseCase: BrowseDirectoryUseCase,
    private val addVideos: AddDirVideosToPlaylistUseCase,
    private val uploadUseCase: UploadFileUseCase,
    private val fileOps: RenameMoveDeleteUseCase,
    private val playMedia: PlayMediaUseCase,
    private val playlistRepository: PlaylistRepository,
    private val networkMonitor: NetworkMonitor,
    private val cacheRepository: CacheRepository,
) : ViewModel() {

    val serverId: String = savedStateHandle.get<String>("serverId") ?: ""

    /** 网络连接状态（UI 用来显示离线横幅）。 */
    val isOnline = networkMonitor.isOnline

    private val _path = MutableStateFlow("/")
    val path: StateFlow<String> = _path.asStateFlow()

    private val _isLoading = MutableStateFlow(false)
    val isLoading: StateFlow<Boolean> = _isLoading.asStateFlow()

    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error.asStateFlow()

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message.asStateFlow()

    private val _videosAdded = MutableStateFlow<Int?>(null)
    val videosAdded: StateFlow<Int?> = _videosAdded.asStateFlow()

    /** 目录缓存最后刷新时间戳（毫秒），供 UI 显示“更新于 Xs 前”（§1.3 优化）。 */
    private val _lastRefreshedAt = MutableStateFlow<Long?>(null)
    val lastRefreshedAt: StateFlow<Long?> = _lastRefreshedAt.asStateFlow()

    /** 当前目录分页流（来自 Room 缓存，§1.3）。 */
    val directoryFlow: Flow<PagingData<RemoteFile>> =
        _path.flatMapLatest { p -> browseUseCase(serverId, p) }

    fun loadDirectory(p: String) {
        _path.value = WebDavPath.normalize(p)
        refreshStale(_path.value)
    }

    /** 缓存优先刷新（§1.3 优化）：秒显 Room 缓存，仅超龄/为空才打 PROPFIND。 */
    private fun refreshStale(p: String) {
        viewModelScope.launch {
            _isLoading.value = true
            _error.value = null
            when (val r = browseUseCase.refreshIfStale(serverId, p)) {
                is Result.Success -> { /* 缓存已更新 */ }
                is Result.Error -> _error.value = friendlyError(r.throwable)
            }
            // 无论是否触发了网络刷新，都同步一次“最后刷新时间”（秒显缓存时也应有值）。
            _lastRefreshedAt.value = browseUseCase.lastRefreshedAt(serverId, p)
            _isLoading.value = false
        }
    }

    /**
     * 强制刷新当前目录（忽略 TTL）。
     * 重命名/移动/删除/上传等变更操作成功后调用，使 Room 缓存立即与服务器对齐、
     * Paging3 自动失效并展示最新列表（§一致性修复：避免变更后当前目录残留陈旧条目）。
     */
    fun refreshCurrentDir() = forceRefreshCurrentDir()

    /** 强制刷新忽略缓存 TTL。 */
    private fun forceRefreshCurrentDir() {
        viewModelScope.launch {
            _isLoading.value = true
            _error.value = null
            when (val r = browseUseCase.refresh(serverId, _path.value)) {
                is Result.Success -> { /* 缓存已更新 */ }
                is Result.Error -> _error.value = friendlyError(r.throwable)
            }
            _lastRefreshedAt.value = browseUseCase.lastRefreshedAt(serverId, _path.value)
            _isLoading.value = false
        }
    }

    /** 计算某文件相对服务器的完整路径（供播放/操作使用）。 */
    fun fullPath(name: String): String {
        val p = _path.value
        return if (p == "/") "/$name" else "$p/$name"
    }

    /** 长按目录：识别其中视频并加入播放列表（§1.5）。 */
    fun onDirLongClick(dir: RemoteFile) {
        viewModelScope.launch {
            when (val r = addVideos(serverId, fullPath(dir.name), replace = false)) {
                is Result.Success -> _videosAdded.value = r.data.size
                is Result.Error -> _error.value = friendlyError(r.throwable)
            }
        }
    }

    fun upload(parentPath: String, fileName: String, source: Source, size: Long?) {
        // 立即接管 Source；即使作用域已取消，也进入 use 的 finally 并关闭流。
        viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            val result = try {
                source.use { uploadUseCase(serverId, parentPath, fileName, it, size) }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Throwable) {
                Result.Error(failure)
            }
            when (val r = result) {
                is Result.Success -> {
                    _message.value = "上传成功"
                    forceRefreshCurrentDir()
                }
                is Result.Error -> _error.value = friendlyError(r.throwable)
            }
        }
    }

    fun rename(fromPath: String, toName: String) {
        viewModelScope.launch {
            when (val r = fileOps.rename(serverId, fromPath, toName)) {
                is Result.Success -> {
                    _message.value = "重命名成功"
                    forceRefreshCurrentDir()
                }
                is Result.Error -> _error.value = friendlyError(r.throwable)
            }
        }
    }

    fun move(fromPath: String, toPath: String) {
        viewModelScope.launch {
            when (val r = fileOps.move(serverId, fromPath, toPath)) {
                is Result.Success -> {
                    _message.value = "移动成功"
                    forceRefreshCurrentDir()
                }
                is Result.Error -> _error.value = friendlyError(r.throwable)
            }
        }
    }

    fun delete(path: String) {
        viewModelScope.launch {
            when (val r = fileOps.delete(serverId, path)) {
                is Result.Success -> {
                    _message.value = "已删除"
                    forceRefreshCurrentDir()
                }
                is Result.Error -> _error.value = friendlyError(r.throwable)
            }
        }
    }

    /** 直接点击媒体文件：替换播放列表为该项，跳转到播放页。实际播放由 PlayerScreen 触发。 */
    fun playFile(file: RemoteFile) {
        val item = PlaylistItem(
            id = "${file.serverId}:${fullPath(file.name)}",
            serverId = file.serverId,
            path = fullPath(file.name),
            name = file.name,
            mediaType = file.mediaType,
            durationMs = 0L,
            addedAt = System.currentTimeMillis(),
        )
        // 不再直接调 playMedia，改为加入播放列表（清空旧列表），让 PlayerScreen 负责播放
        viewModelScope.launch {
            playlistRepository.addItems(listOf(item), replace = true)
        }
    }

    fun consumeMessage() {
        _message.value = null
    }

    fun consumeError() {
        _error.value = null
    }

    fun consumeVideosAdded() {
        _videosAdded.value = null
    }

    /** 下载当前文件到本地离线缓存（P2）。 */
    fun downloadFile(path: String) {
        viewModelScope.launch {
            when (val r = cacheRepository.download(serverId, path)) {
                is Result.Success -> _message.value = "已下载到本地：${r.data.name}"
                is Result.Error -> _error.value = friendlyError(r.throwable)
            }
        }
    }

    /**
     * 将 WebDAV 异常转译为可读的中文提示（401/404/超时 是最常见的用户可见错误）。
     */
    private fun friendlyError(t: Throwable): String {
        val msg = t.message ?: ""
        return when {
            msg.contains("401") -> "认证失败（401）：请检查用户名和密码"
            msg.contains("404") -> "路径不存在（404）：目录可能已被移动或删除"
            t is java.net.SocketTimeoutException || msg.contains("timeout") ->
                "连接超时：服务器响应慢，请检查网络或稍后重试"
            else -> msg.ifBlank { "网络错误" }
        }
    }
}
