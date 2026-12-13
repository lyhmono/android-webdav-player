package com.example.webdavplayer.data.repository

import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.map
import com.example.webdavplayer.data.local.dao.DirectoryMetaDao
import com.example.webdavplayer.data.local.dao.RemoteFileDao
import com.example.webdavplayer.data.local.entity.DirectoryMetaEntity
import com.example.webdavplayer.data.local.entity.toDomain
import com.example.webdavplayer.data.local.entity.toEntity
import com.example.webdavplayer.data.remote.WebDavClient
import com.example.webdavplayer.data.remote.WebDavPath
import com.example.webdavplayer.domain.model.RemoteFile
import com.example.webdavplayer.domain.repository.BrowseRepository
import com.example.webdavplayer.domain.repository.ServerRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okio.Source
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 浏览仓库实现（§6 T06）。
 * 真相源 = Room；大目录用 Paging3（§1.3）。
 *
 * 每个操作使用 [WebDavClient.connect] 返回的服务器会话句柄。
 * connect 不发网络探测，避免旧实现在配置/信任缓存未命中时额外发送一次 PROPFIND。
 */
@Singleton
class BrowseRepositoryImpl @Inject constructor(
    private val webDavClient: WebDavClient,
    private val remoteFileDao: RemoteFileDao,
    private val directoryMetaDao: DirectoryMetaDao,
    private val serverRepository: ServerRepository,
) : BrowseRepository {

    override fun getDirectory(serverId: String, path: String): Flow<PagingData<RemoteFile>> {
        val norm = WebDavPath.normalize(path)
        return Pager(
            config = PagingConfig(pageSize = 60, enablePlaceholders = false),
            pagingSourceFactory = { remoteFileDao.pagingSource(serverId, norm) },
        ).flow.map { pagingData -> pagingData.map { it.toDomain() } }
    }

    private data class Directory(val serverId: String, val path: String)
    private class RefreshState {
        val mutex = Mutex()
        var generation = 0L // Accessed only under mutex, including invalidation.
        var invalidated = false // Also protects freshness if persisting invalidation fails.
    }
    private val refreshStates = ConcurrentHashMap<Directory, RefreshState>()
    private fun refreshState(serverId: String, path: String): RefreshState =
        refreshStates.getOrPut(Directory(serverId, path)) { RefreshState() }

    override suspend fun refreshDirectory(serverId: String, path: String) = withContext(Dispatchers.IO) {
        val norm = WebDavPath.normalize(path)
        val state = refreshState(serverId, norm)
        val generation = state.mutex.withLock { ++state.generation }
        try {
            val cfg = serverRepository.getById(serverId)
                ?: throw IllegalStateException("server not found: $serverId")
            val files = webDavClient.connect(cfg).listDirectory(norm, 1)
            currentCoroutineContext().ensureActive()
            state.mutex.withLock {
                if (generation != state.generation) return@withLock
                require(files.all { it.serverId == serverId && WebDavPath.normalize(it.parentPath) == norm }) {
                    "目录响应包含其他服务器或目录的条目"
                }
                directoryMetaDao.replaceSnapshot(
                    DirectoryMetaEntity(metaId(serverId, norm), serverId, norm, System.currentTimeMillis()),
                    files.map { it.toEntity() },
                )
                state.invalidated = false
            }
        } catch (error: Throwable) {
            // Failed replacement rolls back its snapshot; never mark the previous data fresh.
            try {
                withContext(NonCancellable) {
                    state.mutex.withLock {
                        if (generation == state.generation) {
                            ++state.generation
                            state.invalidated = true
                            directoryMetaDao.clearDirectory(serverId, norm)
                        }
                    }
                }
            } catch (cleanup: Throwable) {
                error.addSuppressed(cleanup)
            }
            throw error
        }
    }

    override suspend fun refreshIfStale(
        serverId: String,
        path: String,
        maxAgeMs: Long,
    ) = withContext(Dispatchers.IO) {
        if (isCacheFresh(serverId, path, maxAgeMs)) return@withContext
        refreshDirectory(serverId, path)
    }

    override suspend fun isCacheFresh(
        serverId: String,
        path: String,
        maxAgeMs: Long,
    ): Boolean = withContext(Dispatchers.IO) {
        val norm = WebDavPath.normalize(path)
        val state = refreshState(serverId, norm)
        state.mutex.withLock {
            if (state.invalidated) return@withLock false
            val meta = directoryMetaDao.get(serverId, norm) ?: return@withLock false
            if (System.currentTimeMillis() - meta.lastRefreshedAt > maxAgeMs) return@withLock false
            // 已刷新且未超龄，还需缓存非空才视为可用。
            remoteFileDao.countDirectory(serverId, norm) > 0
        }
    }

    override suspend fun getLastRefreshedAt(serverId: String, path: String): Long? =
        withContext(Dispatchers.IO) {
            val norm = WebDavPath.normalize(path)
            val state = refreshState(serverId, norm)
            state.mutex.withLock {
                if (state.invalidated) null else directoryMetaDao.get(serverId, norm)?.lastRefreshedAt
            }
        }

    override suspend fun invalidateDirectory(serverId: String, path: String) =
        withContext(Dispatchers.IO) {
            val norm = WebDavPath.normalize(path)
            val state = refreshState(serverId, norm)
            state.mutex.withLock {
                ++state.generation
                state.invalidated = true
                directoryMetaDao.clearDirectory(serverId, norm)
            }
        }

    /** 目录元数据复合主键：`"$serverId::$parentPath"`。 */
    private fun metaId(serverId: String, parentPath: String): String = "$serverId::$parentPath"

    override suspend fun listDirectory(serverId: String, path: String): List<RemoteFile> =
        withContext(Dispatchers.IO) {
            val cfg = serverRepository.getById(serverId) ?: return@withContext emptyList()
            webDavClient.connect(cfg).listDirectory(WebDavPath.normalize(path), 1)
        }

    /** Keep aggregated failures out of coroutine recovery and prompt-cancellation return paths. */
    private suspend fun mutationContext(operation: suspend () -> Throwable?) {
        var pending: Throwable? = null
        try {
            withContext(Dispatchers.IO) {
                // Store before dispatching back: a cancelled caller may discard the return value.
                pending = operation()
            }
        } catch (boundaryError: Throwable) {
            if (pending == null) pending = boundaryError
        }
        // Throw in the caller's context, after the last repository dispatcher boundary.
        pending?.let { throw it }
    }

    /** Try every invalidation and return the remote failure (including cancellation). */
    private suspend fun mutateAndInvalidate(
        serverId: String,
        directories: List<String>,
        operation: suspend () -> Unit,
    ): Throwable? {
        var failure: Throwable? = null
        try {
            operation()
        } catch (error: Throwable) {
            failure = error
        }
        withContext(NonCancellable) {
            for (directory in directories.distinct()) {
                try {
                    invalidateDirectory(serverId, directory)
                } catch (cleanup: Throwable) {
                    val primary = failure
                    if (primary == null) failure = cleanup
                    else if (primary !== cleanup) primary.addSuppressed(cleanup)
                }
            }
        }
        return failure
    }

    override suspend fun rename(serverId: String, fromPath: String, toName: String) =
        mutationContext {
            val cfg = serverRepository.getById(serverId)
                ?: throw IllegalStateException("server not found: $serverId")
            mutateAndInvalidate(serverId, listOf(WebDavPath.parentOf(fromPath))) {
                webDavClient.connect(cfg).rename(WebDavPath.normalize(fromPath), toName)
            }
        }

    override suspend fun move(serverId: String, fromPath: String, toPath: String) =
        mutationContext {
            val cfg = serverRepository.getById(serverId)
                ?: throw IllegalStateException("server not found: $serverId")
            mutateAndInvalidate(serverId, listOf(WebDavPath.parentOf(fromPath), toPath)) {
                webDavClient.connect(cfg)
                    .move(WebDavPath.normalize(fromPath), WebDavPath.normalize(toPath))
            }
        }

    override suspend fun delete(serverId: String, path: String) = mutationContext {
        val cfg = serverRepository.getById(serverId)
            ?: throw IllegalStateException("server not found: $serverId")
        mutateAndInvalidate(serverId, listOf(WebDavPath.parentOf(path))) {
            webDavClient.connect(cfg).delete(WebDavPath.normalize(path))
        }
    }

    override suspend fun upload(
        serverId: String,
        path: String,
        source: Source,
        size: Long?,
    ) = mutationContext {
        val cfg = serverRepository.getById(serverId)
            ?: throw IllegalStateException("server not found: $serverId")
        // A cancelled/failed PUT may already have changed its remote parent directory.
        mutateAndInvalidate(serverId, listOf(WebDavPath.parentOf(path))) {
            webDavClient.connect(cfg).upload(WebDavPath.normalize(path), source, size)
        }
    }
}
