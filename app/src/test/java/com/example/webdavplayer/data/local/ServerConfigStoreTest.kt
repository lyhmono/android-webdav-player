package com.example.webdavplayer.data.local

import android.content.SharedPreferences
import com.example.webdavplayer.domain.model.AuthType
import com.example.webdavplayer.domain.model.ServerConfig
import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

class ServerConfigStoreTest {
    private val document = """[ {"id":"old","baseUrl":"https://dav.example","encryptedPassword":"synthetic-only","future":{"keep":true}} ]"""

    @Test fun plaintextMigrationCopiesExactDocumentBeforeDeletingSource() {
        val old = MemoryPrefs(mapOf(ServerConfigStore.KEY to document))
        val secure = MemoryPrefs()
        old.beforeCommit = {
            assertEquals(document, secure.getString(ServerConfigStore.KEY, null))
            assertTrue(secure.stringReads > 0)
        }
        val store = store(secure, old)
        assertEquals("old", store.loadAll().single().id)
        assertEquals(document, secure.getString(ServerConfigStore.KEY, null))
        assertFalse(old.contains(ServerConfigStore.KEY))
    }

    @Test fun historicalEncryptedDocumentIsMigratedAndRemovedOnlyAfterVerification() {
        val raw = MemoryPrefs(mapOf(ServerConfigStore.KEY_KEYSET to "synthetic-keyset"))
        val encrypted = MemoryPrefs(mapOf(ServerConfigStore.KEY to document))
        val secure = MemoryPrefs()
        encrypted.beforeCommit = { assertEquals(document, secure.getString(ServerConfigStore.KEY, null)) }
        val store = ServerConfigStore({ secure }, { raw }, { encrypted })
        assertEquals("old", store.loadAll().single().id)
        assertFalse(encrypted.contains(ServerConfigStore.KEY))
        assertTrue(raw.contains(ServerConfigStore.KEY_KEYSET))
    }

    @Test fun encryptionInitializationFailureDoesNotOpenOrWritePlaintextFallback() {
        var openedLegacy = false
        val store = ServerConfigStore(
            { throw IllegalStateException("synthetic keystore failure") },
            { openedLegacy = true; MemoryPrefs() }, { error("must not open") },
        )
        fails { store.loadAll() }
        fails { store.update { listOf(server("new")) } }
        assertFalse(openedLegacy)
    }

    @Test fun failedMigrationCommitRetainsOriginalBytesAndLocksWrites() {
        val old = MemoryPrefs(mapOf(ServerConfigStore.KEY to document))
        val secure = MemoryPrefs().apply { commitResult = false }
        val store = store(secure, old)
        fails { store.loadAll() }
        secure.commitResult = true
        fails { store.update { listOf(server("replacement")) } }
        assertEquals(document, old.getString(ServerConfigStore.KEY, null))
        assertEquals(1, secure.commits)
        assertEquals(0, old.commits)
    }

    @Test fun migrationReadbackMismatchNeverDeletesLegacy() {
        val old = MemoryPrefs(mapOf(ServerConfigStore.KEY to document))
        val secure = MemoryPrefs().apply { afterCommit = { values[ServerConfigStore.KEY] = "[]" } }
        fails { store(secure, old).loadAll() }
        assertEquals(document, old.getString(ServerConfigStore.KEY, null))
        assertEquals(0, old.commits)
    }

    @Test fun conflictingPlainAndEncryptedLegacyDataIsNotOverwritten() {
        val raw = MemoryPrefs(mapOf(ServerConfigStore.KEY to document, ServerConfigStore.KEY_KEYSET to "test"))
        val encrypted = MemoryPrefs(mapOf(ServerConfigStore.KEY to "[]"))
        val secure = MemoryPrefs()
        fails { ServerConfigStore({ secure }, { raw }, { encrypted }).loadAll() }
        assertEquals(document, raw.getString(ServerConfigStore.KEY, null))
        assertEquals(0, secure.commits)
    }

    @Test fun malformedSourceBlocksAllWritesWithoutChangingBytes() {
        val invalidDocuments = listOf(
            "[", "[{\"id\":\"old\"}]", "[{\"baseUrl\":\"https://dav.example\"}]",
            "[{\"id\":\"old\",\"baseUrl\":\"x\",\"authType\":\"UNKNOWN\"}]",
            "[{\"id\":\"old\",\"baseUrl\":\"x\",\"trustSelfSigned\":\"true\"}]",
            "[{\"id\":\"old\",\"baseUrl\":\"x\",\"createdAt\":1.5}]",
            "[{\"id\":\"old\",\"baseUrl\":\"x\",\"name\":null}]",
            "[{id:'old',baseUrl:'x'}]", "$document trailing", "/* comment */ $document",
            "[{\"id\":\"old\",\"id\":\"duplicate\",\"baseUrl\":\"x\"}]",
            "[{\"id\":\"old\",\"baseUrl\":\"x\",\"createdAt\":01}]",
        )
        invalidDocuments.forEach { original ->
            val secure = MemoryPrefs(mapOf(ServerConfigStore.KEY to original))
            val store = store(secure)
            fails { store.loadAll() }
            fails { store.update { listOf(server("new")) } }
            assertEquals(original, secure.getString(ServerConfigStore.KEY, null))
            assertEquals(0, secure.commits)
        }
    }

