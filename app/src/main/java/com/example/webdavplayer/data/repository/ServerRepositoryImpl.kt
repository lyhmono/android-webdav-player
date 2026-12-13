package com.example.webdavplayer.data.repository

import com.example.webdavplayer.common.Result
import com.example.webdavplayer.data.local.ServerConfigStore
import com.example.webdavplayer.data.remote.WebDavClient
import com.example.webdavplayer.domain.model.ServerConfig
import com.example.webdavplayer.domain.repository.ServerRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

/** 服务器配置仓库实现：加密存储 + 连接委托（§1.5 / T11）。 */
@Singleton
class ServerRepositoryImpl @Inject constructor(
    private val store: ServerConfigStore,
    private val webDavClient: WebDavClient,
) : ServerRepository {

    override fun observeAll(): Flow<List<ServerConfig>> = store.observe()

    override suspend fun getAll(): List<ServerConfig> = withContext(Dispatchers.IO) { store.loadAll() }

    override suspend fun getById(id: String): ServerConfig? = withContext(Dispatchers.IO) {
        store.loadAll().firstOrNull { it.id == id }
    }

    override suspend fun save(config: ServerConfig) = withContext(Dispatchers.IO) {
        store.update { list -> list.filterNot { it.id == config.id } + config }
    }

    override suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        store.update { list -> list.filterNot { it.id == id } }
    }

    override suspend fun connect(config: ServerConfig): Result<Unit> =
        // 用 verify 而不是 connect：connect 只构建会话（纯本地、不发网络请求），
        // 配置页的「测试连接」必须真的探测一次服务器，才能发现超时 / 401 / 404 / 自签证书。
        Result.runCatching { webDavClient.verify(config) }
}
