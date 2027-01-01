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

@Composable
private fun PttInternalFavoritesTab(
    pttFavorites: List<BoardItem>,
    listState: LazyListState,
    hasSynced: Boolean,
    isSyncing: Boolean,
    loggedInUser: String?,
    liveHotBoards: List<BoardItem>,
    onSyncFromPtt: () -> Unit,
    onOpenAddFavorite: () -> Unit,
    onOpenBoard: (String) -> Unit
) {
    val liveMap = remember(liveHotBoards) { liveHotBoards.associateBy { it.name.lowercase(Locale.ROOT) } }
    val mergedFavorites = remember(pttFavorites, liveMap) {
        pttFavorites.map { fav ->
            val live = liveMap[fav.name.lowercase(Locale.ROOT)]
            if (live != null) {
                fav.copy(
                    title = live.title.ifEmpty { fav.title },
                    popularityText = live.popularityText,
                    popularityCount = live.popularityCount
                )
            } else fav
        }
    }

    Box(Modifier.fillMaxSize()) {
        when {
            isSyncing && mergedFavorites.isEmpty() -> {
                Column(modifier = Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) {
                    CircularProgressIndicator(color = Color.White)
                    Spacer(Modifier.height(12.dp))
                    Text("正在從 PTT 內部讀取「我的最愛」清單…", color = NuPttTextPrimary)
                }
            }

            !hasSynced && mergedFavorites.isEmpty() -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(Icons.Default.Star, contentDescription = null, tint = NuPttPushYellow, modifier = Modifier.size(44.dp))
                    Spacer(Modifier.height(12.dp))
                    Text("同步 PTT 帳號「我的最愛」", color = NuPttTextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "「我的最愛」取自您 PTT 帳號內的 (F)avorite 清單。\n同步一次後即會儲存在手機內，平時瀏覽無須重複登入也不會斷線！",
                        color = NuPttTextSecondary,
                        fontSize = 14.sp,
                        lineHeight = 20.sp
                    )
                    Spacer(Modifier.height(18.dp))
                    Button(onClick = onSyncFromPtt, colors = ButtonDefaults.buttonColors(containerColor = NuPttTopBlue)) {
                        Icon(Icons.Default.Refresh, contentDescription = null, tint = Color.White)
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (loggedInUser != null) "立即從 PTT 同步 ($loggedInUser)" else "登入並從 PTT 同步我的最愛",
                            color = Color.White
                        )
                    }
                }
            }

            else -> {
                Column(Modifier.fillMaxSize()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(Color(0xFF161922))
                            .padding(horizontal = 14.dp, vertical = 6.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("PTT 我的最愛（${mergedFavorites.size} 個看板）", color = NuPttTextSecondary, fontSize = 12.sp)
                        TextButton(
                            enabled = !isSyncing,
                            onClick = onSyncFromPtt,
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 2.dp)
                        ) {
                            if (isSyncing) {
                                CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = NuPttPopCyan)
                            } else {
                                Icon(Icons.Default.Refresh, contentDescription = null, tint = NuPttPopCyan, modifier = Modifier.size(15.dp))
                            }
                            Spacer(Modifier.width(4.dp))
                            Text("同步 PTT 最愛", color = NuPttPopCyan, fontSize = 12.sp)
                        }
                    }
                    HorizontalDivider(color = NuPttDivider, thickness = 0.6.dp)

                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 80.dp)
                    ) {
                        items(mergedFavorites, key = { it.name }) { board ->
                            NuPttBoardRow(board = board, showHeart = false, onClick = { onOpenBoard(board.name) })
                            HorizontalDivider(color = NuPttDivider, thickness = 0.6.dp)
                        }
                    }
                }
            }
        }

        FloatingActionButton(
            onClick = onOpenAddFavorite,
            containerColor = Color(0xFF6A4FB6),
            contentColor = Color.White,
            shape = CircleShape,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(20.dp)
        ) {
            Icon(Icons.Default.Add, contentDescription = "新增至 PTT 我的最愛")
        }
    }
}

