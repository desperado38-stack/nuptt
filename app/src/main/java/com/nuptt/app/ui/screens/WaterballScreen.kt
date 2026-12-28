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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.rounded.Archive
import androidx.compose.material.icons.rounded.WaterDrop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuptt.app.data.bbs.BbsWaterballHelpers
import com.nuptt.app.model.PttWaterballItem
import com.nuptt.app.model.WaterballPostAction
import com.nuptt.app.model.WaterballType
import com.nuptt.app.ui.WaterballScreenState
import com.nuptt.app.ui.theme.NuPttBgDark
import com.nuptt.app.ui.theme.NuPttCardBg
import com.nuptt.app.ui.theme.NuPttDivider
import com.nuptt.app.ui.theme.NuPttElevatedBg
import com.nuptt.app.ui.theme.NuPttHotOrange
import com.nuptt.app.ui.theme.NuPttHotRed
import com.nuptt.app.ui.theme.NuPttPopCyan
import com.nuptt.app.ui.theme.NuPttSearchBarBg
import com.nuptt.app.ui.theme.NuPttTextPrimary
import com.nuptt.app.ui.theme.NuPttTextSecondary
import com.nuptt.app.ui.theme.NuPttTopBlue

@Composable
fun WaterballScreen(
    state: WaterballScreenState,
    loggedInUser: String,
    listState: LazyListState,
    onBack: () -> Unit,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onPostAction: (WaterballPostAction) -> Unit,
    onThrowWaterball: (targetId: String, content: String, onSent: () -> Unit) -> Unit
) {
    var targetId by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var showMenu by remember { mutableStateOf(false) }
    var pendingConfirmAction by remember { mutableStateOf<WaterballPostAction?>(null) }

    val byteCount = remember(message) { BbsWaterballHelpers.big5ByteLength(message) }
    val canSend = !state.isSending && !state.isProcessingPostAction &&
        targetId.trim().isNotEmpty() && message.trim().isNotEmpty()

    LaunchedEffect(state.items.size) {
        if (state.items.isNotEmpty()) {
            listState.animateScrollToItem(state.items.lastIndex)
        }
    }

    val doSend = {
        if (canSend) {
            onThrowWaterball(targetId.trim(), message.trim()) {
                message = ""
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(NuPttBgDark)
            .imePadding()
    ) {
        // Top Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(NuPttTopBlue)
                .statusBarsPadding()
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            IconButton(onClick = onBack) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                    contentDescription = "返回",
                    tint = Color.White
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "水球（即時訊息）",
                    color = Color.White,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (loggedInUser.isNotBlank()) {
                    Text(
                        text = "$loggedInUser · 對方須同時在線上",
                        color = NuPttTextSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            IconButton(
                onClick = onRefresh,
                enabled = !state.isLoading && !state.isRefreshing && !state.isProcessingPostAction
            ) {
                if (state.isRefreshing || state.isProcessingPostAction) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = NuPttPopCyan
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.Refresh,
                        contentDescription = "重新整理水球紀錄",
                        tint = Color.White
                    )
                }
            }
            Box {
                IconButton(
                    onClick = { showMenu = true },
                    enabled = !state.isLoading && !state.isProcessingPostAction
                ) {
                    Icon(
                        imageVector = Icons.Default.MoreVert,
                        contentDescription = "水球紀錄選項",
                        tint = Color.White
                    )
                }
                DropdownMenu(
                    expanded = showMenu,
                    onDismissRequest = { showMenu = false },
                    modifier = Modifier.background(NuPttElevatedBg)
                ) {
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(Icons.Rounded.Archive, contentDescription = null, tint = NuPttPopCyan)
                        },
                        text = { Text("存入信箱並清空熱訊", color = NuPttTextPrimary) },
                        onClick = {
                            showMenu = false
                            pendingConfirmAction = WaterballPostAction.MAILBOX
                        }
                    )
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(Icons.Default.DeleteOutline, contentDescription = null, tint = NuPttHotRed)
                        },
                        text = { Text("清除水球紀錄", color = NuPttHotRed) },
                        onClick = {
                            showMenu = false
                            pendingConfirmAction = WaterballPostAction.CLEAR
                        }
                    )
                }
            }
        }

        // Content Area
        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when {
                state.isLoading -> {
                    Column(
                        modifier = Modifier.align(Alignment.Center),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        CircularProgressIndicator(color = NuPttPopCyan, strokeWidth = 2.5.dp)
                        Text("正在讀取 PTT 熱訊紀錄…", color = NuPttTextSecondary, fontSize = 13.sp)
                    }
                }

                state.error != null && state.items.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text(
                            text = state.error,
                            color = NuPttHotRed,
                            fontSize = 14.sp
                        )
                        TextButton(onClick = onRetry) {
                            Text("重試", color = NuPttPopCyan, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                state.items.isEmpty() -> {
                    Column(
                        modifier = Modifier
                            .align(Alignment.Center)
                            .padding(horizontal = 32.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.WaterDrop,
                            contentDescription = null,
                            tint = NuPttPopCyan.copy(alpha = 0.65f),
                            modifier = Modifier.size(44.dp)
                        )
                        Text(
                            text = "目前沒有水球紀錄",
                            color = NuPttTextPrimary,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "水球需雙方同時在線上才能即時互丟；\n若對方不在線上，請改用「站內信箱」。",
                            color = NuPttTextSecondary,
                            fontSize = 13.sp,
                            lineHeight = 19.sp
                        )
                    }
                }

                else -> {
                    LazyColumn(
                        state = listState,
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        item(key = "wb_hint") {
                            Text(
                                text = "點一下對話氣泡即可帶入對方帳號回覆",
                                color = NuPttTextSecondary,
                                fontSize = 11.sp,
                                modifier = Modifier.padding(bottom = 2.dp)
                            )
                        }
                        itemsIndexed(
                            items = state.items,
                            key = { idx, item -> "${item.type}_${item.targetId}_${item.dateText}_$idx" }
                        ) { _, item ->
                            WaterballBubbleRow(
                                item = item,
                                onSelectTarget = { id -> targetId = id }
                            )
                        }
                    }
                }
            }
        }

        if (!state.error.isNullOrBlank() && state.items.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(NuPttHotRed.copy(alpha = 0.14f))
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = state.error,
                    color = NuPttHotRed,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
        }

        HorizontalDivider(color = NuPttDivider, thickness = 1.dp)

        // Bottom Throw-Waterball Composer
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(NuPttTopBlue)
                .navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = targetId,
                    onValueChange = { targetId = it.replace(" ", "").take(16) },
                    label = { Text("對方 ID", fontSize = 12.sp) },
                    placeholder = { Text("例：SYSOP", fontSize = 12.sp) },
                    singleLine = true,
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NuPttPopCyan,
                        unfocusedBorderColor = NuPttDivider,
                        focusedTextColor = NuPttTextPrimary,
                        unfocusedTextColor = NuPttTextPrimary,
                        focusedLabelColor = NuPttPopCyan,
                        unfocusedLabelColor = NuPttTextSecondary,
                        focusedContainerColor = NuPttSearchBarBg,
                        unfocusedContainerColor = NuPttSearchBarBg,
                        cursorColor = NuPttPopCyan
                    ),
                    modifier = Modifier.width(132.dp)
                )
                Text(
                    text = "$byteCount/${BbsWaterballHelpers.MAX_WATERBALL_BYTES} 位元組",
                    color = if (byteCount > BbsWaterballHelpers.MAX_WATERBALL_BYTES) NuPttHotOrange else NuPttTextSecondary,
                    fontSize = 11.sp,
                    modifier = Modifier.weight(1f)
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = message,
                    onValueChange = { message = it.replace("\n", "") },
                    placeholder = { Text("輸入單行水球訊息…", fontSize = 13.sp) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { doSend() }),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = NuPttPopCyan,
                        unfocusedBorderColor = NuPttDivider,
                        focusedTextColor = NuPttTextPrimary,
                        unfocusedTextColor = NuPttTextPrimary,
                        focusedContainerColor = NuPttSearchBarBg,
                        unfocusedContainerColor = NuPttSearchBarBg,
                        cursorColor = NuPttPopCyan
                    ),
                    modifier = Modifier.weight(1f)
                )
                Box(
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (canSend) NuPttPopCyan else NuPttElevatedBg)
                        .clickable(enabled = canSend, onClick = doSend),
                    contentAlignment = Alignment.Center
                ) {
                    if (state.isSending) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(20.dp),
                            strokeWidth = 2.dp,
                            color = Color(0xFF1A1200)
                        )
                    } else {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.Send,
                            contentDescription = "丟水球",
                            tint = if (canSend) Color(0xFF1A1200) else NuPttTextSecondary,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
    }

    pendingConfirmAction?.let { action ->
        val title = if (action == WaterballPostAction.MAILBOX) {
            "存入站內信箱"
        } else {
            "清除水球紀錄"
        }
        val body = if (action == WaterballPostAction.MAILBOX) {
            "將目前的 PTT 熱訊紀錄備份存入你的站內信箱，並清空熱訊列表？"
        } else {
            "確定要清除 PTT 上的水球紀錄嗎？此動作無法復原。"
        }
        AlertDialog(
            onDismissRequest = { pendingConfirmAction = null },
            containerColor = NuPttElevatedBg,
            title = { Text(title, color = NuPttTextPrimary, fontWeight = FontWeight.Bold) },
            text = { Text(body, color = NuPttTextSecondary, fontSize = 14.sp) },
            confirmButton = {
                TextButton(
                    onClick = {
                        pendingConfirmAction = null
                        onPostAction(action)
                    }
                ) {
                    Text(
                        text = if (action == WaterballPostAction.CLEAR) "確定清除" else "確定存入",
                        color = if (action == WaterballPostAction.CLEAR) NuPttHotRed else NuPttPopCyan,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingConfirmAction = null }) {
                    Text("取消", color = NuPttTextSecondary)
                }
            }
        )
    }
}

