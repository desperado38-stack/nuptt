package com.nuptt.app.ui.screens

import android.content.Intent
import android.net.Uri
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
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Reply
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FormatQuote
import androidx.compose.material.icons.filled.Mail
import androidx.compose.material.icons.filled.MarkEmailRead
import androidx.compose.material.icons.filled.MarkEmailUnread
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuptt.app.model.ArticleBlock
import com.nuptt.app.model.PttMailDetail
import com.nuptt.app.model.PttMailSummary
import com.nuptt.app.ui.ComposeMailScreenState
import com.nuptt.app.ui.ComposePostScreenState
import com.nuptt.app.ui.EditArticleScreenState
import com.nuptt.app.ui.MailDetailScreenState
import com.nuptt.app.ui.MailInboxScreenState
import com.nuptt.app.ui.components.InlineCompressedImage
import com.nuptt.app.ui.components.YoutubeStaticPreviewCard
import com.nuptt.app.ui.theme.NuPttArticleHeaderBg
import com.nuptt.app.ui.theme.NuPttBgDark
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
import com.nuptt.app.ui.theme.ProvideBaseFontScale

private val FALLBACK_POST_CATEGORIES = listOf("閒聊", "問題", "心得", "討論", "情報", "請益", "新聞", "測試")

@Composable
fun ComposePostScreen(
    state: ComposePostScreenState,
    loggedInUser: String,
    onBack: () -> Unit,
    onSubmit: (
        customCategory: String?,
        title: String,
        body: String,
        anonymous: Boolean
    ) -> Unit
) {
    var customCategory by remember { mutableStateOf("") }
    var useCustomCategory by remember { mutableStateOf(false) }
    var title by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }
    var anonymous by remember { mutableStateOf(false) }
    var showDiscardDialog by remember { mutableStateOf(false) }

    val activeCategoryLabel = remember(customCategory) {
        customCategory.trim().trim('[', ']')
    }

    val previewFullTitle = remember(activeCategoryLabel, title) {
        val t = title.trim()
        when {
            activeCategoryLabel.isNotEmpty() && !t.startsWith("[") -> "[$activeCategoryLabel] $t"
            else -> t
        }
    }

    val canSubmit = !state.isSubmitting && title.isNotBlank() && body.isNotBlank()
    val hasDraft = title.isNotBlank() || body.isNotBlank()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NuPttBgDark)
            .imePadding()
            .navigationBarsPadding()
    ) {
        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(NuPttTopBlue)
                .statusBarsPadding()
                .height(56.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                enabled = !state.isSubmitting,
                onClick = { if (hasDraft) showDiscardDialog = true else onBack() }
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = "發表文章 — ${state.boardName}",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "發文帳號：$loggedInUser",
                    color = Color.White.copy(alpha = 0.78f),
                    fontSize = 12.sp
                )
            }
            TextButton(
                enabled = canSubmit,
                onClick = {
                    onSubmit(
                        activeCategoryLabel.takeIf { it.isNotEmpty() },
                        title.trim(),
                        body,
                        anonymous
                    )
                }
            ) {
                if (state.isSubmitting) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                } else {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = null, tint = if (canSubmit) Color.White else Color.White.copy(alpha = 0.4f), modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = if (state.isSubmitting) "發表中" else "發表",
                    color = if (canSubmit) Color.White else Color.White.copy(alpha = 0.4f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Restriction / permission warning banner from PTT if present
            if (state.categoryError != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF3A1E24))
                        .border(1.dp, NuPttHotRed.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = NuPttHotRed, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = state.categoryError,
                        color = Color(0xFFFFCDD2),
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                }
            }

            // Category picker
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("文章分類", color = NuPttTextSecondary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text("發表時自動比對看板分類", color = NuPttTextSecondary, fontSize = 11.sp)
                }
                Spacer(Modifier.height(6.dp))
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(FALLBACK_POST_CATEGORIES) { label ->
                        FilterChip(
                            selected = !useCustomCategory && customCategory == label,
                            onClick = {
                                useCustomCategory = false
                                customCategory = if (customCategory == label) "" else label
                            },
                            label = { Text(label, fontSize = 13.sp) }
                        )
                    }
                    item(key = "custom_cat") {
                        FilterChip(
                            selected = useCustomCategory,
                            onClick = { useCustomCategory = true },
                            label = { Text("自訂 / 不選", fontSize = 13.sp) }
                        )
                    }
                }

                if (useCustomCategory) {
                    Spacer(Modifier.height(6.dp))
                    OutlinedTextField(
                        value = customCategory,
                        onValueChange = { if (it.length <= 10) customCategory = it },
                        label = { Text("自訂分類（留空則不加分類前綴）") },
                        singleLine = true,
                        enabled = !state.isSubmitting,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }

            // Title input + preview
            Column {
                OutlinedTextField(
                    value = title,
                    onValueChange = { if (it.length <= 50) title = it },
                    label = { Text("文章標題") },
                    placeholder = { Text("請輸入標題（不含 [分類]）") },
                    singleLine = true,
                    enabled = !state.isSubmitting,
                    modifier = Modifier.fillMaxWidth()
                )
                if (previewFullTitle.isNotEmpty()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = "預覽標題：$previewFullTitle",
                        color = NuPttPopCyan,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // Body input
            OutlinedTextField(
                value = body,
                onValueChange = { body = it },
                label = { Text("文章內文") },
                placeholder = { Text("請輸入文章內容（支援多行輸入與圖片連結）…") },
                minLines = 10,
                maxLines = 22,
                enabled = !state.isSubmitting,
                modifier = Modifier.fillMaxWidth()
            )

            // Anonymous option card (signature file defaults to 0 / none)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(NuPttCardBg)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("發文選項", color = NuPttTextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("使用匿名發文", color = NuPttTextSecondary, fontSize = 13.sp)
                        Text("僅於支援匿名之看板生效", color = NuPttTextSecondary.copy(alpha = 0.7f), fontSize = 11.sp)
                    }
                    Switch(
                        checked = anonymous,
                        onCheckedChange = { anonymous = it },
                        enabled = !state.isSubmitting
                    )
                }
            }
        }
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            containerColor = NuPttCardBg,
            title = { Text("放棄撰寫文章？", color = NuPttTextPrimary) },
            text = { Text("目前尚未發表，返回將遺失已輸入的草稿內容。", color = NuPttTextSecondary, fontSize = 14.sp) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDiscardDialog = false
                        onBack()
                    }
                ) { Text("放棄並返回", color = NuPttHotRed, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardDialog = false }) { Text("繼續編輯", color = NuPttPopCyan) }
            }
        )
    }
}

