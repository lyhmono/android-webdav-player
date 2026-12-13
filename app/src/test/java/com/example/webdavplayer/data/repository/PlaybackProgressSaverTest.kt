package com.example.webdavplayer.data.repository

import com.example.webdavplayer.domain.model.PlaybackProgress
import com.example.webdavplayer.domain.repository.PlaybackProgressRepository
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * [PlaybackProgressSaver] 独立单元测试；不把保存器接入已停用的跨重启续播链路。
 *
 * IO 调用先更新状态，再发送完成事件。断言等待真实完成信号，所有挂起等待均有超时。
 */
class PlaybackProgressSaverTest {

    private class FakeRepo : PlaybackProgressRepository {
        val store = ConcurrentHashMap<Pair<String, String>, PlaybackProgress>()
        val savedCount = AtomicInteger()
        val clearedCount = AtomicInteger()
        private val saved = Channel<PlaybackProgress>(Channel.UNLIMITED)
        private val cleared = Channel<Pair<String, String>>(Channel.UNLIMITED)

        override suspend fun save(p: PlaybackProgress) {
            store[Pair(p.serverId, p.path)] = p
            savedCount.incrementAndGet()
            saved.send(p)
        }
        override suspend fun get(s: String, p: String): PlaybackProgress? = store[Pair(s, p)]
        override suspend fun clear(s: String, p: String) {
            val key = Pair(s, p)
            store.remove(key)
            clearedCount.incrementAndGet()
            cleared.send(key)
        }
        override suspend fun clearAll() {
            store.clear()
        }
        override suspend fun clearServer(serverId: String) {
            store.keys.removeAll { it.first == serverId }
        }

        suspend fun awaitSaved(): PlaybackProgress = withTimeout(5_000) { saved.receive() }
        suspend fun awaitCleared(): Pair<String, String> = withTimeout(5_000) { cleared.receive() }
    }

    @Test
    fun onProgress_firstCallSaves_throttlesSecondCallWithinInterval() = runBlocking {
        val repo = FakeRepo()
        val saver = PlaybackProgressSaver(repo)
        saver.onProgress("s1", "/a.mp4", 1000L)
        saver.onProgress("s1", "/a.mp4", 2000L) // 同步节流检查发生在第二个调用返回前。
        assertEquals(1000L, repo.awaitSaved().positionMs)
        assertEquals(1, repo.savedCount.get())
        assertEquals(1000L, repo.store[Pair("s1", "/a.mp4")]?.positionMs)
    }

    @Test
    fun flush_alwaysSavesRegardlessOfThrottle() = runBlocking {
        val repo = FakeRepo()
        val saver = PlaybackProgressSaver(repo)
        saver.onProgress("s1", "/a.mp4", 1000L)
        assertEquals(1000L, repo.awaitSaved().positionMs)
        withTimeout(5_000) { saver.flush("s1", "/a.mp4", 5000L) }
        assertEquals(5000L, repo.awaitSaved().positionMs)
        assertEquals(2, repo.savedCount.get())
        assertEquals(5000L, repo.store[Pair("s1", "/a.mp4")]?.positionMs)
    }

    @Test
    fun onEnded_clearsProgress() = runBlocking {
        val repo = FakeRepo()
        val saver = PlaybackProgressSaver(repo)
        saver.onProgress("s1", "/a.mp4", 1000L)
        repo.awaitSaved()
        saver.onEnded("s1", "/a.mp4")
        assertEquals(Pair("s1", "/a.mp4"), repo.awaitCleared())
        assertEquals(1, repo.clearedCount.get())
        assertNull(repo.store[Pair("s1", "/a.mp4")])
    }

    @Test
    fun clear_delegatesToRepositoryClear() = runBlocking {
        val repo = FakeRepo()
        val saver = PlaybackProgressSaver(repo)
        saver.onProgress("s1", "/a.mp4", 1000L)
        repo.awaitSaved()
        saver.clear("s1", "/a.mp4")
        assertEquals(Pair("s1", "/a.mp4"), repo.awaitCleared())
        assertEquals(1, repo.clearedCount.get())
        assertNull(repo.store[Pair("s1", "/a.mp4")])
    }
}
