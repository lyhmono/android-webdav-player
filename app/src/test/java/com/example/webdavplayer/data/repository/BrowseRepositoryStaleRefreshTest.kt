package com.example.webdavplayer.data.repository

import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.example.webdavplayer.common.Result
import com.example.webdavplayer.data.local.dao.DirectoryMetaDao
import com.example.webdavplayer.data.local.dao.RemoteFileDao
import com.example.webdavplayer.data.local.entity.DirectoryMetaEntity
import com.example.webdavplayer.data.local.entity.RemoteFileEntity
import com.example.webdavplayer.data.remote.WebDavClient
import com.example.webdavplayer.data.remote.WebDavSession
import com.example.webdavplayer.domain.model.AuthType
import com.example.webdavplayer.domain.model.MediaType
import com.example.webdavplayer.domain.model.RemoteFile
import com.example.webdavplayer.domain.model.ServerConfig
import com.example.webdavplayer.domain.repository.BrowseRepository
import com.example.webdavplayer.domain.repository.ServerRepository
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.async
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.util.concurrent.atomic.AtomicInteger
import okhttp3.OkHttpClient
import okio.Source
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [BrowseRepositoryImpl] 缓存优先 / TTL 条件刷新 单元测试（§1.3 优化）。
 *
 * 用假 DAO / 假 WebDavClient 直接构造仓库，验证：
 * - 缓存新鲜且非空 → [BrowseRepository.refreshIfStale] 不打 PROPFIND；
 * - 无元数据 / 超龄 / 缓存为空 → 触发刷新（PROPFIND）并记录时间戳；
 * - [BrowseRepository.refreshDirectory] 成功后写入目录刷新时间戳且缓存非空。
 */
class BrowseRepositoryStaleRefreshTest {

    private fun sampleFile(name: String, parentPath: String = "/"): RemoteFile = RemoteFile(
        id = "s1:$parentPath/$name",
        serverId = "s1",
        parentPath = parentPath,
        name = name,
        isDirectory = false,
        size = 0L,
        contentType = "video/mp4",
        lastModified = 0L,
        eTag = "",
        mediaType = MediaType.VIDEO,
    )

    private class FakeRemoteFileDao : RemoteFileDao {
        private val counts = mutableMapOf<Pair<String, String>, Int>()
        var lastNames: List<String> = emptyList()

        fun setCount(serverId: String, parentPath: String, n: Int) {
            counts[serverId to parentPath] = n
        }

        override suspend fun upsertAll(list: List<RemoteFileEntity>) {
            lastNames = list.map { it.name }
            if (list.isNotEmpty()) {
                val e = list.first()
                counts[e.serverId to e.parentPath] = list.size
            }
        }

        override fun pagingSource(
            serverId: String,
            parentPath: String,
        ): PagingSource<Int, RemoteFileEntity> = object : PagingSource<Int, RemoteFileEntity>() {
            // 本测试不经过 getDirectory/pagingSource 路径，仅满足接口契约。
            override suspend fun load(params: PagingSource.LoadParams<Int>): PagingSource.LoadResult<Int, RemoteFileEntity> =
                PagingSource.LoadResult.Page(emptyList(), null, null)

            override fun getRefreshKey(state: PagingState<Int, RemoteFileEntity>): Int? = null
        }

        override suspend fun clearDirectory(serverId: String, parentPath: String) {
            counts[serverId to parentPath] = 0
        }

        override suspend fun clearServer(serverId: String) {
            counts.keys.removeAll { it.first == serverId }
        }

        override suspend fun countDirectory(serverId: String, parentPath: String): Int =
            counts[serverId to parentPath] ?: 0
    }

    private class FakeDirectoryMetaDao(private val files: FakeRemoteFileDao) : DirectoryMetaDao {
        private val store = mutableMapOf<String, DirectoryMetaEntity>()
        var rejectClear = false
        val rejectPaths = mutableSetOf<String>()
        val clearAttempts = mutableListOf<String>()

