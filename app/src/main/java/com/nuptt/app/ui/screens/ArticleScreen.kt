package com.nuptt.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.filled.AddComment
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Forum
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Mail
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.ThumbUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuptt.app.data.AnsiBoardModeDetector
import com.nuptt.app.data.IndirectImageLinkResolver
import com.nuptt.app.data.PttUrlAndImageHelper
import com.nuptt.app.data.ResolvedImageLink
import com.nuptt.app.model.AnsiSpan
import com.nuptt.app.model.ArticleBlock
import com.nuptt.app.model.ArticleDetail
import com.nuptt.app.model.ArticleSummary
import com.nuptt.app.model.PushComment
import com.nuptt.app.model.PushFilterMode
import com.nuptt.app.ui.ArticleScreenState
import com.nuptt.app.ui.components.ArticleBitmapCache
import com.nuptt.app.ui.components.InlineCompressedImage
import com.nuptt.app.ui.components.LocalArticleBitmapCache
import com.nuptt.app.ui.components.LocalCloudImageProxyEnabled
import com.nuptt.app.ui.components.YoutubeStaticPreviewCard
import com.nuptt.app.ui.components.prefetchInlineImage
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import com.nuptt.app.ui.theme.NuPttArticleHeaderBg
import com.nuptt.app.ui.theme.NuPttCardBg
import com.nuptt.app.ui.theme.NuPttDivider
import com.nuptt.app.ui.theme.NuPttHotRed
import com.nuptt.app.ui.theme.NuPttLinkBlue
import com.nuptt.app.ui.theme.NuPttPopCyan
import com.nuptt.app.ui.theme.NuPttPushYellow
import com.nuptt.app.ui.theme.NuPttQuoteGreen
import com.nuptt.app.ui.theme.NuPttReaderBlack
import com.nuptt.app.ui.theme.NuPttTextPrimary
import com.nuptt.app.ui.theme.NuPttTextSecondary
import com.nuptt.app.ui.theme.NuPttTopBlue
import com.nuptt.app.ui.theme.NuPttTopBlueDark
import com.nuptt.app.ui.theme.ProvideBaseFontScale
import kotlinx.coroutines.launch
import kotlinx.coroutines.yield

