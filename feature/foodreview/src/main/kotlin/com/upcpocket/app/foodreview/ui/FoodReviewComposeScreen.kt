package com.upcpocket.app.foodreview.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.upcpocket.app.designsystem.usesLodyGlass
import com.upcpocket.app.foodreview.FoodReviewPresetTags
import com.upcpocket.app.foodreview.FoodReviewStore
import com.upcpocket.app.foodreview.InMemoryFoodReviewRepository
import com.upcpocket.app.foodreview.NewFoodReviewInput
import com.upcpocket.app.ui.components.CampusButton
import com.upcpocket.app.ui.components.CampusFilterChip
import com.upcpocket.app.ui.components.CampusIconButton
import com.upcpocket.app.ui.components.CampusTopAppBar
import com.upcpocket.app.ui.components.EmptyStateCard
import com.upcpocket.app.ui.components.GlassCard
import com.upcpocket.app.ui.components.GlassOutlinedTextField
import com.upcpocket.app.ui.components.LocalAdaptiveLayoutInfo
import com.upcpocket.app.ui.components.StatusPill
import com.upcpocket.app.ui.components.adaptiveMaxWidth
import com.upcpocket.app.ui.components.lody.LocalLodyBackdrop
import com.upcpocket.app.ui.components.lody.LodyGlassScaffold
import com.upcpocket.app.ui.components.lody.rememberLodyBackdrop
import com.upcpocket.app.ui.theme.LocalUiStyle
import com.upcpocket.app.ui.theme.appScaffoldContainerColor
import kotlinx.coroutines.launch

private val ComposeStarAmber = Color(0xFFE6A100)

