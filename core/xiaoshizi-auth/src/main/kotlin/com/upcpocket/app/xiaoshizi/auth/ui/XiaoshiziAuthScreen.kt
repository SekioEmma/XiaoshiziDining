package com.upcpocket.app.xiaoshizi.auth.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.outlined.Logout
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Visibility
import androidx.compose.material.icons.outlined.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.upcpocket.app.designsystem.usesLodyGlass
import com.upcpocket.app.ui.components.CampusButton
import com.upcpocket.app.ui.components.CampusIconButton
import com.upcpocket.app.ui.components.CampusOutlinedButton
import com.upcpocket.app.ui.components.CampusSegmentedTabs
import com.upcpocket.app.ui.components.CampusTopAppBar
import com.upcpocket.app.ui.components.GlassCard
import com.upcpocket.app.ui.components.GlassOutlinedTextField
import com.upcpocket.app.ui.components.GlassSnackbarHost
import com.upcpocket.app.ui.components.LocalAdaptiveLayoutInfo
import com.upcpocket.app.ui.components.adaptiveMaxWidth
import com.upcpocket.app.ui.components.lody.LocalLodyBackdrop
import com.upcpocket.app.ui.components.lody.LodyGlassScaffold
import com.upcpocket.app.ui.components.lody.rememberLodyBackdrop
import com.upcpocket.app.ui.components.rememberGlassSnackbarBackdrop
import com.upcpocket.app.ui.theme.LocalUiStyle
import com.upcpocket.app.ui.theme.appScaffoldContainerColor
import com.upcpocket.app.xiaoshizi.auth.XiaoshiziAuthRepository
import com.upcpocket.app.xiaoshizi.auth.XiaoshiziLoginRequest
import com.upcpocket.app.xiaoshizi.auth.XiaoshiziRegisterRequest
import com.upcpocket.app.xiaoshizi.auth.XiaoshiziUser
import kotlinx.coroutines.launch

private enum class AuthTab(val label: String) {
    LOGIN("登录"),
    REGISTER("注册"),
}