        override suspend fun clearSnapshotFiles(serverId: String, parentPath: String) =
            files.clearDirectory(serverId, parentPath)

        override suspend fun insertSnapshotFiles(files: List<RemoteFileEntity>) =
            this.files.upsertAll(files)

        override suspend fun upsert(meta: DirectoryMetaEntity) {
            store[meta.id] = meta
        }

        override suspend fun get(serverId: String, parentPath: String): DirectoryMetaEntity? =
            store["$serverId::$parentPath"]

        override suspend fun clearDirectory(serverId: String, parentPath: String) {
            clearAttempts += parentPath
            if (rejectClear || parentPath in rejectPaths) throw java.io.IOException("invalidation fixture: $parentPath")
            store.remove("$serverId::$parentPath")
        }

        override suspend fun clearServer(serverId: String) {
            store.keys.removeAll { it.startsWith("$serverId::") }
        }
    }

    private class FakeWebDavClient : WebDavClient {
        var listDirectoryCallCount = 0
        var listDirectoryResult: List<RemoteFile> = emptyList()
        var onList: (suspend (String) -> List<RemoteFile>)? = null
        var onMove: (suspend () -> Unit)? = null

        override suspend fun connect(config: ServerConfig): WebDavSession = session

        override suspend fun verify(config: ServerConfig) = Unit

        private val session = object : WebDavSession {
            override val serverId: String = "s1"
            override val config: ServerConfig =
                ServerConfig("s1", "n", "https://x", "u", "p", AuthType.BASIC, false, 0)

            override suspend fun listDirectory(path: String, depth: Int): List<RemoteFile> {
                listDirectoryCallCount++
                return onList?.invoke(path) ?: listDirectoryResult
            }

            override suspend fun openStream(path: String): Source =
                throw UnsupportedOperationException("not used in browse test")

            override suspend fun upload(path: String, source: Source, size: Long?) = Unit
            override suspend fun rename(from: String, to: String) = Unit
            override suspend fun move(from: String, to: String) { onMove?.invoke() }
            override suspend fun delete(path: String) = Unit
            override fun httpClient(): OkHttpClient = OkHttpClient()
            override fun streamingHttpClient(): OkHttpClient = OkHttpClient()
        }
    }

    private class FakeServerRepository : ServerRepository {
        override fun observeAll() = emptyFlow<List<ServerConfig>>()
        override suspend fun getAll(): List<ServerConfig> = emptyList()
        override suspend fun getById(id: String): ServerConfig =
            ServerConfig(id, "n", "https://x", "u", "p", AuthType.BASIC, false, 0)

        override suspend fun save(config: ServerConfig) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun connect(config: ServerConfig): Result<Unit> = Result.Success(Unit)
    }

    @Test
    fun refreshIfStale_whenFreshAndNonEmpty_doesNotHitNetwork() = runBlocking {
        val client = FakeWebDavClient()
        val files = FakeRemoteFileDao().apply { setCount("s1", "/", 3) }
        val meta = FakeDirectoryMetaDao(files).apply {
            upsert(DirectoryMetaEntity("s1::/", "s1", "/", System.currentTimeMillis()))
        }
        val repo = BrowseRepositoryImpl(client, files, meta, FakeServerRepository())

        repo.refreshIfStale("s1", "/")

        assertEquals(0, client.listDirectoryCallCount)
        assertTrue("缓存应判定为新鲜", repo.isCacheFresh("s1", "/"))
    }

    @Test
    fun refreshIfStale_whenNoMeta_triggersRefreshAndRecordsTimestamp() = runBlocking {
        val client = FakeWebDavClient().apply { listDirectoryResult = listOf(sampleFile("a.mp4")) }
        val files = FakeRemoteFileDao()
        val meta = FakeDirectoryMetaDao(files)
        val repo = BrowseRepositoryImpl(client, files, meta, FakeServerRepository())

        repo.refreshIfStale("s1", "/")

        assertEquals(1, client.listDirectoryCallCount)
        assertNotNull("应写入目录刷新时间戳", meta.get("s1", "/"))
    }

