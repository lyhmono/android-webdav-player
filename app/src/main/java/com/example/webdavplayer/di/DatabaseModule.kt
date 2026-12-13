package com.example.webdavplayer.di

import android.content.Context
import androidx.room.Room
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.webdavplayer.data.local.AppDatabase
import com.example.webdavplayer.data.local.dao.CachedMediaDao
import com.example.webdavplayer.data.local.dao.DirectoryMetaDao
import com.example.webdavplayer.data.local.dao.PlaybackProgressDao
import com.example.webdavplayer.data.local.dao.PlaylistDao
import com.example.webdavplayer.data.local.dao.PlaylistMetaDao
import com.example.webdavplayer.data.local.dao.RemoteFileDao
import com.example.webdavplayer.data.local.dao.TrustedCertDao
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

/** 数据库与 DAO 提供（§3 di/DatabaseModule）。 */
@Module
@InstallIn(SingletonComponent::class)
object DatabaseModule {

    /**
     * v1 → v2 迁移：新增 playback_progress 表。
     *
     * v2 在 v1 基础上增加了 PlaybackProgressEntity（播放断点），
     * 原有表结构不变，只需 CREATE TABLE。
     */
    internal val MIGRATION_1_2 = object : Migration(1, 2) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS playback_progress (
                    serverId TEXT NOT NULL,
                    path TEXT NOT NULL,
                    positionMs INTEGER NOT NULL,
                    updatedAt INTEGER NOT NULL,
                    PRIMARY KEY(serverId, path)
                )
                """.trimIndent(),
            )
        }
    }

    /**
     * v2 is recorded in 1e32e5e; v4 in 3c45608 adds these two entities.
     * There is no independent frozen v3 schema. Add only missing, evidenced v4 tables;
     * never infer/rebuild existing tables. Room validates the complete v5 schema in the
     * upgrade transaction. Any incompatible historical layout fails and keeps the old DB.
     */
    private fun addV4Tables(db: SupportSQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS directory_meta (
                id TEXT NOT NULL PRIMARY KEY,
                serverId TEXT NOT NULL,
                parentPath TEXT NOT NULL,
                lastRefreshedAt INTEGER NOT NULL
            )
            """.trimIndent(),
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS cached_media (
                id TEXT NOT NULL PRIMARY KEY,
                serverId TEXT NOT NULL,
                path TEXT NOT NULL,
                name TEXT NOT NULL,
                size INTEGER NOT NULL,
                downloadedAt INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    internal val MIGRATION_2_4 = object : Migration(2, 4) {
        override fun migrate(db: SupportSQLiteDatabase) = addV4Tables(db)
    }

    internal val MIGRATION_3_4 = object : Migration(3, 4) {
        override fun migrate(db: SupportSQLiteDatabase) = addV4Tables(db)
    }

    internal val MIGRATION_4_5 = object : Migration(4, 5) {
        override fun migrate(db: SupportSQLiteDatabase) {
            db.execSQL("ALTER TABLE cached_media ADD COLUMN localPath TEXT")
        }
    }

    @Provides
    @Singleton
    fun provideAppDatabase(@ApplicationContext context: Context): AppDatabase =
        Room.databaseBuilder(context, AppDatabase::class.java, "webdav_player.db")
            .addMigrations(MIGRATION_1_2, MIGRATION_2_4, MIGRATION_3_4, MIGRATION_4_5)
            // Missing/incompatible migrations and downgrades must fail without dropping data.
            .build()

    @Provides
    fun provideRemoteFileDao(db: AppDatabase): RemoteFileDao = db.remoteFileDao()

    @Provides
    fun provideDirectoryMetaDao(db: AppDatabase): DirectoryMetaDao = db.directoryMetaDao()

    @Provides
    fun providePlaylistDao(db: AppDatabase): PlaylistDao = db.playlistDao()

    @Provides
    fun providePlaylistMetaDao(db: AppDatabase): PlaylistMetaDao = db.playlistMetaDao()

    @Provides
    fun providePlaybackProgressDao(db: AppDatabase): PlaybackProgressDao = db.playbackProgressDao()

    @Provides
    fun provideTrustedCertDao(db: AppDatabase): TrustedCertDao = db.trustedCertDao()

    @Provides
    fun provideCachedMediaDao(db: AppDatabase): CachedMediaDao = db.cachedMediaDao()
}
