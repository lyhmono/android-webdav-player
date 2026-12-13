package com.example.webdavplayer.data.repository

import com.example.webdavplayer.common.Result
import com.example.webdavplayer.data.local.dao.CachedMediaDao
import com.example.webdavplayer.data.local.entity.CachedMediaEntity
import com.example.webdavplayer.data.remote.WebDavClient
import com.example.webdavplayer.data.remote.WebDavPath
import com.example.webdavplayer.data.remote.WebDavSession
import com.example.webdavplayer.domain.model.AuthType
import com.example.webdavplayer.domain.model.EngineType
import com.example.webdavplayer.domain.model.MediaType
import com.example.webdavplayer.domain.model.RemoteFile
import com.example.webdavplayer.domain.model.ServerConfig
import com.example.webdavplayer.domain.repository.ServerRepository
import com.example.webdavplayer.domain.repository.SettingsRepository
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okio.Buffer
import okio.Source
import okio.Timeout
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Exercises the actual repository with real temporary files and controlled stream boundaries. */
class CacheRepositoryStorageTest {
    @get:Rule val temporary = TemporaryFolder()

    private class CacheDao : CachedMediaDao {
        val rows = ConcurrentHashMap<String, CachedMediaEntity>()
        val flow = MutableStateFlow<List<CachedMediaEntity>>(emptyList())
        var rejectWrite = false
        override suspend fun upsert(entity: CachedMediaEntity) {
            if (rejectWrite) throw IOException("index fixture")
            rows[entity.id] = entity
            flow.value = rows.values.toList()
        }
        override suspend fun getAll() = rows.values.toList()
        override fun observeAll() = flow
        override suspend fun getByServerPath(serverId: String, path: String) =
            rows.values.firstOrNull { it.serverId == serverId && it.path == path }
        override suspend fun deleteById(id: String) { rows.remove(id) }
        override suspend fun getById(id: String) = rows[id]
    }

    private class Settings : SettingsRepository {
        @Volatile var root: String? = null
        override fun observeEngineType() = emptyFlow<EngineType>()
        override fun getEngineType() = EngineType.MEDIA3
        override suspend fun setEngineType(type: EngineType) = Unit
        override fun observeCurrentServerId() = emptyFlow<String?>()
        override fun getCurrentServerId(): String? = null
        override suspend fun setCurrentServerId(id: String?) = Unit
        override fun observeDownloadDir() = emptyFlow<String?>()
        override fun getDownloadDir() = root
        override suspend fun setDownloadDir(path: String?) { root = path }
    }

    private class ServerRepo : ServerRepository {
        override fun observeAll() = emptyFlow<List<ServerConfig>>()
        override suspend fun getAll() = emptyList<ServerConfig>()
        override suspend fun getById(id: String) = config(id)
        override suspend fun save(config: ServerConfig) = Unit
        override suspend fun delete(id: String) = Unit
        override suspend fun connect(config: ServerConfig): Result<Unit> = Result.Success(Unit)
    }

    private class Client : WebDavClient {
        var content = "complete".toByteArray()
        var expectedSize: Long? = null
        var rejectMetadata = false
        var makeSource: (() -> Source)? = null
        val opens = AtomicInteger()
        val closed = AtomicInteger()
        override suspend fun verify(config: ServerConfig) = Unit
        override suspend fun connect(config: ServerConfig): WebDavSession = session(config)
        private fun session(configuration: ServerConfig) = object : WebDavSession {
            override val serverId = configuration.id
            override val config = configuration
            override suspend fun listDirectory(path: String, depth: Int): List<RemoteFile> {
                if (rejectMetadata) throw IOException("PROPFIND denied fixture")
                return listOf(RemoteFile("${config.id}:$path/video.mp4", config.id, path, "video.mp4",
                    false, expectedSize ?: content.size.toLong(), "video/mp4", 0, "", MediaType.VIDEO))
            }
            override suspend fun openStream(path: String): Source {
                opens.incrementAndGet()
                val delegate = makeSource?.invoke() ?: Buffer().write(content)
                return object : Source {
                    override fun read(sink: Buffer, byteCount: Long) = delegate.read(sink, byteCount)
                    override fun timeout() = delegate.timeout()
                    override fun close() { closed.incrementAndGet(); delegate.close() }
                }
            }
            override suspend fun upload(path: String, source: Source, size: Long?) = Unit
            override suspend fun rename(from: String, to: String) = Unit
            override suspend fun move(from: String, to: String) = Unit
            override suspend fun delete(path: String) = Unit
            override fun httpClient() = OkHttpClient()
            override fun streamingHttpClient() = OkHttpClient()
        }
    }