@Composable
private fun WaterballBubbleRow(
    item: PttWaterballItem,
    onSelectTarget: (String) -> Unit
) {
    val isSent = item.type == WaterballType.SEND
    val alignment = if (isSent) Alignment.End else Alignment.Start
    val bubbleBg = if (isSent) NuPttPopCyan.copy(alpha = 0.16f) else NuPttCardBg
    val bubbleBorder = if (isSent) NuPttPopCyan.copy(alpha = 0.45f) else NuPttDivider
    val label = if (isSent) "To ${item.targetId}" else "★ ${item.targetId}"
    val labelColor = if (isSent) NuPttPopCyan else NuPttHotOrange

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = alignment
    ) {
        Text(
            text = label,
            color = labelColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
        )
        Box(
            modifier = Modifier
                .widthIn(max = 290.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(bubbleBg)
                .border(1.dp, bubbleBorder, RoundedCornerShape(12.dp))
                .clickable { onSelectTarget(item.targetId) }
                .padding(horizontal = 12.dp, vertical = 8.dp)
        ) {
            Column {
                Text(
                    text = item.content,
                    color = NuPttTextPrimary,
                    fontSize = 14.sp,
                    lineHeight = 20.sp
                )
                Spacer(Modifier.height(3.dp))
                Text(
                    text = item.dateText,
                    color = NuPttTextSecondary,
                    fontSize = 10.sp
                )
            }
        }
    }
}
