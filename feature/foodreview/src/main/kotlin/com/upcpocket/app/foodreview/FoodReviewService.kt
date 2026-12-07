package com.upcpocket.app.foodreview

import com.upcpocket.app.xiaoshizi.auth.InMemoryXiaoshiziAuthRepository
import com.upcpocket.app.xiaoshizi.auth.XiaoshiziAuthRepository
import com.upcpocket.app.xiaoshizi.auth.XiaoshiziUser
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map

/**
 * 小石子美食评价公开能力接口。
 *
 * 认证状态由全局 [XiaoshiziAuthRepository] 提供；发表与删除评价均需登录后操作。
 */
interface FoodReviewStore {
    val selectedStallId: StateFlow<String?>
    val reviewsByStall: StateFlow<Map<String, List<FoodReview>>>
    val currentUser: StateFlow<XiaoshiziUser?>

    fun selectStall(stallId: String?)
    fun canteensFor(campus: FoodCampus): List<FoodCanteen>
    fun stallsFor(canteenId: String, floor: Int): List<FoodStall>
    fun stallById(stallId: String): FoodStall?
    fun adjacentStall(stallId: String, delta: Int): FoodStall?

    fun observeStallSummary(stallId: String): Flow<FoodStallSummary?>
    fun observeStallSummaries(canteenId: String, floor: Int): Flow<List<FoodStallSummary>>
    fun searchStallSummaries(query: String, campusFilter: FoodCampus? = null): Flow<List<FoodStallSummary>>
    fun observeReviews(stallId: String): Flow<List<FoodReview>>

    suspend fun submitReview(input: NewFoodReviewInput): Result<FoodReview>
    suspend fun toggleLike(reviewId: String)
    suspend fun deleteReview(reviewId: String): Result<Unit>
    fun canManageReview(review: FoodReview): Boolean
}

class FoodReviewService(
    private val authRepository: XiaoshiziAuthRepository = InMemoryXiaoshiziAuthRepository(),
    private val repository: FoodReviewRepository = InMemoryFoodReviewRepository(),
) : FoodReviewStore {

    init {
        authRepository.addNicknameListener { userId, nickname ->
            repository.updateAuthorNickname(userId, nickname)
        }
    }

    private val _selectedStallId = MutableStateFlow<String?>(null)
    override val selectedStallId: StateFlow<String?> = _selectedStallId.asStateFlow()

    override val reviewsByStall: StateFlow<Map<String, List<FoodReview>>>
        get() = repository.reviewsByStall

    override val currentUser: StateFlow<XiaoshiziUser?>
        get() = authRepository.currentUser

    override fun selectStall(stallId: String?) {
        _selectedStallId.value = stallId
    }

    override fun canteensFor(campus: FoodCampus): List<FoodCanteen> =
        FoodReviewCatalog.canteensFor(campus)

    override fun stallsFor(canteenId: String, floor: Int): List<FoodStall> =
        FoodReviewCatalog.stallsFor(canteenId, floor)

    override fun stallById(stallId: String): FoodStall? =
        FoodReviewCatalog.stallById(stallId)

    override fun adjacentStall(stallId: String, delta: Int): FoodStall? =
        FoodReviewCatalog.adjacentStall(stallId, delta)

    override fun observeStallSummary(stallId: String): Flow<FoodStallSummary?> =
        reviewsByStall.map { map ->
            val stall = FoodReviewCatalog.stallById(stallId) ?: return@map null
            summarize(stall, map[stallId].orEmpty())
        }

    override fun observeStallSummaries(canteenId: String, floor: Int): Flow<List<FoodStallSummary>> =
        reviewsByStall.map { map ->
            FoodReviewCatalog.stallsFor(canteenId, floor).map { stall ->
                summarize(stall, map[stall.id].orEmpty())
            }
        }

    override fun searchStallSummaries(
        query: String,
        campusFilter: FoodCampus?,
    ): Flow<List<FoodStallSummary>> =
        reviewsByStall.map { map ->
            FoodReviewCatalog.searchStalls(
                query = query,
                campusFilter = campusFilter,
                reviewsByStall = map,
            ).map { stall ->
                summarize(stall, map[stall.id].orEmpty())
            }
        }

    override fun observeReviews(stallId: String): Flow<List<FoodReview>> =
        repository.observeReviews(stallId)

    override suspend fun submitReview(input: NewFoodReviewInput): Result<FoodReview> {
        val user = currentUser.value
            ?: return Result.failure(IllegalStateException("请先登录后再发表评价"))
        return repository.submitReview(user, input)
    }

    override suspend fun toggleLike(reviewId: String) {
        repository.toggleLike(reviewId)
    }

    override suspend fun deleteReview(reviewId: String): Result<Unit> {
        val user = currentUser.value
            ?: return Result.failure(IllegalStateException("请先登录"))
        return repository.deleteReview(reviewId, user.id)
    }

    override fun canManageReview(review: FoodReview): Boolean {
        val user = currentUser.value ?: return false
        return review.authorUserId == null || review.authorUserId == user.id
    }

    companion object {
        fun summarize(stall: FoodStall, reviews: List<FoodReview>): FoodStallSummary {
            if (reviews.isEmpty()) {
                return FoodStallSummary(
                    stall = stall,
                    reviewCount = 0,
                    averageRating = null,
                    topTags = emptyList(),
                    latestReviewPreview = null,
                )
            }
            val avg = reviews.map { it.rating }.average()
            val topTags = reviews
                .flatMap { it.tags }
                .groupingBy { it }
                .eachCount()
                .entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .take(3)
                .map { it.key }
            val latest = reviews.maxByOrNull { it.createdAtMillis }?.content
            return FoodStallSummary(
                stall = stall,
                reviewCount = reviews.size,
                averageRating = avg,
                topTags = topTags,
                latestReviewPreview = latest,
            )
        }
    }
}
