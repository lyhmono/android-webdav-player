package com.example.webdavplayer.data.repository

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import com.example.webdavplayer.common.Result
import com.example.webdavplayer.data.local.dao.CachedMediaDao
import com.example.webdavplayer.data.local.entity.CachedMediaEntity
import com.example.webdavplayer.data.local.entity.toDomain
import com.example.webdavplayer.data.local.entity.toEntity
import com.example.webdavplayer.data.remote.WebDavClient
import com.example.webdavplayer.data.remote.WebDavPath
import com.example.webdavplayer.domain.model.CachedMedia
import com.example.webdavplayer.domain.repository.CacheRepository
import com.example.webdavplayer.domain.repository.ServerRepository
import com.example.webdavplayer.domain.repository.SettingsRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.buffer
import okio.sink
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/** Files are immutable generations. Publish their actual location only after a complete download. */
@Singleton
class CacheRepositoryImpl internal constructor(
    private val webDavClient: WebDavClient,
    private val serverRepository: ServerRepository,
    private val cacheDao: CachedMediaDao,
    private val settingsRepository: SettingsRepository,
    private val defaultRoot: () -> File,
) : CacheRepository {
    @Inject
    constructor(
        webDavClient: WebDavClient,
        serverRepository: ServerRepository,
        cacheDao: CachedMediaDao,
        settingsRepository: SettingsRepository,
        @ApplicationContext context: Context,
    ) : this(webDavClient, serverRepository, cacheDao, settingsRepository, { File(context.cacheDir, "cache") })

    private data class Resource(val serverId: String, val path: String)
    // Keep the same lock for downloads, resolution and deletion of a resource.
    private val resources = ConcurrentHashMap<Resource, Mutex>()
    private fun lock(serverId: String, path: String): Mutex =
        resources.getOrPut(Resource(serverId, path)) { Mutex() }

    private fun downloadRoot(): File {
        val custom = settingsRepository.getDownloadDir()
        val root = if (custom.isNullOrBlank()) defaultRoot() else File(custom)
        require(root.isAbsolute) { "下载目录必须是绝对路径" }
        return root
    }

    override suspend fun download(serverId: String, path: String): Result<CachedMedia> =
        withContext(Dispatchers.IO) {
            val norm = WebDavPath.normalize(path)
            lock(serverId, norm).withLock {
                try {
                    Result.Success(downloadLocked(serverId, norm))
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    Result.Error(error)
                }
            }
        }

    private suspend fun downloadLocked(serverId: String, norm: String): CachedMedia {
        val cfg = serverRepository.getById(serverId)
            ?: throw IllegalStateException("服务器未找到：$serverId")
        val session = webDavClient.connect(cfg)
        val name = WebDavPath.nameOf(norm)
        // The stream interface does not expose Content-Length. Validate against PROPFIND when
        // it supplies a positive size; a zero size also represents unknown length in this model.
        val expectedSize = try {
            session.listDirectory(WebDavPath.parentOf(norm), 1)
                .firstOrNull {
                    !it.isDirectory && it.serverId == serverId && it.name == name &&
                        WebDavPath.normalize(it.parentPath) == WebDavPath.parentOf(norm)
                }?.size?.takeIf { it > 0 }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // GET-only endpoints can download without permission to list their parent.
            null
        }
        currentCoroutineContext().ensureActive()
        val old = cacheDao.getByServerPath(serverId, norm)
        // Capture the root once. A settings change affects only the next download.
        val directory = File(downloadRoot(), sha256Hex(serverId))
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("无法创建下载目录")
        val digest = sha256Hex("$serverId\u0000$norm")
        val temporary = File.createTempFile("$digest-", ".part", directory)
        val published = File(directory, temporary.name.removeSuffix(".part") + ".media")
        var ownsPublished = false
        var committed = false
        try {
            var copied = 0L
            session.openStream(norm).use { input ->
                temporary.sink().buffer().use { sink ->
                    val buffer = okio.Buffer()
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val read = input.read(buffer, DEFAULT_BUFFER_SIZE.toLong())
                        if (read == -1L) break
                        sink.write(buffer, read)
                        copied += read
                    }
                    sink.flush()
                }
            }
            currentCoroutineContext().ensureActive()
            if (expectedSize != null && copied != expectedSize) {
                throw IOException("下载长度不匹配：预期 $expectedSize，实际 $copied")
            }
            if (temporary.length() != copied) throw IOException("下载文件长度不匹配")
            val cached = CachedMedia(
                id = "$serverId:$norm",
                serverId = serverId,
                path = norm,
                name = name,
                size = copied,
                downloadedAt = System.currentTimeMillis(),
                localPath = published.absolutePath,
            )
            // Once publishing starts, finish the file/index pair despite caller cancellation.
            // Never overwrite the previous generation, and never copy over it on rename failure.
            withContext(NonCancellable) {
                // Reserve the destination exclusively; cleanup can only touch our own file.
                if (!published.createNewFile()) throw IOException("下载目标文件已存在")
                ownsPublished = true
                if (!temporary.renameTo(published)) throw IOException("无法原子发布下载文件")
                cacheDao.upsert(cached.toEntity())
                committed = true
                // Only known, unshared paths can be reclaimed. Unknown legacy locations remain
                // untouched. A failed best-effort retirement leaves the previous bytes intact.
                runCatching {
                    val oldFile = old?.knownFile()
                    if (oldFile != null && oldFile != published &&
                        cacheDao.getAll().none { it.id != cached.id && it.localPath == oldFile.absolutePath }
                    ) {
                        oldFile.delete()
                    }
                }
            }
            return cached
        } finally {
            temporary.delete()
            if (ownsPublished && !committed) published.delete()
        }
    }

    override suspend fun getLocalFilePath(serverId: String, path: String): String? =
        withContext(Dispatchers.IO) {
            val norm = WebDavPath.normalize(path)
            lock(serverId, norm).withLock {
                val entity = cacheDao.getByServerPath(serverId, norm) ?: return@withLock null
                val file = entity.knownFile() ?: return@withLock null
                if (file.isFile && file.length() == entity.size) file.absolutePath else null
            }
        }

    override fun observeAll(): Flow<List<CachedMedia>> =
        cacheDao.observeAll().map { list -> list.map { it.toDomain() } }

    override suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        val initial = cacheDao.getById(id) ?: return@withContext
        lock(initial.serverId, initial.path).withLock {
            val entity = cacheDao.getById(id) ?: return@withLock
            val file = entity.knownFile()
                ?: throw IOException("旧缓存缺少实际文件位置，已保留索引；请重新下载后重试")
            // Preserve the index when removal fails, so the user can retry the actual path.
            withContext(NonCancellable) {
                val shared = cacheDao.getAll().any { it.id != id && it.localPath == file.absolutePath }
                if (!shared && file.exists() && !file.delete()) throw IOException("无法删除缓存文件")
                cacheDao.deleteById(id)
            }
        }
    }

    private fun CachedMediaEntity.knownFile(): File? =
        localPath?.takeIf { it.isNotBlank() }?.let { File(it).takeIf(File::isAbsolute) }

    private companion object {
        const val DEFAULT_BUFFER_SIZE = 8 * 1024
    }
}

/** Full SHA-256 identity; callers must not truncate it to a 32-bit prefix. */
internal fun sha256Hex(input: String): String {
    val md = MessageDigest.getInstance("SHA-256")
    return md.digest(input.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
}