@Composable
fun EditArticleScreen(
    state: EditArticleScreenState,
    loggedInUser: String,
    onBack: () -> Unit,
    onSubmit: (newBody: String) -> Unit
) {
    var body by remember(state.article.url) { mutableStateOf(state.initialBody) }
    var initializedFromLoad by remember(state.article.url) { mutableStateOf(false) }
    var showDiscardDialog by remember { mutableStateOf(false) }

    LaunchedEffect(state.isLoadingBody, state.initialBody) {
        if (!state.isLoadingBody && !initializedFromLoad) {
            body = state.initialBody
            initializedFromLoad = true
        }
    }

    val isDirty = initializedFromLoad && body != state.initialBody
    val canSubmit = !state.isLoadingBody && !state.isSubmitting && body.isNotBlank()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NuPttBgDark)
            .imePadding()
            .navigationBarsPadding()
    ) {
        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(NuPttTopBlue)
                .statusBarsPadding()
                .height(56.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                enabled = !state.isSubmitting,
                onClick = { if (isDirty) showDiscardDialog = true else onBack() }
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = "編輯文章 — ${state.article.board}",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "作者：$loggedInUser",
                    color = Color.White.copy(alpha = 0.78f),
                    fontSize = 12.sp
                )
            }
            TextButton(
                enabled = canSubmit,
                onClick = { onSubmit(body) }
            ) {
                if (state.isSubmitting) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                } else {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = null,
                        tint = if (canSubmit) Color.White else Color.White.copy(alpha = 0.4f),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = if (state.isSubmitting) "儲存中" else "儲存",
                    color = if (canSubmit) Color.White else Color.White.copy(alpha = 0.4f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Read-only article title banner
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(NuPttCardBg)
                    .padding(horizontal = 12.dp, vertical = 10.dp)
            ) {
                Text("文章標題", color = NuPttTextSecondary, fontSize = 12.sp)
                Spacer(Modifier.height(3.dp))
                Text(
                    text = state.article.title,
                    color = NuPttTextPrimary,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = "儲存時會自動保留原始檔頭、發信站資訊與所有推文（不會影響推文顏色與紀錄）",
                    color = NuPttPopCyan,
                    fontSize = 11.sp
                )
            }

            if (state.error != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color(0xFF3A1E24))
                        .border(1.dp, NuPttHotRed.copy(alpha = 0.6f), RoundedCornerShape(8.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Default.Warning, contentDescription = null, tint = NuPttHotRed, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = state.error,
                        color = Color(0xFFFFCDD2),
                        fontSize = 13.sp,
                        lineHeight = 18.sp
                    )
                }
            }

            if (state.isLoadingBody) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        CircularProgressIndicator(color = NuPttPopCyan)
                        Spacer(Modifier.height(10.dp))
                        Text("正在從 PTT 讀取目前文章內文…", color = NuPttTextSecondary, fontSize = 13.sp)
                    }
                }
            } else {
                OutlinedTextField(
                    value = body,
                    onValueChange = { body = it },
                    label = { Text("文章內文") },
                    placeholder = { Text("請輸入修改後的文章內容…") },
                    minLines = 12,
                    maxLines = 28,
                    enabled = !state.isSubmitting,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            containerColor = NuPttCardBg,
            title = { Text("放棄修改文章？", color = NuPttTextPrimary) },
            text = { Text("尚未儲存修改，返回將遺失剛才的編輯內容。", color = NuPttTextSecondary, fontSize = 14.sp) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDiscardDialog = false
                        onBack()
                    }
                ) { Text("放棄並返回", color = NuPttHotRed, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardDialog = false }) { Text("繼續編輯", color = NuPttPopCyan) }
            }
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MailInboxScreen(
    state: MailInboxScreenState,
    loggedInUser: String,
    listState: LazyListState = rememberLazyListState(),
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onLoadMore: () -> Unit,
    onOpenMail: (PttMailSummary) -> Unit,
    onComposeNewMail: () -> Unit
) {
    val shouldLoadMore by remember(listState) {
        derivedStateOf {
            val total = listState.layoutInfo.totalItemsCount
            val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0
            total > 0 && lastVisible >= total - 4
        }
    }

    LaunchedEffect(shouldLoadMore, state.hasMoreOlder, state.oldestIndex) {
        if (shouldLoadMore && state.hasMoreOlder) {
            onLoadMore()
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(NuPttBgDark)
    ) {
        Column(Modifier.fillMaxSize()) {
            // Top bar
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
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "站內信箱（私訊）",
                        color = Color.White,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    val capacityText = if (state.usedCount != null && state.maxCount != null) {
                        "$loggedInUser · 信箱容量 ${state.usedCount}/${state.maxCount}"
                    } else {
                        "帳號：$loggedInUser"
                    }
                    Text(
                        text = capacityText,
                        color = Color.White.copy(alpha = 0.8f),
                        fontSize = 12.sp
                    )
                }
                IconButton(enabled = !state.isLoading && !state.isRefreshing, onClick = onRefresh) {
                    Icon(Icons.Default.Refresh, contentDescription = "重新整理信箱", tint = Color.White)
                }
                IconButton(onClick = onComposeNewMail) {
                    Icon(Icons.Default.Edit, contentDescription = "撰寫站內信", tint = Color.White)
                }
            }

            when {
                state.isLoading -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            CircularProgressIndicator(color = Color.White)
                            Spacer(Modifier.height(12.dp))
                            Text("正在連線 PTT 讀取站內信箱…", color = NuPttTextPrimary, fontSize = 14.sp)
                        }
                    }
                }

                state.error != null && state.mails.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            modifier = Modifier.padding(24.dp)
                        ) {
                            Text(state.error, color = NuPttTextPrimary, fontSize = 14.sp)
                            Spacer(Modifier.height(12.dp))
                            Button(
                                onClick = onRetry,
                                colors = ButtonDefaults.buttonColors(containerColor = NuPttTopBlue)
                            ) { Text("重試", color = Color.White) }
                        }
                    }
                }

                state.mails.isEmpty() -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(28.dp)) {
                            Icon(Icons.Default.Mail, contentDescription = null, tint = NuPttTextSecondary, modifier = Modifier.size(44.dp))
                            Spacer(Modifier.height(10.dp))
                            Text("信箱目前沒有任何信件", color = NuPttTextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(6.dp))
                            Text("點擊右下角按鈕即可寄送站內私訊給其他 PTT 使用者", color = NuPttTextSecondary, fontSize = 13.sp)
                        }
                    }
                }

                else -> {
                    PullToRefreshBox(
                        isRefreshing = state.isRefreshing,
                        onRefresh = onRefresh,
                        modifier = Modifier.fillMaxSize()
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(bottom = 88.dp)
                        ) {
                            items(state.mails, key = { it.index }) { mail ->
                                MailInboxRow(mail = mail, onClick = { onOpenMail(mail) })
                                HorizontalDivider(color = NuPttDivider, thickness = 0.6.dp)
                            }
                            if (state.isLoadingMore) {
                                item(key = "mail_loading_more") {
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

        FloatingActionButton(
            onClick = onComposeNewMail,
            containerColor = NuPttTopBlue,
            contentColor = Color.White,
            shape = CircleShape,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(20.dp)
        ) {
            Icon(Icons.Default.Edit, contentDescription = "撰寫站內信")
        }
    }
}

@Composable
private fun MailInboxRow(
    mail: PttMailSummary,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(if (mail.isUnread) Color(0xFF151C2D) else Color.Transparent)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.Top
    ) {
        Icon(
            imageVector = if (mail.isUnread) Icons.Default.MarkEmailUnread else Icons.Default.MarkEmailRead,
            contentDescription = null,
            tint = if (mail.isUnread) NuPttPopCyan else NuPttTextSecondary.copy(alpha = 0.6f),
            modifier = Modifier
                .padding(top = 2.dp)
                .size(20.dp)
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (mail.isUnread) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(NuPttPopCyan)
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        Text("未讀", color = Color(0xFF0A1020), fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.width(6.dp))
                } else if (mail.isReplied) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(Color(0xFF2B3548))
                            .padding(horizontal = 5.dp, vertical = 1.dp)
                    ) {
                        Text("已回", color = NuPttQuoteGreen, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    }
                    Spacer(Modifier.width(6.dp))
                }
                Text(
                    text = mail.title,
                    color = if (mail.isUnread) Color.White else NuPttTextPrimary,
                    fontSize = 16.sp,
                    fontWeight = if (mail.isUnread) FontWeight.Bold else FontWeight.Normal,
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
                    Icon(Icons.Default.Person, contentDescription = null, tint = NuPttTextSecondary, modifier = Modifier.size(14.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(mail.senderId, color = NuPttPushYellow, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    if (mail.isMarked) {
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Default.Bookmark, contentDescription = "已標記", tint = NuPttQuoteGreen, modifier = Modifier.size(13.dp))
                    }
                }
                Text("#${mail.index} · ${mail.dateText}", color = NuPttTextSecondary, fontSize = 12.sp)
            }
        }
    }
}

