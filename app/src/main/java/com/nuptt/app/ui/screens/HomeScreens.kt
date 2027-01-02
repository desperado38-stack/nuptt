package com.nuptt.app.ui.screens

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Explore
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.TrendingUp
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.automirrored.filled.Login
import androidx.compose.material.icons.automirrored.filled.Logout
import androidx.compose.material.icons.filled.AccountCircle
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.CleaningServices
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.FormatSize
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.LocalFireDepartment
import androidx.compose.material.icons.filled.Mail
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Newspaper
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.SystemUpdate
import com.nuptt.app.BuildConfig
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.TrackChanges
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.pulltorefresh.rememberPullToRefreshState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuptt.app.data.PttUrlAndImageHelper
import com.nuptt.app.model.ArticleSummary
import com.nuptt.app.model.BoardItem
import com.nuptt.app.model.HotRankingMode
import com.nuptt.app.model.PttConnectionMode
import com.nuptt.app.model.UiFontScalePreset
import com.nuptt.app.ui.MainTab
import com.nuptt.app.ui.NuPttUiState
import com.nuptt.app.ui.components.CoverBannerImage
import com.nuptt.app.ui.theme.NuPttBgDark
import com.nuptt.app.ui.theme.NuPttCardBg
import com.nuptt.app.ui.theme.NuPttDivider
import com.nuptt.app.ui.theme.NuPttElevatedBg
import com.nuptt.app.ui.theme.NuPttHotOrange
import com.nuptt.app.ui.theme.NuPttHotRed
import com.nuptt.app.ui.theme.NuPttPopCyan
import com.nuptt.app.ui.theme.NuPttPushYellow
import com.nuptt.app.ui.theme.NuPttSearchBarBg
import com.nuptt.app.ui.theme.NuPttTextPrimary
import com.nuptt.app.ui.theme.NuPttTextSecondary
import com.nuptt.app.ui.theme.NuPttTopBlue
import com.nuptt.app.ui.theme.NuPttTopBlueDark
import com.nuptt.app.ui.theme.boardBadgeColor
import java.util.Locale

