package com.example.webdavplayer.data.repository

import com.example.webdavplayer.data.local.dao.PlaylistDao
import com.example.webdavplayer.data.local.dao.PlaylistMetaDao
import com.example.webdavplayer.data.local.entity.PlaylistItemEntity
import com.example.webdavplayer.data.local.entity.PlaylistMetaEntity
import com.example.webdavplayer.domain.model.MediaType
import com.example.webdavplayer.domain.model.PlayMode
import com.example.webdavplayer.domain.model.PlaylistItem
import com.example.webdavplayer.domain.repository.SettingsRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Real repository with ID-based REPLACE fakes; transaction rollback is simulated, not Room evidence. */
class PlaylistRepositoryImplTest {

    private lateinit var fakeDao: FakePlaylistDao
    private lateinit var fakeMetaDao: FakePlaylistMetaDao
    private lateinit var fakeSettings: FakeSettingsRepository
    private lateinit var repo: PlaylistRepositoryImpl

    @Before
    fun setUp() {
        fakeDao = FakePlaylistDao()
        fakeMetaDao = FakePlaylistMetaDao()
        fakeSettings = FakeSettingsRepository("srvA")
        repo = PlaylistRepositoryImpl(fakeDao, fakeMetaDao, fakeSettings)
        runBlocking { repo.observeItems().awaitFirst() }
    }

    private fun item(id: String, serverId: String = "srvA"): PlaylistItem = PlaylistItem(
        id = id,
        serverId = serverId,
        path = "/$id.mp4",
        name = id,
        mediaType = MediaType.VIDEO,
        durationMs = 0L,
        addedAt = 0L,
    )

    // ===== 模式读写 + 切换（C2 playlist_meta 单例行） =====
    @Test
    fun setMode_updatesModeCacheAndPersistsSingleRow() = runBlocking {
        repo.setMode(PlayMode.LOOP)
        assertEquals(PlayMode.LOOP, repo.observeMode().awaitFirst())
        assertEquals(PlayMode.LOOP, fakeMetaDao.get()?.mode)
    }

    @Test
    fun modeSwitchesThroughAllThreeValues() = runBlocking {
        repo.setMode(PlayMode.SEQUENTIAL)
        assertEquals(PlayMode.SEQUENTIAL, repo.observeMode().awaitFirst())
        repo.setMode(PlayMode.LOOP)
        assertEquals(PlayMode.LOOP, repo.observeMode().awaitFirst())
        repo.setMode(PlayMode.SHUFFLE)
        assertEquals(PlayMode.SHUFFLE, repo.observeMode().awaitFirst())
        // 单例行应始终只保留最后一值（REPLACE）
        assertEquals(PlayMode.SHUFFLE, fakeMetaDao.get()?.mode)
    }

    // ===== 按 currentServerId 过滤归属（C2 AC4 + C5） =====
    @Test
    fun observeItems_filtersByCurrentServerId() = runBlocking {
        repo.addItems(
            listOf(item("a1", "srvA"), item("a2", "srvA"), item("b1", "srvB")),
            replace = false,
        )
        val list = repo.observeItems().awaitFirst { it.isNotEmpty() }
        assertEquals(2, list.size)
        assertTrue(list.all { it.serverId == "srvA" })
    }

    @Test
    fun observeItems_emptyWhenNoCurrentServer() = runBlocking {
        fakeSettings.setCurrentServerId(null)
        repo.addItems(listOf(item("a1", "srvA")), replace = false)
        // 无当前服务器 → 始终返回空列表（combine 中 sid==null → emptyList）
        assertEquals(emptyList<PlaylistItem>(), repo.observeItems().awaitFirst { it.isEmpty() })
    }

    // ===== 双写（内存缓存 + Room）=====
    @Test
    fun addItems_doubleWritesToCacheAndDao() = runBlocking {
        val items = listOf(item("a1"), item("a2"))
        repo.addItems(items, replace = false)
        assertEquals(2, fakeDao.items.size)
        assertEquals(2, repo.observeItems().awaitFirst { it.isNotEmpty() }.size)
    }

