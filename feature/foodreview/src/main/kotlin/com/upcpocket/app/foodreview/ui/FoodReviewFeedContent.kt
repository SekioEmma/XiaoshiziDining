package com.upcpocket.app.foodreview.ui

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.RestaurantMenu
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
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
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.upcpocket.app.foodreview.FoodCampus
import com.upcpocket.app.foodreview.FoodCanteen
import com.upcpocket.app.foodreview.FoodReviewStore
import com.upcpocket.app.foodreview.FoodStallSummary
import com.upcpocket.app.ui.components.CampusFilterChip
import com.upcpocket.app.ui.components.CampusSegmentedTabs
import com.upcpocket.app.ui.components.EmptyStateCard
import com.upcpocket.app.ui.components.GlassCard
import com.upcpocket.app.ui.components.GlassNestedSurface
import com.upcpocket.app.ui.components.GlassSurface
import com.upcpocket.app.ui.components.LocalAdaptiveLayoutInfo
import com.upcpocket.app.ui.components.StatusPill
import com.upcpocket.app.ui.components.WindowWidthClass
import com.upcpocket.app.ui.components.adaptiveMaxWidth
import java.util.Locale
import kotlinx.coroutines.flow.flowOf

private val StarAmber = Color(0xFFE6A100)

/**
 * 小石子「美食评价」工作区：支持两校区、餐厅、楼层及 1–15 号窗口的多级浏览与索引检索。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FoodReviewFeedContent(
    store: FoodReviewStore,
    defaultCampus: FoodCampus,
    searchQuery: String,
    dockClearance: Dp,
    topPadding: Dp,
    onOpenStallDetail: (String) -> Unit,
    onOpenCompose: (String) -> Unit,
    modifier: Modifier = Modifier,
    onOpenAuth: () -> Unit = {},
    onClearSearch: (() -> Unit)? = null,
    isPreview: Boolean = true,
) {
    val currentUser by store.currentUser.collectAsStateWithLifecycle()

    var selectedCampusName by rememberSaveable(defaultCampus) { mutableStateOf(defaultCampus.name) }
    val selectedCampus = FoodCampus.entries.firstOrNull { it.name == selectedCampusName }
        ?: defaultCampus

    val campusCanteens = store.canteensFor(selectedCampus)
    var selectedCanteenId by rememberSaveable(selectedCampus) {
        mutableStateOf(campusCanteens.firstOrNull()?.id.orEmpty())
    }
    val selectedCanteen = remember(campusCanteens, selectedCanteenId) {
        campusCanteens.firstOrNull { it.id == selectedCanteenId } ?: campusCanteens.firstOrNull()
    }

    var selectedFloor by rememberSaveable(selectedCanteen?.id) { mutableIntStateOf(1) }
    val clampedFloor = selectedFloor.coerceIn(1, selectedCanteen?.floorCount ?: 1)

    var selectedWindowNumber by rememberSaveable(selectedCanteen?.id, clampedFloor) {
        mutableStateOf<Int?>(null)
    }

    var searchCampusScopeName by rememberSaveable { mutableStateOf<String?>(null) }
    val searchCampusScope = FoodCampus.entries.firstOrNull { it.name == searchCampusScopeName }

    val normalizedQuery = searchQuery.trim()
    val isSearchMode = normalizedQuery.isNotBlank()

    val floorSummaries by remember(store, selectedCanteen?.id, clampedFloor) {
        val canteenId = selectedCanteen?.id
        if (canteenId == null) flowOf(emptyList()) else store.observeStallSummaries(canteenId, clampedFloor)
    }.collectAsStateWithLifecycle(initialValue = emptyList())
    val browseSummaries = floorSummaries.filter {
        selectedWindowNumber == null || it.stall.windowNumber == selectedWindowNumber
    }
    val windowNumbers = floorSummaries.map { it.stall.windowNumber }.distinct().sorted()

    val searchResults by remember(normalizedQuery, searchCampusScope, store) {
        if (isSearchMode) store.searchStallSummaries(normalizedQuery, searchCampusScope)
        else flowOf(emptyList())
    }.collectAsStateWithLifecycle(initialValue = emptyList())

    val adaptive = LocalAdaptiveLayoutInfo.current
    val columns = when (adaptive.widthClass) {
        WindowWidthClass.COMPACT -> 2
        WindowWidthClass.MEDIUM -> 3
        WindowWidthClass.EXPANDED -> 4
    }

    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.TopCenter,
    ) {
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            modifier = Modifier
                .adaptiveMaxWidth(adaptive.dashboardMaxWidth)
                .fillMaxSize()
                .testTag("foodreview_grid"),
            contentPadding = PaddingValues(
                start = adaptive.horizontalPadding,
                end = adaptive.horizontalPadding,
                top = topPadding,
                bottom = 28.dp + dockClearance,
            ),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (isSearchMode) {
                item(
                    key = "foodreview_search_header",
                    span = { GridItemSpan(maxLineSpan) },
                    contentType = "search_header",
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            CampusFilterChip(
                                selected = searchCampusScope == null,
                                onClick = { searchCampusScopeName = null },
                                label = { Text("全部校区") },
                                modifier = Modifier.testTag("foodreview_search_scope_ALL"),
                            )
                            FoodCampus.entries.forEach { campus ->
                                CampusFilterChip(
                                    selected = searchCampusScope == campus,
                                    onClick = { searchCampusScopeName = campus.name },
                                    label = { Text(campus.label) },
                                    modifier = Modifier.testTag("foodreview_search_scope_${campus.name}"),
                                )
                            }
                        }
                        Text(
                            text = "索引命中 ${searchResults.size} 个窗口",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("foodreview_search_count"),
                        )
                    }
                }

                if (searchResults.isEmpty()) {
                    item(
                        key = "foodreview_search_empty",
                        span = { GridItemSpan(maxLineSpan) },
                        contentType = "search_empty",
                    ) {
                        EmptyStateCard(
                            title = "未找到匹配窗口",
                            subtitle = "试试输入「灵山湾 2层 8号」「荟萃苑 1F」「HCY-1-01」或菜品关键词",
                            icon = Icons.Outlined.Search,
                            actionLabel = if (onClearSearch != null) "清空搜索" else null,
                            onAction = onClearSearch,
                        )
                    }
                } else {
                    items(
                        items = searchResults,
                        key = { "search_${it.stall.id}" },
                        span = { GridItemSpan(maxLineSpan) },
                        contentType = { "search_result" },
                    ) { summary ->
                        FoodStallSearchResultCard(
                            summary = summary,
                            onClick = { onOpenStallDetail(summary.stall.id) },
                        )
                    }
                }
            } else {
                item(
                    key = "foodreview_campus_header",
                    span = { GridItemSpan(maxLineSpan) },
                    contentType = "campus_header",
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        CampusSegmentedTabs(
                            tabs = FoodCampus.entries.map { it.label },
                            selectedIndex = FoodCampus.entries.indexOf(selectedCampus),
                            onSelect = { idx ->
                                val nextCampus = FoodCampus.entries[idx]
                                selectedCampusName = nextCampus.name
                                val nextCanteen = store.canteensFor(nextCampus).firstOrNull()
                                selectedCanteenId = nextCanteen?.id.orEmpty()
                                selectedFloor = 1
                                selectedWindowNumber = null
                            },
                            tabStyle = true,
                            tabTestTags = FoodCampus.entries.map { "foodreview_campus_${it.name}" },
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (isPreview) {
                            Text(
                                text = "两校区 5 餐厅 · 210 窗口 · 后端接入前本机临时预览",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }

                if (selectedCanteen == null) {
                    item(key = "foodreview_no_canteens", span = { GridItemSpan(maxLineSpan) }) {
                        EmptyStateCard(title = "该校区暂无餐厅目录", icon = Icons.Outlined.RestaurantMenu)
                    }
                    return@LazyVerticalGrid
                }

                item(
                    key = "foodreview_canteens",
                    span = { GridItemSpan(maxLineSpan) },
                    contentType = "canteen_row",
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        campusCanteens.forEach { canteen ->
                            FoodCanteenCard(
                                canteen = canteen,
                                selected = canteen.id == selectedCanteen.id,
                                windowCount = canteen.floors.sumOf { store.stallsFor(canteen.id, it).size },
                                onClick = {
                                    selectedCanteenId = canteen.id
                                    selectedFloor = selectedFloor.coerceIn(1, canteen.floorCount)
                                    selectedWindowNumber = null
                                },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                item(
                    key = "foodreview_floor_window_index",
                    span = { GridItemSpan(maxLineSpan) },
                    contentType = "floor_window_index",
                ) {
                    FloorAndWindowIndexCard(
                        canteen = selectedCanteen,
                        selectedFloor = clampedFloor,
                        selectedWindowNumber = selectedWindowNumber,
                        windowNumbers = windowNumbers,
                        onSelectFloor = { floor ->
                            selectedFloor = floor
                            selectedWindowNumber = null
                        },
                        onSelectWindow = { window ->
                            selectedWindowNumber = if (selectedWindowNumber == window) null else window
                        },
                    )
                }

                items(
                    items = browseSummaries,
                    key = { it.stall.id },
                    contentType = { "stall_card" },
                ) { summary ->
                    FoodStallGridCard(
                        summary = summary,
                        onClick = { onOpenStallDetail(summary.stall.id) },
                        onQuickCompose = {
                            if (currentUser != null) onOpenCompose(summary.stall.id) else onOpenAuth()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun FoodCanteenCard(
    canteen: FoodCanteen,
    selected: Boolean,
    windowCount: Int,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val primary = MaterialTheme.colorScheme.primary
    val border = if (selected) {
        BorderStroke(1.25.dp, primary.copy(alpha = 0.72f))
    } else {
        BorderStroke(0.5.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f))
    }
    Box(modifier = modifier) {
        GlassNestedSurface {
            GlassSurface(
                onClick = onClick,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("foodreview_canteen_${canteen.id}"),
                shape = MaterialTheme.shapes.large,
                border = border,
                color = if (selected) {
                    primary.copy(alpha = 0.08f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerLow
                },
                optical = true,
            ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Outlined.RestaurantMenu,
                        contentDescription = null,
                        tint = if (selected) primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = canteen.name,
                        style = MaterialTheme.typography.labelLarge.copy(fontSize = 12.5.sp),
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                        color = if (selected) primary else MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Text(
                    text = "1–${canteen.floorCount}层 · ${windowCount}窗",
                    style = MaterialTheme.typography.labelSmall.copy(fontSize = 10.5.sp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        }
    }
}

@Composable
private fun FloorAndWindowIndexCard(
    canteen: FoodCanteen,
    selectedFloor: Int,
    selectedWindowNumber: Int?,
    windowNumbers: List<Int>,
    onSelectFloor: (Int) -> Unit,
    onSelectWindow: (Int?) -> Unit,
) {
    GlassCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    canteen.floors.forEach { floor ->
                        val floorLabel = when (floor) {
                            1 -> "一层"
                            2 -> "二层"
                            3 -> "三层"
                            else -> "${floor}层"
                        }
                        CampusFilterChip(
                            selected = selectedFloor == floor,
                            onClick = { onSelectFloor(floor) },
                            label = { Text(floorLabel, maxLines = 1, softWrap = false) },
                            modifier = Modifier.testTag("foodreview_floor_$floor"),
                        )
                    }
                }
                Text(
                    text = "${windowNumbers.size} 窗口",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                item(key = "window_all", contentType = "window_chip") {
                    WindowIndexPill(
                        label = "全部",
                        selected = selectedWindowNumber == null,
                        onClick = { onSelectWindow(null) },
                        modifier = Modifier.testTag("foodreview_window_ALL"),
                    )
                }
                items(
                    count = windowNumbers.size,
                    key = { idx -> "window_${windowNumbers[idx]}" },
                    contentType = { "window_chip" },
                ) { idx ->
                    val number = windowNumbers[idx]
                    WindowIndexPill(
                        label = "${number}号",
                        selected = selectedWindowNumber == number,
                        onClick = { onSelectWindow(number) },
                        modifier = Modifier.testTag("foodreview_window_$number"),
                    )
                }
            }
        }
    }
}

@Composable
private fun WindowIndexPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val bgColor = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 0.65f)
    }
    val textColor = if (selected) {
        MaterialTheme.colorScheme.onPrimary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        shape = CircleShape,
        color = bgColor,
        modifier = modifier
            .clip(CircleShape)
            .clickable(onClick = onClick),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.5.sp),
            fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
            color = textColor,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
        )
    }
}

@Composable
private fun FoodStallGridCard(
    summary: FoodStallSummary,
    onClick: () -> Unit,
    onQuickCompose: () -> Unit,
) {
    val stall = summary.stall
    val primary = MaterialTheme.colorScheme.primary
    GlassNestedSurface {
        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("foodreview_stall_${stall.id}"),
            onClick = onClick,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 11.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Surface(
                        shape = CircleShape,
                        color = primary.copy(alpha = 0.12f),
                    ) {
                        Text(
                            text = stall.windowShortLabel,
                            style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                            fontWeight = FontWeight.SemiBold,
                            color = primary,
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                        )
                    }
                    Text(
                        text = stall.indexCode,
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontSize = 10.sp,
                            fontFamily = FontFamily.Monospace,
                        ),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }

                Text(
                    text = stall.displayTitle,
                    style = MaterialTheme.typography.titleSmall.copy(fontSize = 14.5.sp),
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = Icons.Filled.Star,
                        contentDescription = null,
                        tint = if (summary.averageRating != null) StarAmber else MaterialTheme.colorScheme.outline,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = summary.averageRating?.let {
                            String.format(Locale.US, "%.1f", it)
                        } ?: "暂无评分",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    Text(
                        text = "· ${summary.reviewCount}条",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                val firstTag = summary.topTags.firstOrNull()
                if (firstTag != null) {
                    StatusPill(
                        text = firstTag,
                        containerColor = MaterialTheme.colorScheme.secondaryContainer,
                        contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                } else {
                    Text(
                        text = "查看详情 · 写评价",
                        style = MaterialTheme.typography.labelSmall.copy(fontSize = 11.sp),
                        color = primary,
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .clickable(onClick = onQuickCompose)
                            .padding(vertical = 2.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun FoodStallSearchResultCard(
    summary: FoodStallSummary,
    onClick: () -> Unit,
) {
    val stall = summary.stall
    GlassNestedSurface {
        GlassCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("foodreview_search_result_${stall.id}"),
            onClick = onClick,
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = stall.breadcrumb,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = stall.displayTitle,
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        StatusPill(
                            text = stall.indexCode,
                            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (!summary.latestReviewPreview.isNullOrBlank()) {
                        Text(
                            text = summary.latestReviewPreview,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(
                    horizontalAlignment = Alignment.End,
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Star,
                            contentDescription = null,
                            tint = if (summary.averageRating != null) StarAmber else MaterialTheme.colorScheme.outline,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = summary.averageRating?.let {
                                String.format(Locale.US, "%.1f", it)
                            } ?: "--",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        text = "${summary.reviewCount} 条评价",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}