@Composable
fun HomeRootScreen(
    state: NuPttUiState,
    filteredBoards: List<BoardItem>,
    getHomeTabListState: (MainTab) -> LazyListState,
    onSearchQueryChange: (String) -> Unit,
    onSelectMainTab: (MainTab) -> Unit,
    onOpenNuHot: () -> Unit,
    onOpenCustomHot: () -> Unit,
    onOpenCoverOptions: () -> Unit,
    onOpenBoard: (String) -> Unit,
    onSyncPttFavorites: () -> Unit,
    onOpenAddPttFavoriteDialog: () -> Unit,
    onOpenArticle: (ArticleSummary) -> Unit,
    onRetryStartup: () -> Unit,
    onRequestLogin: () -> Unit,
    onLogout: () -> Unit,
    onSelectConnectionMode: (PttConnectionMode) -> Unit,
    onSelectHotRankingMode: (HotRankingMode) -> Unit,
    onToggleCloudImageProxy: (Boolean) -> Unit,
    onOpenBookmarks: () -> Unit,
    onOpenTracked: () -> Unit,
    onOpenMailInbox: () -> Unit = {},
    onChangeFontSizeSp: (Int) -> Unit,
    onSelectUiFontScalePreset: (UiFontScalePreset) -> Unit = {},
    onClearHistory: () -> Unit,
    onClearCache: () -> Unit,
    onExportProfile: () -> Unit = {},
    onImportProfile: () -> Unit = {},
    onCheckForUpdate: () -> Unit = {},
    onPullRefreshLanding: () -> Unit,
    onRequestCoverEnrichment: (List<String>) -> Unit = {},
    getCustomHotTabListState: (String) -> LazyListState = { LazyListState() },
    onEnsureCustomHotBoardLoaded: (String) -> Unit = {},
    onRefreshCustomHotTab: (String) -> Unit = {}
) {
    val focusManager = LocalFocusManager.current

    LaunchedEffect(state.layerStack.isNotEmpty()) {
        if (state.layerStack.isNotEmpty()) {
            focusManager.clearFocus()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NuPttBgDark)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(NuPttTopBlue)
                .statusBarsPadding()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(NuPttSearchBarBg)
                        .padding(horizontal = 12.dp),
                    contentAlignment = Alignment.CenterStart
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = "搜尋",
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Box(Modifier.weight(1f)) {
                            if (state.boardSearchQuery.isEmpty()) {
                                Text(
                                    text = "搜尋看板...",
                                    color = Color.White.copy(alpha = 0.72f),
                                    fontSize = 14.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            BasicTextField(
                                value = state.boardSearchQuery,
                                onValueChange = onSearchQueryChange,
                                singleLine = true,
                                textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                                cursorBrush = SolidColor(Color.White),
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
                                keyboardActions = KeyboardActions(
                                    onGo = {
                                        val firstMatch = filteredBoards.firstOrNull()?.name
                                            ?: state.boardSearchQuery.trim()
                                        if (firstMatch.isNotEmpty()) {
                                            focusManager.clearFocus()
                                            onOpenBoard(firstMatch)
                                        }
                                    }
                                ),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        if (state.boardSearchQuery.isNotEmpty()) {
                            IconButton(
                                onClick = { onSearchQueryChange("") },
                                modifier = Modifier.size(28.dp)
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "清除",
                                    tint = Color.White,
                                    modifier = Modifier.size(18.dp)
                                )
                            }
                        }
                    }
                }

                val hasUnreadMail = state.unreadMailCount > 0
                val mailBlinkAlpha = if (hasUnreadMail) {
                    val transition = rememberInfiniteTransition(label = "unread_mail_blink")
                    val alpha by transition.animateFloat(
                        initialValue = 1f,
                        targetValue = 0.25f,
                        animationSpec = infiniteRepeatable(
                            animation = tween(durationMillis = 650),
                            repeatMode = RepeatMode.Reverse
                        ),
                        label = "unread_mail_alpha"
                    )
                    alpha
                } else {
                    1f
                }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(NuPttSearchBarBg)
                        .border(
                            width = if (hasUnreadMail) 1.5.dp else 1.dp,
                            color = if (hasUnreadMail) {
                                NuPttHotOrange.copy(alpha = mailBlinkAlpha)
                            } else {
                                Color.White.copy(alpha = 0.35f)
                            },
                            shape = RoundedCornerShape(6.dp)
                        )
                        .clickable(onClick = onOpenMailInbox),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = Icons.Default.Mail,
                        contentDescription = if (hasUnreadMail) "有未讀站內信（${state.unreadMailCount}）" else "站內信箱（私訊）",
                        tint = if (hasUnreadMail) NuPttPopCyan.copy(alpha = mailBlinkAlpha) else Color.White,
                        modifier = Modifier.size(19.dp)
                    )
                    if (hasUnreadMail) {
                        Box(
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .padding(5.dp)
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(NuPttHotRed.copy(alpha = mailBlinkAlpha))
                        )
                    }
                }

                val effectiveMode = if (state.loggedInUser == null) PttConnectionMode.WEB_ONLY else state.connectionMode
                val isLivePtt = effectiveMode != PttConnectionMode.WEB_ONLY
                Row(
                    modifier = Modifier
                        .height(40.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(NuPttSearchBarBg)
                        .border(
                            width = 1.dp,
                            color = if (isLivePtt) NuPttPopCyan.copy(alpha = 0.75f) else Color.White.copy(alpha = 0.35f),
                            shape = RoundedCornerShape(6.dp)
                        )
                        .clickable {
                            if (state.loggedInUser == null) onRequestLogin() else onSelectMainTab(MainTab.MORE)
                        }
                        .padding(horizontal = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = when {
                            isLivePtt -> Icons.Default.Bolt
                            state.loggedInUser != null -> Icons.Default.AccountCircle
                            else -> Icons.AutoMirrored.Filled.Login
                        },
                        contentDescription = if (state.loggedInUser == null) "登入 PTT" else "帳號與連線模式設定",
                        tint = if (isLivePtt) NuPttPopCyan else Color.White,
                        modifier = Modifier.size(17.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                    Text(
                        text = state.loggedInUser ?: "登入",
                        color = if (isLivePtt) NuPttPopCyan else Color.White,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1
                    )
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(46.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                NuPttHeaderTab(Icons.Rounded.Favorite, "我的最愛", state.selectedTab == MainTab.FAVORITES, { onSelectMainTab(MainTab.FAVORITES) }, Modifier.weight(1f))
                NuPttHeaderTab(Icons.Rounded.Explore, "熱門動態", state.selectedTab == MainTab.COVER_STORIES, { onSelectMainTab(MainTab.COVER_STORIES) }, Modifier.weight(1.25f))
                NuPttHeaderTab(Icons.Rounded.TrendingUp, "熱門看板", state.selectedTab == MainTab.HOT_BOARDS, { onSelectMainTab(MainTab.HOT_BOARDS) }, Modifier.weight(1f))
                NuPttHeaderTab(Icons.Rounded.Schedule, "歷史紀錄", state.selectedTab == MainTab.HISTORY, { onSelectMainTab(MainTab.HISTORY) }, Modifier.weight(1f))
                NuPttHeaderTab(Icons.Rounded.Tune, "更多功能", state.selectedTab == MainTab.MORE, { onSelectMainTab(MainTab.MORE) }, Modifier.weight(1f))
            }
            if (state.isBackgroundRefreshingStartup) {
                LinearProgressIndicator(
                    color = NuPttPopCyan,
                    trackColor = NuPttTopBlueDark,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(2.dp)
                )
            }
        }

        if (state.boardSearchQuery.isNotBlank()) {
            BoardSearchOverlay(
                query = state.boardSearchQuery.trim(),
                matches = filteredBoards,
                pttFavorites = state.pttFavorites,
                onOpenBoard = {
                    focusManager.clearFocus()
                    onOpenBoard(it)
                }
            )
            return@Column
        }

        when (state.selectedTab) {
            MainTab.COVER_STORIES -> HotFeedPagerBody(
                state = state,
                getTabListState = getCustomHotTabListState,
                onEnsureBoardLoaded = onEnsureCustomHotBoardLoaded,
                onRefreshTab = onRefreshCustomHotTab,
                onOpenArticle = onOpenArticle,
                onOpenBoard = onOpenBoard,
                onRequestCoverEnrichment = onRequestCoverEnrichment
            )

            MainTab.FAVORITES -> PttInternalFavoritesTab(
                pttFavorites = state.pttFavorites,
                listState = getHomeTabListState(MainTab.FAVORITES),
                hasSynced = state.hasSyncedPttFavorites,
                isSyncing = state.isSyncingFavorites,
                loggedInUser = state.loggedInUser,
                liveHotBoards = state.hotBoards,
                onSyncFromPtt = onSyncPttFavorites,
                onOpenAddFavorite = onOpenAddPttFavoriteDialog,
                onOpenBoard = onOpenBoard
            )

            MainTab.HOT_BOARDS -> HotBoardsTabContent(
                isLoading = state.isStartupLoading,
                listState = getHomeTabListState(MainTab.HOT_BOARDS),
                hotBoards = state.hotBoards,
                pttFavorites = state.pttFavorites,
                onOpenBoard = onOpenBoard,
                onRetry = onRetryStartup
            )

            MainTab.HISTORY -> HistoryTabContent(
                history = state.historyArticles,
                listState = getHomeTabListState(MainTab.HISTORY),
                onOpenArticle = onOpenArticle,
                onClearHistory = onClearHistory
            )

            MainTab.MORE -> MoreTabContent(
                loggedInUser = state.loggedInUser,
                connectionMode = state.connectionMode,
                hotRankingMode = state.hotRankingMode,
                cloudImageProxyEnabled = state.cloudImageProxyEnabled,
                articleFontSizeSp = state.articleFontSizeSp,
                uiFontScalePreset = state.uiFontScalePreset,
                bookmarkCount = state.bookmarkedArticles.size,
                trackedCount = state.trackedArticles.size,
                historyCount = state.historyArticles.size,
                onRequestLogin = onRequestLogin,
                onLogout = onLogout,
                onSelectConnectionMode = onSelectConnectionMode,
                onSelectHotRankingMode = onSelectHotRankingMode,
                onToggleCloudImageProxy = onToggleCloudImageProxy,
                onOpenBookmarks = onOpenBookmarks,
                onOpenTracked = onOpenTracked,
                onOpenMailInbox = onOpenMailInbox,
                onOpenCoverSettings = onOpenCoverOptions,
                onChangeFontSizeSp = onChangeFontSizeSp,
                onSelectUiFontScalePreset = onSelectUiFontScalePreset,
                onClearHistory = onClearHistory,
                onClearCache = onClearCache,
                onExportProfile = onExportProfile,
                onImportProfile = onImportProfile,
                isCheckingUpdate = state.isCheckingUpdate,
                onCheckForUpdate = onCheckForUpdate
            )
        }
    }
}

@Composable
private fun NuPttHeaderTab(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val fg = if (selected) Color.White else Color.White.copy(alpha = 0.55f)
    Box(
        modifier = modifier
            .fillMaxSize()
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
            modifier = Modifier.padding(horizontal = 4.dp)
        ) {
            Icon(icon, contentDescription = label, tint = fg, modifier = Modifier.size(20.dp))
            if (selected) {
                Spacer(Modifier.width(4.dp))
                Text(label, color = fg, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
            }
        }
        if (selected) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(Color.White)
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CoverStoriesLandingTab(
    state: NuPttUiState,
    listState: LazyListState,
    onOpenNuHot: () -> Unit,
    onOpenCustomHot: () -> Unit,
    onOpenCoverOptions: () -> Unit,
    onOpenArticle: (ArticleSummary) -> Unit,
    onOpenBoard: (String) -> Unit,
    onRetryStartup: () -> Unit,
    onPullRefresh: () -> Unit,
    onRequestCoverEnrichment: (List<String>) -> Unit
) {
    var selectedFeed by remember { mutableStateOf(0) } // 0 = NU熱門, 1 = 自選熱門
    val activeArticles = if (selectedFeed == 0) state.jHotArticles else state.customHotArticles

    LaunchedEffect(listState, activeArticles, state.showCoverImages, state.showCoverSnippets) {
        if ((!state.showCoverImages && !state.showCoverSnippets) || activeArticles.isEmpty()) return@LaunchedEffect
        snapshotFlow {
            val info = listState.layoutInfo.visibleItemsInfo
            val first = (info.firstOrNull()?.index ?: 0).coerceAtLeast(0)
            val last = (info.lastOrNull()?.index ?: 6).coerceAtLeast(first)
            first to last
        }.distinctUntilChanged().collect { (firstVis, lastVis) ->
            // Header occupies index 0; map LazyColumn indices into activeArticles indices + 10 lookahead
            val startIdx = (firstVis - 1).coerceAtLeast(0)
            val endIdx = (lastVis + 10).coerceAtMost(activeArticles.lastIndex)
            if (startIdx <= endIdx) {
                val pending = activeArticles.subList(startIdx, endIdx + 1)
                    .filter { !it.coverFetched }
                    .map { it.url }
                if (pending.isNotEmpty()) {
                    onRequestCoverEnrichment(pending)
                }
            }
        }
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF141A21))
                .padding(horizontal = 14.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedPillChip(
                label = "NU熱門",
                selected = selectedFeed == 0,
                onClick = { selectedFeed = 0 }
            )
            OutlinedPillChip(
                label = "自選熱門",
                selected = selectedFeed == 1,
                onClick = { selectedFeed = 1 }
            )
            OutlinedPillChip(
                label = "分板熱門",
                selected = false,
                onClick = onOpenCustomHot
            )
            Spacer(Modifier.weight(1f))
            IconButton(
                onClick = onOpenCoverOptions,
                modifier = Modifier.size(34.dp)
            ) {
                Icon(Icons.Default.MoreVert, contentDescription = "熱門動態選項", tint = NuPttTextSecondary)
            }
        }
        HorizontalDivider(color = NuPttDivider, thickness = 0.7.dp)

        when {
            state.isStartupLoading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = Color.White)
                        Spacer(Modifier.height(12.dp))
                        Text("正在整理即時熱門與熱門話題…", color = NuPttTextPrimary, fontSize = 15.sp)
                    }
                }
            }

            state.startupError != null && activeArticles.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                        Text(state.startupError, color = NuPttTextPrimary, fontSize = 15.sp)
                        Spacer(Modifier.height(14.dp))
                        Button(
                            onClick = onRetryStartup,
                            colors = ButtonDefaults.buttonColors(containerColor = NuPttTopBlue)
                        ) { Text("重試連線", color = Color.White) }
                    }
                }
            }

            else -> {
                val pullState = rememberPullToRefreshState()
                PullToRefreshBox(
                    isRefreshing = state.isBackgroundRefreshingStartup,
                    onRefresh = onPullRefresh,
                    state = pullState,
                    modifier = Modifier.fillMaxSize()
                ) {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 6.dp, bottom = 24.dp)
                ) {
                    if (selectedFeed == 1 && activeArticles.isEmpty()) {
                        item(key = "custom_empty") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(32.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text("尚未載入自選熱門文章", color = NuPttTextPrimary, fontSize = 15.sp)
                                Spacer(Modifier.height(8.dp))
                                Text("可點右上角「⋮」編輯自訂看板清單", color = NuPttTextSecondary, fontSize = 13.sp)
                            }
                        }
                    }

                    items(activeArticles, key = { "${selectedFeed}_${it.url}" }) { article ->
                        CoverStoryCard(
                            article = article,
                            isRead = state.readArticleUrls.contains(article.url),
                            showImage = state.showCoverImages,
                            showSnippet = state.showCoverSnippets,
                            onClick = { onOpenArticle(article) },
                            onBoardClick = { onOpenBoard(article.board) }
                        )
                    }
                } // end LazyColumn
                } // end PullToRefreshBox
            }
        }
    }
}

