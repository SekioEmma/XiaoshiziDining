package com.upcpocket.app.xiaoshizi.auth

import kotlinx.coroutines.flow.StateFlow

/**
 * 小石子社区全局账号认证仓库契约。
 *
 * 由失物招领与美食评价共用，与学校统一认证（`core:account`）完全隔离。
 * 当前由纯内存实现提供预览，后续可直接替换为远端 HTTP + Token 持久化实现。
 */
interface XiaoshiziAuthRepository {
    val currentSession: StateFlow<XiaoshiziAuthSession?>
    val currentUser: StateFlow<XiaoshiziUser?>

    suspend fun register(request: XiaoshiziRegisterRequest): Result<XiaoshiziAuthSession>
    suspend fun login(request: XiaoshiziLoginRequest): Result<XiaoshiziAuthSession>
    suspend fun updateNickname(newNickname: String): Result<XiaoshiziUser>
    suspend fun logout()

    /**
     * 注册昵称变更回调，供各业务模块同步历史发布/评价的作者昵称。
     */
    fun addNicknameListener(listener: suspend (userId: String, nickname: String) -> Unit)
}
