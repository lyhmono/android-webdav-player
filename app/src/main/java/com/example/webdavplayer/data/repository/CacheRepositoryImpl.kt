package com.example.webdavplayer.data.repository

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import com.example.webdavplayer.common.Result
import com.example.webdavplayer.data.local.dao.CachedMediaDao
import com.example.webdavplayer.data.local.entity.toDomain
import com.example.webdavplayer.data.local.entity.toEntity
import com.example.webdavplayer.data.remote.WebDavClient
import com.example.webdavplayer.data.remote.WebDavPath
import com.example.webdavplayer.domain.model.CachedMedia
import com.example.webdavplayer.domain.repository.CacheRepository
import com.example.webdavplayer.domain.repository.ServerRepository
import com.example.webdavplayer.domain.repository.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import okio.buffer
import okio.sink
import okio.use
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/**
 * 离线缓存仓库实现（P2）。
 *
 * - 本地文件存储：`<downloadRoot>/$serverId/${sha256(path).take(8)}_$name`
 * - 元数据：Room（[CachedMediaDao]）
 * - 下载：经 [WebDavSession.openStream] 流式写入本地，不整文件加载到内存
 *
 * ## 本轮修复
 *
 * 1. 会话句柄持有客户端，`connect` 不再发 PROPFIND 探测。
 * 2. 下载先写临时文件，成功后重命名替换，避免传输失败直接截断旧缓存。
 *    重命名失败时回退复制，此时不保证原子替换。
 * 3. 输入流用 `use` 关闭，覆盖失败或未读取到 EOF 的资源释放路径。
 * 4. 复制循环在读取块之间检查取消。
 */
@Singleton
class CacheRepositoryImpl @Inject constructor(
    private val webDavClient: WebDavClient,
    private val serverRepository: ServerRepository,
    private val cacheDao: CachedMediaDao,
    private val settingsRepository: SettingsRepository,
    @ApplicationContext private val context: Context,
) : CacheRepository {

    /** 下载根目录：优先用户设置的 downloadDir，否则默认 cacheDir/cache。 */
    private suspend fun downloadRoot(): File {
        val custom = settingsRepository.getDownloadDir()
        return if (!custom.isNullOrBlank()) {
            File(custom!!)
        } else {
            File(context.cacheDir, "cache")
        }
    }

    override suspend fun download(serverId: String, path: String): Result<CachedMedia> =
        withContext(Dispatchers.IO) {
            Result.runCatching {
                val cfg = serverRepository.getById(serverId)
                    ?: throw IllegalStateException("服务器未找到：$serverId")
                val session = webDavClient.connect(cfg)
                val norm = WebDavPath.normalize(path)
                val name = WebDavPath.nameOf(norm)
                val root = downloadRoot()
                // 按 serverId 分子目录 + 保留原始文件名（前缀 sha256 防碰撞）
                val safeName = "${sha256Hex(norm).take(8)}_$name"
                val localFile = File(File(root, serverId), safeName)
                localFile.parentFile?.mkdirs()

                // 先写同目录临时文件，成功后再替换：避免中途失败把旧缓存截断成损坏文件。
                val tempFile = File(localFile.parentFile, "$safeName.part")
                tempFile.delete()
                try {
                    val source = session.openStream(norm)
                    source.use { input ->
                        tempFile.sink().buffer().use { sink ->
                            val buffer = okio.Buffer()
                            while (true) {
                                // 边复制边检查取消，长下载能被及时中断。
                                currentCoroutineContext().ensureActive()
                                val read = input.read(buffer, DEFAULT_BUFFER_SIZE.toLong())
                                if (read == -1L) break
                                sink.write(buffer, read)
                            }
                            sink.flush()
                        }
                    }
                    // 优先同目录重命名；不支持时回退复制，复制路径不能保证原子性。
                    if (!tempFile.renameTo(localFile)) {
                        tempFile.copyTo(localFile, overwrite = true)
                        tempFile.delete()
                    }
                } catch (error: Throwable) {
                    tempFile.delete()
                    throw error
                }

                val cached = CachedMedia(
                    id = "$serverId:$norm",
                    serverId = serverId,
                    path = norm,
                    name = name,
                    size = localFile.length(),
                    downloadedAt = System.currentTimeMillis(),
                )
                cacheDao.upsert(cached.toEntity())
                cached
            }
        }

    override suspend fun getLocalFilePath(serverId: String, path: String): String? =
        withContext(Dispatchers.IO) {
            val norm = WebDavPath.normalize(path)
            val entity = cacheDao.getByServerPath(serverId, norm) ?: return@withContext null
            val file = localFileOf(serverId, norm, entity.name)
            if (file.exists()) file.absolutePath else null
        }

    override fun observeAll(): Flow<List<CachedMedia>> =
        cacheDao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        val entity = cacheDao.getById(id) ?: return@withContext
        cacheDao.deleteById(id)
        localFileOf(entity.serverId, entity.path, entity.name).delete()
    }

    /** 本地缓存文件路径：`<downloadRoot>/$serverId/${sha256Hex(path).take(8)}_$name`。 */
    private suspend fun localFileOf(serverId: String, path: String, name: String): File {
        val root = downloadRoot()
        val safeName = "${sha256Hex(path).take(8)}_$name"
        return File(File(root, serverId), safeName)
    }

    private companion object {
        const val DEFAULT_BUFFER_SIZE = 8 * 1024
    }
}

/**
 * 缓存文件名键：对规范化路径取 SHA-256 十六进制串。
 * 相比 [String.hashCode] 可避免不同路径哈希碰撞导致的缓存互相覆盖/误命中（§正确性）。
 */
internal fun sha256Hex(input: String): String {
    val md = MessageDigest.getInstance("SHA-256")
    return md.digest(input.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