    @Test
    fun addItems_appendDoesNotDuplicateExistingId() = runBlocking {
        repo.addItems(listOf(item("a1"), item("a2")), replace = false)
        // 再次追加：含已存在项 a1 与新增 a3（如重复长按同目录识别视频）。
        repo.addItems(listOf(item("a1"), item("a3")), replace = false)
        val list = repo.observeItems().awaitFirst { it.size == 3 }
        assertEquals("不应产生重复 id 的条目", 3, list.size)
        assertEquals(setOf("a1", "a2", "a3"), list.map { it.id }.toSet())
    }

    @Test
    fun addItems_replaceScopedToTargetServer_doesNotWipeOtherServers() = runBlocking {
        fakeSettings.setCurrentServerId("srvA")
        // 初始两个服务器各一条
        repo.addItems(listOf(item("a1", "srvA"), item("b1", "srvB")), replace = false)
        // replace=true：仅替换 srvA 列表，不得误清 srvB 内存态/持久化。
        repo.addItems(listOf(item("a9", "srvA")), replace = true)
        // srvA 被替换：新项 a9 在、旧项 a1 不在
        assertTrue(fakeDao.items.any { it.id == "a9" })
        assertFalse("被替换服务器的旧条目应从 Room 移除", fakeDao.items.any { it.id == "a1" })
        // 其它服务器 srvB 既未被内存擦除也未被 Room 删除
        assertTrue("其它服务器条目不应被误清", fakeDao.items.any { it.id == "b1" })
    }

    @Test
    fun addItems_replaceEmptyClearsTargetServerOnly() = runBlocking {
        fakeSettings.setCurrentServerId("srvA")
        repo.addItems(listOf(item("a1", "srvA"), item("b1", "srvB")), replace = false)
        // replace=true 且传入空列表：清空当前服务器 srvA，保留 srvB。
        repo.addItems(emptyList(), replace = true)
        assertFalse(fakeDao.items.any { it.serverId == "srvA" })
        assertTrue(fakeDao.items.any { it.id == "b1" })
    }

    @Test
    fun removeItem_doubleWrites() = runBlocking {
        repo.addItems(listOf(item("a1"), item("a2")), replace = false)
        repo.removeItem("a1")
        assertFalse(fakeDao.items.any { it.id == "a1" })
        assertEquals(1, repo.observeItems().awaitFirst { it.isNotEmpty() }.size)
    }

    @Test
    fun clear_doubleWrites() = runBlocking {
        repo.addItems(listOf(item("a1"), item("a2")), replace = false)
        repo.clear()
        assertTrue(fakeDao.items.isEmpty())
        assertEquals(emptyList<PlaylistItem>(), repo.observeItems().awaitFirst { it.isEmpty() })
    }

    @Test
    fun downloadedItemSwitchesServerOnlyAfterReplacingItsQueue() = runBlocking {
        repo.addItems(listOf(item("a1", "srvA"), item("old-b", "srvB")), replace = false)
        val selected = item("downloaded-b", "srvB")
        com.example.webdavplayer.domain.usecase.ReplacePlaybackQueueUseCase(repo, fakeSettings)(selected)
        assertEquals("srvB", fakeSettings.getCurrentServerId())
        assertEquals(listOf(selected), repo.observeItems().awaitFirst().map { it.copy(addedAt = 0L) })
        assertTrue(fakeDao.items.any { it.id == "a1" })
        assertFalse(fakeDao.items.any { it.id == "old-b" })
    }

    @Test
    fun downloadedItemSelectsItsServerWhenNoServerWasSelected() = runBlocking {
        fakeSettings.setCurrentServerId(null)
        val selected = item("downloaded-b", "srvB")
        com.example.webdavplayer.domain.usecase.ReplacePlaybackQueueUseCase(repo, fakeSettings)(selected)
        assertEquals("srvB", fakeSettings.getCurrentServerId())
        assertEquals(listOf(selected), repo.observeItems().awaitFirst().map { it.copy(addedAt = 0L) })
    }

    private suspend fun <T> Flow<T>.awaitFirst(predicate: (T) -> Boolean = { true }): T =
        withTimeout(3_000) { first(predicate) }

    private suspend fun expectWriteFailure(block: suspend () -> Unit) {
        try {
            block()
            org.junit.Assert.fail("Expected injected write failure")
        } catch (expected: IllegalStateException) {
            assertEquals("injected write failure", expected.message)
        }
    }