    private fun repository(client: Client, dao: CacheDao, settings: Settings) =
        CacheRepositoryImpl(client, ServerRepo(), dao, settings) { temporary.root }

    @Test fun changingDefaultRootAndRestartKeepOldFilesResolvableAndDeletable() = runBlocking {
        val client = Client()
        val dao = CacheDao()
        val settings = Settings().apply { root = temporary.newFolder("A").absolutePath }
        val repo = repository(client, dao, settings)
        val first = repo.download("s1", "/video.mp4").getOrThrow()
        settings.root = temporary.newFolder("B").absolutePath
        val restarted = repository(client, dao, settings)
        assertEquals(first.localPath, restarted.getLocalFilePath("s1", "/video.mp4"))
        val second = restarted.download("s1", "/other/video.mp4").getOrThrow()
        assertTrue(second.localPath!!.startsWith(settings.root!!))
        restarted.delete(first.id)
        assertFalse(File(first.localPath!!).exists())
        assertTrue(File(second.localPath).exists())
    }

    @Test fun deniedMetadataProbeDoesNotPreventGetOnlyDownload() = runBlocking {
        val dao = CacheDao()
        val client = Client().apply { rejectMetadata = true }
        val repo = repository(client, dao, Settings())
        val downloaded = repo.download("s1", "/video.mp4").getOrThrow()
        assertEquals("complete", File(downloaded.localPath!!).readText())
        assertEquals(downloaded.localPath, repo.getLocalFilePath("s1", "/video.mp4"))
        assertEquals(1, client.opens.get())
        assertEquals(1, client.closed.get())
    }

    @Test fun former32BitCollisionUsesSeparateFullDigestFiles() = runBlocking {
        val dao = CacheDao()
        val settings = Settings()
        val client = Client()
        val repo = repository(client, dao, settings)
        val a = "/dir46292/video.mp4"
        val b = "/dir54090/video.mp4"
        assertEquals(sha256Hex(a).take(8), sha256Hex(b).take(8))
        client.content = "first".toByteArray()
        val first = repo.download("s1", a).getOrThrow()
        client.content = "second".toByteArray()
        val second = repo.download("s1", b).getOrThrow()
        assertNotEquals(first.localPath, second.localPath)
        assertEquals("first", File(repo.getLocalFilePath("s1", a)!!).readText())
        repo.delete(first.id)
        assertEquals("second", File(repo.getLocalFilePath("s1", b)!!).readText())
    }

    @Test fun truncatedResponseAndIndexFailureKeepPreviousGeneration() = runBlocking {
        val dao = CacheDao()
        val settings = Settings()
        val client = Client()
        val repo = repository(client, dao, settings)
        val old = repo.download("s1", "/video.mp4").getOrThrow()
        client.content = "short".toByteArray()
        client.expectedSize = 99
        assertTrue(repo.download("s1", "/video.mp4") is Result.Error)
        assertEquals(old.localPath, repo.getLocalFilePath("s1", "/video.mp4"))
        client.expectedSize = null
        dao.rejectWrite = true
        assertTrue(repo.download("s1", "/video.mp4") is Result.Error)
        assertEquals(old.localPath, repo.getLocalFilePath("s1", "/video.mp4"))
        assertEquals("complete", File(old.localPath!!).readText())
        assertEquals(1, temporary.root.walkTopDown().count { it.isFile })
        assertEquals(client.opens.get(), client.closed.get())
    }

    @Test fun repeatedDownloadWaitsForTheSameResourceAndPublishesCompleteGenerations() = runBlocking {
        val dao = CacheDao()
        val settings = Settings()
        val client = Client()
        val repo = repository(client, dao, settings)
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val reads = AtomicInteger()
        client.makeSource = {
            val bytes = Buffer().writeUtf8("complete")
            object : Source {
                override fun read(sink: Buffer, byteCount: Long): Long {
                    if (reads.getAndIncrement() == 0) {
                        entered.countDown()
                        check(release.await(5, TimeUnit.SECONDS))
                    }
                    return bytes.read(sink, byteCount)
                }
                override fun timeout() = Timeout.NONE
                override fun close() = Unit
            }
        }
        val first = async(Dispatchers.IO) { repo.download("s1", "/video.mp4").getOrThrow() }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val second = async(Dispatchers.IO) { repo.download("s1", "/video.mp4").getOrThrow() }
        assertEquals(1, client.opens.get())
        release.countDown()
        val firstRecord = first.await()
        val secondRecord = second.await()
        assertNotEquals(firstRecord.localPath, secondRecord.localPath)
        assertEquals(secondRecord.localPath, repo.getLocalFilePath("s1", "/video.mp4"))
        assertEquals("complete", File(secondRecord.localPath!!).readText())
        assertEquals(2, client.closed.get())
        assertEquals(0, temporary.root.walkTopDown().count { it.extension == "part" })
    }

