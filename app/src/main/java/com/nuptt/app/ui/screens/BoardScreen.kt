package com.nuptt.app.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import com.nuptt.app.data.PttUrlAndImageHelper
import com.nuptt.app.ui.theme.NuPttElevatedBg
import com.nuptt.app.ui.theme.NuPttHotRed
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import com.nuptt.app.model.ArticleSummary
import com.nuptt.app.model.BoardSearchMode
import com.nuptt.app.model.SearchRecord
import com.nuptt.app.ui.BoardScreenState
import com.nuptt.app.ui.theme.NuPttBgDark
import com.nuptt.app.ui.theme.NuPttCardBg
import com.nuptt.app.ui.theme.NuPttDivider
import com.nuptt.app.ui.theme.NuPttPopCyan
import com.nuptt.app.ui.theme.NuPttPushYellow
import com.nuptt.app.ui.theme.NuPttTextPrimary
import com.nuptt.app.ui.theme.NuPttTextSecondary
import com.nuptt.app.ui.theme.NuPttTopBlue
import com.nuptt.app.ui.theme.NuPttTopBlueDark
import kotlinx.coroutines.delay

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BoardArticleListScreen(
    boardState: BoardScreenState,
    listState: LazyListState = rememberLazyListState(),
    readArticleUrls: Set<String>,
    inPttFavorites: Boolean,
    loggedInUser: String? = null,
    isArticleActionBusy: Boolean = false,
    onBack: () -> Unit,
    onAddBoardToPttFavorites: () -> Unit,
    onOpenComposePost: () -> Unit = {},
    onOpenSearchDialog: () -> Unit,
    onDismissSearchDialog: () -> Unit,
    onPushSearchLayer: (BoardSearchMode, String) -> Unit,
    onPullRefresh: () -> Unit = {},
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenArticle: (ArticleSummary) -> Unit,
    onDeleteArticle: (ArticleSummary) -> Unit = {},
    onEditArticleTitle: (ArticleSummary, String) -> Unit = { _, _ -> },
    onEditArticleBody: (ArticleSummary) -> Unit = {},
    onSearchThread: (board: String, baseTitle: String) -> Unit = { _, _ -> },
    onSearchAuthor: (board: String, authorId: String) -> Unit = { _, _ -> },
    onSendMailToUser: (recipientId: String, initialTitle: String) -> Unit = { _, _ -> }
) {
    var menuExpanded by remember { mutableStateOf(false) }
    var actionTargetArticle by remember { mutableStateOf<ArticleSummary?>(null) }
    var pendingDeleteArticle by remember { mutableStateOf<ArticleSummary?>(null) }
    var pendingEditTitleArticle by remember { mutableStateOf<ArticleSummary?>(null) }

    val shouldLoadMore by remember(listState) {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 4
        }
    }

    LaunchedEffect(shouldLoadMore, boardState.prevPageUrl) {
        if (shouldLoadMore && boardState.prevPageUrl != null) {
            onLoadMore()
        }
    }

    val isSearchLayer = boardState.appliedFilters.isNotEmpty()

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
                .height(56.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回上一層", tint = Color.White)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = if (isSearchLayer) "${boardState.boardName} — 搜尋結果" else boardState.boardName,
                    color = Color.White,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = if (isSearchLayer) {
                        boardState.appliedFilters.joinToString(" ＋ ") { it.displayChip }
                    } else {
                        boardState.subtitle.ifEmpty { "[${boardState.boardLabel}]" }
                    },
                    color = if (isSearchLayer) NuPttPushYellow else Color.White.copy(alpha = 0.78f),
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            IconButton(onClick = onOpenComposePost) {
                Icon(Icons.Default.Edit, contentDescription = "發表文章", tint = Color.White)
            }
            IconButton(onClick = onOpenSearchDialog) {
                Icon(Icons.Default.Search, contentDescription = "搜尋標題或作者", tint = Color.White)
            }
            Box {
                IconButton(onClick = { menuExpanded = true }) {
                    Icon(Icons.Default.MoreVert, contentDescription = "更多", tint = Color.White)
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    containerColor = NuPttCardBg
                ) {
                    DropdownMenuItem(
                        text = { Text("發表文章至 ${boardState.boardName}", color = NuPttTextPrimary) },
                        onClick = {
                            menuExpanded = false
                            onOpenComposePost()
                        }
                    )
                    if (!inPttFavorites) {
                        DropdownMenuItem(
                            text = { Text("加入 PTT 我的最愛", color = NuPttTextPrimary) },
                            onClick = {
                                menuExpanded = false
                                onAddBoardToPttFavorites()
                            }
                        )
                    } else {
                        DropdownMenuItem(
                            text = { Text("已在 PTT 我的最愛中", color = NuPttTextSecondary) },
                            onClick = { menuExpanded = false }
                        )
                    }
                }
            }
        }

        if (boardState.isSyncingLiveBbs || isArticleActionBusy) {
            LinearProgressIndicator(
                color = NuPttPopCyan,
                trackColor = NuPttTopBlueDark,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(2.dp)
            )
        }

        when {
            boardState.isLoading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color.White)
                }
            }

            boardState.error != null -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                        Text(boardState.error, color = NuPttTextPrimary)
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = onRetry) { Text("重試") }
                    }
                }
            }

            boardState.articles.isEmpty() -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = "沒有符合「${boardState.subtitle}」的文章（可右滑返回上一層）",
                        color = NuPttTextSecondary,
                        fontSize = 14.sp,
                        modifier = Modifier.padding(24.dp)
                    )
                }
            }

            else -> {
                PullToRefreshBox(
                    isRefreshing = boardState.isRefreshing,
                    onRefresh = onPullRefresh,
                    modifier = Modifier.fillMaxSize()
                ) {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 24.dp)
                    ) {
                        items(boardState.articles, key = { it.url }) { article ->
                            NuPttBoardArticleRow(
                                article = article,
                                isRead = readArticleUrls.contains(article.url),
                                showBoardPrefix = false,
                                onClick = { onOpenArticle(article) },
                                onLongClick = { actionTargetArticle = article }
                            )
                            HorizontalDivider(color = NuPttDivider, thickness = 0.6.dp)
                        }
                        if (boardState.isLoadingMore) {
                            item {
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(16.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.size(24.dp),
                                        strokeWidth = 2.dp,
                                        color = NuPttTextSecondary
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (boardState.showSearchDialog) {
        NuPttBoardSearchDialog(
            existingFilters = boardState.appliedFilters,
            recentBoardSearches = boardState.recentBoardSearches,
            recentGlobalSearches = boardState.recentGlobalSearches,
            onDismiss = onDismissSearchDialog,
            onSearch = onPushSearchLayer
        )
    }

    actionTargetArticle?.let { target ->
        val isOwnArticle = !loggedInUser.isNullOrBlank() &&
            target.author.equals(loggedInUser, ignoreCase = true) &&
            !target.isPinned
        ArticleLongPressActionDialog(
            article = target,
            isOwnArticle = isOwnArticle,
            onDismiss = { actionTargetArticle = null },
            onDelete = {
                actionTargetArticle = null
                pendingDeleteArticle = target
            },
            onEditTitle = {
                actionTargetArticle = null
                pendingEditTitleArticle = target
            },
            onEditBody = {
                actionTargetArticle = null
                onEditArticleBody(target)
            },
            onSearchThread = {
                actionTargetArticle = null
                val base = PttUrlAndImageHelper.extractThreadBaseTitle(target.title)
                if (base.isNotEmpty()) onSearchThread(target.board, base)
            },
            onSearchAuthor = {
                actionTargetArticle = null
                if (target.author.isNotBlank() && target.author != "-") {
                    onSearchAuthor(target.board, target.author)
                }
            },
            onSendMail = {
                actionTargetArticle = null
                if (target.author.isNotBlank() && target.author != "-") {
                    val subj = "Re: ${target.title.removePrefix("Re: ").trim()}"
                    onSendMailToUser(target.author, subj)
                }
            }
        )
    }

    pendingDeleteArticle?.let { target ->
        AlertDialog(
            onDismissRequest = { pendingDeleteArticle = null },
            containerColor = NuPttCardBg,
            title = { Text("確定要刪除這篇文章嗎？", color = NuPttTextPrimary, fontWeight = FontWeight.Bold) },
            text = {
                Text(
                    text = "將從 ${target.board} 板永久刪除「${target.title}」，刪除後無法復原。",
                    color = NuPttTextSecondary,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingDeleteArticle = null
                        onDeleteArticle(target)
                    }
                ) { Text("確定刪除", color = NuPttHotRed, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDeleteArticle = null }) {
                    Text("取消", color = NuPttPopCyan)
                }
            }
        )
    }

    pendingEditTitleArticle?.let { target ->
        EditArticleTitleDialog(
            initialTitle = target.title,
            onDismiss = { pendingEditTitleArticle = null },
            onConfirm = { newTitle ->
                pendingEditTitleArticle = null
                onEditArticleTitle(target, newTitle)
            }
        )
    }
}

@Composable
private fun ArticleLongPressActionDialog(
    article: ArticleSummary,
    isOwnArticle: Boolean,
    onDismiss: () -> Unit,
    onDelete: () -> Unit,
    onEditTitle: () -> Unit,
    onEditBody: () -> Unit,
    onSearchThread: () -> Unit,
    onSearchAuthor: () -> Unit,
    onSendMail: () -> Unit
) {
    Dialog(onDismissRequest = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(6.dp))
                .background(Color(0xFF3A3C42))
                .padding(horizontal = 22.dp, vertical = 20.dp)
        ) {
            Text(
                text = "你想對這篇文章做什麼？",
                color = Color.White,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                text = article.title,
                color = Color(0xFFB8BCC6),
                fontSize = 12.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.height(14.dp))

            if (isOwnArticle) {
                ActionMenuDialogRow(label = "刪除", color = Color(0xFFFF8A80), onClick = onDelete)
                ActionMenuDialogRow(label = "修改標題", onClick = onEditTitle)
                ActionMenuDialogRow(label = "編輯文章", onClick = onEditBody)
            }
            ActionMenuDialogRow(label = "找同標題文章", onClick = onSearchThread)
            if (article.author.isNotBlank() && article.author != "-") {
                ActionMenuDialogRow(label = "找同作者的文章", onClick = onSearchAuthor)
                ActionMenuDialogRow(label = "寄站內信給作者", onClick = onSendMail)
            }

            Spacer(Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(onClick = onDismiss) {
                    Text("不做任何事", color = NuPttPopCyan, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                }
            }
        }
    }
}

@Composable
private fun ActionMenuDialogRow(
    label: String,
    color: Color = Color.White,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(4.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp, horizontal = 2.dp)
    ) {
        Text(
            text = label,
            color = color,
            fontSize = 17.sp,
            fontWeight = FontWeight.Normal
        )
    }
}

