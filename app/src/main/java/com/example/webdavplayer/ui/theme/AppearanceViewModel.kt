package com.example.webdavplayer.ui.theme

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.webdavplayer.domain.model.AppearancePreferences
import com.example.webdavplayer.domain.model.ColorPalette
import com.example.webdavplayer.domain.model.ThemeMode
import com.example.webdavplayer.domain.repository.SettingsRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import javax.inject.Inject

/** Share this instance between the app theme and settings so a successful save applies immediately. */
@HiltViewModel
class AppearanceViewModel @Inject constructor(repository: SettingsRepository) : ViewModel() {
    private val state = AppearanceState(repository, viewModelScope)
    val appearance = state.appearance
    val isLoading = state.isLoading
    val isSaving = state.isSaving
    val errorMessage = state.errorMessage
    fun setThemeMode(value: ThemeMode) = state.setThemeMode(value)
    fun setColorPalette(value: ColorPalette) = state.setColorPalette(value)
    fun clearError() = state.clearError()
}

/** Scope injection allows ordinary JVM tests of loading, failure and write serialization. */
internal class AppearanceState(
    private val repository: SettingsRepository,
    private val scope: CoroutineScope,
) {
    private val _appearance = MutableStateFlow<AppearancePreferences?>(null)
    val appearance = _appearance.asStateFlow()
    private val _isLoading = MutableStateFlow(true)
    val isLoading = _isLoading.asStateFlow()
    private val _isSaving = MutableStateFlow(false)
    val isSaving = _isSaving.asStateFlow()
    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage = _errorMessage.asStateFlow()
    private var canWrite = false

    init {
        scope.launch {
            try {
                repository.observeAppearancePreferences().collect { value ->
                    _appearance.value = value
                    canWrite = true
                    _isLoading.value = false
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                canWrite = false
                _appearance.value = null
                _isLoading.value = false
                _errorMessage.value = "读取外观设置失败，已禁用修改以保护原设置，请重新启动应用后重试"
            }
        }
    }

    fun clearError() { _errorMessage.value = null }

    fun setThemeMode(value: ThemeMode) = save { repository.setThemeMode(value) }
    fun setColorPalette(value: ColorPalette) = save { repository.setColorPalette(value) }

    private fun save(write: suspend () -> AppearancePreferences) {
        if (!canWrite || _isLoading.value || _isSaving.value) return
        _isSaving.value = true
        scope.launch {
            try {
                val persisted = write()
                _appearance.value = persisted
                _errorMessage.value = null
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                _errorMessage.value = "保存外观设置失败，未应用更改，请重试"
            } finally {
                _isSaving.value = false
            }
        }
    }
}
