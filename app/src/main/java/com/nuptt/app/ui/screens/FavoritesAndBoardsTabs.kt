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
internal fun PttInternalFavoritesTab(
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
internal fun HotBoardsTabContent(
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
internal fun BoardSearchOverlay(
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
internal fun HistoryTabContent(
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