private val FORWARDED_BOARD_REGEX = Regex("""本文轉錄自\s+([A-Za-z0-9_\-.]+)\s+看板""")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArticleDetailScreen(
    articleState: ArticleScreenState,
    listState: LazyListState = rememberLazyListState(),
    articleFontSizeSp: Int,
    isBookmarked: Boolean,
    isLoggedIn: Boolean = false,
    loggedInUser: String? = null,
    isActionBusy: Boolean = false,
    onBack: () -> Unit,
    onOpenBoard: (String) -> Unit,
    onSearchThread: (board: String, baseTitle: String) -> Unit,
    onSearchAuthor: (board: String, authorId: String) -> Unit,
    onChangeFontSizeSp: (Int) -> Unit,
    onToggleBookmark: () -> Unit,
    onOpenFullscreenImage: (originalUrl: String, previewThumbnailUrl: String?) -> Unit,
    onRequestLogin: () -> Unit = {},
    onRequestPush: (ArticleDetail) -> Unit,
    onRequestReply: (ArticleDetail) -> Unit,
    onSendMailToUser: (recipientId: String, initialTitle: String) -> Unit = { _, _ -> },
    onEditArticleTitle: (ArticleSummary, String) -> Unit = { _, _ -> },
    onEditArticleBody: (ArticleSummary) -> Unit = {},
    onDeleteArticle: (ArticleSummary) -> Unit = {},
    onPullRefresh: () -> Unit,
    onLoadLatestPushes: () -> Unit = onPullRefresh,
    onToggleLiveAutoFollow: () -> Unit = {},
    onSilentLiveFollowTick: () -> Unit = {},
    onClearUnseenNewPushes: () -> Unit = {},
    onRetry: () -> Unit
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    val detail = articleState.detail
    var moreMenuExpanded by remember { mutableStateOf(false) }
    var showFontDialog by remember { mutableStateOf(false) }
    var showEditTitleDialog by remember { mutableStateOf(false) }
    var showDeleteConfirmDialog by remember { mutableStateOf(false) }
    var pushFilter by remember { mutableStateOf(PushFilterMode.ALL) }
    var selectedPushUser by remember { mutableStateOf<String?>(null) }
    val autoBoardMode = remember(detail?.url, detail?.blocks) {
        detail != null && AnsiBoardModeDetector.shouldUseBoardMode(detail.blocks)
    }
    var useBoardMode by remember(detail?.url, autoBoardMode) { mutableStateOf(autoBoardMode) }

    val effectiveAuthorId = detail?.authorId?.takeIf { it.isNotBlank() && it != "未知作者" }
        ?: articleState.summary.author
    val isOwnArticle = !loggedInUser.isNullOrBlank() &&
        effectiveAuthorId.equals(loggedInUser, ignoreCase = true) &&
        !articleState.summary.isPinned

    val forwardedBoard = remember(detail) {
        detail?.originLines?.firstNotNullOfOrNull { line ->
            FORWARDED_BOARD_REGEX.find(line)?.groupValues?.get(1)
        }
    }

    val filteredPushes = remember(detail, pushFilter) {
        val all = detail?.pushes.orEmpty()
        when (pushFilter) {
            PushFilterMode.ALL -> all
            PushFilterMode.AUTHOR_ONLY -> all.filter {
                !it.isGapMarker && detail != null && it.userId.equals(detail.authorId, ignoreCase = true)
            }
            PushFilterMode.PUSH_ONLY -> all.filter { !it.isGapMarker && it.tag == "推" }
            PushFilterMode.BOO_ONLY -> all.filter { !it.isGapMarker && it.tag == "噓" }
            PushFilterMode.WITH_IMAGE -> all.filter { !it.isGapMarker && it.imageUrls.isNotEmpty() }
        }
    }
    val totalPushCount = remember(detail) {
        detail?.pushes?.count { !it.isGapMarker } ?: 0
    }
    val visiblePushCount = remember(filteredPushes) {
        filteredPushes.count { !it.isGapMarker }
    }

    suspend fun scrollToNewestPushBottom() {
        withFrameNanos { }
        val total = listState.layoutInfo.totalItemsCount
        if (total <= 0) return
        val lastIdx = total - 1
        val currentLastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
        if (lastIdx - currentLastVisible > 20) {
            listState.scrollToItem((lastIdx - 8).coerceAtLeast(0))
        }
        listState.animateScrollToItem(index = lastIdx, scrollOffset = 10_000)
    }

    LaunchedEffect(articleState.scrollToLatestPushToken) {
        if (articleState.scrollToLatestPushToken > 0) {
            yield()
            scrollToNewestPushBottom()
        }
    }

    LaunchedEffect(articleState.isLiveAutoFollow) {
        if (articleState.isLiveAutoFollow) {
            while (true) {
                delay(12_000L)
                onSilentLiveFollowTick()
            }
        }
    }

    LaunchedEffect(listState, articleState.unseenNewPushCount) {
        if (articleState.unseenNewPushCount > 0) {
            snapshotFlow {
                val info = listState.layoutInfo
                val lastVisible = info.visibleItemsInfo.lastOrNull()?.index ?: -1
                info.totalItemsCount > 0 && lastVisible >= info.totalItemsCount - 2
            }.distinctUntilChanged().collect { nearBottom ->
                if (nearBottom) {
                    onClearUnseenNewPushes()
                }
            }
        }
    }

    val commentHeaderIndex = remember(detail, forwardedBoard) {
        if (detail == null) 0
        else 2 + (if (forwardedBoard != null) 1 else 0) + detail.blocks.size + 1
    }

    // Article-scoped pinned ImageBitmap cache + prefetching:
    // - Once an image finishes loading, its decoded ImageBitmap is pinned for the lifetime of this article
    //   so scrolling up & down renders synchronously on Frame 0 (zero flash / zero blank frame).
    // - Prefetch downloads are only disposed when leaving this article, never cancelled by scrolling past.
    val useCloudProxy = LocalCloudImageProxyEnabled.current
    val articleBitmapCache = remember(detail?.url, useCloudProxy) { ArticleBitmapCache(maxEntries = 30) }
    val prefetchedUrls = remember(detail?.url, useCloudProxy) { HashSet<String>() }
    val articlePrefetchDisposables = remember(detail?.url, useCloudProxy) {
        mutableListOf<coil.request.Disposable>()
    }

    DisposableEffect(detail?.url, useCloudProxy) {
        onDispose {
            articlePrefetchDisposables.forEach { it.dispose() }
            articlePrefetchDisposables.clear()
            articleBitmapCache.clear()
        }
    }

    LaunchedEffect(detail?.url, detail?.blocks?.size, useCloudProxy) {
        val d = detail ?: return@LaunchedEffect
        d.blocks.filterIsInstance<ArticleBlock.InlineImage>()
            .take(8)
            .forEach { img ->
                if (prefetchedUrls.add(img.originalUrl)) {
                    prefetchInlineImage(context, img.thumbnailUrl, img.originalUrl, useCloudProxy, articleBitmapCache)
                        ?.let { articlePrefetchDisposables.add(it) }
                }
            }
    }

    LaunchedEffect(detail?.url, filteredPushes.size, useCloudProxy) {
        val d = detail ?: return@LaunchedEffect
        val blocksStartIdx = 2 + (if (forwardedBoard != null) 1 else 0)
        val pushesStartIdx = commentHeaderIndex + 1
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }
            .distinctUntilChanged()
            .collect { lastVisibleIdx ->
                val lookaheadEnd = lastVisibleIdx + 8
                // Prefetch upcoming body images
                val blockFrom = (lastVisibleIdx - blocksStartIdx).coerceAtLeast(0)
                val blockTo = (lookaheadEnd - blocksStartIdx).coerceAtMost(d.blocks.lastIndex)
                for (i in blockFrom..blockTo) {
                    val blk = d.blocks.getOrNull(i)
                    if (blk is ArticleBlock.InlineImage && prefetchedUrls.add(blk.originalUrl)) {
                        prefetchInlineImage(context, blk.thumbnailUrl, blk.originalUrl, useCloudProxy, articleBitmapCache)
                            ?.let { articlePrefetchDisposables.add(it) }
                    }
                }
                // Prefetch upcoming push comment images
                val pushFrom = (lastVisibleIdx - pushesStartIdx).coerceAtLeast(0)
                val pushTo = (lookaheadEnd - pushesStartIdx).coerceAtMost(filteredPushes.lastIndex)
                for (i in pushFrom..pushTo) {
                    val push = filteredPushes.getOrNull(i) ?: continue
                    for (imgUrl in push.imageUrls) {
                        if (prefetchedUrls.add(imgUrl)) {
                            prefetchInlineImage(
                                context = context,
                                thumbnailUrl = PttUrlAndImageHelper.toThumbnailUrl(imgUrl),
                                originalUrl = imgUrl,
                                useCloudProxy = useCloudProxy,
                                bitmapCache = articleBitmapCache
                            )?.let { articlePrefetchDisposables.add(it) }
                        }
                    }
                }
            }
    }

    val bodyFont = articleFontSizeSp.sp
    val bodyLineHeight = (articleFontSizeSp * 1.52f).sp

    CompositionLocalProvider(LocalArticleBitmapCache provides articleBitmapCache) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NuPttReaderBlack)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(NuPttTopBlue)
                .statusBarsPadding()
                .height(50.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回上一層", tint = Color.White)
            }
            Spacer(Modifier.weight(1f))
            if (detail != null) {
                IconButton(onClick = { onRequestPush(detail) }) {
                    Icon(Icons.Default.AddComment, contentDescription = "推/噓文", tint = Color.White)
                }
                IconButton(onClick = { coroutineScope.launch { scrollToNewestPushBottom() } }) {
                    Icon(Icons.Default.ArrowDownward, contentDescription = "直達最新推文", tint = Color.White)
                }
            }
            IconButton(onClick = onToggleBookmark) {
                Icon(
                    imageVector = if (isBookmarked) Icons.Default.Bookmark else Icons.Default.BookmarkBorder,
                    contentDescription = "收藏",
                    tint = if (isBookmarked) NuPttPushYellow else Color.White
                )
            }
            Box {
                IconButton(onClick = { moreMenuExpanded = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "更多", tint = Color.White)
                }
                DropdownMenu(
                    expanded = moreMenuExpanded,
                    onDismissRequest = { moreMenuExpanded = false },
                    containerColor = NuPttCardBg
                ) {
                    if (detail != null) {
                        DropdownMenuItem(
                            text = { Text("跳至第 1 則推文", color = NuPttTextPrimary) },
                            onClick = {
                                moreMenuExpanded = false
                                coroutineScope.launch { listState.animateScrollToItem(commentHeaderIndex) }
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("查看同標題系列文", color = NuPttTextPrimary) },
                            onClick = {
                                moreMenuExpanded = false
                                val base = PttUrlAndImageHelper.extractThreadBaseTitle(detail.title)
                                if (base.isNotEmpty()) onSearchThread(detail.board, base)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("回覆文章（回文）", color = NuPttTextPrimary) },
                            onClick = {
                                moreMenuExpanded = false
                                onRequestReply(detail)
                            }
                        )
                        if (detail.authorId.isNotEmpty() && detail.authorId != "未知作者") {
                            DropdownMenuItem(
                                text = { Text("寄站內信給作者 (${detail.authorId})", color = NuPttTextPrimary) },
                                onClick = {
                                    moreMenuExpanded = false
                                    val subj = "Re: ${detail.title.removePrefix("Re: ").trim()}"
                                    onSendMailToUser(detail.authorId, subj)
                                }
                            )
                        }
                    }
                    if (isOwnArticle) {
                        HorizontalDivider(color = NuPttDivider, thickness = 0.6.dp)
                        DropdownMenuItem(
                            text = { Text("編輯文章", color = NuPttPopCyan, fontWeight = FontWeight.Medium) },
                            onClick = {
                                moreMenuExpanded = false
                                onEditArticleBody(articleState.summary)
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("修改標題", color = NuPttTextPrimary) },
                            onClick = {
                                moreMenuExpanded = false
                                showEditTitleDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("刪除文章", color = NuPttHotRed, fontWeight = FontWeight.Medium) },
                            onClick = {
                                moreMenuExpanded = false
                                showDeleteConfirmDialog = true
                            }
                        )
                        HorizontalDivider(color = NuPttDivider, thickness = 0.6.dp)
                    }
                    DropdownMenuItem(
                        text = { Text("調整字體大小 (${articleFontSizeSp}sp)", color = NuPttTextPrimary) },
                        onClick = {
                            moreMenuExpanded = false
                            showFontDialog = true
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("分享文章連結", color = NuPttTextPrimary) },
                        onClick = {
                            moreMenuExpanded = false
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(
                                    Intent.EXTRA_TEXT,
                                    "${detail?.title ?: articleState.summary.title}\n${articleState.summary.url}"
                                )
                            }
                            context.startActivity(Intent.createChooser(shareIntent, "分享 PTT 文章"))
                        }
                    )
                    DropdownMenuItem(
                        text = { Text("用瀏覽器開啟網頁版", color = NuPttTextPrimary) },
                        onClick = {
                            moreMenuExpanded = false
                            runCatching {
                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(articleState.summary.url)))
                            }
                        }
                    )
                }
            }
        }

        if (articleState.isSyncingLiveBbs || isActionBusy) {
            LinearProgressIndicator(
                color = NuPttPopCyan,
                trackColor = NuPttTopBlueDark,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
            )
        }

        when {
            articleState.isLoading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color.White)
                }
            }

            articleState.error != null || detail == null -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                        Text(articleState.error ?: "讀取失敗", color = NuPttTextPrimary)
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = onRetry) { Text("重試") }
                    }
                }
            }

            else -> {
                ProvideBaseFontScale {
                PullToRefreshBox(
                    isRefreshing = articleState.isRefreshing,
                    onRefresh = onPullRefresh,
                    modifier = Modifier.fillMaxSize()
                ) {
                    SelectionContainer {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 36.dp)
                        ) {
                            item(key = "article_header") {
                                val compactTime = remember(detail.postTime) {
                                    PttUrlAndImageHelper.formatCompactPostTime(detail.postTime)
                                }
                                val displayTitle = remember(detail.title, articleState.summary.title) {
                                    detail.title.takeIf { it.isNotBlank() && it != "(無標題)" }
                                        ?: articleState.summary.title.ifBlank { detail.title }
                                }
                                val authorId = remember(detail.author, articleState.summary.author) {
                                    PttUrlAndImageHelper.extractAuthorId(detail.author)
                                        .takeIf { it.isNotBlank() && it != "未知作者" }
                                        ?: articleState.summary.author.ifBlank { detail.author }
                                }
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(NuPttArticleHeaderBg)
                                        .padding(horizontal = 14.dp, vertical = 10.dp)
                                ) {
                                    Text(
                                        text = displayTitle,
                                        color = Color.White,
                                        fontSize = 19.sp,
                                        fontWeight = FontWeight.Bold,
                                        lineHeight = 25.sp
                                    )
                                    Spacer(Modifier.height(7.dp))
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
                                                    .clip(RoundedCornerShape(5.dp))
                                                    .background(NuPttTopBlue)
                                                    .clickable { onOpenBoard(detail.board) }
                                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                            ) {
                                                Text(
                                                    text = detail.board.lowercase(),
                                                    color = Color.White,
                                                    fontSize = 11.sp,
                                                    fontWeight = FontWeight.SemiBold,
                                                    maxLines = 1
                                                )
                                            }
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = buildString {
                                                    append(authorId)
                                                    if (compactTime.isNotEmpty()) {
                                                        append(" · ")
                                                        append(compactTime)
                                                    }
                                                },
                                                color = NuPttTextSecondary,
                                                fontSize = 12.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (detail.aid != null) {
                                            Spacer(Modifier.width(6.dp))
                                            Text(
                                                text = detail.aid,
                                                color = NuPttTextSecondary.copy(alpha = 0.85f),
                                                fontSize = 11.sp,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }

                            item(key = "thread_author_bar") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(Color(0xFF0E1428))
                                        .padding(horizontal = 14.dp, vertical = 7.dp),
                                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(14.dp))
                                            .border(1.dp, NuPttPopCyan.copy(alpha = 0.55f), RoundedCornerShape(14.dp))
                                            .clickable {
                                                val base = PttUrlAndImageHelper.extractThreadBaseTitle(detail.title)
                                                if (base.isNotEmpty()) onSearchThread(detail.board, base)
                                            }
                                            .padding(horizontal = 11.dp, vertical = 4.dp)
                                    ) {
                                        Text("同標題系列文", color = NuPttPopCyan, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                    }

                                    if (detail.authorId.isNotEmpty() && detail.authorId != "未知作者") {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(14.dp))
                                                .border(1.dp, NuPttTextSecondary.copy(alpha = 0.45f), RoundedCornerShape(14.dp))
                                                .clickable { onSearchAuthor(detail.board, detail.authorId) }
                                                .padding(horizontal = 11.dp, vertical = 4.dp)
                                        ) {
                                            Text("同板 ${detail.authorId} 的文章", color = NuPttTextSecondary, fontSize = 12.sp)
                                        }
                                    }

                                    if (autoBoardMode || useBoardMode) {
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(14.dp))
                                                .background(if (useBoardMode) NuPttPopCyan.copy(alpha = 0.18f) else Color.Transparent)
                                                .border(
                                                    1.dp,
                                                    if (useBoardMode) NuPttPopCyan else NuPttTextSecondary.copy(alpha = 0.45f),
                                                    RoundedCornerShape(14.dp)
                                                )
                                                .clickable { useBoardMode = !useBoardMode }
                                                .padding(horizontal = 11.dp, vertical = 4.dp)
                                        ) {
                                            Text(
                                                text = if (useBoardMode) "純淨閱讀" else "看板模式",
                                                color = if (useBoardMode) NuPttPopCyan else NuPttTextSecondary,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Medium
                                            )
                                        }
                                    }
                                }
                            }

                            if (forwardedBoard != null) {
                                item(key = "forwarded_jump") {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(horizontal = 14.dp, vertical = 8.dp)
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(NuPttCardBg)
                                            .clickable { onOpenBoard(forwardedBoard) }
                                            .padding(vertical = 10.dp),
                                        contentAlignment = Alignment.Center
                                    ) {
                                        Text("前往轉錄原看板：$forwardedBoard", color = NuPttTextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                                    }
                                }
                            }

                            if (useBoardMode) {
                                item(key = "ansi_board_mode_body") {
                                    com.nuptt.app.ui.components.AnsiTerminalBoardView(
                                        blocks = detail.blocks,
                                        onOpenFullscreenImage = onOpenFullscreenImage
                                    )
                                }
                            } else {
                            itemsIndexed(
                                items = detail.blocks,
                                key = { idx, block ->
                                    when (block) {
                                        is ArticleBlock.InlineImage -> "img_${idx}_${block.originalUrl}"
                                        is ArticleBlock.YoutubePreview -> "yt_${idx}_${block.videoId}"
                                        is ArticleBlock.ExternalLink -> "link_${idx}"
                                        is ArticleBlock.TextLine -> "txt_${idx}"
                                    }
                                },
                                contentType = { _, block ->
                                    when (block) {
                                        is ArticleBlock.TextLine -> 0
                                        is ArticleBlock.InlineImage -> 1
                                        is ArticleBlock.YoutubePreview -> 2
                                        is ArticleBlock.ExternalLink -> 3
                                    }
                                }
                            ) { _, block ->
                                when (block) {
                                    is ArticleBlock.TextLine -> {
                                        if (block.text.isBlank()) {
                                            Spacer(Modifier.height(12.dp))
                                        } else if (block.spans.isNotEmpty()) {
                                            val annotated = remember(block.spans) { buildAnsiAnnotatedString(block.spans) }
                                            Text(
                                                text = annotated,
                                                fontSize = bodyFont,
                                                lineHeight = bodyLineHeight,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 14.dp, vertical = 2.dp)
                                            )
                                        } else {
                                            Text(
                                                text = block.text,
                                                color = if (block.isQuote) NuPttQuoteGreen else NuPttTextPrimary,
                                                fontSize = bodyFont,
                                                lineHeight = bodyLineHeight,
                                                modifier = Modifier
                                                    .fillMaxWidth()
                                                    .padding(horizontal = 14.dp, vertical = 2.dp)
                                            )
                                        }
                                    }

                                    is ArticleBlock.ExternalLink -> {
                                        Text(
                                            text = block.url,
                                            color = NuPttLinkBlue,
                                            fontSize = (articleFontSizeSp - 2).coerceAtLeast(13).sp,
                                            textDecoration = TextDecoration.Underline,
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .clickable {
                                                    runCatching {
                                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(block.url)))
                                                    }
                                                }
                                                .padding(horizontal = 14.dp, vertical = 3.dp)
                                        )
                                        if (PttUrlAndImageHelper.isResolvableIndirectUrl(block.url)) {
                                            LazyIndirectImagePreview(
                                                sourceUrl = block.url,
                                                onOpenFullscreenImage = onOpenFullscreenImage,
                                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 2.dp)
                                            )
                                        }
                                    }

                                    is ArticleBlock.InlineImage -> {
                                        InlineCompressedImage(
                                            thumbnailUrl = block.thumbnailUrl,
                                            originalUrl = block.originalUrl,
                                            onOpenOriginal = onOpenFullscreenImage,
                                            modifier = Modifier.padding(horizontal = 12.dp)
                                        )
                                    }

                                    is ArticleBlock.YoutubePreview -> {
                                        YoutubeStaticPreviewCard(
                                            thumbnailUrl = block.thumbnailUrl,
                                            onOpenVideo = {
                                                runCatching {
                                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(block.watchUrl)))
                                                }
                                            },
                                            modifier = Modifier.padding(horizontal = 12.dp)
                                        )
                                    }
                                }
                            }
                            }

                            item(key = "origin_lines") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 12.dp)
                                ) {
                                    detail.originLines.forEach { origin ->
                                        Text(origin, color = NuPttQuoteGreen, fontSize = 13.sp, lineHeight = 19.sp)
                                    }
                                }
                            }

                            item(key = "interaction_bar") {
                                Column(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 12.dp, vertical = 6.dp)
                                ) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        ActionPillButton(Icons.Default.ThumbUp, "推/噓", { onRequestPush(detail) }, Modifier.weight(1f))
                                        ActionPillButton(Icons.AutoMirrored.Filled.Reply, "回文", { onRequestReply(detail) }, Modifier.weight(1f))
                                        ActionPillButton(
                                            icon = Icons.Default.Share,
                                            label = "分享",
                                            onClick = {
                                                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                                    type = "text/plain"
                                                    putExtra(Intent.EXTRA_TEXT, "${detail.title}\n${detail.url}")
                                                }
                                                context.startActivity(Intent.createChooser(shareIntent, "分享"))
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                        ActionPillButton(
                                            icon = Icons.Default.Language,
                                            label = "網頁版",
                                            onClick = {
                                                runCatching {
                                                    context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(detail.url)))
                                                }
                                            },
                                            modifier = Modifier.weight(1f)
                                        )
                                    }

                                    Spacer(Modifier.height(12.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "推文區（顯示 $visiblePushCount / 共 $totalPushCount 則）",
                                            color = NuPttTextSecondary,
                                            fontSize = 13.sp,
                                            modifier = Modifier.padding(horizontal = 2.dp, vertical = 4.dp)
                                        )

                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                                        ) {
                                            when {
                                                articleState.isSyncingLiveBbs -> {
                                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                                        Icon(Icons.Default.Bolt, contentDescription = null, tint = NuPttPopCyan, modifier = Modifier.size(14.dp))
                                                        Text("PTT 即時補齊中…", color = NuPttPopCyan, fontSize = 12.sp)
                                                    }
                                                }
                                                articleState.syncedWithLiveBbs -> {
                                                    val badgeLabel = if (articleState.liveAddedPushCount > 0) {
                                                        "⚡ +${articleState.liveAddedPushCount} 則"
                                                    } else {
                                                        "⚡ 即時同步"
                                                    }
                                                    Text(badgeLabel, color = NuPttPopCyan, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                                                }
                                                !isLoggedIn -> {
                                                    Box(
                                                        modifier = Modifier
                                                            .clip(RoundedCornerShape(12.dp))
                                                            .border(1.dp, NuPttPopCyan.copy(alpha = 0.6f), RoundedCornerShape(12.dp))
                                                            .clickable(onClick = onRequestLogin)
                                                            .padding(horizontal = 9.dp, vertical = 3.dp)
                                                    ) {
                                                        Text("⚡ 登入啟用即時推文", color = NuPttPopCyan, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                                    }
                                                }
                                            }
                                            if (isLoggedIn) {
                                                val isLive = articleState.isLiveAutoFollow
                                                Row(
                                                    modifier = Modifier
                                                        .clip(RoundedCornerShape(12.dp))
                                                        .background(
                                                            if (isLive) NuPttHotRed.copy(alpha = 0.18f)
                                                            else Color.Transparent
                                                        )
                                                        .border(
                                                            1.dp,
                                                            if (isLive) NuPttHotRed else NuPttDivider,
                                                            RoundedCornerShape(12.dp)
                                                        )
                                                        .clickable(onClick = onToggleLiveAutoFollow)
                                                        .padding(horizontal = 8.dp, vertical = 3.dp),
                                                    verticalAlignment = Alignment.CenterVertically,
                                                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                                                ) {
                                                    Box(
                                                        modifier = Modifier
                                                            .size(6.dp)
                                                            .clip(RoundedCornerShape(3.dp))
                                                            .background(if (isLive) NuPttHotRed else NuPttTextSecondary)
                                                    )
                                                    Text(
                                                        text = "Live 追更",
                                                        color = if (isLive) NuPttHotRed else NuPttTextSecondary,
                                                        fontSize = 11.sp,
                                                        fontWeight = if (isLive) FontWeight.Bold else FontWeight.Medium
                                                    )
                                                }
                                            }
                                        }
                                    }

                                    if (totalPushCount > 0) {
                                        LazyRow(
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                            contentPadding = PaddingValues(vertical = 4.dp)
                                        ) {
                                            items(PushFilterMode.entries) { mode ->
                                                FilterChip(
                                                    selected = pushFilter == mode,
                                                    onClick = { pushFilter = mode },
                                                    label = { Text(mode.label, fontSize = 12.sp) }
                                                )
                                            }
                                        }
                                    }
                                    HorizontalDivider(color = NuPttDivider)
                                }
                            }

                            if (visiblePushCount == 0 && filteredPushes.isEmpty()) {
                                item(key = "empty_pushes") {
                                    Text(
                                        text = when {
                                            totalPushCount == 0 && articleState.isSyncingLiveBbs ->
                                                "正在從 PTT 主機即時同步最新推文…"
                                            totalPushCount == 0 ->
                                                "目前尚無推文"
                                            else ->
                                                "沒有符合「${pushFilter.label}」條件的推文"
                                        },
                                        color = NuPttTextSecondary,
                                        fontSize = 14.sp,
                                        modifier = Modifier.padding(20.dp)
                                    )
                                }
                            } else {
                                itemsIndexed(
                                    items = filteredPushes,
                                    key = { idx, it ->
                                        if (it.isGapMarker) "gap_$idx" else "${it.floor}_${it.userId}_$idx"
                                    }
                                ) { _, push ->
                                    if (push.isGapMarker) {
                                        Box(
                                            modifier = Modifier
                                                .fillMaxWidth()
                                                .background(NuPttArticleHeaderBg.copy(alpha = 0.55f))
                                                .padding(vertical = 10.dp, horizontal = 14.dp),
                                            contentAlignment = Alignment.Center
                                        ) {
                                            Text(
                                                text = "⋯⋯ ${push.content.ifBlank { "中間略過未載入推文" }} ⋯⋯",
                                                color = NuPttTextSecondary,
                                                fontSize = 12.sp
                                            )
                                        }
                                    } else {
                                        PushCommentRow(
                                            push = push,
                                            isAuthor = detail.authorId.isNotEmpty() &&
                                                push.userId.equals(detail.authorId, ignoreCase = true),
                                            fontSizeSp = articleFontSizeSp,
                                            onClickUser = { uid -> selectedPushUser = uid },
                                            onOpenFullscreenImage = onOpenFullscreenImage
                                        )
                                    }
                                    HorizontalDivider(color = NuPttDivider, thickness = 0.6.dp)
                                }
                            }

                            item(key = "load_latest_pushes_footer") {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(horizontal = 14.dp, vertical = 14.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    OutlinedButton(
                                        enabled = !articleState.isRefreshing && !articleState.isSyncingLiveBbs,
                                        onClick = onLoadLatestPushes,
                                        shape = RoundedCornerShape(6.dp),
                                        modifier = Modifier.weight(1f)
                                    ) {
                                        if (articleState.isRefreshing || articleState.isSyncingLiveBbs) {
                                            CircularProgressIndicator(color = NuPttPopCyan, strokeWidth = 2.dp, modifier = Modifier.size(15.dp))
                                            Spacer(Modifier.width(8.dp))
                                            Text("同步最新推文中…", color = NuPttPopCyan, fontSize = 14.sp)
                                        } else {
                                            Icon(Icons.Default.Refresh, contentDescription = null, tint = NuPttTextPrimary, modifier = Modifier.size(16.dp))
                                            Spacer(Modifier.width(6.dp))
                                            Text("載入最新推文", color = NuPttTextPrimary, fontSize = 14.sp)
                                        }
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            coroutineScope.launch { listState.animateScrollToItem(0) }
                                        },
                                        shape = RoundedCornerShape(6.dp),
                                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.ArrowUpward,
                                            contentDescription = "回到文章開頭",
                                            tint = NuPttTextPrimary,
                                            modifier = Modifier.size(18.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (articleState.unseenNewPushCount > 0) {
                        Row(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .padding(bottom = 16.dp)
                                .clip(RoundedCornerShape(20.dp))
                                .background(NuPttTopBlue)
                                .border(1.dp, NuPttPopCyan.copy(alpha = 0.7f), RoundedCornerShape(20.dp))
                                .clickable {
                                    onClearUnseenNewPushes()
                                    coroutineScope.launch { scrollToNewestPushBottom() }
                                }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.ArrowDownward,
                                contentDescription = null,
                                tint = NuPttPopCyan,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = "有 ${articleState.unseenNewPushCount} 則新推文",
                                color = Color.White,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
                }
            }
        }
    }

    if (showFontDialog) {
        AlertDialog(
            onDismissRequest = { showFontDialog = false },
            containerColor = NuPttCardBg,
            title = { Text("內文與推文字體大小 (${articleFontSizeSp}sp)", color = NuPttTextPrimary) },
            text = {
                Slider(
                    value = articleFontSizeSp.toFloat(),
                    onValueChange = { onChangeFontSizeSp(it.toInt()) },
                    valueRange = 15f..22f,
                    steps = 6
                )
            },
            confirmButton = {
                TextButton(onClick = { showFontDialog = false }) { Text("完成", color = NuPttPopCyan) }
            }
        )
    }

    selectedPushUser?.let { uid ->
        AlertDialog(
            onDismissRequest = { selectedPushUser = null },
            containerColor = NuPttCardBg,
            title = { Text("使用者：$uid", color = NuPttTextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = {
                            selectedPushUser = null
                            val subj = detail?.title?.let { "Re: ${it.removePrefix("Re: ").trim()}" }.orEmpty()
                            onSendMailToUser(uid, subj)
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Default.Mail, contentDescription = null, tint = NuPttPopCyan, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("寄站內信給 $uid", color = NuPttPopCyan)
                    }
                    if (detail != null) {
                        OutlinedButton(
                            onClick = {
                                selectedPushUser = null
                                onSearchAuthor(detail.board, uid)
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Icon(Icons.Default.Person, contentDescription = null, tint = NuPttTextPrimary, modifier = Modifier.size(16.dp))
                            Spacer(Modifier.width(8.dp))
                            Text("搜尋同板 $uid 的文章", color = NuPttTextPrimary)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedPushUser = null }) { Text("關閉", color = NuPttTextSecondary) }
            }
        )
    }

    if (showEditTitleDialog) {
        EditArticleTitleDialog(
            initialTitle = detail?.title ?: articleState.summary.title,
            onDismiss = { showEditTitleDialog = false },
            onConfirm = { newTitle ->
                showEditTitleDialog = false
                onEditArticleTitle(articleState.summary, newTitle)
            }
        )
    }

    if (showDeleteConfirmDialog) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirmDialog = false },
            containerColor = NuPttCardBg,
            title = { Text("確定要刪除這篇文章嗎？", color = NuPttTextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "將從 ${articleState.summary.board} 板永久刪除「${detail?.title ?: articleState.summary.title}」，刪除後無法復原。",
                    color = NuPttTextSecondary,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirmDialog = false
                        onDeleteArticle(articleState.summary)
                    }
                ) { Text("確定刪除", color = NuPttHotRed, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirmDialog = false }) { Text("取消", color = NuPttPopCyan) }
            }
        )
    }
    }
}