@Composable
private fun HotBoardsTabContent(
    isLoading: Boolean,
    listState: LazyListState,
    hotBoards: List<BoardItem>,
    pttFavorites: List<BoardItem>,
    onOpenBoard: (String) -> Unit,
    onRetry: () -> Unit
) {
    if (isLoading && hotBoards.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            CircularProgressIndicator(color = Color.White)
        }
        return
    }
    if (hotBoards.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Button(onClick = onRetry) { Text("重新讀取熱門看板") }
        }
        return
    }

    LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
        items(hotBoards, key = { it.name }) { board ->
            val inFav = pttFavorites.any { it.name.equals(board.name, ignoreCase = true) }
            NuPttBoardRow(board = board, showHeart = inFav, onClick = { onOpenBoard(board.name) })
            HorizontalDivider(color = NuPttDivider, thickness = 0.6.dp)
        }
    }
}

@Composable
private fun BoardSearchOverlay(
    query: String,
    matches: List<BoardItem>,
    pttFavorites: List<BoardItem>,
    onOpenBoard: (String) -> Unit
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(NuPttBgDark)
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onOpenBoard(query) }
                    .padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(Icons.Default.Search, contentDescription = null, tint = NuPttPopCyan)
                Spacer(Modifier.width(10.dp))
                Text("直接前往看板「$query」", color = NuPttPopCyan, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
            HorizontalDivider(color = NuPttDivider)
        }
        items(matches, key = { it.name }) { board ->
            val inFav = pttFavorites.any { it.name.equals(board.name, ignoreCase = true) }
            NuPttBoardRow(board = board, showHeart = inFav, onClick = { onOpenBoard(board.name) })
            HorizontalDivider(color = NuPttDivider, thickness = 0.6.dp)
        }
    }
}