    @Test fun wrongStoredTypeAndDecryptionReadFailureNeverBecomeAnEmptyWritableList() {
        val wrongType = MemoryPrefs(mapOf(ServerConfigStore.KEY to 42))
        val wrongStore = store(wrongType)
        fails { wrongStore.loadAll() }
        fails { wrongStore.update { emptyList() } }
        assertEquals(42, wrongType.getAll()[ServerConfigStore.KEY])
        assertEquals(0, wrongType.commits)
        val unreadable = MemoryPrefs(mapOf(ServerConfigStore.KEY to document)).apply {
            readError = SecurityException("synthetic authentication tag failure")
        }
        val unreadableStore = store(unreadable)
        fails { unreadableStore.loadAll() }
        unreadable.readError = null
        fails { unreadableStore.update { emptyList() } }
        assertEquals(document, unreadable.getString(ServerConfigStore.KEY, null))
        assertEquals(0, unreadable.commits)
    }

    @Test fun unknownFieldsSurviveKnownFieldUpdatesAndDefaultsApplyOnlyWhenMissing() {
        val secure = MemoryPrefs(mapOf(ServerConfigStore.KEY to document))
        val store = store(secure)
        assertEquals(AuthType.NONE, store.loadAll().single().authType)
        store.update { list -> list.map { it.copy(name = "changed") } }
        val json = secure.getString(ServerConfigStore.KEY, null)!!
        assertTrue(org.json.JSONArray(json).getJSONObject(0).getJSONObject("future").getBoolean("keep"))
        assertEquals("changed", store.loadAll().single().name)
    }

    @Test fun twoConcurrentUpdatesCannotLoseEitherServer() {
        val store = store(MemoryPrefs())
        val start = CountDownLatch(1)
        val executor = Executors.newFixedThreadPool(2)
        try {
            val first = executor.submit { start.await(); store.update { it + server("one") } }
            val second = executor.submit { start.await(); store.update { it + server("two") } }
            start.countDown()
            first.get(5, TimeUnit.SECONDS); second.get(5, TimeUnit.SECONDS)
            assertEquals(setOf("one", "two"), store.loadAll().map { it.id }.toSet())
        } finally { executor.shutdownNow() }
    }

    @Test fun interruptedCleanupCanResumeFromVerifiedEncryptedCopy() {
        val old = MemoryPrefs(mapOf(ServerConfigStore.KEY to document)).apply { commitResult = false }
        val secure = MemoryPrefs()
        fails { store(secure, old).loadAll() }
        assertEquals(document, secure.getString(ServerConfigStore.KEY, null))
        old.commitResult = true
        assertEquals("old", store(secure, old).loadAll().single().id)
        assertFalse(old.contains(ServerConfigStore.KEY))
    }

    private fun store(secure: MemoryPrefs, old: MemoryPrefs = MemoryPrefs()) =
        ServerConfigStore({ secure }, { old }, { error("no legacy encrypted file expected") })
    private fun server(id: String) = ServerConfig(id, id, "https://dav.example", "", "", AuthType.NONE, false, 0)
    private fun fails(block: () -> Unit) {
        try { block(); fail("Expected protected storage failure") }
        catch (error: ServerConfigStorageException) {
            assertFalse(error.message.orEmpty().contains("synthetic-only"))
        }
    }
}

/** Synthetic preference backend; deliberately models commit(false) changing memory but not durability. */
private class MemoryPrefs(initial: Map<String, Any> = emptyMap()) : SharedPreferences {
    val values = initial.toMutableMap()
    var commitResult = true
    var commits = 0
    var stringReads = 0
    var readError: Exception? = null
    var beforeCommit: (() -> Unit)? = null
    var afterCommit: (() -> Unit)? = null
    override fun getAll(): MutableMap<String, *> = values.toMutableMap()
    override fun getString(key: String?, defValue: String?): String? {
        stringReads++
        readError?.let { throw it }
        return values[key] as String? ?: defValue
    }
    @Suppress("UNCHECKED_CAST")
    override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = values[key] as? MutableSet<String> ?: defValues
    override fun getInt(key: String?, defValue: Int): Int = values[key] as? Int ?: defValue
    override fun getLong(key: String?, defValue: Long): Long = values[key] as? Long ?: defValue
    override fun getFloat(key: String?, defValue: Float): Float = values[key] as? Float ?: defValue
    override fun getBoolean(key: String?, defValue: Boolean): Boolean = values[key] as? Boolean ?: defValue
    override fun contains(key: String?): Boolean = values.containsKey(key)
    override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
        private val changes = mutableMapOf<String, Any?>()
        private var clear = false
        override fun putString(key: String?, value: String?) = apply { changes[key!!] = value }
        override fun putStringSet(key: String?, values: MutableSet<String>?) = apply { changes[key!!] = values }
        override fun putInt(key: String?, value: Int) = apply { changes[key!!] = value }
        override fun putLong(key: String?, value: Long) = apply { changes[key!!] = value }
        override fun putFloat(key: String?, value: Float) = apply { changes[key!!] = value }
        override fun putBoolean(key: String?, value: Boolean) = apply { changes[key!!] = value }
        override fun remove(key: String?) = apply { changes[key!!] = null }
        override fun clear() = apply { clear = true }
        override fun commit(): Boolean {
            beforeCommit?.invoke(); commits++
            if (clear) values.clear()
            changes.forEach { (key, value) -> if (value == null) values.remove(key) else values[key] = value }
            afterCommit?.invoke()
            return commitResult
        }
        override fun apply() { commit() }
    }
}
