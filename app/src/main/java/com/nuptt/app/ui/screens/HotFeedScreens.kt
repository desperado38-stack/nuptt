package com.nuptt.app.ui.screens

import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerDefaults
import androidx.compose.foundation.pager.PagerSnapDistance
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.nuptt.app.data.PttUrlAndImageHelper
import com.nuptt.app.model.ArticleSummary
import com.nuptt.app.model.BoardItem
import com.nuptt.app.ui.NuPttUiState
import com.nuptt.app.ui.theme.NuPttBgDark
import com.nuptt.app.ui.theme.NuPttCardBg
import com.nuptt.app.ui.theme.NuPttDivider
import com.nuptt.app.ui.theme.NuPttElevatedBg
import com.nuptt.app.ui.theme.NuPttHotOrange
import com.nuptt.app.ui.theme.NuPttPopCyan
import com.nuptt.app.ui.theme.NuPttTextPrimary
import com.nuptt.app.ui.theme.NuPttTextSecondary
import com.nuptt.app.ui.theme.NuPttTopBlue
import com.nuptt.app.ui.theme.NuPttTopBlueDark
import com.nuptt.app.ui.theme.boardBadgeColor
import kotlinx.coroutines.launch
import java.util.Locale

@Composable
fun NuHotFullScreen(
    articles: List<ArticleSummary>,
    listState: LazyListState = rememberLazyListState(),
    isRefreshing: Boolean,
    readUrls: Set<String>,
    showImages: Boolean,
    showSnippets: Boolean,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onOpenArticle: (ArticleSummary) -> Unit,
    onOpenBoard: (String) -> Unit,
    onRequestCoverEnrichment: (List<String>) -> Unit = {}
) {
    LaunchedEffect(listState, articles, showImages, showSnippets) {
        if ((!showImages && !showSnippets) || articles.isEmpty()) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo.visibleItemsInfo
            val first = (info.firstOrNull()?.index ?: 0).coerceAtLeast(0)
            val last = (info.lastOrNull()?.index ?: 6).coerceAtLeast(first)
            first to last
        }.distinctUntilChanged().collect { (firstVis, lastVis) ->
            val startIdx = firstVis.coerceAtLeast(0)
            val endIdx = (lastVis + 10).coerceAtMost(articles.lastIndex)
            if (startIdx <= endIdx) {
                val pending = articles.subList(startIdx, endIdx + 1)
                    .filter { !it.coverFetched }
                    .map { it.url }
                if (pending.isNotEmpty()) {
                    onRequestCoverEnrichment(pending)
                }
            }
        }
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NuPttBgDark)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(NuPttTopBlue)
                .statusBarsPadding()
                .height(52.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
            }
            Text(
                text = "NU熱門",
                color = Color.White,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            IconButton(enabled = !isRefreshing, onClick = onRefresh) {
                if (isRefreshing) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                } else {
                    Icon(Icons.Default.Refresh, contentDescription = "重新整理 NU熱門", tint = Color.White)
                }
            }
        }

        if (isRefreshing && articles.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Color.White)
                    Spacer(Modifier.height(12.dp))
                    Text("正在重新整理最新熱門文章…", color = NuPttTextPrimary, fontSize = 15.sp)
                }
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(bottom = 24.dp)
            ) {
                items(articles, key = { it.url }) { article ->
                    CoverStoryCard(
                        article = article,
                        isRead = readUrls.contains(article.url),
                        showImage = showImages,
                        showSnippet = showSnippets,
                        onClick = { onOpenArticle(article) },
                        onBoardClick = { onOpenBoard(article.board) }
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CustomHotPagerScreen(
    state: NuPttUiState,
    initialPageIndex: Int = 0,
    getTabListState: (String) -> LazyListState,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onPageChanged: (Int) -> Unit,
    onEnsureBoardLoaded: (String) -> Unit,
    onRefreshTab: (String) -> Unit,
    onOpenArticle: (ArticleSummary) -> Unit,
    onOpenBoard: (String) -> Unit,
    onRequestCoverEnrichment: (List<String>) -> Unit = {}
) {
    val tabs = remember(state.customHotBoards) { listOf("NU_HOT", "ALL_CUSTOM") + state.customHotBoards }
    val safeInitialPage = initialPageIndex.coerceIn(0, (tabs.size - 1).coerceAtLeast(0))
    val pagerState = rememberPagerState(initialPage = safeInitialPage, pageCount = { tabs.size })
    val scope = rememberCoroutineScope()
    var menuExpanded by remember { mutableStateOf(false) }

    LaunchedEffect(pagerState.currentPage, tabs) {
        onPageChanged(pagerState.currentPage)
        val key = tabs.getOrNull(pagerState.currentPage) ?: return@LaunchedEffect
        if (key != "NU_HOT" && key != "ALL_CUSTOM") {
            onEnsureBoardLoaded(key)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NuPttBgDark)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(NuPttTopBlue)
                .statusBarsPadding()
                .height(52.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
            }
            Text("自選熱門", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "選單", tint = Color.White)
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = Color(0xFFEFEFF2)
                ) {
                    DropdownMenuItem(
                        text = { Text("熱門動態設定", color = Color(0xFF1A1C20), fontSize = 15.sp) },
                        onClick = {
                            menuExpanded = false
                            onOpenSettings()
                        }
                    )
                }
            }
        }

        HotFeedPagerBody(
            state = state,
            initialPageIndex = initialPageIndex,
            getTabListState = getTabListState,
            onPageChanged = onPageChanged,
            onEnsureBoardLoaded = onEnsureBoardLoaded,
            onRefreshTab = onRefreshTab,
            onOpenArticle = onOpenArticle,
            onOpenBoard = onOpenBoard,
            onRequestCoverEnrichment = onRequestCoverEnrichment
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HotFeedPagerBody(
    state: NuPttUiState,
    initialPageIndex: Int = 0,
    getTabListState: (String) -> LazyListState,
    onPageChanged: (Int) -> Unit = {},
    onEnsureBoardLoaded: (String) -> Unit,
    onRefreshTab: (String) -> Unit,
    onOpenArticle: (ArticleSummary) -> Unit,
    onOpenBoard: (String) -> Unit,
    onRequestCoverEnrichment: (List<String>) -> Unit = {}
) {
    val tabs = remember(state.customHotBoards) { listOf("NU_HOT", "ALL_CUSTOM") + state.customHotBoards }
    val safeInitialPage = initialPageIndex.coerceIn(0, (tabs.size - 1).coerceAtLeast(0))
    val pagerState = rememberPagerState(initialPage = safeInitialPage, pageCount = { tabs.size })
    val scope = rememberCoroutineScope()

    LaunchedEffect(pagerState.currentPage, tabs) {
        onPageChanged(pagerState.currentPage)
        val key = tabs.getOrNull(pagerState.currentPage) ?: return@LaunchedEffect
        if (key != "NU_HOT" && key != "ALL_CUSTOM") {
            onEnsureBoardLoaded(key)
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NuPttBgDark)
    ) {
        ScrollableTabRow(
            selectedTabIndex = pagerState.currentPage,
            containerColor = NuPttTopBlueDark,
            contentColor = Color.White,
            edgePadding = 8.dp,
            indicator = { tabPositions ->
                if (pagerState.currentPage < tabPositions.size) {
                    TabRowDefaults.SecondaryIndicator(
                        Modifier.tabIndicatorOffset(tabPositions[pagerState.currentPage]),
                        height = 3.dp,
                        color = Color.White
                    )
                }
            }
        ) {
            tabs.forEachIndexed { index, key ->
                val title = when (key) {
                    "NU_HOT" -> "NU熱門"
                    "ALL_CUSTOM" -> "自選熱門"
                    else -> PttUrlAndImageHelper.resolveBoardLabel(key)
                }
                Tab(
                    selected = pagerState.currentPage == index,
                    onClick = {
                        scope.launch {
                            if (pagerState.currentPage == index) {
                                getTabListState(key).animateScrollToItem(0)
                            } else {
                                pagerState.animateScrollToPage(index)
                            }
                        }
                    },
                    text = {
                        Text(
                            text = title,
                            fontSize = 13.sp,
                            fontWeight = if (pagerState.currentPage == index) FontWeight.Bold else FontWeight.Normal,
                            color = if (pagerState.currentPage == index) Color.White else Color.White.copy(alpha = 0.65f)
                        )
                    }
                )
            }
        }

        val pagerFlingBehavior = PagerDefaults.flingBehavior(
            state = pagerState,
            pagerSnapDistance = PagerSnapDistance.atMost(1),
            snapPositionalThreshold = 0.16f,
            snapAnimationSpec = spring(
                dampingRatio = Spring.DampingRatioNoBouncy,
                stiffness = Spring.StiffnessMedium
            )
        )

        HorizontalPager(
            state = pagerState,
            beyondViewportPageCount = 1,
            flingBehavior = pagerFlingBehavior,
            modifier = Modifier.fillMaxSize()
        ) { pageIdx ->
            val key = tabs[pageIdx]
            val isSingleBoardTab = key != "NU_HOT" && key != "ALL_CUSTOM"
            val headerOffset = if (isSingleBoardTab) 1 else 0
            val boardLabel = remember(key) {
                if (isSingleBoardTab) PttUrlAndImageHelper.resolveBoardLabel(key) else ""
            }
            val isLoadingTab = isSingleBoardTab && state.loadingCustomBoardTabs.contains(key)
            val isPullRefreshing = when (key) {
                "NU_HOT" -> state.isRefreshingNuHot || state.isBackgroundRefreshingStartup
                "ALL_CUSTOM" -> state.isRefreshingCustomHot
                else -> state.refreshingCustomBoardTabs.contains(key)
            }
            val list = when (key) {
                "NU_HOT" -> state.jHotArticles
                "ALL_CUSTOM" -> state.customHotArticles
                else -> state.customBoardHotMap[key].orEmpty()
            }
            val tabListState = getTabListState(key)

            LaunchedEffect(tabListState, list, state.showCoverImages, state.showCoverSnippets, pagerState.currentPage, headerOffset) {
                if ((!state.showCoverImages && !state.showCoverSnippets) || list.isEmpty()) return@LaunchedEffect
                if (kotlin.math.abs(pagerState.currentPage - pageIdx) > 1) return@LaunchedEffect
                snapshotFlow {
                    val info = tabListState.layoutInfo.visibleItemsInfo
                    val first = ((info.firstOrNull()?.index ?: 0) - headerOffset).coerceAtLeast(0)
                    val last = ((info.lastOrNull()?.index ?: (6 + headerOffset)) - headerOffset).coerceAtLeast(first)
                    first to last
                }.distinctUntilChanged().collect { (firstVis, lastVis) ->
                    val startIdx = firstVis.coerceAtLeast(0)
                    val lookahead = if (pagerState.currentPage == pageIdx) 12 else 4
                    val endIdx = (lastVis + lookahead).coerceAtMost(list.lastIndex)
                    if (startIdx <= endIdx) {
                        val pending = list.subList(startIdx, endIdx + 1)
                            .filter { !it.coverFetched }
                            .map { it.url }
                        if (pending.isNotEmpty()) {
                            onRequestCoverEnrichment(pending)
                        }
                    }
                }
            }

            PullToRefreshBox(
                isRefreshing = isPullRefreshing,
                onRefresh = { onRefreshTab(key) },
                modifier = Modifier.fillMaxSize()
            ) {
                when {
                    (isLoadingTab || isPullRefreshing) && list.isEmpty() -> {
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator(color = Color.White)
                        }
                    }
                    list.isEmpty() -> {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(vertical = 80.dp),
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            item {
                                Text("此看板目前暫無熱門文章（可下拉重新整理）", color = NuPttTextSecondary)
                                if (isSingleBoardTab) {
                                    Spacer(Modifier.height(8.dp))
                                    TextButton(onClick = { onOpenBoard(key) }) {
                                        Text("進入 $boardLabel 看板 ›", color = NuPttPopCyan, fontWeight = FontWeight.SemiBold)
                                    }
                                }
                            }
                        }
                    }
                    else -> {
                        LazyColumn(
                            state = tabListState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 24.dp)
                        ) {
                            if (isSingleBoardTab) {
                                item(key = "enter_board_header_$key") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 12.dp, vertical = 8.dp)
                                            .clip(RoundedCornerShape(8.dp))
                                            .background(NuPttTopBlueDark)
                                            .border(1.dp, NuPttPopCyan.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                                            .clickable { onOpenBoard(key) }
                                            .padding(horizontal = 14.dp, vertical = 10.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text(
                                            text = "進入 $boardLabel 看板 ›",
                                            color = NuPttPopCyan,
                                            fontSize = 14.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                    }
                                }
                            }
                            items(list, key = { it.url }) { article ->
                                CoverStoryCard(
                                    article = article,
                                    isRead = state.readArticleUrls.contains(article.url),
                                    showImage = true,
                                    showSnippet = true,
                                    onClick = { onOpenArticle(article) },
                                    onBoardClick = { onOpenBoard(article.board) }
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun CoverStoryOptionsScreen(
    showImages: Boolean,
    showSnippets: Boolean,
    customBoardCount: Int,
    onBack: () -> Unit,
    onToggleShowImages: (Boolean) -> Unit,
    onToggleShowSnippets: (Boolean) -> Unit,
    onOpenEditBoards: () -> Unit,
    onResetPersonalization: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NuPttBgDark)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(NuPttTopBlue)
                .statusBarsPadding()
                .height(52.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
            }
            Text("熱門動態選項", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold)
        }

        Column(Modifier.padding(vertical = 8.dp)) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleShowImages(!showImages) }
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("顯示預覽圖片", color = NuPttTextPrimary, fontSize = 16.sp)
                    Text("在文章項目中顯示高畫質壓縮預覽圖片", color = NuPttTextSecondary, fontSize = 13.sp)
                }
                Switch(checked = showImages, onCheckedChange = onToggleShowImages)
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onToggleShowSnippets(!showSnippets) }
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("顯示預覽內容", color = NuPttTextPrimary, fontSize = 16.sp)
                    Text("在無圖片的文章項目中顯示預覽文章內容", color = NuPttTextSecondary, fontSize = 13.sp)
                }
                Switch(checked = showSnippets, onCheckedChange = onToggleShowSnippets)
            }

            HorizontalDivider(color = NuPttDivider, modifier = Modifier.padding(vertical = 4.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onOpenEditBoards)
                    .padding(horizontal = 18.dp, vertical = 16.dp)
            ) {
                Text("設定「自選熱門」看板", color = NuPttTextPrimary, fontSize = 16.sp)
                Text("設定「自選熱門」中所要含有的看板（目前已設定 $customBoardCount 個）", color = NuPttTextSecondary, fontSize = 13.sp)
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(onClick = onResetPersonalization)
                    .padding(horizontal = 18.dp, vertical = 16.dp)
            ) {
                Text("清除熱門動態個人化設定", color = NuPttTextPrimary, fontSize = 16.sp)
                Text("將自選熱門看板與顯示選項重設為預設值", color = NuPttTextSecondary, fontSize = 13.sp)
            }
        }
    }
}