    @Test
    fun refreshIfStale_whenStaleMeta_triggersRefresh() = runBlocking {
        val client = FakeWebDavClient().apply { listDirectoryResult = listOf(sampleFile("a.mp4")) }
        val files = FakeRemoteFileDao().apply { setCount("s1", "/", 3) }
        val meta = FakeDirectoryMetaDao(files).apply {
            // 10 分钟前刷新，超过默认 5 分钟 TTL
            upsert(DirectoryMetaEntity("s1::/", "s1", "/", System.currentTimeMillis() - 10 * 60 * 1000))
        }
        val repo = BrowseRepositoryImpl(client, files, meta, FakeServerRepository())

        repo.refreshIfStale("s1", "/", maxAgeMs = 5 * 60 * 1000L)

        assertEquals("超龄应触发刷新", 1, client.listDirectoryCallCount)
    }

    @Test
    fun refreshIfStale_whenEmptyCache_triggersRefresh() = runBlocking {
        val client = FakeWebDavClient().apply { listDirectoryResult = listOf(sampleFile("a.mp4")) }
        val files = FakeRemoteFileDao().apply { setCount("s1", "/", 0) }
        val meta = FakeDirectoryMetaDao(files).apply {
            upsert(DirectoryMetaEntity("s1::/", "s1", "/", System.currentTimeMillis()))
        }
        val repo = BrowseRepositoryImpl(client, files, meta, FakeServerRepository())

        repo.refreshIfStale("s1", "/")

        assertEquals("空缓存应触发刷新", 1, client.listDirectoryCallCount)
    }

    @Test
    fun refreshDirectory_recordsMetaAndNonEmptyCache() = runBlocking {
        val client = FakeWebDavClient().apply {
            listDirectoryResult = listOf(sampleFile("a.mp4"), sampleFile("b.mp4"))
        }
        val files = FakeRemoteFileDao()
        val meta = FakeDirectoryMetaDao(files)
        val repo = BrowseRepositoryImpl(client, files, meta, FakeServerRepository())

        repo.refreshDirectory("s1", "/")

        val m = meta.get("s1", "/")
        assertNotNull(m)
        assertTrue("刷新时间戳应接近现在", System.currentTimeMillis() - (m!!.lastRefreshedAt) < 5000)
        assertEquals(2, files.countDirectory("s1", "/"))
    }

    @Test
    fun invalidateDirectory_makesCacheStale_andRefreshIfStaleRefetches() = runBlocking {
        val client = FakeWebDavClient().apply { listDirectoryResult = listOf(sampleFile("a.mp4")) }
        val files = FakeRemoteFileDao().apply { setCount("s1", "/", 3) }
        val meta = FakeDirectoryMetaDao(files).apply {
            upsert(DirectoryMetaEntity("s1::/", "s1", "/", System.currentTimeMillis()))
        }
        val repo = BrowseRepositoryImpl(client, files, meta, FakeServerRepository())

        // 变更前：缓存新鲜，不应触发网络。
        repo.refreshIfStale("s1", "/")
        assertEquals(0, client.listDirectoryCallCount)

        // 模拟删除/改名后使缓存失效：应判定为不新鲜。
        repo.invalidateDirectory("s1", "/")
        assertTrue("失效后不应再新鲜", !repo.isCacheFresh("s1", "/"))

        // 下次进入应触发重新拉取。
        repo.refreshIfStale("s1", "/")
        assertEquals("失效后 refreshIfStale 应重新打 PROPFIND", 1, client.listDirectoryCallCount)
    }

