package com.example.webdavplayer.domain.repository

import com.example.webdavplayer.domain.model.PlaybackProgress
import com.example.webdavplayer.data.local.dao.PlaybackProgressDao
import com.example.webdavplayer.data.local.entity.PlaybackProgressEntity
import com.example.webdavplayer.data.repository.PlaybackProgressRepositoryImpl
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Real repository contract tests with an in-memory DAO boundary; not a Room SQL test. */
class PlaybackProgressRepositoryContractTest {
    private class FakeDao : PlaybackProgressDao {
        private val store = mutableMapOf<Pair<String, String>, PlaybackProgressEntity>()
        override suspend fun upsert(e: PlaybackProgressEntity) { store[e.serverId to e.path] = e }
        override suspend fun get(s: String, p: String) = store[s to p]
        override suspend fun delete(s: String, p: String) { store.remove(s to p) }
        override suspend fun deleteByServerId(serverId: String) { store.keys.removeAll { it.first == serverId } }
        override suspend fun clearAll() { store.clear() }
    }

    @Test
    fun compositeKey_upsertOverwritesSameServerPath() = runBlocking {
        val repo = PlaybackProgressRepositoryImpl(FakeDao())
        repo.save(PlaybackProgress("s1", "/a.mp4", 100L))
        repo.save(PlaybackProgress("s1", "/a.mp4", 200L)) // 同键 → 覆盖
        assertEquals(200L, repo.get("s1", "/a.mp4")?.positionMs)
    }

    @Test
    fun compositeKey_distinguishesByServerId() = runBlocking {
        val repo = PlaybackProgressRepositoryImpl(FakeDao())
        repo.save(PlaybackProgress("s1", "/a.mp4", 100L))
        repo.save(PlaybackProgress("s2", "/a.mp4", 300L)) // 不同 server → 不同键
        assertEquals(100L, repo.get("s1", "/a.mp4")?.positionMs)
        assertEquals(300L, repo.get("s2", "/a.mp4")?.positionMs)
    }

    @Test
    fun compositeKey_distinguishesByPath() = runBlocking {
        val repo = PlaybackProgressRepositoryImpl(FakeDao())
        repo.save(PlaybackProgress("s1", "/a.mp4", 100L))
        repo.save(PlaybackProgress("s1", "/b.mp4", 400L))
        assertEquals(100L, repo.get("s1", "/a.mp4")?.positionMs)
        assertEquals(400L, repo.get("s1", "/b.mp4")?.positionMs)
    }

    @Test
    fun clear_removesOnlyMatchingKey() = runBlocking {
        val repo = PlaybackProgressRepositoryImpl(FakeDao())
        repo.save(PlaybackProgress("s1", "/a.mp4", 100L))
        repo.save(PlaybackProgress("s2", "/a.mp4", 300L))
        repo.clear("s1", "/a.mp4")
        assertNull(repo.get("s1", "/a.mp4"))
        assertEquals(300L, repo.get("s2", "/a.mp4")?.positionMs)
    }

    @Test
    fun clearAll_removesEverything() = runBlocking {
        val repo = PlaybackProgressRepositoryImpl(FakeDao())
        repo.save(PlaybackProgress("s1", "/a.mp4", 100L))
        repo.save(PlaybackProgress("s2", "/b.mp4", 200L))
        repo.clearAll()
        assertNull(repo.get("s1", "/a.mp4"))
        assertNull(repo.get("s2", "/b.mp4"))
    }

    @Test
    fun clearServer_removesOnlyThatServer() = runBlocking {
        val repo = PlaybackProgressRepositoryImpl(FakeDao())
        repo.save(PlaybackProgress("s1", "/a.mp4", 100L))
        repo.save(PlaybackProgress("s1", "/b.mp4", 150L))
        repo.save(PlaybackProgress("s2", "/a.mp4", 300L)) // 不同服务器，应保留
        repo.clearServer("s1")
        assertNull(repo.get("s1", "/a.mp4"))
        assertNull(repo.get("s1", "/b.mp4"))
        assertEquals(300L, repo.get("s2", "/a.mp4")?.positionMs)
    }
}