private fun buildAnsiAnnotatedString(spans: List<AnsiSpan>): AnnotatedString {
    return buildAnnotatedString {
        for (span in spans) {
            val color = when (span.fgCode) {
                31 -> if (span.isBright) Color(0xFFFF5252) else Color(0xFFD32F2F)
                32 -> if (span.isBright) Color(0xFF69F0AE) else Color(0xFF4CAF50)
                33 -> if (span.isBright) Color(0xFFFFEB3B) else Color(0xFFFBC02D)
                34 -> if (span.isBright) Color(0xFF64B5F6) else Color(0xFF42A5F5)
                35 -> if (span.isBright) Color(0xFFEA80FC) else Color(0xFFBA68C8)
                36 -> if (span.isBright) Color(0xFF4DD0E1) else Color(0xFF26C6DA)
                30 -> Color(0xFF9E9E9E)
                else -> if (span.isBright) Color.White else NuPttTextPrimary
            }
            withStyle(SpanStyle(color = color, fontWeight = if (span.isBright) FontWeight.SemiBold else FontWeight.Normal)) {
                append(span.text)
            }
        }
    }
}

@Composable
private fun MetaRow(
    icon: ImageVector,
    text: String,
    modifier: Modifier = Modifier
) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = modifier.padding(vertical = 2.dp)) {
        Icon(icon, contentDescription = null, tint = NuPttTextSecondary, modifier = Modifier.size(15.dp))
        Spacer(Modifier.width(6.dp))
        Text(text = text, color = NuPttTextSecondary, fontSize = 13.sp)
    }
}

