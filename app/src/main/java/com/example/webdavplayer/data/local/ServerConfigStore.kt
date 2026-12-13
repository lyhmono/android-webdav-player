package com.example.webdavplayer.data.local

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.example.webdavplayer.domain.model.AuthType
import com.example.webdavplayer.domain.model.ServerConfig
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOn
import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/** Encryption failures and invalid source documents are errors, never an empty writable store. */
@Singleton
class ServerConfigStore internal constructor(
    private val secureFactory: () -> SharedPreferences,
    private val legacyFactory: () -> SharedPreferences,
    private val legacyEncryptedFactory: () -> SharedPreferences,
) {
    @Inject
    constructor(@ApplicationContext context: Context) : this(
        secureFactory = { encryptedPrefs(context, SECURE_FILE) },
        legacyFactory = { context.getSharedPreferences(LEGACY_FILE, Context.MODE_PRIVATE) },
        legacyEncryptedFactory = { encryptedPrefs(context, LEGACY_FILE) },
    )

    private val lock = Any()
    private var failure: ServerConfigStorageException? = null
    private val prefs: SharedPreferences by lazy { initialize() }

    private fun <T> access(block: () -> T): T = synchronized(lock) {
        failure?.let { throw it }
        try {
            block()
        } catch (error: Exception) {
            val safe = ServerConfigStorageException(error)
            failure = safe
            throw safe
        }
    }

    fun observe(): Flow<List<ServerConfig>> = callbackFlow {
        val storage = try { access { prefs } } catch (error: Exception) {
            close(error)
            return@callbackFlow
        }
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == KEY || key == null) {
                try { trySend(loadAll()) } catch (error: Exception) { close(error) }
            }
        }
        storage.registerOnSharedPreferenceChangeListener(listener)
        try { trySend(loadAll()) } catch (error: Exception) { close(error) }
        awaitClose { storage.unregisterOnSharedPreferenceChangeListener(listener) }
    }.flowOn(Dispatchers.IO)

    fun loadAll(): List<ServerConfig> = access {
        readDocument(prefs)?.let(ServerConfigJson::parse) ?: emptyList()
    }

    /** Read/merge/commit share one lock. Preserve unknown fields on all surviving server objects. */
    fun update(transform: (List<ServerConfig>) -> List<ServerConfig>) = access {
        val storage = prefs
        val original = readDocument(storage)
        val current = original?.let(ServerConfigJson::parse) ?: emptyList()
        val next = transform(current)
        val encoded = ServerConfigJson.serialize(next, original)
        ServerConfigJson.parse(encoded)
        check(storage.edit().putString(KEY, encoded).commit()) { "服务器配置提交失败；请重新读取后重试" }
        check(readDocument(storage) == encoded) { "服务器配置提交后校验失败；已停止后续写入" }
    }

    private fun initialize(): SharedPreferences {
        val secure = secureFactory() // No plaintext fallback, even on a Keystore/decryption failure.
        val existing = readDocument(secure)
        if (existing != null) {
            ServerConfigJson.parse(existing)
            cleanupLegacy(secure)
            return secure
        }
        val legacy = legacyFactory()
        val plain = readDocument(legacy)
        val hasKeysets = legacy.contains(KEY_KEYSET) || legacy.contains(VALUE_KEYSET)
        val encrypted = if (hasKeysets) readDocument(legacyEncryptedFactory()) else null
        plain?.let(ServerConfigJson::parse)
        encrypted?.let(ServerConfigJson::parse)
        check(plain == null || encrypted == null || plain == encrypted) {
            "旧服务器配置存在冲突；原文件已保留，禁止自动覆盖"
        }
        val source = plain ?: encrypted
        if (source != null) {
            // Keep the exact legacy bytes (including future fields), not a reconstructed document.
            val editor = secure.edit().putString(KEY, source)
            plain?.let { editor.putString(PLAIN_SOURCE_HASH, digest(it)) }
            encrypted?.let { editor.putString(ENCRYPTED_SOURCE_HASH, digest(it)) }
            check(editor.commit()) { "服务器配置加密迁移提交失败；旧配置已保留" }
            check(readDocument(secure) == source) { "服务器配置加密迁移读回失败；旧配置已保留" }
            ServerConfigJson.parse(readDocument(secure)!!)
            cleanupLegacy(secure)
        }
        return secure
    }

    /** A crash after verification is recoverable: hashes authorize removal of only the copied bytes. */
    private fun cleanupLegacy(secure: SharedPreferences) {
        val plainHash = secure.getString(PLAIN_SOURCE_HASH, null)
        val encryptedHash = secure.getString(ENCRYPTED_SOURCE_HASH, null)
        if (plainHash == null && encryptedHash == null) return
        val legacy = legacyFactory()
        if (plainHash != null) {
            val value = readDocument(legacy)
            check(value == null || digest(value) == plainHash) { "旧配置已变化；保留旧文件并停止写入" }
            if (value != null) {
                check(legacy.edit().remove(KEY).commit()) { "旧明文配置清理失败；加密副本已保留" }
                check(!legacy.contains(KEY)) { "旧明文配置清理校验失败" }
            }
        }
        if (encryptedHash != null) {
            val oldEncrypted = legacyEncryptedFactory()
            val value = readDocument(oldEncrypted)
            check(value == null || digest(value) == encryptedHash) { "旧加密配置已变化；原数据已保留" }
            if (value != null) {
                check(oldEncrypted.edit().remove(KEY).commit()) { "旧加密配置清理失败；新副本已保留" }
                check(readDocument(oldEncrypted) == null) { "旧加密配置清理校验失败" }
            }
        }
        check(secure.edit().remove(PLAIN_SOURCE_HASH).remove(ENCRYPTED_SOURCE_HASH).commit()) {
            "迁移清理状态提交失败；请重新读取后重试"
        }
    }

    companion object {
        internal const val KEY = "servers_json"
        internal const val LEGACY_FILE = "webdav_servers"
        internal const val SECURE_FILE = "webdav_servers_secure_v2"
        internal const val KEY_KEYSET = "__androidx_security_crypto_encrypted_prefs_key_keyset__"
        internal const val VALUE_KEYSET = "__androidx_security_crypto_encrypted_prefs_value_keyset__"
        private const val PLAIN_SOURCE_HASH = "migration_plain_source_sha256"
        private const val ENCRYPTED_SOURCE_HASH = "migration_encrypted_source_sha256"

        private fun encryptedPrefs(context: Context, name: String): SharedPreferences {
            val raw = context.getSharedPreferences(name, Context.MODE_PRIVATE)
            val keys = raw.all.keys
            if (keys.isNotEmpty()) {
                check(KEY_KEYSET in keys && VALUE_KEYSET in keys) { "已有加密配置缺少密钥元数据；原文件已保留" }
            }
            if (name == SECURE_FILE) check(KEY !in keys) { "加密配置文件出现非预期明文；原文件已保留" }
            val encrypted = EncryptedSharedPreferences.create(
                context, name,
                MasterKey.Builder(context).setKeyScheme(MasterKey.KeyScheme.AES256_GCM).build(),
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
            )
            val payloadKeys = keys - setOf(KEY_KEYSET, VALUE_KEYSET, KEY)
            check(payloadKeys.isEmpty() || encrypted.contains(KEY)) { "已有密文无法定位服务器文档；原文件已保留" }
            return encrypted
        }

        private fun readDocument(storage: SharedPreferences): String? {
            if (!storage.contains(KEY)) return null
            return checkNotNull(storage.getString(KEY, null)) { "服务器配置为空值，原数据已保留" }
        }

        private fun digest(value: String): String = MessageDigest.getInstance("SHA-256")
            .digest(value.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}

/** Message intentionally contains no source JSON, credentials, aliases, or crypto provider details. */
class ServerConfigStorageException(cause: Exception) : IllegalStateException(
    "服务器配置无法安全读取或保存；原配置已保留，请保留应用数据并在重新启动后重试", cause,
)

/** Validate JSON syntax before org.json's otherwise permissive parser and enforce exact field types. */
internal object ServerConfigJson {
    fun parse(json: String): List<ServerConfig> {
        StrictJsonSyntax(json).validate()
        val array = JSONArray(json)
        val ids = mutableSetOf<String>()
        return (0 until array.length()).map { index ->
            val value = array.getJSONObject(index)
            val id = value.string("id")
            require(id.isNotBlank() && ids.add(id)) { "服务器 ID 为空或重复" }
            ServerConfig(
                id = id,
                name = value.string("name", ""),
                baseUrl = value.string("baseUrl").also { require(it.isNotBlank()) },
                path = value.string("path", ""),
                username = value.string("username", ""),
                encryptedPassword = value.string("encryptedPassword", ""),
                authType = AuthType.valueOf(value.string("authType", "NONE")),
                trustSelfSigned = if (value.has("trustSelfSigned")) {
                    (value.get("trustSelfSigned") as? Boolean) ?: error("trustSelfSigned 类型错误")
                } else false,
                createdAt = if (value.has("createdAt")) {
                    val number = value.get("createdAt")
                    require(number is Long || number is Int) { "createdAt 必须是整数" }
                    (number as Number).toLong()
                } else 0L,
            )
        }
    }

    fun serialize(list: List<ServerConfig>, original: String?): String {
        val previous = original?.let(::JSONArray)
        val objects = mutableMapOf<String, JSONObject>()
        if (previous != null) for (i in 0 until previous.length()) {
            val value = previous.getJSONObject(i)
            objects[value.getString("id")] = value
        }
        return JSONArray().apply {
            list.forEach { server ->
                put((objects[server.id] ?: JSONObject()).apply {
                    put("id", server.id); put("name", server.name); put("baseUrl", server.baseUrl)
                    put("path", server.path); put("username", server.username)
                    put("encryptedPassword", server.encryptedPassword); put("authType", server.authType.name)
                    put("trustSelfSigned", server.trustSelfSigned); put("createdAt", server.createdAt)
                })
            }
        }.toString()
    }

    private fun JSONObject.string(key: String, default: String? = null): String {
        if (!has(key) && default != null) return default
        return (get(key) as? String) ?: error("服务器配置字段 $key 必须是字符串")
    }
}

/** Small syntax-only RFC 8259 reader: rejects trailing data, duplicate keys and lenient org.json forms. */
private class StrictJsonSyntax(private val input: String) {
    private var index = 0
    fun validate() { value(0); whitespace(); require(index == input.length) { "JSON 尾部包含额外数据" } }
    private fun whitespace() { while (index < input.length && input[index] in " \t\r\n") index++ }
    private fun value(depth: Int) {
        require(depth < 64) { "JSON 嵌套过深" }; whitespace()
        require(index < input.length) { "JSON 被截断" }
        when (input[index]) {
            '{' -> {
                index++; whitespace(); val keys = mutableSetOf<String>()
                if (take('}')) return
                do {
                    whitespace(); val start = index; string()
                    val key = JSONArray("[${input.substring(start, index)}]").getString(0)
                    require(keys.add(key)) { "JSON 字段重复" }; whitespace(); require(take(':'))
                    value(depth + 1); whitespace()
                    if (take('}')) return
                    require(take(','))
                } while (true)
            }
            '[' -> {
                index++; whitespace(); if (take(']')) return
                do { value(depth + 1); whitespace(); if (take(']')) return; require(take(',')) } while (true)
            }
            '"' -> string()
            't' -> literal("true")
            'f' -> literal("false")
            'n' -> literal("null")
            else -> {
                val match = NUMBER.find(input, index)
                require(match != null && match.range.first == index) { "非法 JSON 值" }
                index = match.range.last + 1
            }
        }
    }
    private fun string() {
        require(take('"')) { "JSON 字符串必须使用双引号" }
        while (index < input.length) {
            val c = input[index++]
            if (c == '"') return
            require(c >= ' ') { "JSON 字符串包含控制字符" }
            if (c == '\\') {
                require(index < input.length); val escaped = input[index++]
                if (escaped == 'u') {
                    repeat(4) { require(index < input.length && input[index++].digitToIntOrNull(16) != null) }
                } else require(escaped in "\"\\/bfnrt") { "非法 JSON 转义" }
            }
        }
        error("JSON 字符串被截断")
    }
    private fun take(c: Char): Boolean = if (index < input.length && input[index] == c) { index++; true } else false
    private fun literal(value: String) { require(input.startsWith(value, index)); index += value.length }
    companion object { private val NUMBER = Regex("-?(?:0|[1-9][0-9]*)(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?") }
}