    @Test
    fun clear_preservesHiddenServerAndMode() = runBlocking {
        repo.addItems(listOf(item("a"), item("b", "srvB")), false)
        repo.setMode(PlayMode.LOOP)
        repo.clear()
        assertEquals(listOf("b"), fakeDao.getAll().map { it.id })
        assertEquals(PlayMode.LOOP, repo.observeMode().awaitFirst())
        fakeSettings.setCurrentServerId("srvB")
        assertEquals(listOf("b"), repo.observeItems().awaitFirst().map { it.id })
    }

    @Test
    fun clearServer_usesCapturedIdentityAfterSelectionChanges() = runBlocking {
        repo.addItems(listOf(item("a"), item("b", "srvB")), false)
        val captured = fakeSettings.getCurrentServerId()!!
        fakeSettings.setCurrentServerId("srvB")
        repo.clearServer(captured)
        assertEquals(listOf("b"), repo.observeItems().awaitFirst().map { it.id })
    }

    @Test
    fun reorder_changesIdOrderAndSurvivesRepositoryReload() = runBlocking {
        repo.addItems(listOf(item("a"), item("b"), item("c"), item("other", "srvB")), false)
        repo.reorder(0, 2)
        assertEquals(listOf("b", "c", "a"), repo.observeItems().awaitFirst().map { it.id })
        val restored = PlaylistRepositoryImpl(fakeDao, fakeMetaDao, fakeSettings)
        assertEquals(listOf("b", "c", "a"), restored.observeItems().awaitFirst().map { it.id })
        fakeSettings.setCurrentServerId("srvB")
        assertEquals(listOf("other"), restored.observeItems().awaitFirst().map { it.id })
    }