    @Test fun cancellationClosesSourceAndPreservesOldCache() = runBlocking {
        val dao = CacheDao()
        val settings = Settings()
        val client = Client()
        val repo = repository(client, dao, settings)
        val old = repo.download("s1", "/video.mp4").getOrThrow()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        client.makeSource = {
            object : Source {
                override fun read(sink: Buffer, byteCount: Long): Long {
                    entered.countDown()
                    check(release.await(5, TimeUnit.SECONDS))
                    sink.writeUtf8("partial")
                    return 7
                }
                override fun timeout() = Timeout.NONE
                override fun close() = Unit
            }
        }
        val download = async(Dispatchers.IO) { repo.download("s1", "/video.mp4") }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        download.cancel()
        release.countDown()
        download.cancelAndJoin()
        assertEquals(old.localPath, repo.getLocalFilePath("s1", "/video.mp4"))
        assertEquals("complete", File(old.localPath!!).readText())
        assertEquals(2, client.closed.get())
        assertEquals(1, temporary.root.walkTopDown().count { it.isFile })
    }

    @Test fun deletionDuringReplacementWaitsForTheResourceCommit() = runBlocking {
        val dao = CacheDao()
        val settings = Settings()
        val client = Client()
        val repo = repository(client, dao, settings)
        val old = repo.download("s1", "/video.mp4").getOrThrow()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        client.makeSource = {
            val bytes = Buffer().writeUtf8("complete")
            object : Source {
                var first = true
                override fun read(sink: Buffer, byteCount: Long): Long {
                    if (first) {
                        first = false
                        entered.countDown()
                        check(release.await(5, TimeUnit.SECONDS))
                    }
                    return bytes.read(sink, byteCount)
                }
                override fun timeout() = Timeout.NONE
                override fun close() = Unit
            }
        }
        val replacement = async(Dispatchers.IO) { repo.download("s1", "/video.mp4").getOrThrow() }
        assertTrue(entered.await(5, TimeUnit.SECONDS))
        val deletion = async(Dispatchers.IO) { repo.delete(old.id) }
        release.countDown()
        replacement.await()
        deletion.await()
        assertNull(dao.getById(old.id))
        assertEquals(0, temporary.root.walkTopDown().count { it.isFile })
    }

    @Test fun legacyUnknownPathIsRetainedAndRedownloadRestoresPlaybackAndDeletion() = runBlocking {
        val dao = CacheDao()
        val settings = Settings()
        val client = Client()
        val repo = repository(client, dao, settings)
        val legacy = CachedMediaEntity("s1:/video.mp4", "s1", "/video.mp4", "video.mp4", 8, 1)
        dao.upsert(legacy)
        val legacyDirectory = File(temporary.root, "s1").apply { mkdirs() }
        val legacyFile = File(legacyDirectory, "${sha256Hex(legacy.path).take(8)}_video.mp4")
            .apply { writeText("complete") }
        assertNull(repo.getLocalFilePath("s1", legacy.path))
        try { repo.delete(legacy.id); fail("unknown path must be retained") } catch (_: IOException) { }
        assertEquals(legacy, dao.getById(legacy.id))
        val replacement = repo.download("s1", legacy.path).getOrThrow()
        assertNotNull(repo.getLocalFilePath("s1", legacy.path))
        repo.delete(replacement.id)
        assertNull(dao.getById(legacy.id))
        assertTrue("never guess and delete the old location", legacyFile.exists())
    }

    @Test fun failedDeleteKeepsActualPathForRetry() = runBlocking {
        val dao = CacheDao()
        val settings = Settings()
        val repo = repository(Client(), dao, settings)
        val nonEmptyDirectory = temporary.newFolder("cannot-delete")
        File(nonEmptyDirectory, "child").writeText("keep")
        val row = CachedMediaEntity("s1:/video.mp4", "s1", "/video.mp4", "video.mp4", 1, 1,
            nonEmptyDirectory.absolutePath)
        dao.upsert(row)
        try { repo.delete(row.id); fail("deletion must fail") } catch (_: IOException) { }
        assertEquals(row, dao.getById(row.id))
        assertTrue(File(nonEmptyDirectory, "child").exists())
    }

    private companion object {
        fun config(id: String) = ServerConfig(id, "fixture", "https://example.invalid", "", "", AuthType.BASIC, false, 0)
    }
}