@Composable
fun MailDetailScreen(
    state: MailDetailScreenState,
    articleFontSizeSp: Int,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onReply: (PttMailDetail) -> Unit,
    onDelete: (PttMailSummary) -> Unit,
    onOpenFullscreenImage: (originalUrl: String, previewThumbnailUrl: String?) -> Unit
) {
    val context = LocalContext.current
    var showDeleteConfirm by remember { mutableStateOf(false) }
    val detail = state.detail
    val bodyFont = articleFontSizeSp.sp
    val bodyLineHeight = (articleFontSizeSp * 1.52f).sp

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NuPttReaderBlack)
            .navigationBarsPadding()
    ) {
        // Top bar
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
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回信箱", tint = Color.White)
            }
            Text(
                text = "站內信 #${state.summary.index}",
                color = Color.White,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.weight(1f)
            )
            if (detail != null) {
                IconButton(onClick = { onReply(detail) }) {
                    Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = "回覆私訊", tint = Color.White)
                }
            }
            IconButton(
                enabled = !state.isDeleting,
                onClick = { showDeleteConfirm = true }
            ) {
                if (state.isDeleting) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                } else {
                    Icon(Icons.Default.Delete, contentDescription = "刪除信件", tint = Color.White)
                }
            }
        }

        when {
            state.isLoading -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator(color = Color.White)
                }
            }

            state.error != null || detail == null -> {
                Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                        Text(state.error ?: "讀取信件失敗", color = NuPttTextPrimary)
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = onRetry) { Text("重試") }
                    }
                }
            }

            else -> {
                SelectionContainer(modifier = Modifier.weight(1f)) {
                    ProvideBaseFontScale {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(bottom = 28.dp)
                    ) {
                        item(key = "mail_header") {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .background(NuPttArticleHeaderBg)
                                    .padding(horizontal = 14.dp, vertical = 12.dp)
                            ) {
                                Text(
                                    text = detail.title,
                                    color = Color.White,
                                    fontSize = 19.sp,
                                    fontWeight = FontWeight.Bold,
                                    lineHeight = 26.sp
                                )
                                Spacer(Modifier.height(8.dp))
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(Icons.Default.Person, contentDescription = null, tint = NuPttPopCyan, modifier = Modifier.size(15.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text(detail.sender, color = NuPttPopCyan, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                                }
                                if (detail.sentTime.isNotEmpty()) {
                                    Spacer(Modifier.height(4.dp))
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.Schedule, contentDescription = null, tint = NuPttTextSecondary, modifier = Modifier.size(15.dp))
                                        Spacer(Modifier.width(6.dp))
                                        Text(detail.sentTime, color = NuPttTextSecondary, fontSize = 13.sp)
                                    }
                                }
                            }
                        }

                        itemsIndexed(
                            items = detail.blocks,
                            key = { idx, block ->
                                when (block) {
                                    is ArticleBlock.InlineImage -> "mimg_${idx}_${block.originalUrl}"
                                    is ArticleBlock.YoutubePreview -> "myt_${idx}_${block.videoId}"
                                    is ArticleBlock.ExternalLink -> "mlink_${idx}"
                                    is ArticleBlock.TextLine -> "mtxt_${idx}"
                                }
                            }
                        ) { _, block ->
                            when (block) {
                                is ArticleBlock.TextLine -> {
                                    if (block.text.isBlank()) {
                                        Spacer(Modifier.height(10.dp))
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

                        if (detail.originLines.isNotEmpty()) {
                            item(key = "mail_origins") {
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
                        }
                    }
                    }
                }

                // Bottom quick action bar
                HorizontalDivider(color = NuPttDivider)
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(NuPttCardBg)
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = { onReply(detail) },
                        colors = ButtonDefaults.buttonColors(containerColor = NuPttTopBlue),
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(Icons.AutoMirrored.Filled.Reply, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("回覆私訊", color = Color.White, fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        enabled = !state.isDeleting,
                        onClick = { showDeleteConfirm = true },
                        modifier = Modifier.weight(0.75f)
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, tint = NuPttHotRed, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(4.dp))
                        Text("刪除", color = NuPttHotRed)
                    }
                }
            }
        }
    }

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            containerColor = NuPttCardBg,
            title = { Text("確定刪除此封站內信？", color = NuPttTextPrimary) },
            text = {
                Text(
                    text = "將從 PTT 信箱刪除「${state.summary.title}」（無法復原）。",
                    color = NuPttTextSecondary,
                    fontSize = 14.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDeleteConfirm = false
                        onDelete(state.summary)
                    }
                ) { Text("刪除", color = NuPttHotRed, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("取消", color = NuPttTextSecondary) }
            }
        )
    }
}

