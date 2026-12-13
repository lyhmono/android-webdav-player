package com.example.webdavplayer.ui.servers

import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import androidx.lifecycle.viewModelScope
import com.example.webdavplayer.common.Result
import com.example.webdavplayer.data.log.AppLogger
import com.example.webdavplayer.domain.exception.AuthFailException
import com.example.webdavplayer.domain.exception.CertUntrustedException
import com.example.webdavplayer.domain.exception.InvalidServerUrlException
import com.example.webdavplayer.domain.exception.NetworkTimeoutException
import com.example.webdavplayer.domain.exception.NetworkUnreachableException
import com.example.webdavplayer.domain.exception.WebDavNotFoundException
import com.example.webdavplayer.domain.exception.WebDavProtocolException
import com.example.webdavplayer.domain.model.ServerConfig
import com.example.webdavplayer.domain.model.TrustedCert
import com.example.webdavplayer.domain.usecase.ManageServerUseCase
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.util.UUID
import javax.inject.Inject

/** 自签证书确认弹窗状态。 */
data class CertDialogState(
    val fingerprint: String,
    val issuer: String,
    val pendingConfig: ServerConfig,
)

/** 服务器配置页（新增/编辑）ViewModel（§1.4 / §6 T10）。 */
@HiltViewModel
class ServerConfigViewModel @Inject constructor(
    private val manageServer: ManageServerUseCase,
) : ViewModel() {

    private val _connecting = MutableStateFlow(false)
    val connecting: StateFlow<Boolean> = _connecting.asStateFlow()

    private val _certDialog = MutableStateFlow<CertDialogState?>(null)
    val certDialog: StateFlow<CertDialogState?> = _certDialog.asStateFlow()

    private val _savedServerId = MutableStateFlow<String?>(null)
    val savedServerId: StateFlow<String?> = _savedServerId.asStateFlow()

    private val _lastError = MutableStateFlow<String?>(null)
    val lastError: StateFlow<String?> = _lastError.asStateFlow()

    // ViewModel memory survives Activity recreation without putting passwords into SavedState.
    private val _draft = MutableStateFlow<ServerConfig?>(null)
    val draft: StateFlow<ServerConfig?> = _draft.asStateFlow()
    private var loadingDraft = false

    fun loadDraft(id: String?) {
        if (_draft.value != null || loadingDraft) return
        loadingDraft = true
        viewModelScope.launch {
            try {
                _draft.value = if (id == null) {
                    ServerConfig(
                        id = UUID.randomUUID().toString(),
                        name = "", baseUrl = "", username = "", encryptedPassword = "",
                        authType = com.example.webdavplayer.domain.model.AuthType.BASIC,
                        trustSelfSigned = false, createdAt = System.currentTimeMillis(),
                    )
                } else {
                    manageServer.getServer(id) ?: error("服务器配置不存在")
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _lastError.value = "读取服务器配置失败，请重试。原配置保持不变。"
            } finally {
                loadingDraft = false
            }
        }
    }

    fun updateDraft(update: (ServerConfig) -> ServerConfig) {
        if (!_connecting.value) _draft.value?.let { _draft.value = update(it) }
    }

    /** 测试、持久化和选择均成功后才通知页面进入媒体库。 */
    fun attemptConnect(config: ServerConfig) = connectAndSave(config, null)

    private fun connectAndSave(config: ServerConfig, trustedCert: TrustedCert?) {
        if (_connecting.value) return
        _connecting.value = true
        _lastError.value = null
        _savedServerId.value = null
        viewModelScope.launch {
            try {
                if (trustedCert != null) {
                    manageServer.trustCert(trustedCert)
                    _certDialog.value = null
                }
                when (val result = manageServer.connect(config)) {
                    is Result.Success -> {
                        manageServer.saveAndSelectServer(config)
                        _savedServerId.value = config.id
                    }
                    is Result.Error -> {
                        val failure = result.throwable
                        if (failure is CertUntrustedException) {
                            _certDialog.value = CertDialogState(
                                failure.sha256Fingerprint, failure.issuer, config,
                            )
                        } else {
                            _lastError.value = friendlyError(failure)
                            AppLogger.logException("ServerConfig", failure)
                        }
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _lastError.value = "保存服务器或证书失败，请重试。"
            } finally {
                _connecting.value = false
            }
        }
    }

    fun trustAndContinue() {
        val dialog = _certDialog.value ?: return
        connectAndSave(
            dialog.pendingConfig,
            TrustedCert(
                id = UUID.randomUUID().toString(),
                serverId = dialog.pendingConfig.id,
                sha256Fingerprint = dialog.fingerprint,
                issuer = dialog.issuer,
                trustedAt = System.currentTimeMillis(),
            ),
        )
    }

    fun dismissCertDialog() {
        _certDialog.value = null
    }

    /** 取出并清除「已保存」标记（供界面跳转）。 */
    fun consumeSaved(): String? {
        val id = _savedServerId.value
        _savedServerId.value = null
        return id
    }

    fun consumeError() {
        _lastError.value = null
    }

    /** 按领域异常类型显示连接失败原因，避免仅靠错误消息猜测类型。 */
    private fun friendlyError(t: Throwable): String = when (t) {
        is NetworkTimeoutException -> when (t.stage) {
            NetworkTimeoutException.Stage.CONNECT ->
                "连接服务器超时：地址或端口不通。请确认服务器已启动、端口正确，且手机与服务器在同一网络。"
            NetworkTimeoutException.Stage.HANDSHAKE ->
                "建立加密连接超时：可能是端口被占用或被防火墙拦截。若使用自签证书，请确认已勾选「信任自签证书」。"
            NetworkTimeoutException.Stage.WRITE ->
                "上传数据超时：网络较慢或服务器写入受限，请稍后重试。"
            NetworkTimeoutException.Stage.READ ->
                "服务器响应超时：地址可能写错，或服务器负载过高。请检查 WebDAV 根路径后重试。"
        }
        is NetworkUnreachableException -> t.message
        is AuthFailException -> "认证失败：用户名或密码不正确，或该账号没有访问此路径的权限。"
        is WebDavNotFoundException -> "路径不存在：请检查 WebDAV 根路径是否填写正确（例如 /dav 或 /remote.php/dav/files/用户名）。"
        is WebDavProtocolException -> "服务器返回异常（HTTP ${t.statusCode}）：请检查服务器配置或联系管理员。"
        is InvalidServerUrlException -> "服务器地址格式不正确：请以 http:// 或 https:// 开头，并确认端口号。"
        is CertUntrustedException -> "证书不受信任：请在弹窗中核对指纹后确认信任。"
        else -> t.message?.ifBlank { "连接失败" } ?: "连接失败"
    }
}
