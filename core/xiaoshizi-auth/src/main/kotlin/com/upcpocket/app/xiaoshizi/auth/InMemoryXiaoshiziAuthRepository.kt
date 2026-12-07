package com.upcpocket.app.xiaoshizi.auth

import java.security.MessageDigest
import java.security.SecureRandom
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 小石子全局账号纯内存认证实现（PBKDF2WithHmacSHA256 加盐哈希）。
 *
 * 不建本地数据库，不依赖学校账号；待后端就绪后替换为远端认证实现。
 */
class InMemoryXiaoshiziAuthRepository(
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) : XiaoshiziAuthRepository {

    private data class UserRecord(
        val id: String,
        val username: String,
        val nickname: String,
        val salt: ByteArray,
        val passwordHash: ByteArray,
        val createdAtMillis: Long,
        val updatedAtMillis: Long,
    ) {
        fun toUser(): XiaoshiziUser = XiaoshiziUser(
            id = id,
            username = username,
            nickname = nickname,
            createdAtMillis = createdAtMillis,
        )
    }

    private val mutex = Mutex()
    private val secureRandom = SecureRandom()
    private val usersByUsername = mutableMapOf<String, UserRecord>()
    private val nicknameListeners = CopyOnWriteArrayList<suspend (String, String) -> Unit>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)

    private val _currentSession = MutableStateFlow<XiaoshiziAuthSession?>(null)
    override val currentSession: StateFlow<XiaoshiziAuthSession?> = _currentSession.asStateFlow()

    override val currentUser: StateFlow<XiaoshiziUser?> = _currentSession
        .map { it?.user }
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = null,
        )

    override fun addNicknameListener(listener: suspend (userId: String, nickname: String) -> Unit) {
        nicknameListeners += listener
    }

    override suspend fun register(request: XiaoshiziRegisterRequest): Result<XiaoshiziAuthSession> =
        mutex.withLock {
            runCatching {
                val username = normalizeUsername(request.username)
                validateUsername(username)
                validatePassword(request.password)
                val nickname = request.nickname.trim().ifBlank { username }
                validateNickname(nickname)

                require(username !in usersByUsername) { "该用户名已被注册" }

                val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
                val hash = pbkdf2(request.password.toCharArray(), salt)
                val now = nowMillis()
                val record = UserRecord(
                    id = UUID.randomUUID().toString(),
                    username = username,
                    nickname = nickname,
                    salt = salt,
                    passwordHash = hash,
                    createdAtMillis = now,
                    updatedAtMillis = now,
                )
                usersByUsername[username] = record

                val session = XiaoshiziAuthSession(user = record.toUser())
                _currentSession.value = session
                session
            }
        }

    override suspend fun login(request: XiaoshiziLoginRequest): Result<XiaoshiziAuthSession> =
        mutex.withLock {
            runCatching {
                val username = normalizeUsername(request.username)
                require(username.isNotBlank()) { "请输入用户名" }
                require(request.password.isNotBlank()) { "请输入密码" }

                val record = usersByUsername[username]
                    ?: throw IllegalArgumentException("用户名或密码错误")
                val actualHash = pbkdf2(request.password.toCharArray(), record.salt)
                require(MessageDigest.isEqual(record.passwordHash, actualHash)) { "用户名或密码错误" }

                val session = XiaoshiziAuthSession(user = record.toUser())
                _currentSession.value = session
                session
            }
        }

    override suspend fun updateNickname(newNickname: String): Result<XiaoshiziUser> =
        mutex.withLock {
            runCatching {
                val current = _currentSession.value?.user
                    ?: throw IllegalStateException("请先登录后再修改昵称")
                val trimmed = newNickname.trim()
                validateNickname(trimmed)

                val existing = usersByUsername[current.username]
                if (existing != null) {
                    usersByUsername[current.username] = existing.copy(
                        nickname = trimmed,
                        updatedAtMillis = nowMillis(),
                    )
                }
                for (listener in nicknameListeners) {
                    runCatching { listener(current.id, trimmed) }
                }
                val updatedUser = current.copy(nickname = trimmed)
                _currentSession.value = _currentSession.value?.copy(user = updatedUser)
                    ?: XiaoshiziAuthSession(user = updatedUser)
                updatedUser
            }
        }

    override suspend fun logout() {
        mutex.withLock {
            _currentSession.value = null
        }
    }

    private fun normalizeUsername(raw: String): String = raw.trim().lowercase()

    private fun validateUsername(username: String) {
        require(USERNAME_REGEX.matches(username)) {
            "用户名需为 3–24 位小写字母、数字或下划线"
        }
    }

    private fun validatePassword(password: String) {
        require(password.isNotBlank() && password.length in MIN_PASSWORD_LEN..MAX_PASSWORD_LEN) {
            "密码长度需为 $MIN_PASSWORD_LEN–$MAX_PASSWORD_LEN 位"
        }
    }

    private fun validateNickname(nickname: String) {
        require(nickname.isNotBlank() && nickname.length <= MAX_NICKNAME_LEN) {
            "昵称不能为空且不超过 $MAX_NICKNAME_LEN 个字符"
        }
    }

    private fun pbkdf2(password: CharArray, salt: ByteArray): ByteArray {
        val spec = PBEKeySpec(password, salt, PBKDF2_ITERATIONS, HASH_BITS)
        return try {
            SecretKeyFactory.getInstance(PBKDF2_ALGORITHM).generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
    }

    companion object {
        private const val SALT_BYTES = 16
        private const val PBKDF2_ITERATIONS = 65_536
        private const val HASH_BITS = 256
        private const val PBKDF2_ALGORITHM = "PBKDF2WithHmacSHA256"
        private const val MIN_PASSWORD_LEN = 6
        private const val MAX_PASSWORD_LEN = 64
        private const val MAX_NICKNAME_LEN = 20
        private val USERNAME_REGEX = Regex("^[a-z0-9_]{3,24}$")
    }
}