@Composable
fun NuPttBoardRow(
    board: BoardItem,
    showHeart: Boolean,
    onClick: () -> Unit
) {
    val popDisplay = when {
        board.popularityCount >= 2000 || board.popularityText == "爆" -> "爆"
        board.popularityCount >= 500 || board.popularityText.equals("HOT", true) -> "HOT"
        else -> board.popularityText
    }
    val popColor = when (popDisplay) {
        "爆" -> NuPttHotRed
        "HOT" -> NuPttHotOrange
        else -> NuPttPopCyan
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(board.name, color = NuPttTextPrimary, fontSize = 19.sp, fontWeight = FontWeight.Medium)
                if (showHeart) {
                    Spacer(Modifier.width(6.dp))
                    Icon(Icons.Default.Favorite, contentDescription = null, tint = NuPttHotRed, modifier = Modifier.size(16.dp))
                }
            }
            Spacer(Modifier.height(3.dp))
            Text(
                text = board.title.ifEmpty { "[${board.chineseTag}]" },
                color = NuPttTextSecondary,
                fontSize = 13.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }

        if (popDisplay.isNotEmpty() && popDisplay != "0") {
            Text(popDisplay, color = popColor, fontSize = 14.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun HistoryTabContent(
    history: List<ArticleSummary>,
    listState: LazyListState,
    onOpenArticle: (ArticleSummary) -> Unit,
    onClearHistory: () -> Unit
) {
    if (history.isEmpty()) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text("尚無閱讀紀錄", color = NuPttTextSecondary, fontSize = 14.sp)
        }
        return
    }
    Column(Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("最近瀏覽 (${history.size})", color = NuPttTextSecondary, fontSize = 13.sp)
            TextButton(onClick = onClearHistory) { Text("清除紀錄", color = NuPttHotRed, fontSize = 13.sp) }
        }
        HorizontalDivider(color = NuPttDivider)
        LazyColumn(state = listState, modifier = Modifier.fillMaxSize()) {
            items(history, key = { it.url }) { item ->
                NuPttBoardArticleRow(article = item, isRead = false, showBoardPrefix = true, onClick = { onOpenArticle(item) })
                HorizontalDivider(color = NuPttDivider, thickness = 0.6.dp)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun NuPttBoardArticleRow(
    article: ArticleSummary,
    isRead: Boolean,
    showBoardPrefix: Boolean,
    onClick: () -> Unit,
    onLongClick: (() -> Unit)? = null
) {
    val haptic = LocalHapticFeedback.current
    val isAnnouncement = article.isPinned || article.category == "公告"
    val catColor = when {
        isAnnouncement -> Color(0xFF26A69A)
        isRead -> Color(0xFF6B7280)
        else -> NuPttTextSecondary
    }
    val titleColor = if (isRead) Color(0xFF7B8290) else NuPttTextPrimary
    val pushColor = when {
        article.pushText == "爆" -> NuPttHotRed
        article.pushScore >= 30 -> NuPttPushYellow
        article.pushScore >= 10 -> NuPttHotOrange
        else -> NuPttTextSecondary
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(
                if (onLongClick != null) {
                    Modifier.combinedClickable(
                        onClick = onClick,
                        onLongClick = {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            onLongClick()
                        }
                    )
                } else {
                    Modifier.clickable(onClick = onClick)
                }
            )
            .padding(horizontal = 14.dp, vertical = 11.dp)
    ) {
        Row(verticalAlignment = Alignment.Top) {
            val tagText = when {
                showBoardPrefix -> article.boardLabel
                article.category.isNotEmpty() -> article.category
                else -> ""
            }
            if (tagText.isNotEmpty()) {
                Text(
                    text = tagText,
                    color = if (showBoardPrefix) NuPttPopCyan else catColor,
                    fontSize = 15.sp,
                    fontWeight = if (isAnnouncement) FontWeight.Bold else FontWeight.Medium,
                    modifier = Modifier.padding(end = 8.dp, top = 1.dp)
                )
            }
            Text(
                text = article.cleanTitle.ifEmpty { article.title },
                color = titleColor,
                fontSize = 17.sp,
                lineHeight = 23.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
        }

        Spacer(Modifier.height(6.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (article.pushText.isNotEmpty()) {
                    Text(article.pushText, color = pushColor, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(8.dp))
                }
                Icon(Icons.Default.Person, contentDescription = null, tint = NuPttTextSecondary.copy(alpha = 0.7f), modifier = Modifier.size(14.dp))
                Spacer(Modifier.width(3.dp))
                Text(article.author, color = NuPttTextSecondary, fontSize = 13.sp)
            }

            Row(verticalAlignment = Alignment.CenterVertically) {
                if (article.mark.isNotEmpty()) {
                    Text(
                        text = article.mark,
                        color = if (article.mark == "M") Color(0xFF80CBC4) else NuPttTextSecondary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.width(5.dp))
                }
                Text(article.dateText, color = NuPttTextSecondary, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun MoreTabContent(
    loggedInUser: String?,
    connectionMode: PttConnectionMode,
    hotRankingMode: HotRankingMode,
    cloudImageProxyEnabled: Boolean,
    articleFontSizeSp: Int,
    uiFontScalePreset: UiFontScalePreset = UiFontScalePreset.NORMAL,
    bookmarkCount: Int,
    trackedCount: Int,
    historyCount: Int,
    onRequestLogin: () -> Unit,
    onLogout: () -> Unit,
    onSelectConnectionMode: (PttConnectionMode) -> Unit,
    onSelectHotRankingMode: (HotRankingMode) -> Unit,
    onToggleCloudImageProxy: (Boolean) -> Unit,
    onOpenBookmarks: () -> Unit,
    onOpenTracked: () -> Unit,
    onOpenMailInbox: () -> Unit,
    onOpenCoverSettings: () -> Unit,
    onChangeFontSizeSp: (Int) -> Unit,
    onSelectUiFontScalePreset: (UiFontScalePreset) -> Unit = {},
    onClearHistory: () -> Unit,
    onClearCache: () -> Unit,
    onExportProfile: () -> Unit = {},
    onImportProfile: () -> Unit = {},
    isCheckingUpdate: Boolean = false,
    onCheckForUpdate: () -> Unit = {}
) {
    val activeConnectionMode = if (loggedInUser == null) PttConnectionMode.WEB_ONLY else connectionMode

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp)
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(NuPttCardBg)
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(NuPttTopBlue),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(Icons.Default.AccountCircle, contentDescription = null, tint = Color.White, modifier = Modifier.size(28.dp))
                }
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = loggedInUser ?: "訪客模式（點擊右側登入 PTT）",
                        color = NuPttTextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = when {
                            loggedInUser == null -> "目前為 🌐 Web 純網頁模式（登入後可切換「混合」或「純 PTT」）"
                            activeConnectionMode == PttConnectionMode.PTT_ONLY -> "📡 純 PTT 模式：看板與文章直接連線 PTT 主機讀取"
                            activeConnectionMode == PttConnectionMode.DUAL_CHANNEL -> "⚡ 混合模式：網頁版 ＋ PTT 主機雙通道即時互補中"
                            else -> "🌐 Web 模式：已登入 PTT，目前僅使用網頁版讀取"
                        },
                        color = if (activeConnectionMode != PttConnectionMode.WEB_ONLY) NuPttPopCyan else NuPttTextSecondary,
                        fontSize = 12.sp
                    )
                }
                if (loggedInUser != null) {
                    IconButton(onClick = onLogout) {
                        Icon(Icons.AutoMirrored.Filled.Logout, contentDescription = "登出", tint = NuPttHotRed)
                    }
                } else {
                    TextButton(onClick = onRequestLogin) {
                        Icon(Icons.AutoMirrored.Filled.Login, contentDescription = null, tint = NuPttPopCyan, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("登入", color = NuPttPopCyan)
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // ---- Hot Ranking Mode Selector (激進 / 標準 / 緩慢) ----
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(NuPttCardBg)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.LocalFireDepartment,
                            contentDescription = null,
                            tint = NuPttHotOrange,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("熱門文章排序演算法", color = NuPttTextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    }
                    Text(hotRankingMode.label, color = NuPttPopCyan, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    HotRankingMode.entries.forEach { mode ->
                        val selected = mode == hotRankingMode
                        val modePrefix = when (mode) {
                            HotRankingMode.AGGRESSIVE -> "🔥"
                            HotRankingMode.STANDARD -> "⚖️"
                            HotRankingMode.SLOW -> "🐢"
                            HotRankingMode.UNIFIED -> "🧭"
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) NuPttTopBlue else Color(0xFF1A1D24))
                                .border(
                                    width = 1.dp,
                                    color = if (selected) NuPttPopCyan.copy(alpha = 0.7f) else NuPttDivider,
                                    shape = RoundedCornerShape(8.dp)
                                )
                                .clickable { onSelectHotRankingMode(mode) }
                                .padding(vertical = 8.dp, horizontal = 2.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "$modePrefix ${mode.label}",
                                color = if (selected) Color.White else NuPttTextSecondary,
                                fontSize = 12.sp,
                                maxLines = 1,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = hotRankingMode.subtitle,
                    color = NuPttTextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }

            Spacer(Modifier.height(10.dp))

            // ---- 3-Way Connection Mode Selector (Web / 混合 / 純 PTT) ----
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(NuPttCardBg)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Default.Bolt,
                            contentDescription = null,
                            tint = if (activeConnectionMode != PttConnectionMode.WEB_ONLY) NuPttPopCyan else NuPttTextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("Web / 連線 PTT 模式", color = NuPttTextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    }
                    Text(activeConnectionMode.label, color = NuPttPopCyan, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    PttConnectionMode.entries.forEach { mode ->
                        val selected = mode == activeConnectionMode
                        val modePrefix = when (mode) {
                            PttConnectionMode.WEB_ONLY -> "🌐 "
                            PttConnectionMode.DUAL_CHANNEL -> "⚡ "
                            PttConnectionMode.PTT_ONLY -> "📡 "
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (selected) NuPttTopBlue else Color(0xFF1A1D24))
                                .border(
                                    width = 1.dp,
                                    color = if (selected) NuPttPopCyan.copy(alpha = 0.7f) else NuPttDivider,
                                    shape = RoundedCornerShape(8.dp)
                                )
                                .clickable { onSelectConnectionMode(mode) }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "$modePrefix${mode.label}",
                                color = if (selected) Color.White else NuPttTextSecondary,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    text = activeConnectionMode.subtitle,
                    color = NuPttTextSecondary,
                    fontSize = 12.sp,
                    lineHeight = 17.sp
                )
            }

            Spacer(Modifier.height(10.dp))

            // ---- Optional Cloud Image Proxy Toggle (Default OFF) ----
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(NuPttCardBg)
                    .clickable { onToggleCloudImageProxy(!cloudImageProxyEnabled) }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Default.Speed,
                    contentDescription = null,
                    tint = if (cloudImageProxyEnabled) NuPttPopCyan else NuPttTextSecondary,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("雲端極速縮圖代理", color = NuPttTextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = "經由 Cloudflare 節點將靜態圖即時轉 WebP 加速（不影響 GIF，失敗自動退回直連）",
                        color = NuPttTextSecondary,
                        fontSize = 12.sp,
                        lineHeight = 17.sp
                    )
                }
                Spacer(Modifier.width(8.dp))
                Switch(
                    checked = cloudImageProxyEnabled,
                    onCheckedChange = onToggleCloudImageProxy
                )
            }

            Spacer(Modifier.height(10.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(NuPttCardBg)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.FormatSize, contentDescription = null, tint = NuPttTextPrimary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("介面字體大小", color = NuPttTextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    }
                    Text(
                        "${uiFontScalePreset.label}（${uiFontScalePreset.multiplier}x）",
                        color = NuPttPopCyan,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    UiFontScalePreset.entries.forEach { preset ->
                        val selected = preset == uiFontScalePreset
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(8.dp))
                                .background(
                                    if (selected) NuPttPopCyan.copy(alpha = 0.2f)
                                    else NuPttElevatedBg
                                )
                                .border(
                                    1.dp,
                                    if (selected) NuPttPopCyan else NuPttDivider,
                                    RoundedCornerShape(8.dp)
                                )
                                .clickable { onSelectUiFontScalePreset(preset) }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = preset.label,
                                color = if (selected) NuPttPopCyan else NuPttTextPrimary,
                                fontSize = 13.sp,
                                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium
                            )
                        }
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(NuPttCardBg)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.FormatSize, contentDescription = null, tint = NuPttTextPrimary, modifier = Modifier.size(20.dp))
                        Spacer(Modifier.width(10.dp))
                        Text("內文與推文字體大小", color = NuPttTextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                    }
                    Text("${articleFontSizeSp}sp", color = NuPttPopCyan, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
                Slider(
                    value = articleFontSizeSp.toFloat(),
                    onValueChange = { onChangeFontSizeSp(it.toInt()) },
                    valueRange = 15f..22f,
                    steps = 6
                )
            }

            Spacer(Modifier.height(8.dp))

            MoreMenuRow(Icons.Default.Mail, "站內信箱（私訊）", "查看收件匣、回覆與寄送 PTT 站內信", onOpenMailInbox)
            MoreMenuRow(Icons.Default.Bookmark, "收集冊", "已收藏 $bookmarkCount 篇文章", onOpenBookmarks)
            MoreMenuRow(Icons.Default.TrackChanges, "推文追蹤", "追蹤中 $trackedCount 篇文章", onOpenTracked)
            MoreMenuRow(Icons.Default.Newspaper, "編輯自選熱門看板", "勾選自選熱門看板或重設個人化設定", onOpenCoverSettings)
            MoreMenuRow(Icons.Default.FileUpload, "匯出個人設定檔", "儲存帳號 ID、字體、自選熱門順序與個人資料（不含密碼）", onExportProfile)
            MoreMenuRow(Icons.Default.FileDownload, "匯入個人設定檔", "從 .json 備份檔還原設定並覆蓋目前資料", onImportProfile)
            MoreMenuRow(Icons.Default.DeleteSweep, "清除歷史紀錄", "目前已記錄 $historyCount 篇瀏覽文章", onClearHistory)
            MoreMenuRow(Icons.Default.CleaningServices, "清除圖片與網頁快取", "釋放本機高畫質縮圖快取空間", onClearCache)
            MoreMenuRow(
                Icons.Default.SystemUpdate,
                if (isCheckingUpdate) "檢查更新中…" else "檢查更新",
                "目前版本 v${BuildConfig.VERSION_NAME}",
                onCheckForUpdate
            )
            MoreMenuRow(Icons.Default.Info, "關於 NuPTT v${BuildConfig.VERSION_NAME}", "零廣告・無背景排程・發文編輯刪文與私訊・三段熱門演算法・Web/混合/純PTT三段連線", {})
        }
    }
}

@Composable
private fun MoreMenuRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 11.dp, horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(icon, contentDescription = null, tint = NuPttTextPrimary, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(14.dp))
        Column {
            Text(title, color = NuPttTextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = NuPttTextSecondary, fontSize = 12.sp)
        }
    }
}
