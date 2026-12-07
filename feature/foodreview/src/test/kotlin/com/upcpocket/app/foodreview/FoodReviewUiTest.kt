package com.upcpocket.app.foodreview

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.unit.dp
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.upcpocket.app.foodreview.ui.FoodReviewComposeScreen
import com.upcpocket.app.foodreview.ui.FoodReviewFeedContent
import com.upcpocket.app.foodreview.ui.FoodStallDetailScreen
import com.upcpocket.app.ui.theme.UpcPocketTheme
import com.upcpocket.app.xiaoshizi.auth.InMemoryXiaoshiziAuthRepository
import com.upcpocket.app.xiaoshizi.auth.XiaoshiziRegisterRequest
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31], qualifiers = "w400dp-h800dp", application = Application::class)
class FoodReviewUiTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `food review feed switches campuses canteens floors and filters by window index`() {
        val service = FoodReviewService()
        var query by mutableStateOf("")
        var openedStallId: String? = null

        rule.setContent {
            UpcPocketTheme {
                FoodReviewFeedContent(
                    store = service,
                    defaultCampus = FoodCampus.TANGDAOWAN,
                    searchQuery = query,
                    dockClearance = 0.dp,
                    topPadding = 4.dp,
                    onOpenStallDetail = { openedStallId = it },
                    onOpenCompose = {},
                    onClearSearch = { query = "" },
                )
            }
        }

        // 唐岛湾默认展示三座餐厅
        rule.onNodeWithText("荟萃苑餐厅").assertIsDisplayed()
        rule.onNodeWithText("玉兰苑餐厅").assertIsDisplayed()
        rule.onNodeWithText("唐岛湾餐厅").assertIsDisplayed()
        rule.onNodeWithTag("foodreview_floor_3").assertIsDisplayed()

        // 切换到唐岛湾餐厅，只有一层与二层，三层标签消失
        rule.onNodeWithTag("foodreview_canteen_tdw_tdw").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("foodreview_floor_2").assertIsDisplayed()
        assertEquals(0, rule.onAllNodesWithTag("foodreview_floor_3").fetchSemanticsNodes().size)

        // 切换到古镇口校区，展示灵山湾与珠山湾餐厅且有三层
        rule.onNodeWithTag("foodreview_campus_GUZHENKOU").performClick()
        rule.waitForIdle()
        rule.onNodeWithText("灵山湾餐厅").assertIsDisplayed()
        rule.onNodeWithText("珠山湾餐厅").assertIsDisplayed()
        rule.onNodeWithTag("foodreview_floor_3").assertIsDisplayed()

        // 点击二层和 8 号窗口索引，筛选出 gzk_lsw_f2_w08 并点击进入详情
        rule.onNodeWithTag("foodreview_floor_2").performClick()
        rule.onNodeWithTag("foodreview_window_8").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("foodreview_stall_gzk_lsw_f2_w08").performClick()
        rule.runOnIdle { assertEquals("gzk_lsw_f2_w08", openedStallId) }

        // 输入搜索索引词，展示索引命中结果
        query = "HCY-1-03"
        rule.waitForIdle()
        rule.onNodeWithText("索引命中 1 个窗口").assertIsDisplayed()
        rule.onNodeWithTag("foodreview_search_result_tdw_hcy_f1_w03").assertIsDisplayed()
    }

    @Test
    fun `compose review screen requires login and submits review shown on detail screen`() {
        val authRepo = InMemoryXiaoshiziAuthRepository()
        val service = FoodReviewService(authRepository = authRepo)
        service.selectStall("tdw_hcy_f1_w01")
        var showCompose by mutableStateOf(true)
        var openedAuth = false

        rule.setContent {
            UpcPocketTheme {
                if (showCompose) {
                    FoodReviewComposeScreen(
                        store = service,
                        onBack = { showCompose = false },
                        onOpenAuth = { openedAuth = true },
                    )
                } else {
                    FoodStallDetailScreen(
                        store = service,
                        onBack = {},
                        onOpenCompose = { showCompose = true },
                        onOpenAuth = { openedAuth = true },
                    )
                }
            }
        }

        // 未登录先提示去登录
        rule.onNodeWithTag("foodreview_compose_login_required").assertIsDisplayed()
        rule.onNodeWithText("去登录 / 注册").performClick()
        rule.runOnIdle { assertTrue(openedAuth) }

        // 登录后可填写并提交评价
        runBlocking {
            authRepo.register(XiaoshiziRegisterRequest("foodie_01", "pass1234", "干饭达人")).getOrThrow()
        }
        rule.waitForIdle()

        rule.onNodeWithTag("foodreview_star_4").performClick()
        rule.onNodeWithTag("foodreview_dish_input").performTextInput("番茄滑肉饭")
        rule.onNodeWithTag("foodreview_content_input").performTextInput("汤底浓郁，出餐很快")
        rule.onNodeWithTag("foodreview_submit_button").performClick()
        rule.waitForIdle()

        assertFalse(showCompose)
        rule.onNodeWithText("干饭达人").assertIsDisplayed()
        rule.onNodeWithText("汤底浓郁，出餐很快").assertIsDisplayed()
        rule.onNodeWithText("推荐：番茄滑肉饭").assertIsDisplayed()
        rule.onNodeWithText("4.0").assertIsDisplayed()
    }
}
