package com.example.webdavplayer.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.example.webdavplayer.data.local.entity.PlaylistItemEntity
import kotlinx.coroutines.flow.Flow

/** Ordered queue reads and atomic replacement of one server's queue. */
@Dao
interface PlaylistDao {
    @Query("SELECT * FROM playlist_items ORDER BY addedAt ASC, id ASC")
    fun observe(): Flow<List<PlaylistItemEntity>>

    @Query("SELECT * FROM playlist_items ORDER BY addedAt ASC, id ASC")
    suspend fun getAll(): List<PlaylistItemEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertAll(list: List<PlaylistItemEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insert(item: PlaylistItemEntity)

    @Query("DELETE FROM playlist_items WHERE id = :id")
    suspend fun deleteById(id: String)

    @Query("DELETE FROM playlist_items WHERE serverId = :serverId")
    suspend fun deleteByServerId(serverId: String)

    @Transaction
    suspend fun replaceServer(serverId: String, items: List<PlaylistItemEntity>) {
        require(items.all { it.serverId == serverId }) { "队列条目不属于目标服务器" }
        deleteByServerId(serverId)
        upsertAll(items)
    }

    @Query("DELETE FROM playlist_items")
    suspend fun clear()
}
