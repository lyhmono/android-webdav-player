package com.example.webdavplayer.data.player

import com.example.webdavplayer.common.Result
import com.example.webdavplayer.data.repository.MediaResolverImpl
import com.example.webdavplayer.domain.model.*
import com.example.webdavplayer.domain.repository.CacheRepository
import com.example.webdavplayer.domain.repository.ServerRepository
import java.io.File
import java.net.URI
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class MediaResolverSnapshotTest {
    private val item = PlaylistItem("id", "server", "/video.mp4", "video", MediaType.VIDEO, 0, 0)
    private val config = ServerConfig("server", "name", "https://example.test", "user", "fake-password", AuthType.BASIC, false, 0)

    private class Servers(var config: ServerConfig) : ServerRepository {
        var reads = 0
        override suspend fun getById(id: String): ServerConfig { reads++; return config }
        override suspend fun getAll() = listOf(config)
        override fun observeAll() = flowOf(listOf(config))
        override suspend fun save(config: ServerConfig) { this.config = config }
        override suspend fun delete(id: String) = Unit
        override suspend fun connect(config: ServerConfig): Result<Unit> = Result.Success(Unit)
    }
    private class Cache(val path: String? = null) : CacheRepository {
        override suspend fun getLocalFilePath(serverId: String, path: String) = this.path
        override suspend fun download(serverId: String, path: String): Result<CachedMedia> = error("unused")
        override fun observeAll() = flowOf(emptyList<CachedMedia>())
        override suspend fun delete(id: String) = Unit
    }

    @Test fun resolvedMediaKeepsConfigurationUsedToBuildUri() = runBlocking {
        val servers = Servers(config)
        val media = MediaResolverImpl(servers, Cache()).resolve(item)
        servers.config = config.copy(baseUrl = "https://other.test", username = "other", encryptedPassword = "other-fake")
        assertSame(config, media.serverConfig)
        assertEquals("https://example.test/video.mp4", media.uri)
        assertEquals(1, servers.reads)
        assertEquals(config.id, media.serverId)
    }

    @Test fun cachedFileUriRoundTripsReservedCharactersWithoutConfigRead() = runBlocking {
        val file = File.createTempFile("cache-#?%+ 空格中文", ".mp4")
        try {
            val servers = Servers(config)
            val media = MediaResolverImpl(servers, Cache(file.absolutePath)).resolve(item)
            val uri = URI(media.uri)
            assertNull(uri.query)
            assertNull(uri.fragment)
            assertEquals(file.absolutePath, uri.path)
            assertEquals(file, File(uri))
            assertNull(media.serverConfig)
            assertTrue(media.headers.isEmpty())
            assertEquals(0, servers.reads)
        } finally { assertTrue(file.delete()) }
    }
}
