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
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.RateReview
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.material.icons.outlined.ThumbUp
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
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.upcpocket.app.designsystem.usesLodyGlass
import com.upcpocket.app.foodreview.FoodReview
import com.upcpocket.app.foodreview.FoodReviewSortOrder
import com.upcpocket.app.foodreview.FoodReviewStore
import com.upcpocket.app.foodreview.FoodStall
import com.upcpocket.app.foodreview.FoodStallSummary
import com.upcpocket.app.ui.components.CampusAlertDialog
import com.upcpocket.app.ui.components.CampusButton
import com.upcpocket.app.ui.components.CampusFilterChip
import com.upcpocket.app.ui.components.CampusIconButton
import com.upcpocket.app.ui.components.CampusOutlinedButton
import com.upcpocket.app.ui.components.CampusTextButton
import com.upcpocket.app.ui.components.CampusTopAppBar
import com.upcpocket.app.ui.components.EmptyStateCard
import com.upcpocket.app.ui.components.GlassCard
import com.upcpocket.app.ui.components.GlassSnackbarHost
import com.upcpocket.app.ui.components.LocalAdaptiveLayoutInfo
import com.upcpocket.app.ui.components.RelativeTime
import com.upcpocket.app.ui.components.StatusPill
import com.upcpocket.app.ui.components.adaptiveMaxWidth
import com.upcpocket.app.ui.components.lody.LocalLodyBackdrop
import com.upcpocket.app.ui.components.lody.LodyGlassScaffold
import com.upcpocket.app.ui.components.lody.rememberLodyBackdrop
import com.upcpocket.app.ui.components.rememberGlassSnackbarBackdrop
import com.upcpocket.app.ui.theme.LocalUiStyle
import com.upcpocket.app.ui.theme.appScaffoldContainerColor
import java.util.Locale
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch

private val DetailStarAmber = Color(0xFFE6A100)

