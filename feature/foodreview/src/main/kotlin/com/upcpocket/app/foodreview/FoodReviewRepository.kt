package com.upcpocket.app.foodreview

import com.upcpocket.app.xiaoshizi.auth.XiaoshiziUser
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 美食评价数据仓库契约，与失物招领 `LostFoundRepository` 保持对称设计。
 *
 * 当前由纯内存实现提供预览；后续可替换为远端 HTTP + 本机缓存实现。
 */
interface FoodReviewRepository {
    val reviewsByStall: StateFlow<Map<String, List<FoodReview>>>

    fun observeReviews(stallId: String): Flow<List<FoodReview>>
    suspend fun submitReview(author: XiaoshiziUser, input: NewFoodReviewInput): Result<FoodReview>
    suspend fun toggleLike(reviewId: String)
    suspend fun deleteReview(reviewId: String, requesterUserId: String): Result<Unit>
    suspend fun updateAuthorNickname(userId: String, nickname: String)
}

/**
 * 美食评价纯内存仓库实现（不建本地数据库、认证由全局 `core:xiaoshizi-auth` 统一管理）。
 */
class InMemoryFoodReviewRepository(
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
) : FoodReviewRepository {

    private val mutex = Mutex()
    private val _reviewsByStall = MutableStateFlow<Map<String, List<FoodReview>>>(emptyMap())
    override val reviewsByStall: StateFlow<Map<String, List<FoodReview>>> = _reviewsByStall.asStateFlow()

    override fun observeReviews(stallId: String): Flow<List<FoodReview>> =
        reviewsByStall.map { map -> map[stallId].orEmpty() }

    override suspend fun submitReview(
        author: XiaoshiziUser,
        input: NewFoodReviewInput,
    ): Result<FoodReview> =
        mutex.withLock {
            runCatching {
                val stall = FoodReviewCatalog.stallById(input.stallId)
                    ?: throw IllegalArgumentException("未找到对应的窗口")
                require(input.rating in 1..5) { "评分需在 1 到 5 星之间" }
                val content = input.content.trim()
                require(content.isNotBlank()) { "请填写评价内容" }
                require(content.length <= MAX_CONTENT_LEN) { "评价内容不能超过 $MAX_CONTENT_LEN 字" }

                val dish = input.recommendedDish.trim().take(MAX_DISH_LEN)
                val tags = input.tags
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                    .take(MAX_TAGS)

                val review = FoodReview(
                    id = UUID.randomUUID().toString(),
                    stallId = stall.id,
                    rating = input.rating,
                    content = content,
                    recommendedDish = dish,
                    tags = tags,
                    authorUserId = author.id,
                    authorNickname = author.nickname,
                    likeCount = 0,
                    isLiked = false,
                    createdAtMillis = nowMillis(),
                )

                _reviewsByStall.update { current ->
                    val updatedList = listOf(review) + current[stall.id].orEmpty()
                    current + (stall.id to updatedList)
                }
                review
            }
        }

    override suspend fun toggleLike(reviewId: String) {
        mutex.withLock {
            _reviewsByStall.update { current ->
                var changed = false
                val next = current.mapValues { (_, list) ->
                    list.map { review ->
                        if (review.id == reviewId) {
                            changed = true
                            val nextLiked = !review.isLiked
                            val nextCount = if (nextLiked) review.likeCount + 1 else (review.likeCount - 1).coerceAtLeast(0)
                            review.copy(isLiked = nextLiked, likeCount = nextCount)
                        } else {
                            review
                        }
                    }
                }
                if (changed) next else current
            }
        }
    }

    override suspend fun deleteReview(reviewId: String, requesterUserId: String): Result<Unit> =
        mutex.withLock {
            runCatching {
                val target = _reviewsByStall.value.values.flatten().firstOrNull { it.id == reviewId }
                    ?: throw IllegalStateException("评价不存在或已删除")
                check(target.authorUserId == null || target.authorUserId == requesterUserId) {
                    "仅评价发布者可删除"
                }
                _reviewsByStall.update { current ->
                    val next = mutableMapOf<String, List<FoodReview>>()
                    for ((stallId, list) in current) {
                        val filtered = list.filterNot { it.id == reviewId }
                        if (filtered.isNotEmpty()) {
                            next[stallId] = filtered
                        }
                    }
                    next
                }
            }
        }

    override suspend fun updateAuthorNickname(userId: String, nickname: String) {
        mutex.withLock {
            _reviewsByStall.update { current ->
                var changed = false
                val next = current.mapValues { (_, list) ->
                    list.map { review ->
                        if (review.authorUserId == userId) {
                            changed = true
                            review.copy(authorNickname = nickname)
                        } else {
                            review
                        }
                    }
                }
                if (changed) next else current
            }
        }
    }

    companion object {
        const val MAX_CONTENT_LEN = 500
        const val MAX_DISH_LEN = 30
        const val MAX_TAGS = 4
    }
}