@Composable
fun ComposeMailScreen(
    state: ComposeMailScreenState,
    loggedInUser: String,
    onBack: () -> Unit,
    onSubmit: (
        recipientId: String,
        title: String,
        body: String,
        saveCopy: Boolean
    ) -> Unit
) {
    var recipientId by remember(state.initialRecipient) { mutableStateOf(state.initialRecipient) }
    var title by remember(state.initialTitle) { mutableStateOf(state.initialTitle) }
    var body by remember { mutableStateOf("") }
    var saveCopy by remember { mutableStateOf(true) }
    var quoteInserted by remember { mutableStateOf(false) }
    var showDiscardDialog by remember { mutableStateOf(false) }

    val canSubmit = !state.isSubmitting &&
        recipientId.isNotBlank() &&
        title.isNotBlank() &&
        body.isNotBlank()
    val hasDraft = title.isNotBlank() || body.isNotBlank()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NuPttBgDark)
            .imePadding()
            .navigationBarsPadding()
    ) {
        // Top bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(NuPttTopBlue)
                .statusBarsPadding()
                .height(56.dp)
                .padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(
                enabled = !state.isSubmitting,
                onClick = { if (hasDraft) showDiscardDialog = true else onBack() }
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回", tint = Color.White)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    text = "撰寫站內信（私訊）",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "寄件人：$loggedInUser",
                    color = Color.White.copy(alpha = 0.78f),
                    fontSize = 12.sp
                )
            }
            TextButton(
                enabled = canSubmit,
                onClick = { onSubmit(recipientId.trim(), title.trim(), body, saveCopy) }
            ) {
                if (state.isSubmitting) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                } else {
                    Icon(
                        Icons.AutoMirrored.Filled.Send,
                        contentDescription = null,
                        tint = if (canSubmit) Color.White else Color.White.copy(alpha = 0.4f),
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.width(4.dp))
                }
                Text(
                    text = if (state.isSubmitting) "寄送中" else "寄出",
                    color = if (canSubmit) Color.White else Color.White.copy(alpha = 0.4f),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            OutlinedTextField(
                value = recipientId,
                onValueChange = { recipientId = it.filterNot { ch -> ch.isWhitespace() } },
                label = { Text("收件人 PTT 帳號 (ID)") },
                placeholder = { Text("例：SYSOP") },
                singleLine = true,
                enabled = !state.isSubmitting,
                modifier = Modifier.fillMaxWidth()
            )

            OutlinedTextField(
                value = title,
                onValueChange = { if (it.length <= 50) title = it },
                label = { Text("信件主旨") },
                placeholder = { Text("請輸入站內信主旨") },
                singleLine = true,
                enabled = !state.isSubmitting,
                modifier = Modifier.fillMaxWidth()
            )

            if (state.initialBody.isNotBlank() && !quoteInserted) {
                OutlinedButton(
                    enabled = !state.isSubmitting,
                    onClick = {
                        quoteInserted = true
                        body = if (body.isBlank()) {
                            "\n\n${state.initialBody}"
                        } else {
                            "$body\n\n${state.initialBody}"
                        }
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(Icons.Default.FormatQuote, contentDescription = null, tint = NuPttPopCyan, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("帶入原信引文", color = NuPttPopCyan, fontSize = 13.sp)
                }
            }

            OutlinedTextField(
                value = body,
                onValueChange = { body = it },
                label = { Text("私訊內容") },
                placeholder = { Text("請輸入站內信內容…") },
                minLines = 10,
                maxLines = 22,
                enabled = !state.isSubmitting,
                modifier = Modifier.fillMaxWidth()
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .background(NuPttCardBg)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { if (!state.isSubmitting) saveCopy = !saveCopy }
                ) {
                    Checkbox(
                        checked = saveCopy,
                        onCheckedChange = { saveCopy = it },
                        enabled = !state.isSubmitting
                    )
                    Column {
                        Text("自存底稿", color = NuPttTextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text("寄出時自動保留一份備份到自己的 PTT 信箱", color = NuPttTextSecondary, fontSize = 12.sp)
                    }
                }
            }
        }
    }

    if (showDiscardDialog) {
        AlertDialog(
            onDismissRequest = { showDiscardDialog = false },
            containerColor = NuPttCardBg,
            title = { Text("放棄撰寫站內信？", color = NuPttTextPrimary) },
            text = { Text("目前尚未寄出，返回將遺失已輸入的內容。", color = NuPttTextSecondary, fontSize = 14.sp) },
            confirmButton = {
                TextButton(
                    onClick = {
                        showDiscardDialog = false
                        onBack()
                    }
                ) { Text("放棄並返回", color = NuPttHotRed, fontWeight = FontWeight.Bold) }
            },
            dismissButton = {
                TextButton(onClick = { showDiscardDialog = false }) { Text("繼續編輯", color = NuPttPopCyan) }
            }
        )
    }
}