/**
 * 窗口详情与评价列表页：展示窗口索引位置、评分统计、相邻窗口切换及评价卡片。
 */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun FoodStallDetailScreen(
    store: FoodReviewStore,
    onBack: () -> Unit,
    onOpenCompose: (String) -> Unit,
    onOpenAuth: () -> Unit = {},
    stallIdOverride: String? = null,
    reviewsLoaded: Boolean = true,
    reviewError: String? = null,
    onRetryReviews: (() -> Unit)? = null,
) {
    val selectedId by store.selectedStallId.collectAsStateWithLifecycle()
    val currentUser by store.currentUser.collectAsStateWithLifecycle()
    val targetId = stallIdOverride ?: selectedId
    val stall = remember(targetId, store) {
        targetId?.let { store.stallById(it) }
    }
    val reviews by remember(targetId, store) {
        if (targetId == null) flowOf(emptyList()) else store.observeReviews(targetId)
    }.collectAsStateWithLifecycle(initialValue = emptyList())

    val observedSummary by remember(targetId, store) {
        if (targetId == null) flowOf(null) else store.observeStallSummary(targetId)
    }.collectAsStateWithLifecycle(initialValue = null)
    val summary = observedSummary?.takeIf { it.stall.id == targetId }

    var sortOrderName by rememberSaveable { mutableStateOf(FoodReviewSortOrder.LATEST.name) }
    val sortOrder = FoodReviewSortOrder.entries.firstOrNull { it.name == sortOrderName }
        ?: FoodReviewSortOrder.LATEST

    val sortedReviews = remember(reviews, sortOrder, targetId) {
        val stallReviews = reviews.filter { it.stallId == targetId }
        when (sortOrder) {
            FoodReviewSortOrder.LATEST -> stallReviews.sortedByDescending { it.createdAtMillis }
            FoodReviewSortOrder.HIGHEST_RATING -> stallReviews.sortedWith(
                compareByDescending<FoodReview> { it.rating }.thenByDescending { it.createdAtMillis },
            )
            FoodReviewSortOrder.MOST_LIKED -> stallReviews.sortedWith(
                compareByDescending<FoodReview> { it.likeCount }.thenByDescending { it.createdAtMillis },
            )
        }
    }

    val scope = rememberCoroutineScope()
    val snackbarHostState = remember { SnackbarHostState() }
    val snackbarBackdrop = rememberGlassSnackbarBackdrop()
    var pendingDeleteReview by remember { mutableStateOf<FoodReview?>(null) }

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
                        Text(
                            text = stall?.let { "${it.canteenName} · ${it.floorLabel}" } ?: "窗口详情",
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    actions = {
                        if (stall != null) {
                            CampusButton(
                                onClick = {
                                    if (currentUser != null) onOpenCompose(stall.id) else onOpenAuth()
                                },
                                shape = CircleShape,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier
                                    .padding(end = 8.dp)
                                    .testTag("foodreview_topbar_write_button"),
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Edit,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("写评价", style = MaterialTheme.typography.labelLarge)
                            }
                        }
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
                if (stall == null || summary == null) {
                    Box(
                        modifier = Modifier
                            .adaptiveMaxWidth(adaptive.dashboardMaxWidth)
                            .padding(padding)
                            .padding(horizontal = adaptive.horizontalPadding, vertical = 20.dp),
                    ) {
                        EmptyStateCard(
                            title = "未找到对应窗口",
                            subtitle = "返回小石子美食评价重新选择校区、餐厅或窗口",
                            actionLabel = "返回",
                            onAction = onBack,
                        )
                    }
                } else {
                    val prevStall = remember(stall.id, store) { store.adjacentStall(stall.id, -1) }
                    val nextStall = remember(stall.id, store) { store.adjacentStall(stall.id, 1) }

                    LazyColumn(
                        modifier = Modifier
                            .adaptiveMaxWidth(adaptive.dashboardMaxWidth)
                            .fillMaxSize(),
                        contentPadding = PaddingValues(
                            start = adaptive.horizontalPadding,
                            end = adaptive.horizontalPadding,
                            top = padding.calculateTopPadding() + 8.dp,
                            bottom = 28.dp,
                        ),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        item(key = "stall_header", contentType = "stall_header") {
                            StallHeaderCard(
                                stall = stall,
                                prevStall = prevStall,
                                nextStall = nextStall,
                                onSelectStall = { store.selectStall(it.id) },
                            )
                        }

                        item(key = "stall_summary", contentType = "stall_summary") {
                            StallRatingSummaryCard(
                                summary = summary,
                                reviews = sortedReviews.takeIf { reviewsLoaded && it.size == summary.reviewCount },
                            )
                        }

                        item(key = "reviews_toolbar", contentType = "reviews_toolbar") {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                    modifier = Modifier.weight(1f),
                                ) {
                                    FoodReviewSortOrder.entries.forEach { order ->
                                        CampusFilterChip(
                                            selected = sortOrder == order,
                                            onClick = { sortOrderName = order.name },
                                            label = { Text(order.label) },
                                            modifier = Modifier.testTag("foodreview_sort_${order.name}"),
                                        )
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                CampusButton(
                                    onClick = {
                                        if (currentUser != null) onOpenCompose(stall.id) else onOpenAuth()
                                    },
                                    shape = CircleShape,
                                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                    modifier = Modifier.testTag("foodreview_write_button"),
                                ) {
                                    Text("写评价")
                                }
                            }
                        }

                        if (reviewError != null || !reviewsLoaded) {
                            item(key = "reviews_status", contentType = "reviews_status") {
                                EmptyStateCard(
                                    title = if (reviewError != null) "评价暂时无法更新" else "正在加载评价",
                                    subtitle = reviewError,
                                    actionLabel = if (reviewError != null && onRetryReviews != null) "重试" else null,
                                    onAction = onRetryReviews.takeIf { reviewError != null },
                                )
                            }
                        }
                        if (sortedReviews.isEmpty() && reviewsLoaded && reviewError == null) {
                            item(key = "reviews_empty", contentType = "reviews_empty") {
                                EmptyStateCard(
                                    title = "该窗口暂无评价",
                                    subtitle = "欢迎分享真实就餐体验，帮助同学们避坑或种草",
                                    icon = Icons.Outlined.RateReview,
                                    actionLabel = "写第一条评价",
                                    onAction = {
                                        if (currentUser != null) onOpenCompose(stall.id) else onOpenAuth()
                                    },
                                )
                            }
                        } else {
                            items(
                                items = sortedReviews,
                                key = { it.id },
                                contentType = { "review_item" },
                            ) { review ->
                                val canManage = remember(review, currentUser) {
                                    store.canManageReview(review)
                                }
                                FoodReviewItemCard(
                                    review = review,
                                    canManage = canManage,
                                    onToggleLike = { scope.launch { store.toggleLike(review.id) } },
                                    onRequestDelete = { pendingDeleteReview = review },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    pendingDeleteReview?.let { target ->
        CampusAlertDialog(
            onDismissRequest = { pendingDeleteReview = null },
            title = { Text("删除评价") },
            text = { Text("确定删除这条对当前窗口的评价吗？") },
            confirmButton = {
                CampusTextButton(
                    onClick = {
                        pendingDeleteReview = null
                        scope.launch {
                            store.deleteReview(target.id)
                                .onFailure { err ->
                                    snackbarHostState.showSnackbar(err.message ?: "删除失败")
                                }
                        }
                    },
                ) {
                    Text("删除", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                CampusTextButton(onClick = { pendingDeleteReview = null }) {
                    Text("取消")
                }
            },
        )
    }
}

@Composable
private fun StallHeaderCard(
    stall: FoodStall,
    prevStall: FoodStall?,
    nextStall: FoodStall?,
    onSelectStall: (FoodStall) -> Unit,
) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                text = "${stall.campus.label} · ${stall.canteenName} · ${stall.floorLabel}",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stall.displayTitle,
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.testTag("foodreview_detail_title"),
                )
                StatusPill(
                    text = stall.indexCode,
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                CampusOutlinedButton(
                    onClick = { prevStall?.let(onSelectStall) },
                    enabled = prevStall != null,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("foodreview_prev_stall"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowLeft,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                    Text(prevStall?.windowShortLabel ?: "已是首窗", maxLines = 1)
                }
                CampusOutlinedButton(
                    onClick = { nextStall?.let(onSelectStall) },
                    enabled = nextStall != null,
                    shape = CircleShape,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("foodreview_next_stall"),
                ) {
                    Text(nextStall?.windowShortLabel ?: "已是末窗", maxLines = 1)
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.KeyboardArrowRight,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StallRatingSummaryCard(
    summary: FoodStallSummary,
    reviews: List<FoodReview>?,
) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = summary.averageRating?.let {
                            String.format(Locale.US, "%.1f", it)
                        } ?: "--",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.testTag("foodreview_detail_avg_rating"),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(1.dp)) {
                        val filled = summary.averageRating?.let { kotlin.math.round(it).toInt() } ?: 0
                        for (star in 1..5) {
                            Icon(
                                imageVector = if (star <= filled) Icons.Filled.Star else Icons.Outlined.StarOutline,
                                contentDescription = null,
                                tint = if (star <= filled) DetailStarAmber else MaterialTheme.colorScheme.outline,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                    Text(
                        text = "${summary.reviewCount} 条评价",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (reviews != null) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        val total = reviews.size.coerceAtLeast(1)
                        for (star in 5 downTo 1) {
                            val count = reviews.count { it.rating == star }
                            val ratio = count.toFloat() / total.toFloat()
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text(
                                    text = "${star}★",
                                    style = MaterialTheme.typography.labelSmall.copy(fontFamily = FontFamily.Monospace),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .height(6.dp)
                                        .clip(CircleShape)
                                        .background(MaterialTheme.colorScheme.surfaceContainerHighest),
                                ) {
                                    if (count > 0) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxHeight()
                                                .fillMaxWidth(ratio.coerceIn(0.05f, 1f))
                                                .clip(CircleShape)
                                                .background(DetailStarAmber),
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }

            if (summary.topTags.isNotEmpty()) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    summary.topTags.forEach { tag ->
                        StatusPill(
                            text = tag,
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun FoodReviewItemCard(
    review: FoodReview,
    canManage: Boolean,
    onToggleLike: () -> Unit,
    onRequestDelete: () -> Unit,
) {
    GlassCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("foodreview_review_${review.id}"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    ReviewerInitialAvatar(nickname = review.authorNickname)
                    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                        Text(
                            text = review.authorNickname,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = RelativeTime.ago(review.createdAtMillis),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    for (star in 1..5) {
                        Icon(
                            imageVector = if (star <= review.rating) Icons.Filled.Star else Icons.Outlined.StarOutline,
                            contentDescription = null,
                            tint = if (star <= review.rating) DetailStarAmber else MaterialTheme.colorScheme.outline,
                            modifier = Modifier.size(14.dp),
                        )
                    }
                }
            }

            if (review.recommendedDish.isNotBlank() || review.tags.isNotEmpty()) {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (review.recommendedDish.isNotBlank()) {
                        StatusPill(
                            text = "推荐：${review.recommendedDish}",
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                    review.tags.forEach { tag ->
                        StatusPill(
                            text = tag,
                            containerColor = MaterialTheme.colorScheme.secondaryContainer,
                            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                        )
                    }
                }
            }

            Text(
                text = review.content,
                style = MaterialTheme.typography.bodyMedium.copy(lineHeight = 20.sp),
                color = MaterialTheme.colorScheme.onSurface,
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    shape = CircleShape,
                    color = if (review.isLiked) {
                        MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.6f)
                    },
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(onClick = onToggleLike)
                        .testTag("foodreview_like_${review.id}"),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Icon(
                            imageVector = if (review.isLiked) Icons.Filled.ThumbUp else Icons.Outlined.ThumbUp,
                            contentDescription = if (review.isLiked) "取消赞" else "有用",
                            tint = if (review.isLiked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = if (review.likeCount > 0) "有用 ${review.likeCount}" else "有用",
                            style = MaterialTheme.typography.labelSmall,
                            color = if (review.isLiked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }

                if (canManage) {
                    CampusIconButton(
                        onClick = onRequestDelete,
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("foodreview_delete_${review.id}"),
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.DeleteOutline,
                            contentDescription = "删除评价",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReviewerInitialAvatar(nickname: String) {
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
            .size(30.dp)
            .clip(CircleShape)
            .background(bgColor),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = initial,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.SemiBold,
            color = Color.White,
        )
    }
}
