package com.example.webdavplayer.ui.servers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.webdavplayer.domain.model.ServerConfig
import com.example.webdavplayer.domain.usecase.ManageServerUseCase
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class ServerListViewModel @Inject constructor(
    private val manageServer: ManageServerUseCase,
) : ViewModel() {
    private val reload = MutableStateFlow(0)
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()

    val servers: StateFlow<List<ServerConfig>> = reload.flatMapLatest {
        manageServer.observeServers()
            .onEach { _error.value = null }
            .catch { _error.value = "读取服务器配置失败，原配置已保留。请重启应用后重试。" }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val currentServerId: StateFlow<String?> = manageServer.observeCurrentServerId()
        .catch { _error.value = "读取当前媒体源失败，请重试。" }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun retryLoad() { reload.value += 1 }

    fun removeServer(id: String) = runOperation { manageServer.removeServer(id) }

    fun selectServer(id: String, onSelected: () -> Unit = {}) = runOperation {
        manageServer.selectServer(id)
        onSelected()
    }

    private fun runOperation(block: suspend () -> Unit) = viewModelScope.launch {
        try {
            block()
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            _error.value = "媒体源操作失败，请重试。"
        }
    }
}
