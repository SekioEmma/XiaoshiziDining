package com.upcpocket.app.foodreview

/**
 * 美食评价所属校区。
 */
enum class FoodCampus(
    val label: String,
    val shortLabel: String,
    val code: String,
) {
    TANGDAOWAN("唐岛湾校区", "唐岛湾", "tdw"),
    GUZHENKOU("古镇口校区", "古镇口", "gzk"),
}

/**
 * 餐厅元数据定义。
 */
data class FoodCanteen(
    val id: String,
    val campus: FoodCampus,
    val name: String,
    val shortCode: String,
    val floorCount: Int,
    val aliases: List<String>,
) {
    val floors: List<Int>
        get() = (1..floorCount).toList()

    val stallCount: Int
        get() = floorCount * FoodReviewCatalog.STALLS_PER_FLOOR
}

/**
 * 餐厅楼层内的单个窗口实体。
 */
data class FoodStall(
    val id: String,
    val campus: FoodCampus,
    val canteenId: String,
    val canteenName: String,
    val canteenShortCode: String,
    val floor: Int,
    val windowNumber: Int,
    val indexCode: String,
    val customName: String? = null,
) {
    val floorLabel: String
        get() = when (floor) {
            1 -> "一层"
            2 -> "二层"
            3 -> "三层"
            else -> "${floor}层"
        }

    val floorShortLabel: String
        get() = "${floor}F"

    val windowLabel: String
        get() = "${windowNumber}号窗口"

    val windowShortLabel: String
        get() = "${windowNumber}号"

    val displayTitle: String
        get() = customName?.takeIf { it.isNotBlank() } ?: windowLabel

    val breadcrumb: String
        get() = "${campus.shortLabel} · $canteenName · $floorLabel"
}

/**
 * 单条美食评价。
 */
data class FoodReview(
    val id: String,
    val stallId: String,
    val rating: Int,
    val content: String,
    val recommendedDish: String,
    val tags: List<String>,
    val authorUserId: String? = null,
    val authorNickname: String,
    val likeCount: Int,
    val isLiked: Boolean,
    val createdAtMillis: Long,
)

/**
 * 窗口聚合摘要（由评价列表实时派生）。
 */
data class FoodStallSummary(
    val stall: FoodStall,
    val reviewCount: Int,
    val averageRating: Double?,
    val topTags: List<String>,
    val latestReviewPreview: String?,
)

/**
 * 提交新美食评价的输入模型。
 */
data class NewFoodReviewInput(
    val stallId: String,
    val rating: Int,
    val content: String,
    val recommendedDish: String = "",
    val tags: List<String> = emptyList(),
)

/**
 * 窗口详情页评价排序方式。
 */
enum class FoodReviewSortOrder(val label: String) {
    LATEST("最新"),
    HIGHEST_RATING("高分优先"),
    MOST_LIKED("最受认可"),
}

/**
 * 美食评价预设标签。
 */
object FoodReviewPresetTags {
    val all: List<String> = listOf(
        "味道赞",
        "分量足",
        "性价比高",
        "出餐快",
        "微辣",
        "清淡",
        "偏咸",
        "排队久",
    )
}