@Composable
fun EditArticleTitleDialog(
    initialTitle: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var titleText by remember(initialTitle) { mutableStateOf(initialTitle) }
    val focusRequester = remember { FocusRequester() }

    LaunchedEffect(Unit) {
        delay(80)
        runCatching { focusRequester.requestFocus() }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NuPttCardBg,
        title = { Text("修改文章標題", color = NuPttTextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                OutlinedTextField(
                    value = titleText,
                    onValueChange = { if (it.length <= 64) titleText = it },
                    label = { Text("新標題（含 [分類]）") },
                    singleLine = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .focusRequester(focusRequester)
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = titleText.isNotBlank() && titleText.trim() != initialTitle.trim(),
                onClick = { onConfirm(titleText.trim()) }
            ) {
                Text("確定修改", color = NuPttPopCyan, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消", color = NuPttTextSecondary)
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun NuPttBoardSearchDialog(
    existingFilters: List<SearchRecord>,
    recentBoardSearches: List<SearchRecord>,
    recentGlobalSearches: List<SearchRecord>,
    onDismiss: () -> Unit,
    onSearch: (BoardSearchMode, String) -> Unit
) {
    var keyword by remember { mutableStateOf("") }
    var selectedMode by remember { mutableStateOf(BoardSearchMode.TITLE) }
    val focusRequester = remember { FocusRequester() }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    val visibleBoardRecents = remember(recentBoardSearches) {
        recentBoardSearches.filter { it.mode != BoardSearchMode.PUSH_COUNT }.take(5)
    }
    val visibleGlobalRecents = remember(recentGlobalSearches) {
        recentGlobalSearches.filter { it.mode != BoardSearchMode.PUSH_COUNT }.take(5)
    }

    LaunchedEffect(Unit) {
        delay(120)
        runCatching { focusRequester.requestFocus() }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = NuPttElevatedBg,
        contentColor = NuPttTextPrimary,
        shape = RoundedCornerShape(topStart = 20.dp, topEnd = 20.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp)
                .padding(bottom = 18.dp)
        ) {
            Text(
                text = "搜尋看板文章",
                color = Color.White,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold
            )
            if (existingFilters.isNotEmpty()) {
                Spacer(Modifier.height(3.dp))
                Text(
                    text = "在「${existingFilters.joinToString("＋") { it.displayChip }}」中再篩選一層",
                    color = NuPttPushYellow,
                    fontSize = 12.sp
                )
            }

            Spacer(Modifier.height(14.dp))

            // 2-option segmented toggle: 標題 | 作者 (PUSH_COUNT removed)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(NuPttCardBg)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                listOf(BoardSearchMode.TITLE, BoardSearchMode.AUTHOR).forEach { mode ->
                    val isSelected = selectedMode == mode
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(7.dp))
                            .background(if (isSelected) NuPttPopCyan else Color.Transparent)
                            .clickable { selectedMode = mode }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = mode.label,
                            color = if (isSelected) Color(0xFF1A1200) else NuPttTextSecondary,
                            fontSize = 14.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // Rounded search box + explicit primary Search button
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = keyword,
                    onValueChange = { keyword = it },
                    placeholder = {
                        Text(
                            text = when (selectedMode) {
                                BoardSearchMode.AUTHOR -> "輸入作者 ID"
                                else -> "輸入標題關鍵字"
                            },
                            color = NuPttTextSecondary,
                            fontSize = 14.sp
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Search,
                            contentDescription = null,
                            tint = NuPttTextSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    trailingIcon = {
                        if (keyword.isNotEmpty()) {
                            IconButton(onClick = { keyword = "" }, modifier = Modifier.size(28.dp)) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "清除",
                                    tint = NuPttTextSecondary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        }
                    },
                    singleLine = true,
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = NuPttCardBg,
                        unfocusedContainerColor = NuPttCardBg,
                        focusedBorderColor = NuPttPopCyan,
                        unfocusedBorderColor = NuPttDivider,
                        focusedTextColor = Color.White,
                        unfocusedTextColor = Color.White,
                        cursorColor = NuPttPopCyan
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(
                        onSearch = {
                            if (keyword.isNotBlank()) onSearch(selectedMode, keyword.trim())
                        }
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester)
                )

                Button(
                    onClick = {
                        if (keyword.isNotBlank()) onSearch(selectedMode, keyword.trim())
                    },
                    enabled = keyword.isNotBlank(),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = NuPttPopCyan,
                        contentColor = Color(0xFF1A1200),
                        disabledContainerColor = NuPttDivider,
                        disabledContentColor = NuPttTextSecondary
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Text("搜尋", fontSize = 14.sp, fontWeight = FontWeight.Bold)
                }
            }

            if (visibleBoardRecents.isNotEmpty()) {
                Spacer(Modifier.height(16.dp))
                Text(
                    text = "本板紀錄",
                    color = NuPttTextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    visibleBoardRecents.forEach { rec ->
                        SearchHistoryRow(record = rec, onClick = { onSearch(rec.mode, rec.keyword) })
                    }
                }
            }

            if (visibleGlobalRecents.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "全部紀錄",
                    color = NuPttTextSecondary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium
                )
                Spacer(Modifier.height(6.dp))
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    visibleGlobalRecents.forEach { rec ->
                        SearchHistoryRow(record = rec, onClick = { onSearch(rec.mode, rec.keyword) })
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchHistoryRow(
    record: SearchRecord,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 6.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(5.dp))
                .background(NuPttCardBg)
                .border(0.8.dp, NuPttDivider, RoundedCornerShape(5.dp))
                .padding(horizontal = 7.dp, vertical = 2.dp)
        ) {
            Text(
                text = record.mode.label,
                color = NuPttPopCyan,
                fontSize = 11.sp,
                fontWeight = FontWeight.Medium
            )
        }
        Text(
            text = record.keyword,
            color = NuPttTextPrimary,
            fontSize = 14.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f)
        )
    }
}