@Composable
private fun OutlinedPillChip(label: String, selected: Boolean = false, onClick: () -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Box(
        modifier = Modifier
            .clip(shape)
            .background(if (selected) NuPttTopBlue else Color.Transparent)
            .border(
                width = if (selected) 1.4.dp else 1.dp,
                color = if (selected) NuPttPopCyan else Color.White.copy(alpha = 0.45f),
                shape = shape
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 6.dp)
    ) {
        Text(
            text = label,
            color = if (selected) Color.White else NuPttTextSecondary,
            fontSize = 14.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
        )
    }
}

@Composable
fun CoverStoryCard(
    article: ArticleSummary,
    isRead: Boolean,
    showImage: Boolean,
    showSnippet: Boolean,
    onClick: () -> Unit,
    onBoardClick: () -> Unit
) {
    val relativeTime = remember(article.timestampSeconds) {
        PttUrlAndImageHelper.formatRelativeTime(article.timestampSeconds)
            .ifEmpty { article.dateText }
    }
    val hasThumbnail = showImage && article.coverImageUrl != null
    val cardShape = RoundedCornerShape(14.dp)

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 12.dp, vertical = 6.dp)
            .clip(cardShape)
            .background(NuPttCardBg)
            .border(1.5.dp, Color(0xFF3A4050), cardShape)
            .clickable(onClick = onClick)
    ) {
        // Right 2/3 full-bleed background image with smooth left-to-right fade so text overlaps cleanly
        if (hasThumbnail) {
            Box(
                modifier = Modifier
                    .matchParentSize()
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth(0.67f)
                        .fillMaxHeight()
                        .align(Alignment.CenterEnd)
                ) {
                    CoverBannerImage(
                        thumbnailUrl = article.coverImageUrl!!,
                        modifier = Modifier.fillMaxSize()
                    )
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(
                                Brush.horizontalGradient(
                                    colorStops = arrayOf(
                                        0.0f to NuPttCardBg,
                                        0.32f to NuPttCardBg.copy(alpha = 0.82f),
                                        0.68f to NuPttCardBg.copy(alpha = 0.28f),
                                        1.0f to Color.Black.copy(alpha = 0.15f)
                                    )
                                )
                            )
                    )
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(13.dp)
        ) {
            // Top metadata bar: board pill + author + time on left, push heat on right
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(boardBadgeColor(article.board))
                            .clickable(onClick = onBoardClick)
                            .padding(horizontal = 7.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = article.boardLabel,
                            color = Color.White,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                    Spacer(Modifier.width(7.dp))
                    Text(
                        text = article.author,
                        color = NuPttTextSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (relativeTime.isNotEmpty()) {
                        Text(
                            text = " · $relativeTime",
                            color = NuPttTextSecondary.copy(alpha = 0.85f),
                            fontSize = 12.sp,
                            maxLines = 1
                        )
                    }
                }

                if (article.pushText.isNotEmpty()) {
                    Spacer(Modifier.width(8.dp))
                    val isBoom = article.pushText == "爆"
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (hasThumbnail) Color.Black.copy(alpha = 0.62f)
                                else if (isBoom) NuPttHotRed.copy(alpha = 0.18f)
                                else NuPttPopCyan.copy(alpha = 0.14f)
                            )
                            .border(
                                1.dp,
                                if (isBoom) NuPttHotRed.copy(alpha = 0.5f) else NuPttPopCyan.copy(alpha = 0.45f),
                                RoundedCornerShape(10.dp)
                            )
                            .padding(horizontal = 8.dp, vertical = 2.dp)
                    ) {
                        Text(
                            text = article.pushText,
                            color = if (isBoom) NuPttHotRed else NuPttPopCyan,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }

            Spacer(Modifier.height(9.dp))

            // Title & snippet overlap cleanly over the faded left portion of the 2/3 image
            Text(
                text = article.title,
                color = if (isRead) NuPttTextSecondary else NuPttTextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                lineHeight = 22.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(if (hasThumbnail) 0.82f else 1f)
            )
            if (showSnippet && article.previewSnippet.isNotBlank()) {
                Spacer(Modifier.height(5.dp))
                Text(
                    text = article.previewSnippet,
                    color = if (hasThumbnail) NuPttTextPrimary.copy(alpha = 0.78f) else NuPttTextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.fillMaxWidth(if (hasThumbnail) 0.78f else 1f)
                )
            }
        }
    }
}

@Composable
private fun CoverCardBadgeBar(
    article: ArticleSummary,
    relativeTime: String,
    onBoardClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable(onClick = onBoardClick)) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(3.dp))
                    .background(boardBadgeColor(article.board))
                    .padding(horizontal = 6.dp, vertical = 2.dp)
            ) {
                Text(article.boardLabel, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(6.dp))
            Text(
                text = article.board.uppercase(Locale.ROOT),
                color = Color.White.copy(alpha = 0.92f),
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            if (article.pushText.isNotEmpty()) {
                Text(
                    text = article.pushText,
                    color = if (article.pushText == "爆") NuPttHotRed else NuPttPushYellow,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(Modifier.width(8.dp))
            }
            Text(text = relativeTime, color = Color.White.copy(alpha = 0.82f), fontSize = 12.sp)
        }
    }
}

