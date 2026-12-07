package com.upcpocket.app.xiaoshizi.auth

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.upcpocket.app.ui.theme.UpcPocketTheme
import com.upcpocket.app.xiaoshizi.auth.ui.XiaoshiziAuthScreen
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.annotation.Config

@RunWith(AndroidJUnit4::class)
@Config(sdk = [31], qualifiers = "w360dp-h800dp", application = Application::class)
class XiaoshiziAuthTest {

    @get:Rule
    val rule = createAndroidComposeRule<ComponentActivity>()

    @Test
    fun `repository handles register login duplicate validation nickname update and logout`() = runTest {
        val repo = InMemoryXiaoshiziAuthRepository(nowMillis = { 1_700_000_000_000L })
        var listenerCalls = 0
        var lastNickname = ""
        repo.addNicknameListener { _, nickname ->
            listenerCalls++
            lastNickname = nickname
        }

        val reg = repo.register(
            XiaoshiziRegisterRequest(
                username = "Alice_01",
                password = "secret123",
                nickname = "小石子测试",
            ),
        )
        assertTrue(reg.isSuccess)
        val user = reg.getOrThrow().user
        assertEquals("alice_01", user.username)
        assertEquals("小石子测试", user.nickname)
        assertEquals(user, repo.currentUser.value)

        // 重名注册拒绝
        val dup = repo.register(XiaoshiziRegisterRequest("alice_01", "another123"))
        assertTrue(dup.isFailure)

        // 改昵称触发回调
        val updated = repo.updateNickname("新昵称同学").getOrThrow()
        assertEquals("新昵称同学", updated.nickname)
        assertEquals(1, listenerCalls)
        assertEquals("新昵称同学", lastNickname)

        // 退出登录
        repo.logout()
        assertNull(repo.currentUser.value)

        // 错误密码失败，正确密码成功
        assertTrue(repo.login(XiaoshiziLoginRequest("alice_01", "wrongpass")).isFailure)
        val loginOk = repo.login(XiaoshiziLoginRequest("alice_01", "secret123"))
        assertTrue(loginOk.isSuccess)
        assertEquals(user.id, repo.currentUser.value?.id)
    }

    @Test
    fun `auth screen supports register update nickname logout and login`() {
        val repo = InMemoryXiaoshiziAuthRepository()

        rule.setContent {
            UpcPocketTheme {
                XiaoshiziAuthScreen(
                    authRepository = repo,
                    onBack = {},
                    closeOnAuthSuccess = false,
                )
            }
        }

        rule.onNodeWithTag("xiaoshizi_auth_tab_register").performClick()
        rule.waitForIdle()
        rule.onNodeWithTag("xiaoshizi_auth_username").performTextInput("new_user")
        rule.onNodeWithTag("xiaoshizi_auth_nickname").performTextInput("初始昵称")
        rule.onNodeWithTag("xiaoshizi_auth_password").performTextInput("pass1234")
        rule.onNodeWithTag("xiaoshizi_auth_confirm_password").performTextInput("pass1234")
        rule.onNodeWithTag("xiaoshizi_auth_submit").performClick()
        rule.waitForIdle()

        assertEquals("new_user", repo.currentUser.value?.username)
        rule.onNodeWithTag("xiaoshizi_profile_nickname").assertIsDisplayed()

        rule.onNodeWithTag("xiaoshizi_profile_nickname_input").performTextClearance()
        rule.onNodeWithTag("xiaoshizi_profile_nickname_input").performTextInput("新昵称")
        rule.onNodeWithTag("xiaoshizi_profile_save_nickname").performClick()
        rule.waitForIdle()
        assertEquals("新昵称", repo.currentUser.value?.nickname)

        rule.onNodeWithTag("xiaoshizi_auth_logout").performClick()
        rule.waitForIdle()
        assertNull(repo.currentUser.value)

        rule.onNodeWithTag("xiaoshizi_auth_tab_login").performClick()
        rule.onNodeWithTag("xiaoshizi_auth_username").performTextInput("new_user")
        rule.onNodeWithTag("xiaoshizi_auth_password").performTextInput("pass1234")
        rule.onNodeWithTag("xiaoshizi_auth_submit").performClick()
        rule.waitForIdle()
        assertEquals("new_user", repo.currentUser.value?.username)
    }
}
