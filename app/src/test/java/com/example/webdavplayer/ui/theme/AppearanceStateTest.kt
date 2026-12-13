package com.example.webdavplayer.ui.theme

import com.example.webdavplayer.domain.model.AppearancePreferences
import com.example.webdavplayer.domain.model.ColorPalette
import com.example.webdavplayer.domain.model.EngineType
import com.example.webdavplayer.domain.model.ThemeMode
import com.example.webdavplayer.domain.repository.SettingsRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class AppearanceStateTest {
    private class FakeSettings : SettingsRepository {
        val values = MutableStateFlow(AppearancePreferences())
        var observation: Flow<AppearancePreferences> = values
        var writes = 0
        var failWrite = false
        var writeGate: CompletableDeferred<Unit>? = null
        override fun observeAppearancePreferences() = observation
        override suspend fun getAppearancePreferences() = values.value
        override suspend fun setThemeMode(value: ThemeMode): AppearancePreferences {
            writes++
            writeGate?.await()
            if (failWrite) throw IOException("isolated persistence failure")
            return values.value.copy(themeMode = value).also { values.value = it }
        }
        override suspend fun setColorPalette(value: ColorPalette): AppearancePreferences {
            writes++
            writeGate?.await()
            if (failWrite) throw IOException("isolated persistence failure")
            return values.value.copy(colorPalette = value).also { values.value = it }
        }
        override fun observeEngineType() = flowOf(EngineType.MEDIA3)
        override fun getEngineType() = EngineType.MEDIA3
        override suspend fun setEngineType(type: EngineType) = Unit
        override fun observeCurrentServerId(): Flow<String?> = flowOf(null)
        override fun getCurrentServerId(): String? = null
        override suspend fun setCurrentServerId(id: String?) = Unit
        override fun observeDownloadDir(): Flow<String?> = flowOf(null)
        override fun getDownloadDir(): String? = null
        override suspend fun setDownloadDir(path: String?) = Unit
    }

    @Test fun unreadAndFailedReadsCannotWriteOrMasqueradeAsDefaults() = runBlocking {
        val job = SupervisorJob()
        val scope = CoroutineScope(coroutineContext + job)
        try {
            val repository = FakeSettings().apply { observation = flow { throw IOException("isolated read failure") } }
            val state = AppearanceState(repository, scope)
            assertNull(state.appearance.value)
            assertTrue(state.isLoading.value)
            state.setThemeMode(ThemeMode.DARK)
            state.setColorPalette(ColorPalette.ROSE)
            assertEquals(0, repository.writes)
            yield()
            assertFalse(state.isLoading.value)
            assertNull(state.appearance.value)
            assertNotNull(state.errorMessage.value)
            state.clearError()
            state.setThemeMode(ThemeMode.LIGHT)
            yield()
            assertEquals(0, repository.writes)
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun saveFailureKeepsPreviousAppearanceAndAllowsExplicitRetry() = runBlocking {
        val job = SupervisorJob()
        try {
            val repository = FakeSettings().apply { values.value = AppearancePreferences(ThemeMode.DARK, ColorPalette.OCEAN) }
            val state = AppearanceState(repository, CoroutineScope(coroutineContext + job))
            yield()
            assertFalse(state.isLoading.value)
            repository.failWrite = true
            state.setColorPalette(ColorPalette.AMBER)
            yield()
            assertEquals(AppearancePreferences(ThemeMode.DARK, ColorPalette.OCEAN), state.appearance.value)
            assertNotNull(state.errorMessage.value)
            assertFalse(state.isSaving.value)
            repository.failWrite = false
            state.setColorPalette(ColorPalette.AMBER)
            yield()
            assertEquals(AppearancePreferences(ThemeMode.DARK, ColorPalette.AMBER), state.appearance.value)
            assertNull(state.errorMessage.value)
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun inFlightSaveIsNotAppliedEarlyAndCannotBeOverwrittenByAnotherClick() = runBlocking {
        val job = SupervisorJob()
        try {
            val repository = FakeSettings()
            val state = AppearanceState(repository, CoroutineScope(coroutineContext + job))
            yield()
            repository.writeGate = CompletableDeferred()
            state.setThemeMode(ThemeMode.DARK)
            assertTrue(state.isSaving.value)
            state.setColorPalette(ColorPalette.ROSE)
            yield()
            assertEquals(1, repository.writes)
            assertEquals(AppearancePreferences(), state.appearance.value)
            repository.writeGate!!.complete(Unit)
            yield()
            yield()
            assertEquals(AppearancePreferences(ThemeMode.DARK), state.appearance.value)
            assertFalse(state.isSaving.value)
            state.setColorPalette(ColorPalette.ROSE)
            yield()
            assertEquals(AppearancePreferences(ThemeMode.DARK, ColorPalette.ROSE), state.appearance.value)
        } finally {
            job.cancelAndJoin()
        }
    }

    @Test fun observationFailureAfterLoadingRevokesWritePermission() = runBlocking {
        val job: Job = SupervisorJob()
        try {
            val gate = CompletableDeferred<Unit>()
            val repository = FakeSettings().apply {
                observation = flow {
                    emit(AppearancePreferences(ThemeMode.LIGHT, ColorPalette.VIOLET))
                    gate.await()
                    throw IOException("isolated later read failure")
                }
            }
            val state = AppearanceState(repository, CoroutineScope(coroutineContext + job))
            yield()
            assertNotNull(state.appearance.value)
            gate.complete(Unit)
            yield()
            state.setColorPalette(ColorPalette.FOREST)
            yield()
            assertEquals(0, repository.writes)
            assertNull(state.appearance.value)
            assertFalse(state.isLoading.value)
            assertNotNull(state.errorMessage.value)
        } finally {
            job.cancelAndJoin()
        }
    }
}
