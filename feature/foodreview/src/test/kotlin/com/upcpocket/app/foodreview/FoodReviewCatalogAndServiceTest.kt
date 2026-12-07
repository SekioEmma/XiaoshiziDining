package com.upcpocket.app.foodreview

import com.upcpocket.app.xiaoshizi.auth.InMemoryXiaoshiziAuthRepository
import com.upcpocket.app.xiaoshizi.auth.XiaoshiziLoginRequest
import com.upcpocket.app.xiaoshizi.auth.XiaoshiziRegisterRequest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FoodReviewCatalogAndServiceTest {

    @Test
    fun `catalog contains exact two campuses five canteens fourteen floors and 210 stalls`() {
        val tdwCanteens = FoodReviewCatalog.canteensFor(FoodCampus.TANGDAOWAN)
        val gzkCanteens = FoodReviewCatalog.canteensFor(FoodCampus.GUZHENKOU)

        assertEquals(listOf("荟萃苑餐厅", "玉兰苑餐厅", "唐岛湾餐厅"), tdwCanteens.map { it.name })
        assertEquals(listOf(3, 3, 2), tdwCanteens.map { it.floorCount })
        assertEquals(listOf("灵山湾餐厅", "珠山湾餐厅"), gzkCanteens.map { it.name })
        assertEquals(listOf(3, 3), gzkCanteens.map { it.floorCount })

        assertEquals(210, FoodReviewCatalog.allStalls.size)
        assertEquals(210, FoodReviewCatalog.allStalls.map { it.id }.toSet().size)
        assertEquals(210, FoodReviewCatalog.allStalls.map { it.indexCode }.toSet().size)

        // 唐岛湾餐厅只有一层与二层，每层 15 个窗口；不存在三层
        assertEquals(15, FoodReviewCatalog.stallsFor("tdw_tdw", 1).size)
        assertEquals(15, FoodReviewCatalog.stallsFor("tdw_tdw", 2).size)
        assertTrue(FoodReviewCatalog.stallsFor("tdw_tdw", 3).isEmpty())

        // 灵山湾餐厅三层各有 15 个窗口
        (1..3).forEach { floor ->
            val stalls = FoodReviewCatalog.stallsFor("gzk_lsw", floor)
            assertEquals(15, stalls.size)
            assertEquals((1..15).toList(), stalls.map { it.windowNumber })
        }
    }

    @Test
    fun `search index resolves index code natural chinese phrases and campus filters`() {
        val byCode = FoodReviewCatalog.searchStalls("hcy-2-08")
        assertEquals("tdw_hcy_f2_w08", byCode.first().id)

        val byCompactCode = FoodReviewCatalog.searchStalls("lsw3-15")
        assertEquals("gzk_lsw_f3_w15", byCompactCode.first().id)

        val byChinesePhrase = FoodReviewCatalog.searchStalls("灵山湾2层8号")
        assertEquals(listOf("gzk_lsw_f2_w08"), byChinesePhrase.map { it.id })

        val bySpacedQuery = FoodReviewCatalog.searchStalls("荟萃苑 1F")
        assertEquals(15, bySpacedQuery.size)
        assertTrue(bySpacedQuery.all { it.canteenId == "tdw_hcy" && it.floor == 1 })

        val scopedByCampus = FoodReviewCatalog.searchStalls("2层 5号", campusFilter = FoodCampus.GUZHENKOU)
        assertEquals(2, scopedByCampus.size)
        assertTrue(scopedByCampus.all { it.campus == FoodCampus.GUZHENKOU && it.floor == 2 && it.windowNumber == 5 })
    }

    @Test
    fun `service requires login enforces author ownership syncs nicknames and aggregates reviews`() = runTest {
        var clock = 1_700_000_000_000L
        val authRepo = InMemoryXiaoshiziAuthRepository(nowMillis = { clock++ })
        val service = FoodReviewService(
            authRepository = authRepo,
            repository = InMemoryFoodReviewRepository(nowMillis = { clock++ }),
        )

        // 未登录禁止评价
        val guestSubmit = service.submitReview(
            NewFoodReviewInput(
                stallId = "tdw_hcy_f1_w01",
                rating = 5,
                content = "未登录测试",
            ),
        )
        assertTrue(guestSubmit.isFailure)

        // 用户 A 登录并发表评价
        val userA = authRepo.register(
            XiaoshiziRegisterRequest("food_user_a", "pass1234", "干饭人A"),
        ).getOrThrow().user

        val invalidResult = service.submitReview(
            NewFoodReviewInput(
                stallId = "tdw_hcy_f1_w01",
                rating = 5,
                content = "   ",
            ),
        )
        assertTrue(invalidResult.isFailure)

        val first = service.submitReview(
            NewFoodReviewInput(
                stallId = "tdw_hcy_f1_w01",
                rating = 5,
                content = "黑椒牛柳饭很香",
                recommendedDish = "黑椒牛柳饭",
                tags = listOf("味道赞", "分量足", "味道赞"),
            ),
        ).getOrThrow()

        assertEquals(userA.id, first.authorUserId)
        assertEquals("干饭人A", first.authorNickname)
        assertEquals(listOf("味道赞", "分量足"), first.tags)
        assertTrue(service.canManageReview(first))

        // 改昵称同步历史评价
        authRepo.updateNickname("干饭王A").getOrThrow()
        assertEquals(
            "干饭王A",
            service.observeReviews("tdw_hcy_f1_w01").first().first().authorNickname,
        )

        // 用户 B 发表第二条评价，不可删除用户 A 的评价
        authRepo.register(
            XiaoshiziRegisterRequest("food_user_b", "pass1234", "石大学子B"),
        ).getOrThrow()
        assertFalse(service.canManageReview(first))
        assertTrue(service.deleteReview(first.id).isFailure)

        val second = service.submitReview(
            NewFoodReviewInput(
                stallId = "tdw_hcy_f1_w01",
                rating = 3,
                content = "饭点稍微有点排队",
                tags = listOf("排队久", "味道赞"),
            ),
        ).getOrThrow()

        val summary = service.observeStallSummary("tdw_hcy_f1_w01").first()
        assertNotNull(summary)
        assertEquals(2, summary!!.reviewCount)
        assertEquals(4.0, summary.averageRating!!, 0.001)
        assertEquals("味道赞", summary.topTags.first())

        // 通过菜品关键词索引命中对应窗口
        val dishHits = service.searchStallSummaries("黑椒牛柳").first()
        assertEquals(listOf("tdw_hcy_f1_w01"), dishHits.map { it.stall.id })

        // 游客态允许点赞，不可删除
        authRepo.logout()
        assertTrue(service.deleteReview(second.id).isFailure)
        service.toggleLike(first.id)
        val afterLike = service.observeReviews("tdw_hcy_f1_w01").first().first { it.id == first.id }
        assertTrue(afterLike.isLiked)
        assertEquals(1, afterLike.likeCount)

        // 切回用户 B 删除自己的评价
        authRepo.login(XiaoshiziLoginRequest("food_user_b", "pass1234")).getOrThrow()
        service.deleteReview(second.id).getOrThrow()
        val afterDelete = service.observeStallSummary("tdw_hcy_f1_w01").first()!!
        assertEquals(1, afterDelete.reviewCount)
        assertEquals(5.0, afterDelete.averageRating!!, 0.001)

        assertNull(service.adjacentStall("tdw_hcy_f1_w01", -1))
        assertEquals("tdw_hcy_f1_w02", service.adjacentStall("tdw_hcy_f1_w01", 1)?.id)
    }
}
