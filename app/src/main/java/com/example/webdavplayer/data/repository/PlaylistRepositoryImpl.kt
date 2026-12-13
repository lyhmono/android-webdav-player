package com.example.webdavplayer.data.repository

import com.example.webdavplayer.data.local.dao.PlaylistDao
import com.example.webdavplayer.data.local.dao.PlaylistMetaDao
import com.example.webdavplayer.data.local.entity.PlaylistMetaEntity
import com.example.webdavplayer.data.local.entity.toDomain
import com.example.webdavplayer.data.local.entity.toEntity
import com.example.webdavplayer.domain.model.PlayMode
import com.example.webdavplayer.domain.model.PlaylistItem
import com.example.webdavplayer.domain.repository.PlaylistRepository
import com.example.webdavplayer.domain.repository.SettingsRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

/** Serial mutations wait for the initial snapshot and publish only committed database state. */
@Singleton
class PlaylistRepositoryImpl internal constructor(
    private val dao: PlaylistDao,
    private val metaDao: PlaylistMetaDao,
    private val settingsRepository: SettingsRepository,
    repositoryScope: CoroutineScope,
) : PlaylistRepository {
    @Inject
    constructor(
        dao: PlaylistDao,
        metaDao: PlaylistMetaDao,
        settingsRepository: SettingsRepository,
    ) : this(dao, metaDao, settingsRepository, CoroutineScope(SupervisorJob() + Dispatchers.IO))

    private val cache = MutableStateFlow<List<PlaylistItem>>(emptyList())
    private val modeCache = MutableStateFlow(PlayMode.SEQUENTIAL)
    private val mutation = Mutex()
    private val initialized = repositoryScope.async {
        // A failed read stays failed. Never replace an unread database with an empty cache.
        val items = dao.getAll().map { it.toDomain() }.ordered()
        val mode = metaDao.get()?.mode ?: PlayMode.SEQUENTIAL
        cache.value = items
        modeCache.value = mode
    }

    override fun observeItems(): Flow<List<PlaylistItem>> = flow {
        initialized.await()
        emitAll(combine(settingsRepository.observeCurrentServerId(), cache) { serverId, items ->
            if (serverId == null) emptyList() else items.filter { it.serverId == serverId }
        })
    }

    override fun observeMode(): Flow<PlayMode> = flow {
        initialized.await()
        emitAll(modeCache)
    }

    /** Finish an already-started commit and its memory publication even if the caller cancels. */
    private suspend fun mutate(block: suspend () -> Unit) {
        initialized.await()
        mutation.withLock {
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) { block() }
        }
    }

    override suspend fun addItems(items: List<PlaylistItem>, replace: Boolean) {
        val targetServerId = if (replace) {
            require(items.map { it.serverId }.distinct().size <= 1) { "替换队列只能包含一个服务器" }
            items.firstOrNull()?.serverId ?: settingsRepository.getCurrentServerId()
        } else null
        mutate {
            val current = cache.value
            if (replace) {
                val serverId = targetServerId ?: return@mutate
                val base = System.currentTimeMillis()
                val replacement = items.distinctBy { it.id }.mapIndexed { index, item ->
                    item.copy(addedAt = base + index)
                }
                dao.replaceServer(serverId, replacement.map { it.toEntity() })
                cache.value = (current.filterNot { it.serverId == serverId } + replacement).ordered()
            } else {
                val known = current.mapTo(mutableSetOf()) { it.id }
                val base = maxOf(System.currentTimeMillis(), (current.maxOfOrNull { it.addedAt } ?: 0L) + 1L)
                val additions = items.filter { known.add(it.id) }.mapIndexed { index, item ->
                    item.copy(addedAt = base + index)
                }
                if (additions.isEmpty()) return@mutate
                dao.upsertAll(additions.map { it.toEntity() })
                cache.value = (current + additions).ordered()
            }
        }
    }

    override suspend fun removeItem(id: String) = mutate {
        dao.deleteById(id)
        cache.value = cache.value.filterNot { it.id == id }
    }

    override suspend fun clear() {
        // Capture the visible scope before suspending on initialization or another writer.
        val serverId = settingsRepository.getCurrentServerId() ?: return
        clearServer(serverId)
    }

    override suspend fun clearServer(serverId: String) = mutate {
        dao.deleteByServerId(serverId)
        cache.value = cache.value.filterNot { it.serverId == serverId }
    }

    override suspend fun setMode(mode: PlayMode) = mutate {
        metaDao.set(PlaylistMetaEntity(mode = mode))
        modeCache.value = mode
    }

    override suspend fun reorder(fromIndex: Int, toIndex: Int) {
        val serverId = settingsRepository.getCurrentServerId() ?: return
        mutate {
            val all = cache.value
            val items = all.filter { it.serverId == serverId }.toMutableList()
            if (fromIndex !in items.indices || toIndex !in items.indices || fromIndex == toIndex) return@mutate
            items.add(toIndex, items.removeAt(fromIndex))
            val base = System.currentTimeMillis()
            val reordered = items.mapIndexed { index, item -> item.copy(addedAt = base + index) }
            dao.upsertAll(reordered.map { it.toEntity() })
            cache.value = (all.filterNot { it.serverId == serverId } + reordered).ordered()
        }
    }

    private fun List<PlaylistItem>.ordered(): List<PlaylistItem> =
        sortedWith(compareBy<PlaylistItem> { it.addedAt }.thenBy { it.id })
}