    @Test
    fun startupSnapshot_cannotOverwriteAdditionOrModeChange() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        fakeDao.readEntered = entered
        fakeDao.releaseRead = release
        val initializing = PlaylistRepositoryImpl(fakeDao, fakeMetaDao, fakeSettings)
        withTimeout(3_000) { entered.await() }
        val add = async(start = CoroutineStart.UNDISPATCHED) { initializing.addItems(listOf(item("new")), false) }
        val mode = async(start = CoroutineStart.UNDISPATCHED) { initializing.setMode(PlayMode.SHUFFLE) }
        assertFalse(add.isCompleted)
        assertFalse(mode.isCompleted)
        release.complete(Unit)
        withTimeout(3_000) { add.await(); mode.await() }
        assertEquals(listOf("new"), initializing.observeItems().awaitFirst().map { it.id })
        assertEquals(PlayMode.SHUFFLE, initializing.observeMode().awaitFirst())
    }

    @Test
    fun failedWrites_leaveLastPublishedSnapshot() = runBlocking {
        repo.addItems(listOf(item("a"), item("b")), false)
        fakeDao.failWrite = true
        expectWriteFailure { repo.removeItem("a") }
        expectWriteFailure { repo.clear() }
        expectWriteFailure { repo.reorder(0, 1) }
        expectWriteFailure { repo.addItems(listOf(item("c")), false) }
        assertEquals(listOf("a", "b"), repo.observeItems().awaitFirst().map { it.id })
        assertEquals(setOf("a", "b"), fakeDao.getAll().map { it.id }.toSet())
    }

    @Test
    fun replacementInsertFailure_rollsBackFakeTransactionAndDoesNotPublish() = runBlocking {
        repo.addItems(listOf(item("a")), false)
        fakeDao.failInsert = true
        expectWriteFailure { repo.addItems(listOf(item("new")), true) }
        assertEquals(listOf("a"), repo.observeItems().awaitFirst().map { it.id })
        assertEquals(listOf("a"), fakeDao.getAll().map { it.id })
    }

    @Test
    fun cancelledCommit_finishesPublicationBeforeQueuedDelete() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        fakeDao.beforeWrite = { entered.complete(Unit); release.await() }
        val add = async(start = CoroutineStart.UNDISPATCHED) { repo.addItems(listOf(item("a")), false) }
        withTimeout(3_000) { entered.await() }
        // The cache must still expose the old committed state while persistence is suspended.
        assertTrue(repo.observeItems().awaitFirst().isEmpty())
        val remove = async(start = CoroutineStart.UNDISPATCHED) { repo.removeItem("a") }
        assertFalse(remove.isCompleted)
        add.cancel()
        release.complete(Unit)
        withTimeout(3_000) { add.join(); remove.await() }
        assertTrue(fakeDao.getAll().isEmpty())
        assertTrue(repo.observeItems().awaitFirst().isEmpty())
    }

    @Test
    fun failedInitialRead_blocksObserversAndWrites() = runBlocking {
        val unread = FakePlaylistDao().apply { failRead = true }
        val failed = PlaylistRepositoryImpl(unread, fakeMetaDao, fakeSettings)
        expectWriteFailure { failed.observeItems().awaitFirst() }
        expectWriteFailure { failed.addItems(listOf(item("new")), false) }
        assertTrue(unread.items.isEmpty())
    }

    @Test
    fun failedModeWrite_doesNotPublishNewMode() = runBlocking {
        repo.setMode(PlayMode.LOOP)
        fakeMetaDao.failWrite = true
        expectWriteFailure { repo.setMode(PlayMode.SHUFFLE) }
        assertEquals(PlayMode.LOOP, repo.observeMode().awaitFirst())
        assertEquals(PlayMode.LOOP, fakeMetaDao.get()?.mode)
    }

    // ===== Fakes =====
    private class FakePlaylistDao : PlaylistDao {
        val items = mutableListOf<PlaylistItemEntity>()
        var readEntered: CompletableDeferred<Unit>? = null
        var releaseRead: CompletableDeferred<Unit>? = null
        var beforeWrite: (suspend () -> Unit)? = null
        var failWrite = false
        var failInsert = false
        var failRead = false
        override suspend fun getAll(): List<PlaylistItemEntity> {
            if (failRead) error("injected write failure")
            val snapshot = items.sortedWith(compareBy<PlaylistItemEntity> { it.addedAt }.thenBy { it.id })
            readEntered?.complete(Unit)
            releaseRead?.await()
            return snapshot
        }
        override suspend fun upsertAll(list: List<PlaylistItemEntity>) {
            beforeWrite?.invoke()
            if (failWrite || failInsert) error("injected write failure")
            list.forEach { row ->
                items.removeAll { it.id == row.id }
                items.add(row)
            }
        }
        override suspend fun replaceServer(serverId: String, items: List<PlaylistItemEntity>) {
            val old = this.items.toList()
            try {
                deleteByServerId(serverId)
                upsertAll(items)
            } catch (failure: Throwable) {
                this.items.clear()
                this.items.addAll(old)
                throw failure
            }
        }
        override suspend fun insert(item: PlaylistItemEntity) = upsertAll(listOf(item))
        override suspend fun deleteById(id: String) {
            beforeWrite?.invoke()
            if (failWrite) error("injected write failure")
            items.removeAll { it.id == id }
        }
        override suspend fun deleteByServerId(serverId: String) {
            beforeWrite?.invoke()
            if (failWrite) error("injected write failure")
            items.removeAll { it.serverId == serverId }
        }
        override suspend fun clear() {
            if (failWrite) error("injected write failure")
            items.clear()
        }
        override fun observe() = kotlinx.coroutines.flow.flowOf(items.toList())
    }

    private class FakePlaylistMetaDao : PlaylistMetaDao {
        private var row: PlaylistMetaEntity? = null
        var failWrite = false
        override suspend fun get(): PlaylistMetaEntity? = row
        override suspend fun set(meta: PlaylistMetaEntity) {
            if (failWrite) error("injected write failure")
            row = meta
        }
        override fun observe() = kotlinx.coroutines.flow.flowOf(row)
    }

    private class FakeSettingsRepository(initial: String?) : SettingsRepository {
        private val flow = MutableStateFlow(initial)
        override fun observeCurrentServerId() = flow
        override fun getCurrentServerId() = flow.value
        override suspend fun setCurrentServerId(id: String?) {
            flow.value = id
        }
        // 其余方法（内核偏好）测试不触及
        override fun observeEngineType() =
            kotlinx.coroutines.flow.flowOf(com.example.webdavplayer.domain.model.EngineType.MEDIA3)
        override fun getEngineType() = com.example.webdavplayer.domain.model.EngineType.MEDIA3
        override suspend fun setEngineType(type: com.example.webdavplayer.domain.model.EngineType) {}
        override fun observeDownloadDir() = kotlinx.coroutines.flow.flowOf<String?>(null)
        override fun getDownloadDir() = null
        override suspend fun setDownloadDir(path: String?) {}
    }
}