@Composable
fun EditCustomHotBoardsScreen(
    currentBoards: List<String>,
    availableBoards: List<BoardItem> = emptyList(),
    onBack: () -> Unit,
    onSave: (String) -> Unit,
    onResetPersonalization: () -> Unit = {}
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedBoards by remember(currentBoards) {
        mutableStateOf(currentBoards.map { it.trim().lowercase(Locale.ROOT) }.filter { it.isNotEmpty() }.distinct())
    }
    var draggingBoardKey by remember { mutableStateOf<String?>(null) }
    var dragOffsetY by remember { mutableFloatStateOf(0f) }
    val rowHeightPx = with(LocalDensity.current) { 64.dp.toPx() }

    val allKnownBoards = remember(availableBoards, selectedBoards) {
        val map = LinkedHashMap<String, Pair<String, String>>() // lowerName -> (displayName, chineseLabel)
        availableBoards.forEach { b ->
            val key = b.name.trim().lowercase(Locale.ROOT)
            if (key.isNotEmpty()) {
                val label = b.title.ifBlank { PttUrlAndImageHelper.resolveBoardLabel(b.name) }
                map[key] = b.name.trim() to label
            }
        }
        PttUrlAndImageHelper.BOARD_CHINESE_NAMES.forEach { (key, zh) ->
            map.putIfAbsent(key, key to zh)
        }
        selectedBoards.forEach { key ->
            map.putIfAbsent(key, key to PttUrlAndImageHelper.resolveBoardLabel(key))
        }
        map.entries.map { (key, pair) -> Triple(key, pair.first, pair.second) }
    }

    val trimmedQuery = searchQuery.trim()
    val filteredBoards = remember(allKnownBoards, trimmedQuery, selectedBoards) {
        val q = trimmedQuery.lowercase(Locale.ROOT)
        val matched = if (q.isEmpty()) {
            allKnownBoards
        } else {
            allKnownBoards.filter { (key, display, zh) ->
                key.contains(q) || display.lowercase(Locale.ROOT).contains(q) || zh.lowercase(Locale.ROOT).contains(q)
            }
        }
        // Keep checked boards in the EXACT same order as the hot feed tab bar
        matched.sortedWith(
            compareBy<Triple<String, String, String>> {
                val idx = selectedBoards.indexOf(it.first)
                if (idx >= 0) 0 else 1
            }.thenBy {
                val idx = selectedBoards.indexOf(it.first)
                if (idx >= 0) idx else Int.MAX_VALUE
            }.thenBy { it.first }
        )
    }

    val canAddCustomExact = trimmedQuery.isNotEmpty() &&
        Regex("""^[a-zA-Z0-9_-]{2,24}$""").matches(trimmedQuery) &&
        allKnownBoards.none { it.first.equals(trimmedQuery, ignoreCase = true) }

    fun toggleBoard(lowerName: String) {
        selectedBoards = if (selectedBoards.contains(lowerName)) {
            selectedBoards - lowerName
        } else {
            selectedBoards + lowerName
        }
    }

    fun moveSelectedBoard(boardKey: String, stepDelta: Int) {
        val currentIdx = selectedBoards.indexOf(boardKey)
        if (currentIdx < 0) return
        val targetIdx = (currentIdx + stepDelta).coerceIn(0, selectedBoards.lastIndex)
        if (targetIdx == currentIdx) return
        val mutable = selectedBoards.toMutableList()
        val item = mutable.removeAt(currentIdx)
        mutable.add(targetIdx, item)
        selectedBoards = mutable
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NuPttBgDark)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(NuPttTopBlue)
                .statusBarsPadding()
                .height(52.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
            }
            Text("編輯自選熱門看板", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            IconButton(onClick = { onSave(selectedBoards.joinToString("\n")) }) {
                Icon(Icons.Default.Check, contentDescription = "儲存", tint = Color.White)
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp)
        ) {
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("輸入關鍵字勾選看板（例：Stock、八卦）", fontSize = 14.sp) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = NuPttTextSecondary) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "已勾選 ${selectedBoards.size} 個 · 拖動右側圖示排序",
                    color = NuPttPopCyan,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold
                )
                TextButton(onClick = onResetPersonalization) {
                    Text("清除個人化設定", color = NuPttHotOrange, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                }
            }
        }

        HorizontalDivider(color = NuPttDivider)

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(bottom = 24.dp)
        ) {
            if (canAddCustomExact) {
                val customKey = trimmedQuery.lowercase(Locale.ROOT)
                item(key = "add_custom_$customKey") {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(NuPttCardBg)
                            .clickable {
                                toggleBoard(customKey)
                                searchQuery = ""
                            }
                            .padding(horizontal = 16.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(Icons.Default.Add, contentDescription = null, tint = NuPttPopCyan, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("新增「$trimmedQuery」至自選熱門", color = NuPttPopCyan, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    }
                    HorizontalDivider(color = NuPttDivider, thickness = 0.6.dp)
                }
            }

            items(filteredBoards, key = { it.first }) { (lowerKey, displayName, zhLabel) ->
                val checked = selectedBoards.contains(lowerKey)
                val isDragging = draggingBoardKey == lowerKey
                val canDrag = checked && trimmedQuery.isEmpty()

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .zIndex(if (isDragging) 1f else 0f)
                        .graphicsLayer {
                            translationY = if (isDragging) dragOffsetY else 0f
                            scaleX = if (isDragging) 1.02f else 1f
                            scaleY = if (isDragging) 1.02f else 1f
                        }
                        .background(if (isDragging) NuPttElevatedBg else Color.Transparent)
                        .clickable { toggleBoard(lowerKey) }
                        .padding(start = 14.dp, end = 6.dp, top = 10.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = checked,
                        onCheckedChange = { toggleBoard(lowerKey) }
                    )
                    Spacer(Modifier.width(6.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(boardBadgeColor(lowerKey))
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = PttUrlAndImageHelper.resolveBoardLabel(lowerKey),
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.width(10.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = displayName,
                            color = NuPttTextPrimary,
                            fontSize = 15.sp,
                            fontWeight = if (checked) FontWeight.SemiBold else FontWeight.Normal
                        )
                        if (zhLabel.isNotBlank() && !zhLabel.equals(displayName, ignoreCase = true)) {
                            Text(
                                text = zhLabel,
                                color = NuPttTextSecondary,
                                fontSize = 12.sp,
                                maxLines = 1
                            )
                        }
                    }

                    if (canDrag) {
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .pointerInput(lowerKey) {
                                    detectDragGestures(
                                        onDragStart = {
                                            draggingBoardKey = lowerKey
                                            dragOffsetY = 0f
                                        },
                                        onDragEnd = {
                                            draggingBoardKey = null
                                            dragOffsetY = 0f
                                        },
                                        onDragCancel = {
                                            draggingBoardKey = null
                                            dragOffsetY = 0f
                                        },
                                        onDrag = { change, dragAmount ->
                                            change.consume()
                                            dragOffsetY += dragAmount.y
                                            if (dragOffsetY >= rowHeightPx) {
                                                moveSelectedBoard(lowerKey, +1)
                                                dragOffsetY -= rowHeightPx
                                            } else if (dragOffsetY <= -rowHeightPx) {
                                                moveSelectedBoard(lowerKey, -1)
                                                dragOffsetY += rowHeightPx
                                            }
                                        }
                                    )
                                },
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.Default.DragHandle,
                                contentDescription = "拖動調整順序",
                                tint = if (isDragging) NuPttPopCyan else NuPttTextSecondary
                            )
                        }
                    }
                }
                HorizontalDivider(color = NuPttDivider, thickness = 0.5.dp)
            }
        }
    }
}