@Composable
private fun ActionPillButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .height(38.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(NuPttCardBg)
            .border(1.dp, NuPttDivider, RoundedCornerShape(6.dp))
            .clickable(onClick = onClick),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(icon, contentDescription = label, tint = NuPttTextPrimary, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(5.dp))
        Text(text = label, color = NuPttTextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
private fun PushCommentRow(
    push: PushComment,
    isAuthor: Boolean,
    fontSizeSp: Int,
    onClickUser: (String) -> Unit = {},
    onOpenFullscreenImage: (originalUrl: String, previewThumbnailUrl: String?) -> Unit
) {
    val tagColor = when (push.tag) {
        "推" -> Color(0xFF81C784)
        "噓" -> NuPttHotRed
        else -> NuPttTextSecondary
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (isAuthor) Color(0xFF141B30) else Color.Transparent)
            .padding(horizontal = 14.dp, vertical = 9.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(push.tag, color = tagColor, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(6.dp))
                Text(
                    text = push.userId,
                    color = NuPttTextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier
                        .clip(RoundedCornerShape(3.dp))
                        .clickable { onClickUser(push.userId) }
                        .padding(horizontal = 2.dp, vertical = 1.dp)
                )
                if (isAuthor) {
                    Spacer(Modifier.width(5.dp))
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(NuPttTopBlue)
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        Text("原PO", color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.width(5.dp))
                Text("[${push.floor}樓]", color = NuPttTextSecondary, fontSize = 12.sp)
            }
            Text(push.dateTimeText, color = NuPttTextSecondary, fontSize = 12.sp)
        }

        Spacer(Modifier.height(4.dp))

        Text(
            text = push.content,
            color = NuPttPushYellow,
            fontSize = fontSizeSp.sp,
            lineHeight = (fontSizeSp * 1.38f).sp
        )

        push.imageUrls.forEach { imgUrl ->
            InlineCompressedImage(
                thumbnailUrl = PttUrlAndImageHelper.toThumbnailUrl(imgUrl),
                originalUrl = imgUrl,
                onOpenOriginal = onOpenFullscreenImage,
                modifier = Modifier.padding(top = 4.dp)
            )
        }

        val indirectUrls = remember(push.content) {
            PttUrlAndImageHelper.extractResolvableIndirectUrls(push.content)
        }
        indirectUrls.forEach { indirectUrl ->
            LazyIndirectImagePreview(
                sourceUrl = indirectUrl,
                onOpenFullscreenImage = onOpenFullscreenImage,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
    }
}

@Composable
private fun LazyIndirectImagePreview(
    sourceUrl: String,
    onOpenFullscreenImage: (originalUrl: String, previewThumbnailUrl: String?) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    var resolved by remember(sourceUrl) {
        mutableStateOf<ResolvedImageLink?>(IndirectImageLinkResolver.getCached(sourceUrl))
    }

    LaunchedEffect(sourceUrl) {
        if (resolved == null) {
            resolved = IndirectImageLinkResolver.resolve(sourceUrl)
        }
    }

    val link = resolved ?: return
    Column(modifier = modifier) {
        InlineCompressedImage(
            thumbnailUrl = PttUrlAndImageHelper.toThumbnailUrl(link.imageUrl),
            originalUrl = link.imageUrl,
            onOpenOriginal = onOpenFullscreenImage
        )
        if (link.isAlbum) {
            Text(
                text = "相簿（點開看全部）",
                color = NuPttPopCyan,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .padding(top = 4.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .border(0.8.dp, NuPttPopCyan.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                    .clickable {
                        runCatching {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(sourceUrl)))
                        }
                    }
                    .padding(horizontal = 8.dp, vertical = 3.dp)
            )
        }
    }
}