/**
 * 美食评价撰写页：选择星级、标签、推荐菜品并提交评价。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FoodReviewComposeScreen(
    store: FoodReviewStore,
    onBack: () -> Unit,
    onOpenAuth: () -> Unit = {},
    stallIdOverride: String? = null,
    isPreview: Boolean = true,
) {
    val selectedId by store.selectedStallId.collectAsStateWithLifecycle()
    val currentUser by store.currentUser.collectAsStateWithLifecycle()
    val targetId = stallIdOverride ?: selectedId
    val stall = remember(targetId, store) {
        targetId?.let { store.stallById(it) }
    }

    var rating by rememberSaveable { mutableIntStateOf(5) }
    var recommendedDish by rememberSaveable { mutableStateOf("") }
    var content by rememberSaveable { mutableStateOf("") }
    var selectedTags by rememberSaveable { mutableStateOf(emptySet<String>()) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var isSubmitting by remember { mutableStateOf(false) }

    val scope = rememberCoroutineScope()

    fun submit() {
        if (isSubmitting) return
        if (currentUser == null) {
            errorMessage = "请先登录后再发表评价"
            return
        }
        val target = stall
        if (target == null) {
            errorMessage = "未找到对应的窗口"
            return
        }
        if (content.isBlank()) {
            errorMessage = "请填写评价内容"
            return
        }
        errorMessage = null
        isSubmitting = true
        scope.launch {
            val result = store.submitReview(
                NewFoodReviewInput(
                    stallId = target.id,
                    rating = rating,
                    content = content,
                    recommendedDish = recommendedDish,
                    tags = selectedTags.toList(),
                ),
            )
            isSubmitting = false
            result.onSuccess {
                onBack()
            }.onFailure { err ->
                errorMessage = err.message ?: "提交失败，请重试"
            }
        }
    }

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
            topBar = {
                CampusTopAppBar(
                    navigationIcon = {
                        CampusIconButton(onClick = onBack, enabled = !isSubmitting) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                                contentDescription = "返回",
                            )
                        }
                    },
                    title = { Text("写美食评价") },
                    actions = {
                        CampusButton(
                            onClick = ::submit,
                            enabled = !isSubmitting && stall != null && currentUser != null,
                            shape = CircleShape,
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                            modifier = Modifier
                                .padding(end = 8.dp)
                                .testTag("foodreview_submit_button"),
                        ) {
                            if (isSubmitting) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            } else {
                                Text("提交")
                            }
                        }
                    },
                )
            },
        ) { padding ->
            val adaptive = LocalAdaptiveLayoutInfo.current
            Box(
                modifier = Modifier.fillMaxSize(),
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
                        .padding(horizontal = adaptive.horizontalPadding, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    if (currentUser == null) {
                        EmptyStateCard(
                            title = "登录后即可发表美食评价",
                            subtitle = if (isPreview) {
                                "登录或注册小石子账号后，即可在美食评价与失物招领发表内容"
                            } else {
                                "登录或注册小石子账号后，即可评价窗口"
                            },
                            icon = Icons.Outlined.PersonOutline,
                            actionLabel = "去登录 / 注册",
                            onAction = onOpenAuth,
                            modifier = Modifier.testTag("foodreview_compose_login_required"),
                        )
                        return@Column
                    }

                    if (stall == null) {
                        EmptyStateCard(
                            title = "未选择餐厅窗口",
                            subtitle = "请先在美食评价列表选择一个窗口后再写评价",
                            actionLabel = "返回",
                            onAction = onBack,
                        )
                        return@Column
                    }

                    currentUser?.let { activeUser ->
                        GlassCard(modifier = Modifier.fillMaxWidth()) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 14.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                ComposeReviewerAvatar(nickname = activeUser.nickname)
                                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(
                                        text = activeUser.nickname,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Text(
                                        text = "@${activeUser.username}",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    }

                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                        ) {
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = stall.breadcrumb,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = stall.displayTitle,
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                            StatusPill(
                                text = stall.indexCode,
                                containerColor = MaterialTheme.colorScheme.primaryContainer,
                                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                    }

                    if (!errorMessage.isNullOrBlank()) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.errorContainer,
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("foodreview_compose_error"),
                        ) {
                            Text(
                                text = errorMessage!!,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            )
                        }
                    }

                    GlassCard(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "总体评分",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = ratingLabel(rating),
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = ComposeStarAmber,
                                )
                            }
                            Row(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                for (star in 1..5) {
                                    Box(
                                        modifier = Modifier
                                            .size(40.dp)
                                            .clip(CircleShape)
                                            .clickable { rating = star }
                                            .testTag("foodreview_star_$star"),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Icon(
                                            imageVector = if (star <= rating) Icons.Filled.Star else Icons.Outlined.StarOutline,
                                            contentDescription = "${star}星",
                                            tint = if (star <= rating) ComposeStarAmber else MaterialTheme.colorScheme.outline,
                                            modifier = Modifier.size(28.dp),
                                        )
                                    }
                                }
                            }
                        }
                    }

                    GlassOutlinedTextField(
                        value = recommendedDish,
                        onValueChange = {
                            if (it.length <= InMemoryFoodReviewRepository.MAX_DISH_LEN) {
                                recommendedDish = it
                            }
                        },
                        label = { Text("推荐菜品（选填，如：铁板黑椒牛柳饭）") },
                        singleLine = true,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("foodreview_dish_input"),
                    )

                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "快捷标签（选填，最多选 ${InMemoryFoodReviewRepository.MAX_TAGS} 个）",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            FoodReviewPresetTags.all.forEach { tag ->
                                val selected = tag in selectedTags
                                CampusFilterChip(
                                    selected = selected,
                                    onClick = {
                                        selectedTags = if (selected) {
                                            selectedTags - tag
                                        } else if (selectedTags.size < InMemoryFoodReviewRepository.MAX_TAGS) {
                                            selectedTags + tag
                                        } else {
                                            selectedTags
                                        }
                                    },
                                    label = { Text(tag) },
                                    modifier = Modifier.testTag("foodreview_tag_$tag"),
                                )
                            }
                        }
                    }

                    GlassOutlinedTextField(
                        value = content,
                        onValueChange = {
                            if (it.length <= InMemoryFoodReviewRepository.MAX_CONTENT_LEN) {
                                content = it
                            }
                        },
                        label = { Text("评价内容（必填，口味、分量、排队体验等）") },
                        minLines = 3,
                        maxLines = 6,
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("foodreview_content_input"),
                    )

                    if (isPreview) {
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = "当前为本机临时预览，未接入远端数据库；后端完成后将自动持久化评价数据。",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            )
                        }
                    }

                    Spacer(Modifier.height(16.dp))
                }
            }
        }
    }
}

private fun ratingLabel(rating: Int): String = when (rating) {
    1 -> "1★ 踩雷"
    2 -> "2★ 较差"
    3 -> "3★ 一般"
    4 -> "4★ 推荐"
    else -> "5★ 强烈推荐"
}

@Composable
private fun ComposeReviewerAvatar(nickname: String) {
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
        modifier = Modifier
            .size(32.dp)
            .clip(CircleShape)
            .background(bgColor),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initial,
            style = MaterialTheme.typography.labelSmall.copy(
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            ),
            color = Color.White,
        )
    }
}