/**
 * 小石子社区全局账号页：支持登录、注册、修改昵称与退出登录。
 *
 * 一次登录即可在「失物招领」与「美食评价」两个子模块中使用。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun XiaoshiziAuthScreen(
    authRepository: XiaoshiziAuthRepository,
    onBack: () -> Unit,
    closeOnAuthSuccess: Boolean = true,
    guestAction: (@Composable () -> Unit)? = null,
    guestIntro: String = "登录后可在「失物招领」发布图文、在「美食评价」发表窗口评价，与学校统一认证账号相互独立。",
) {
    val currentUser by authRepository.currentUser.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val snackbarBackdrop = rememberGlassSnackbarBackdrop()

    val lodyGlass = LocalUiStyle.current.usesLodyGlass
    val backdrop = rememberLodyBackdrop(
        pageColor = MaterialTheme.colorScheme.surface,
        active = lodyGlass,
    )

    CompositionLocalProvider(LocalLodyBackdrop provides backdrop) {
        LodyGlassScaffold(
            containerColor = appScaffoldContainerColor(),
            contentWindowInsets = WindowInsets.safeDrawing.only(
                WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
            ),
            externalBackdrop = backdrop,
            snackbarHost = {
                GlassSnackbarHost(
                    hostState = snackbarHostState,
                    backdrop = snackbarBackdrop,
                    modifier = Modifier.navigationBarsPadding(),
                )
            },
            topBar = {
                CampusTopAppBar(
                    navigationIcon = {
                        CampusIconButton(onClick = onBack) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "返回",
                            )
                        }
                    },
                    title = {
                        Text(if (currentUser == null) "小石子账号" else "小石子个人账号")
                    },
                )
            },
        ) { padding ->
            val adaptive = LocalAdaptiveLayoutInfo.current
            val contentModifier = Modifier
                .fillMaxSize()
                .then(
                    if (snackbarBackdrop != null) {
                        snackbarBackdrop.recordContent(MaterialTheme.colorScheme.surface)
                    } else {
                        Modifier
                    },
                )
            Box(
                modifier = contentModifier,
                contentAlignment = Alignment.TopCenter,
            ) {
                Column(
                    modifier = Modifier
                        .adaptiveMaxWidth(adaptive.dashboardMaxWidth)
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(padding)
                        .navigationBarsPadding()
                        .imePadding()
                        .padding(horizontal = adaptive.horizontalPadding, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    val user = currentUser
                    if (user == null) {
                        AuthGuestForm(
                            intro = guestIntro,
                            onLogin = { username, password ->
                                authRepository.login(XiaoshiziLoginRequest(username, password)).map { it.user }
                            },
                            onRegister = { username, password, nickname ->
                                authRepository.register(XiaoshiziRegisterRequest(username, password, nickname))
                                    .map { it.user }
                            },
                            onSuccess = {
                                if (closeOnAuthSuccess) {
                                    onBack()
                                }
                            },
                        )
                        guestAction?.invoke()
                    } else {
                        AuthSignedInProfile(
                            user = user,
                            onSaveNickname = { newNickname ->
                                val result = authRepository.updateNickname(newNickname)
                                result.onSuccess {
                                    scope.launch { snackbarHostState.showSnackbar("昵称已更新") }
                                }
                                result
                            },
                            onLogout = {
                                scope.launch {
                                    authRepository.logout()
                                    snackbarHostState.showSnackbar("已退出登录")
                                }
                            },
                        )
                    }
                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}

@Composable
private fun AuthGuestForm(
    intro: String,
    onLogin: suspend (username: String, password: String) -> Result<XiaoshiziUser>,
    onRegister: suspend (username: String, password: String, nickname: String) -> Result<XiaoshiziUser>,
    onSuccess: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var selectedTabName by rememberSaveable { mutableStateOf(AuthTab.LOGIN.name) }
    val selectedTab = AuthTab.entries.firstOrNull { it.name == selectedTabName } ?: AuthTab.LOGIN

    var username by rememberSaveable { mutableStateOf("") }
    var nickname by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var confirmPassword by remember { mutableStateOf("") }
    var passwordVisible by rememberSaveable { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isSubmitting by remember { mutableStateOf(false) }

    fun submit() {
        if (isSubmitting) return
        val trimmedUser = username.trim()
        if (trimmedUser.isBlank()) {
            errorMessage = "请输入用户名"
            return
        }
        if (password.isBlank()) {
            errorMessage = "请输入密码"
            return
        }
        if (selectedTab == AuthTab.REGISTER && password != confirmPassword) {
            errorMessage = "两次输入的密码不一致"
            return
        }
        errorMessage = null
        isSubmitting = true
        scope.launch {
            val result = if (selectedTab == AuthTab.LOGIN) {
                onLogin(trimmedUser, password)
            } else {
                onRegister(trimmedUser, password, nickname)
            }
            isSubmitting = false
            result.onSuccess {
                onSuccess()
            }.onFailure { err ->
                errorMessage = err.message ?: "操作失败，请重试"
            }
        }
    }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = "小石子社区账号",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text = intro,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            CampusSegmentedTabs(
                tabs = AuthTab.entries.map { it.label },
                selectedIndex = AuthTab.entries.indexOf(selectedTab),
                onSelect = { index ->
                    selectedTabName = AuthTab.entries[index].name
                    errorMessage = null
                },
                tabStyle = true,
                tabTestTags = listOf("xiaoshizi_auth_tab_login", "xiaoshizi_auth_tab_register"),
                modifier = Modifier.fillMaxWidth(),
            )

            if (!errorMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("xiaoshizi_auth_error"),
                ) {
                    Text(
                        text = errorMessage!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }

            GlassOutlinedTextField(
                value = username,
                onValueChange = { if (it.length <= 24) username = it },
                label = { Text("用户名（3–24 位字母、数字或下划线）") },
                leadingIcon = {
                    Icon(imageVector = Icons.Outlined.Person, contentDescription = null)
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("xiaoshizi_auth_username"),
            )

            if (selectedTab == AuthTab.REGISTER) {
                GlassOutlinedTextField(
                    value = nickname,
                    onValueChange = { if (it.length <= 20) nickname = it },
                    label = { Text("昵称（选填，默认使用用户名）") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("xiaoshizi_auth_nickname"),
                )
            }

            GlassOutlinedTextField(
                value = password,
                onValueChange = { if (it.length <= 64) password = it },
                label = { Text("密码（6–64 位）") },
                leadingIcon = {
                    Icon(imageVector = Icons.Outlined.Lock, contentDescription = null)
                },
                trailingIcon = {
                    CampusIconButton(onClick = { passwordVisible = !passwordVisible }) {
                        Icon(
                            imageVector = if (passwordVisible) {
                                Icons.Outlined.VisibilityOff
                            } else {
                                Icons.Outlined.Visibility
                            },
                            contentDescription = if (passwordVisible) "隐藏密码" else "显示密码",
                        )
                    }
                },
                visualTransformation = if (passwordVisible) {
                    VisualTransformation.None
                } else {
                    PasswordVisualTransformation()
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("xiaoshizi_auth_password"),
            )

            if (selectedTab == AuthTab.REGISTER) {
                GlassOutlinedTextField(
                    value = confirmPassword,
                    onValueChange = { if (it.length <= 64) confirmPassword = it },
                    label = { Text("确认密码") },
                    leadingIcon = {
                        Icon(imageVector = Icons.Outlined.Lock, contentDescription = null)
                    },
                    visualTransformation = if (passwordVisible) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("xiaoshizi_auth_confirm_password"),
                )
            }

            CampusButton(
                onClick = ::submit,
                enabled = !isSubmitting,
                shape = CircleShape,
                contentPadding = PaddingValues(vertical = 12.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("xiaoshizi_auth_submit"),
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary,
                    )
                } else {
                    Text(if (selectedTab == AuthTab.LOGIN) "登录" else "注册并登录")
                }
            }
        }
    }
}

@Composable
private fun AuthSignedInProfile(
    user: XiaoshiziUser,
    onSaveNickname: suspend (String) -> Result<XiaoshiziUser>,
    onLogout: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var nicknameInput by rememberSaveable(user.id, user.nickname) { mutableStateOf(user.nickname) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isSaving by remember { mutableStateOf(false) }

    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                XiaoshiziUserAvatar(nickname = user.nickname, size = 44.dp)
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = user.nickname,
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.testTag("xiaoshizi_profile_nickname"),
                    )
                    Text(
                        text = "@${user.username}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))

            if (!errorMessage.isNullOrBlank()) {
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = errorMessage!!,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                    )
                }
            }

            GlassOutlinedTextField(
                value = nicknameInput,
                onValueChange = { if (it.length <= 20) nicknameInput = it },
                label = { Text("修改昵称（1–20 个字符）") },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("xiaoshizi_profile_nickname_input"),
            )

            CampusButton(
                onClick = {
                    if (isSaving) return@CampusButton
                    errorMessage = null
                    isSaving = true
                    scope.launch {
                        val result = onSaveNickname(nicknameInput)
                        isSaving = false
                        result.onFailure { err ->
                            errorMessage = err.message ?: "修改失败"
                        }
                    }
                },
                enabled = !isSaving && nicknameInput.trim() != user.nickname && nicknameInput.isNotBlank(),
                shape = CircleShape,
                contentPadding = PaddingValues(vertical = 10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("xiaoshizi_profile_save_nickname"),
            ) {
                Text("保存昵称")
            }
        }
    }

    CampusOutlinedButton(
        onClick = onLogout,
        shape = CircleShape,
        contentPadding = PaddingValues(vertical = 12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .testTag("xiaoshizi_auth_logout"),
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Outlined.Logout,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
        )
        Spacer(Modifier.size(6.dp))
        Text("退出登录")
    }
}

@Composable
internal fun XiaoshiziUserAvatar(
    nickname: String,
    size: Dp,
    modifier: Modifier = Modifier,
) {
    val initial = nickname.trim().firstOrNull()?.uppercaseChar()?.toString() ?: "石"
    val palette = listOf(
        Color(0xFF1E6B7B),
        Color(0xFF3E6B48),
        Color(0xFF7B4B94),
        Color(0xFF9C5221),
        Color(0xFF2F5D8C),
    )
    val bgColor = palette[nickname.hashCode().mod(palette.size)]
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(bgColor),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initial,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = (size.value * 0.52f).sp,
                fontWeight = FontWeight.SemiBold,
            ),
            color = Color.White,
        )
    }
}