    @Test
    fun lateOlderRefreshCannotOverwriteNewerSnapshot() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val client = FakeWebDavClient().apply {
            onList = {
                if (calls.getAndIncrement() == 0) {
                    entered.complete(Unit)
                    release.await()
                    listOf(sampleFile("old.mp4"))
                } else listOf(sampleFile("new.mp4"))
            }
        }
        val files = FakeRemoteFileDao()
        val meta = FakeDirectoryMetaDao(files)
        val repo = BrowseRepositoryImpl(client, files, meta, FakeServerRepository())
        val old = async { repo.refreshDirectory("s1", "/") }
        entered.await()
        repo.refreshDirectory("s1", "/")
        val newTimestamp = meta.get("s1", "/")!!.lastRefreshedAt
        release.complete(Unit)
        old.await()
        assertEquals(listOf("new.mp4"), files.lastNames)
        assertEquals(newTimestamp, meta.get("s1", "/")!!.lastRefreshedAt)
    }

    @Test
    fun invalidationRejectsAlreadyInFlightResponse() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val client = FakeWebDavClient().apply {
            onList = {
                entered.complete(Unit)
                release.await()
                listOf(sampleFile("stale.mp4"))
            }
        }
        val files = FakeRemoteFileDao()
        val meta = FakeDirectoryMetaDao(files)
        val repo = BrowseRepositoryImpl(client, files, meta, FakeServerRepository())
        val request = async { repo.refreshDirectory("s1", "/") }
        entered.await()
        repo.invalidateDirectory("s1", "/")
        release.complete(Unit)
        request.await()
        assertEquals(emptyList<String>(), files.lastNames)
        assertEquals(null, meta.get("s1", "/"))
    }

    @Test
    fun moveInvalidatesDestinationDirectoryAndKeepsItsParent() = runBlocking {
        val files = FakeRemoteFileDao()
        val meta = FakeDirectoryMetaDao(files)
        listOf("/", "/A", "/B").forEach {
            meta.upsert(DirectoryMetaEntity("s1::$it", "s1", it, 123L))
        }
        val repo = BrowseRepositoryImpl(FakeWebDavClient(), files, meta, FakeServerRepository())
        repo.move("s1", "/A/movie.mp4", "/B/")
        assertEquals(null, meta.get("s1", "/A"))
        assertEquals(null, meta.get("s1", "/B"))
        assertNotNull(meta.get("s1", "/"))
    }

    @Test
    fun moveTriesBothInvalidationsAndPreservesTheFirstFailure() = runBlocking {
        for (failureKind in 0..2) for (failTarget in listOf(false, true)) {
            val remoteFailure: Throwable? = when (failureKind) {
                1 -> java.io.IOException("remote fixture")
                2 -> kotlinx.coroutines.CancellationException("cancelled remote fixture")
                else -> null
            }
            val files = FakeRemoteFileDao().apply {
                setCount("s1", "/A", 1)
                setCount("s1", "/B", 1)
            }
            val meta = FakeDirectoryMetaDao(files).apply {
                listOf("/A", "/B").forEach {
                    upsert(DirectoryMetaEntity("s1::$it", "s1", it, System.currentTimeMillis()))
                }
                rejectPaths += "/A"
                if (failTarget) rejectPaths += "/B"
            }
            val client = FakeWebDavClient().apply {
                onMove = { remoteFailure?.let { throw it } }
            }
            val repo = BrowseRepositoryImpl(client, files, meta, FakeServerRepository())
            val observed = try {
                repo.move("s1", "/A/movie.mp4", "/B")
                throw AssertionError("source invalidation must fail")
            } catch (error: Throwable) { error }
            assertEquals(listOf("/A", "/B"), meta.clearAttempts)
            assertTrue(!repo.isCacheFresh("s1", "/A"))
            assertTrue(!repo.isCacheFresh("s1", "/B"))
            assertEquals(null, repo.getLastRefreshedAt("s1", "/A"))
            assertEquals(null, repo.getLastRefreshedAt("s1", "/B"))
            if (!failTarget) assertEquals(null, meta.get("s1", "/B"))
            if (remoteFailure != null) {
                assertTrue("original remote error must be preserved", observed === remoteFailure)
                assertEquals(if (failTarget) 2 else 1, observed.suppressed.size)
                assertEquals("invalidation fixture: /A", observed.suppressed[0].message)
            } else {
                assertEquals("invalidation fixture: /A", observed.message)
                assertEquals(if (failTarget) 1 else 0, observed.suppressed.size)
            }
            if (failTarget) assertEquals("invalidation fixture: /B", observed.suppressed.last().message)
        }
    }

    @Test
    fun cancelledMoveStillAttemptsBothInvalidationsAndPreservesCancellation() = runBlocking {
        withTimeout(5_000) {
            val entered = CompletableDeferred<Unit>()
            val remoteCancellation = CompletableDeferred<Throwable>()
            val observedFailure = CompletableDeferred<Throwable>()
            val files = FakeRemoteFileDao().apply {
                setCount("s1", "/A", 1)
                setCount("s1", "/B", 1)
            }
            val meta = FakeDirectoryMetaDao(files).apply {
                listOf("/A", "/B").forEach {
                    upsert(DirectoryMetaEntity("s1::$it", "s1", it, System.currentTimeMillis()))
                    rejectPaths += it
                }
            }
            val client = FakeWebDavClient().apply {
                onMove = {
                    entered.complete(Unit)
                    try {
                        awaitCancellation()
                    } catch (error: kotlinx.coroutines.CancellationException) {
                        remoteCancellation.complete(error)
                        throw error
                    }
                }
            }
            val repo = BrowseRepositoryImpl(client, files, meta, FakeServerRepository())
            val request = launch {
                val error = try {
                    repo.move("s1", "/A/movie.mp4", "/B")
                    AssertionError("cancelled MOVE must fail")
                } catch (failure: Throwable) { failure }
                observedFailure.complete(error)
            }
            entered.await()
            request.cancel(kotlinx.coroutines.CancellationException("real job cancellation fixture"))
            val observed = observedFailure.await()
            request.join()
            assertTrue(request.isCancelled)
            assertTrue("preserve cancellation caught in the remote call", observed === remoteCancellation.await())
            assertEquals(listOf("/A", "/B"), meta.clearAttempts)
            assertEquals(listOf("invalidation fixture: /A", "invalidation fixture: /B"),
                observed.suppressed.map { it.message })
            for (path in listOf("/A", "/B")) {
                assertTrue(!repo.isCacheFresh("s1", path))
                assertEquals(null, repo.getLastRefreshedAt("s1", path))
                assertNotNull("fixture keeps persisted meta when clear fails", meta.get("s1", path))
            }
        }
    }

    @Test
    fun failedInvalidationCannotLeaveInMemoryFreshnessTrue() = runBlocking {
        val files = FakeRemoteFileDao().apply { setCount("s1", "/", 2) }
        val meta = FakeDirectoryMetaDao(files).apply {
            upsert(DirectoryMetaEntity("s1::/", "s1", "/", System.currentTimeMillis()))
        }
        val repo = BrowseRepositoryImpl(FakeWebDavClient(), files, meta, FakeServerRepository())
        assertTrue(repo.isCacheFresh("s1", "/"))
        meta.rejectClear = true
        try {
            repo.invalidateDirectory("s1", "/")
            throw AssertionError("expected invalidation fixture failure")
        } catch (_: java.io.IOException) { }
        assertTrue(!repo.isCacheFresh("s1", "/"))
        assertEquals(null, repo.getLastRefreshedAt("s1", "/"))
    }

    @Test
    fun failedRefreshInvalidatesFreshnessWithoutClearingExistingRows() = runBlocking {
        val files = FakeRemoteFileDao().apply { setCount("s1", "/", 2) }
        val meta = FakeDirectoryMetaDao(files).apply {
            upsert(DirectoryMetaEntity("s1::/", "s1", "/", 123L))
        }
        val client = FakeWebDavClient().apply { onList = { throw java.io.IOException("fixture") } }
        val repo = BrowseRepositoryImpl(client, files, meta, FakeServerRepository())
        try {
            repo.refreshDirectory("s1", "/")
            throw AssertionError("expected fixture failure")
        } catch (_: java.io.IOException) { }
        assertEquals(2, files.countDirectory("s1", "/"))
        assertEquals(null, meta.get("s1", "/"))
    }
}
