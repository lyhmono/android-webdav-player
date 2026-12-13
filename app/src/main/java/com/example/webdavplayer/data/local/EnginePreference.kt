package com.example.webdavplayer.data.local

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.floatPreferencesKey
import com.example.webdavplayer.domain.model.PlaybackPreferences
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.datastore.preferences.preferencesDataStoreFile
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.webdavplayer.domain.model.EngineType
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 播放内核选择 + 当前服务器偏好（§8 / T11 + C5）。
 * 用 DataStore 持久化当前内核类型与“当前服务器 id”，复用同一 `settings` DataStore 文件。
 */
@Singleton
class EnginePreference internal constructor(
    private val dataStore: DataStore<Preferences>,
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(createSettingsDataStore(context))

    companion object {
        private fun createSettingsDataStore(context: Context): DataStore<Preferences> = PreferenceDataStoreFactory.create(
            migrations = listOf(object : androidx.datastore.core.DataMigration<Preferences> {
                override suspend fun shouldMigrate(currentData: Preferences): Boolean =
                    currentData[stringPreferencesKey("engine_type")]?.let { it != EngineType.MEDIA3.name } == true

                override suspend fun migrate(currentData: Preferences): Preferences =
                    currentData.toMutablePreferences().apply {
                        this[stringPreferencesKey("engine_type")] = EngineType.MEDIA3.name
                    }

                override suspend fun cleanUp() = Unit
            }),
            produceFile = { context.preferencesDataStoreFile("settings") },
        )
    }

    private val themeModeKey = stringPreferencesKey("appearance_theme_mode")
    private val colorPaletteKey = stringPreferencesKey("appearance_color_palette")

    private fun readAppearance(prefs: Preferences): com.example.webdavplayer.domain.model.AppearancePreferences =
        com.example.webdavplayer.domain.model.AppearancePreferences.fromStored(prefs[themeModeKey], prefs[colorPaletteKey])

    val appearancePreferencesFlow: Flow<com.example.webdavplayer.domain.model.AppearancePreferences> =
        dataStore.data.map(::readAppearance).distinctUntilChanged()

    suspend fun getAppearancePreferences() = appearancePreferencesFlow.first()

    suspend fun setThemeMode(value: com.example.webdavplayer.domain.model.ThemeMode): com.example.webdavplayer.domain.model.AppearancePreferences {
        // Validate the complete current appearance before writing, even for a different field.
        val persisted = dataStore.edit { prefs ->
            readAppearance(prefs)
            prefs[themeModeKey] = value.storageKey
        }
        return readAppearance(persisted)
    }

    suspend fun setColorPalette(value: com.example.webdavplayer.domain.model.ColorPalette): com.example.webdavplayer.domain.model.AppearancePreferences {
        val persisted = dataStore.edit { prefs ->
            readAppearance(prefs)
            prefs[colorPaletteKey] = value.storageKey
        }
        return readAppearance(persisted)
    }

    private val key = stringPreferencesKey("engine_type")
    private val currentServerKey = stringPreferencesKey("current_server_id")
    private val downloadDirKey = stringPreferencesKey("download_dir")

    private val bufferKey = stringPreferencesKey("playback_buffer_profile")
    private val fallbackKey = booleanPreferencesKey("playback_decoder_fallback")
    private val speedKey = floatPreferencesKey("playback_default_speed")
    // 读取失败必须显式传给 UI；不能把默认值当成功读取后覆盖已存偏好。
    private val preferences = dataStore.data

    val playbackPreferencesFlow: Flow<PlaybackPreferences> = preferences.map { prefs ->
        PlaybackPreferences.fromStored(prefs[key], prefs[bufferKey], prefs[fallbackKey], prefs[speedKey])
    }.distinctUntilChanged()

    suspend fun getPlaybackPreferences(): PlaybackPreferences = playbackPreferencesFlow.first()

    suspend fun setPlaybackPreferences(value: PlaybackPreferences) {
        dataStore.edit { prefs ->
            prefs[key] = value.engineType.name
            prefs[bufferKey] = value.bufferProfile.name
            prefs[fallbackKey] = value.decoderFallbackEnabled
            prefs[speedKey] = value.defaultSpeed
        }
    }

    val engineTypeFlow: Flow<EngineType> = playbackPreferencesFlow.map { it.engineType }.distinctUntilChanged()

    suspend fun get(): EngineType = getPlaybackPreferences().engineType

    suspend fun set(type: EngineType) {
        dataStore.edit { it[key] = type.name }
    }

    /** 观察当前服务器 id（C5）。 */
    val currentServerIdFlow: Flow<String?> = dataStore.data.map { prefs -> prefs[currentServerKey] }

    /** 读取当前服务器 id（C5）。 */
    suspend fun getCurrentServerId(): String? = dataStore.data.first()[currentServerKey]

    /** 写入当前服务器 id（null 表示清除，C5）。 */
    suspend fun setCurrentServerId(id: String?) {
        dataStore.edit { prefs ->
            if (id == null) prefs.remove(currentServerKey) else prefs[currentServerKey] = id
        }
    }

    /** 观察下载目录（绝对路径）。null = 默认 cacheDir。 */
    val downloadDirFlow: Flow<String?> = dataStore.data.map { prefs -> prefs[downloadDirKey] }

    /** 读取下载目录（同步）。 */
    suspend fun getDownloadDir(): String? = dataStore.data.first()[downloadDirKey]

    /** 写入下载目录（null = 恢复默认 cacheDir）。 */
    suspend fun setDownloadDir(path: String?) {
        dataStore.edit { prefs ->
            if (path == null) prefs.remove(downloadDirKey) else prefs[downloadDirKey] = path
        }
    }
}
