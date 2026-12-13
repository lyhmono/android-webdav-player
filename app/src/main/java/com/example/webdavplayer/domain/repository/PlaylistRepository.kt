package com.example.webdavplayer.domain.repository

import com.example.webdavplayer.domain.model.PlayMode
import com.example.webdavplayer.domain.model.PlaylistItem
import kotlinx.coroutines.flow.Flow

/**
 * Persistent queue operations. Reads must succeed before mutations, which publish after commit.
 */
interface PlaylistRepository {
    /** 观察当前播放列表项。 */
    fun observeItems(): Flow<List<PlaylistItem>>

    /** 添加项；[replace]=true 时原子替换输入所归属的单个服务器队列。 */
    suspend fun addItems(items: List<PlaylistItem>, replace: Boolean)

    /** 移除单项。 */
    suspend fun removeItem(id: String)

    /** 清空调用时选中的服务器队列。确认界面应捕获服务器并使用 clearServer。 */
    suspend fun clear()

    /** C2/H：删除某一服务器的全部播放列表项（删除服务器时清理孤儿行）。 */
    suspend fun clearServer(serverId: String)

    /** 观察播放模式。 */
    fun observeMode(): Flow<PlayMode>

    /** 设置播放模式。 */
    suspend fun setMode(mode: PlayMode)

    /** C2：拖拽重排当前服务器列表（重编号 addedAt 落库，零契约变更）。 */
    suspend fun reorder(fromIndex: Int, toIndex: Int)
}
