package com.upcpocket.app.xiaoshizi.auth

import com.upcpocket.app.plugin.api.Plugin
import com.upcpocket.app.plugin.api.PluginCapability
import com.upcpocket.app.plugin.api.PluginDescriptor
import com.upcpocket.app.plugin.api.PluginId
import com.upcpocket.app.plugin.api.capabilityKey
import com.upcpocket.app.plugin.ui.PluginPage
import com.upcpocket.app.plugin.ui.PluginRouteId
import com.upcpocket.app.plugin.ui.PluginUiContributor
import com.upcpocket.app.plugin.ui.PluginUiRegistry
import com.upcpocket.app.xiaoshizi.auth.ui.XiaoshiziAuthScreen

/** 小石子全局认证公开能力的稳定键。 */
object XiaoshiziAuthCapabilities {
    val repository = capabilityKey<XiaoshiziAuthRepository>("xiaoshizi.auth.repository")
}

val XIAOSHIZI_AUTH_PLUGIN_ID: PluginId = PluginId.parse("xiaoshizi.auth")
val XIAOSHIZI_AUTH_ROUTE: PluginRouteId = PluginRouteId.parse("xiaoshizi.auth")

/**
 * 小石子社区全局认证插件：提供统一登录/注册/昵称管理页及认证仓库能力。
 */
class XiaoshiziAuthPlugin(
    val authRepository: XiaoshiziAuthRepository = InMemoryXiaoshiziAuthRepository(),
) : Plugin, PluginUiContributor {

    override val descriptor: PluginDescriptor = DESCRIPTOR

    override fun capabilities(): List<PluginCapability> = listOf(
        PluginCapability(XiaoshiziAuthCapabilities.repository, authRepository),
    )

    override val pluginId: PluginId get() = descriptor.id

    override fun contribute(registry: PluginUiRegistry) {
        registry.addPage(
            PluginPage(XIAOSHIZI_AUTH_ROUTE, XIAOSHIZI_AUTH_PLUGIN_ID) { host ->
                XiaoshiziAuthScreen(
                    authRepository = authRepository,
                    onBack = host::back,
                )
            },
        )
    }

    companion object {
        val DESCRIPTOR: PluginDescriptor = PluginDescriptor(
            id = XIAOSHIZI_AUTH_PLUGIN_ID,
            version = "1.0.0",
            capabilities = setOf(XiaoshiziAuthCapabilities.repository.id),
        )
    }
}
