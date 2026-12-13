package com.example.webdavplayer.data.repository

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.webdavplayer.data.local.AppDatabase
import com.example.webdavplayer.data.local.entity.DirectoryMetaEntity
import com.example.webdavplayer.data.local.entity.RemoteFileEntity
import com.example.webdavplayer.di.DatabaseModule
import com.example.webdavplayer.domain.model.MediaType
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Actual Android SQLite/Room checks; synthetic fixtures are not claims of historic device samples. */
@RunWith(AndroidJUnit4::class)
class CacheStorageDatabaseTest {
    private val context = InstrumentationRegistry.getInstrumentation().context.also {
        check(it.packageName.endsWith(".test")) { "Database fixtures require the isolated test package" }
    }

    private fun open(name: String): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, name)
            .addMigrations(DatabaseModule.MIGRATION_1_2, DatabaseModule.MIGRATION_2_4,
                DatabaseModule.MIGRATION_3_4, DatabaseModule.MIGRATION_4_5)
            .build()

    // Room 2.6.1 exposes close(), but RoomDatabase does not implement Closeable.
    private inline fun <T> withDatabase(name: String, block: (AppDatabase) -> T): T {
        val room = open(name)
        try {
            return block(room)
        } finally {
            room.close()
        }
    }

    /** Core tables evidenced by 1e32e5e (v2), unchanged through the audited v4 snapshot. */
    private fun fixture(name: String, version: Int, addV4Tables: Boolean = false, incompatible: Boolean = false) {
        context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { db ->
            db.execSQL("CREATE TABLE remote_files (id TEXT NOT NULL PRIMARY KEY, serverId TEXT NOT NULL, parentPath TEXT NOT NULL, name TEXT NOT NULL, isDirectory INTEGER NOT NULL, size INTEGER NOT NULL, contentType TEXT NOT NULL, lastModified INTEGER NOT NULL, eTag TEXT NOT NULL, mediaType TEXT NOT NULL)")
            db.execSQL("CREATE TABLE playlist_items (id TEXT NOT NULL PRIMARY KEY, serverId TEXT NOT NULL, path TEXT NOT NULL, name TEXT NOT NULL, mediaType TEXT NOT NULL, durationMs INTEGER NOT NULL, addedAt INTEGER NOT NULL)")
            db.execSQL("CREATE TABLE playlist_meta (id INTEGER NOT NULL PRIMARY KEY, mode TEXT NOT NULL)")
            db.execSQL("CREATE TABLE trusted_certs (id TEXT NOT NULL PRIMARY KEY, serverId TEXT NOT NULL, sha256Fingerprint TEXT NOT NULL, issuer TEXT NOT NULL, trustedAt INTEGER NOT NULL)")
            if (version != 1) db.execSQL("CREATE TABLE playback_progress (serverId TEXT NOT NULL, path TEXT NOT NULL, positionMs INTEGER NOT NULL, updatedAt INTEGER NOT NULL, PRIMARY KEY(serverId,path))")
            if (addV4Tables) {
                db.execSQL("CREATE TABLE directory_meta (id TEXT NOT NULL PRIMARY KEY, serverId TEXT NOT NULL, parentPath TEXT NOT NULL, lastRefreshedAt INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE cached_media (id TEXT NOT NULL PRIMARY KEY, serverId TEXT NOT NULL, path TEXT NOT NULL, name TEXT NOT NULL, size INTEGER NOT NULL, downloadedAt INTEGER NOT NULL)")
                db.execSQL("INSERT INTO directory_meta VALUES ('s1::/', 's1', '/', 111)")
                db.execSQL("INSERT INTO cached_media VALUES ('s1:/v', 's1', '/v', 'v', 8, 222)")
            }
            if (incompatible) db.execSQL("CREATE TABLE cached_media (historic_blob TEXT)")
            db.execSQL("INSERT INTO remote_files VALUES ('s1:/v','s1','/','v',0,8,'video/mp4',1,'etag','VIDEO')")
            db.execSQL("INSERT INTO playlist_items VALUES ('s1:/v','s1','/v','v','VIDEO',12,13)")
            db.execSQL("INSERT INTO playlist_meta VALUES (0,'LOOP')")
            db.execSQL("INSERT INTO trusted_certs VALUES ('cert','s1','fixture-fingerprint','fixture-issuer',14)")
            if (version != 1) db.execSQL("INSERT INTO playback_progress VALUES ('s1','/v',15,16)")
            db.version = version
        }
    }

    @Test fun evidencedV2AndV4PreserveAllExistingRows() = runBlocking {
        for (version in listOf(2, 4)) {
            val name = "storage-${UUID.randomUUID()}.db"
            fixture(name, version, addV4Tables = version == 4)
            try {
                withDatabase(name) { room ->
                    val sqlite = room.openHelper.writableDatabase
                    assertEquals(5, sqlite.version)
                    for (table in listOf("remote_files", "playlist_items", "playlist_meta", "trusted_certs", "playback_progress")) {
                        sqlite.query("SELECT COUNT(*) FROM $table").use { cursor ->
                            assertTrue(cursor.moveToFirst()); assertEquals(table, 1, cursor.getInt(0))
                        }
                    }
                    sqlite.query("SELECT mode FROM playlist_meta").use {
                        assertTrue(it.moveToFirst()); assertEquals("LOOP", it.getString(0))
                    }
                    if (version == 4) {
                        val row = room.cachedMediaDao().getById("s1:/v")!!
                        assertNull(row.localPath)
                        assertEquals(8L, row.size)
                        assertEquals(111L, room.directoryMetaDao().get("s1", "/")!!.lastRefreshedAt)
                    }
                }
            } finally { context.deleteDatabase(name) }
        }
    }

    @Test fun syntheticV1AndV3CompatibleLayoutsUseOnlyAdditiveChanges() {
        // v1 is a model of the pre-existing 1->2 contract. v3 is a compatible subset of
        // evidenced v4, not a reconstructed/claimed historic v3 schema.
        for (version in listOf(1, 3)) {
            val name = "storage-${UUID.randomUUID()}.db"
            fixture(name, version)
            try {
                withDatabase(name) { room ->
                    val sqlite = room.openHelper.writableDatabase
                    assertEquals(5, sqlite.version)
                    sqlite.query("SELECT sha256Fingerprint FROM trusted_certs").use {
                        assertTrue(it.moveToFirst()); assertEquals("fixture-fingerprint", it.getString(0))
                    }
                }
            } finally { context.deleteDatabase(name) }
        }
    }

    @Test fun unknownV3LayoutFailsAndRollsBackWithoutDroppingRowsOrVersion() {
        val name = "storage-${UUID.randomUUID()}.db"
        fixture(name, 3, incompatible = true)
        try {
            val room = open(name)
            try {
                room.openHelper.writableDatabase
                fail("incompatible schema must not be rebuilt")
            } catch (_: IllegalStateException) { } finally { room.close() }
            context.openOrCreateDatabase(name, Context.MODE_PRIVATE, null).use { old ->
                assertEquals(3, old.version)
                old.rawQuery("SELECT sha256Fingerprint FROM trusted_certs", null).use {
                    assertTrue(it.moveToFirst()); assertEquals("fixture-fingerprint", it.getString(0))
                }
                old.rawQuery("PRAGMA table_info(cached_media)", null).use {
                    assertTrue(it.moveToFirst()); assertEquals("historic_blob", it.getString(it.getColumnIndexOrThrow("name")))
                    assertFalse(it.moveToNext())
                }
                old.rawQuery("SELECT COUNT(*) FROM sqlite_master WHERE name='directory_meta'", null).use {
                    assertTrue(it.moveToFirst()); assertEquals(0, it.getInt(0))
                }
            }
        } finally { context.deleteDatabase(name) }
    }

    @Test fun snapshotInsertFailureRollsBackClearAndTimestamp() = runBlocking {
        val name = "storage-${UUID.randomUUID()}.db"
        try {
            withDatabase(name) { room ->
                val old = RemoteFileEntity("s1:/old", "s1", "/", "old", false, 8,
                    "video/mp4", 0, "", MediaType.VIDEO)
                val meta = DirectoryMetaEntity("s1::/", "s1", "/", 100)
                room.directoryMetaDao().replaceSnapshot(meta, listOf(old))
                room.openHelper.writableDatabase.execSQL(
                    "CREATE TRIGGER reject_snapshot BEFORE INSERT ON remote_files BEGIN SELECT RAISE(ABORT, 'snapshot fixture'); END",
                )
                try {
                    room.directoryMetaDao().replaceSnapshot(meta.copy(lastRefreshedAt = 200),
                        listOf(old.copy(id = "s1:/new", name = "new")))
                    fail("trigger must reject insert")
                } catch (_: android.database.sqlite.SQLiteException) { }
                assertEquals(1, room.remoteFileDao().countDirectory("s1", "/"))
                assertEquals(100L, room.directoryMetaDao().get("s1", "/")!!.lastRefreshedAt)
                room.openHelper.writableDatabase.query("SELECT name FROM remote_files").use {
                    assertTrue(it.moveToFirst()); assertEquals("old", it.getString(0))
                }
            }
        } finally { context.deleteDatabase(name) }
    }
}
