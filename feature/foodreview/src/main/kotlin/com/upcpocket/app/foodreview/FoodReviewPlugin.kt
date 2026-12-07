package com.upcpocket.app.foodreview

import com.upcpocket.app.foodreview.ui.FoodReviewComposeScreen
import com.upcpocket.app.foodreview.ui.FoodStallDetailScreen
import com.upcpocket.app.plugin.api.Plugin
import com.upcpocket.app.plugin.api.PluginCapability
import com.upcpocket.app.plugin.api.PluginDescriptor
import com.upcpocket.app.plugin.api.PluginId
import com.upcpocket.app.plugin.api.capabilityKey
import com.upcpocket.app.plugin.ui.PluginPage
import com.upcpocket.app.plugin.ui.PluginRouteId
import com.upcpocket.app.plugin.ui.PluginUiContributor
import com.upcpocket.app.plugin.ui.PluginUiRegistry
import com.upcpocket.app.xiaoshizi.auth.InMemoryXiaoshiziAuthRepository
import com.upcpocket.app.xiaoshizi.auth.XIAOSHIZI_AUTH_ROUTE
import com.upcpocket.app.xiaoshizi.auth.XiaoshiziAuthRepository

/** 美食评价插件公开能力的稳定键。 */
object FoodReviewCapabilities {
    val store = capabilityKey<FoodReviewStore>("foodreview.store")
}

val FOOD_REVIEW_PLUGIN_ID: PluginId = PluginId.parse("foodreview")
val FOOD_REVIEW_DETAIL_ROUTE: PluginRouteId = PluginRouteId.parse("foodreview.detail")
val FOOD_REVIEW_COMPOSE_ROUTE: PluginRouteId = PluginRouteId.parse("foodreview.compose")

/**
 * 小石子美食评价插件：提供两校区餐厅/楼层/窗口索引目录与纯内存评价预览。
 *
 * 登录注册由全局 `core:xiaoshizi-auth` 承接；后端就绪后通过替换 [FoodReviewRepository] 接入。
 */
class FoodReviewPlugin(
    authRepository: XiaoshiziAuthRepository = InMemoryXiaoshiziAuthRepository(),
    private val defaultCampus: suspend () -> FoodCampus = { FoodCampus.TANGDAOWAN },
    repository: FoodReviewRepository = InMemoryFoodReviewRepository(),
) : Plugin, PluginUiContributor {

    override val descriptor: PluginDescriptor = DESCRIPTOR

    val service: FoodReviewService = FoodReviewService(
        authRepository = authRepository,
        repository = repository,
    )

    override fun capabilities(): List<PluginCapability> = listOf(
        PluginCapability(FoodReviewCapabilities.store, service),
    )

    override val pluginId: PluginId get() = descriptor.id

    override fun contribute(registry: PluginUiRegistry) {
        registry.addPage(
            PluginPage(FOOD_REVIEW_DETAIL_ROUTE, FOOD_REVIEW_PLUGIN_ID) { host ->
                FoodStallDetailScreen(
                    store = service,
                    onBack = host::back,
                    onOpenCompose = { stallId ->
                        service.selectStall(stallId)
                        host.open(FOOD_REVIEW_COMPOSE_ROUTE)
                    },
                    onOpenAuth = { host.open(XIAOSHIZI_AUTH_ROUTE) },
                )
            },
        )
        registry.addPage(
            PluginPage(FOOD_REVIEW_COMPOSE_ROUTE, FOOD_REVIEW_PLUGIN_ID) { host ->
                FoodReviewComposeScreen(
                    store = service,
                    onBack = host::back,
                    onOpenAuth = { host.open(XIAOSHIZI_AUTH_ROUTE) },
                )
            },
        )
    }

    companion object {
        val DESCRIPTOR: PluginDescriptor = PluginDescriptor(
            id = FOOD_REVIEW_PLUGIN_ID,
            version = "1.0.0",
            capabilities = setOf(FoodReviewCapabilities.store.id),
        )
    }
}
