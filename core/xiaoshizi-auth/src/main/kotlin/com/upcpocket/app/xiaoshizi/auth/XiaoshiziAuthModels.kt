package com.upcpocket.app.xiaoshizi.auth

/**
 * 小石子社区全局用户实体（独立于学校统一认证账号）。
 */
data class XiaoshiziUser(
    val id: String,
    val username: String,
    val nickname: String,
    val createdAtMillis: Long,
)

/**
 * 小石子当前登录会话。
 */
data class XiaoshiziAuthSession(
    val user: XiaoshiziUser,
    val token: String? = null,
)

data class XiaoshiziRegisterRequest(
    val username: String,
    val password: String,
    val nickname: String = "",
)

data class XiaoshiziLoginRequest(
    val username: String,
    val password: String,
)
