package com.nuptt.app.ui.screens

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuptt.app.data.ImageUploadService
import com.nuptt.app.data.PttUrlAndImageHelper
import com.nuptt.app.model.ArticleDetail
import com.nuptt.app.model.ArticleSummary
import com.nuptt.app.model.PushType
import kotlinx.coroutines.launch
import com.nuptt.app.ui.theme.NuPttCardBg
import com.nuptt.app.ui.theme.NuPttDivider
import com.nuptt.app.ui.theme.NuPttHotRed
import com.nuptt.app.ui.theme.NuPttPopCyan
import com.nuptt.app.ui.theme.NuPttPushYellow
import com.nuptt.app.ui.theme.NuPttTextPrimary
import com.nuptt.app.ui.theme.NuPttTextSecondary
import com.nuptt.app.ui.theme.NuPttTopBlue

@Composable
fun AddPttFavoriteBoardDialog(
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit
) {
    var boardInput by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = NuPttCardBg,
        title = { Text("新增看板至 PTT 我的最愛", color = NuPttTextPrimary) },
        text = {
            Column {
                Text(
                    text = "將透過 PTT 連線寫入您帳號內的 (F)avorite 清單並同步更新。",
                    color = NuPttTextSecondary,
                    fontSize = 13.sp
                )
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = boardInput,
                    onValueChange = { boardInput = it },
                    label = { Text("看板英文名稱（例：MacShop）") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                enabled = boardInput.isNotBlank(),
                onClick = { onConfirm(boardInput) },
                colors = ButtonDefaults.buttonColors(containerColor = NuPttTopBlue)
            ) { Text("加入最愛", color = Color.White) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("取消", color = NuPttTextSecondary) }
        }
    )
}

@Composable
fun PttLazyLoginDialog(
    isAuthenticating: Boolean,
    errorMessage: String?,
    savedAccounts: List<String> = emptyList(),
    onSwitchSavedAccount: (String) -> Unit = {},
    onRemoveSavedAccount: (String) -> Unit = {},
    onDismiss: () -> Unit,
    onConfirmLogin: (userId: String, password: String, remember: Boolean) -> Unit
) {
    var userId by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var rememberMe by remember { mutableStateOf(true) }

    AlertDialog(
        onDismissRequest = { if (!isAuthenticating) onDismiss() },
        containerColor = NuPttCardBg,
        title = { Text("登入 PTT 實業坊", color = NuPttTextPrimary, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text(
                    text = "登入後即啟用「網頁 ＋ PTT 雙通道同時互補」：網頁版秒開圖文零斷線，同時向 PTT 主機即時補齊最新文章與零延遲推文。",
                    color = NuPttTextSecondary,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
                if (savedAccounts.isNotEmpty()) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "已儲存帳號",
                        color = NuPttPopCyan,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(4.dp))
                    savedAccounts.forEach { acc ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = !isAuthenticating) { onSwitchSavedAccount(acc) }
                                .padding(vertical = 6.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = acc,
                                color = NuPttTextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium
                            )
                            TextButton(
                                enabled = !isAuthenticating,
                                onClick = { onRemoveSavedAccount(acc) }
                            ) {
                                Text("移除", color = NuPttHotRed, fontSize = 12.sp)
                            }
                        }
                    }
                    HorizontalDivider(color = NuPttDivider, thickness = 0.6.dp)
                }
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = userId,
                    onValueChange = { userId = it },
                    label = { Text("PTT 帳號 (ID)") },
                    singleLine = true,
                    enabled = !isAuthenticating,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("密碼") },
                    singleLine = true,
                    enabled = !isAuthenticating,
                    visualTransformation = PasswordVisualTransformation(),
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { rememberMe = !rememberMe }
                ) {
                    Checkbox(checked = rememberMe, onCheckedChange = { rememberMe = it })
                    Text("記住帳號", color = NuPttTextSecondary, fontSize = 13.sp)
                }
                if (errorMessage != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(errorMessage, color = NuPttHotRed, fontSize = 13.sp)
                }
            }
        },
        confirmButton = {
            Button(
                enabled = !isAuthenticating,
                onClick = { onConfirmLogin(userId, password, rememberMe) },
                colors = ButtonDefaults.buttonColors(containerColor = NuPttTopBlue)
            ) {
                if (isAuthenticating) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text("登入", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(enabled = !isAuthenticating, onClick = onDismiss) { Text("取消", color = NuPttTextSecondary) }
        }
    )
}

@Composable
fun PushCommentDialog(
    loggedInUser: String,
    isSubmitting: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (PushType, String, Boolean) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedType by remember { mutableStateOf(PushType.PUSH) }
    var commentText by remember { mutableStateOf("") }
    var trackArticle by remember { mutableStateOf(true) }
    var isUploadingImage by remember { mutableStateOf(false) }
    var uploadStatus by remember { mutableStateOf<String?>(null) }
    var uploadError by remember { mutableStateOf<String?>(null) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null && !isUploadingImage) {
            isUploadingImage = true
            uploadError = null
            uploadStatus = "正在上傳圖片並產生短網址..."
            scope.launch {
                val result = ImageUploadService.uploadImageWithMeta(context, uri)
                isUploadingImage = false
                result.onSuccess { uploaded ->
                    commentText = ImageUploadService.appendUploadedImageUrl(
                        currentText = commentText,
                        imageUrl = uploaded.url,
                        singleLineMode = true
                    ).take(200)
                    uploadStatus = if (uploaded.isTemporaryBackup) {
                        "已插入圖片短網址（備援臨時圖床，72 小時後失效）"
                    } else {
                        "已插入圖片短網址"
                    }
                }.onFailure { err ->
                    uploadStatus = null
                    uploadError = err.message ?: "圖片上傳失敗，請稍後再試"
                }
            }
        }
    }

    val segments = remember(commentText) {
        PttUrlAndImageHelper.splitPushCommentSegments(commentText)
    }

    AlertDialog(
        onDismissRequest = { if (!isSubmitting && !isUploadingImage) onDismiss() },
        containerColor = Color(0xFF2C2F36),
        title = { Text("推/噓文（支援長文自動分段）", color = Color.White, fontSize = 19.sp, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                OutlinedTextField(
                    value = commentText,
                    onValueChange = { if (it.length <= 200) commentText = it },
                    placeholder = { Text("請輸入訊息（超過單行自動拆段接續送出，帳號：$loggedInUser）") },
                    maxLines = 4,
                    enabled = !isSubmitting && !isUploadingImage,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    enabled = !isSubmitting && !isUploadingImage,
                    onClick = {
                        imagePicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isUploadingImage) {
                        CircularProgressIndicator(
                            color = NuPttPopCyan,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("圖片上傳中...", color = NuPttPopCyan, fontSize = 13.sp)
                    } else {
                        Icon(
                            imageVector = Icons.Default.AddPhotoAlternate,
                            contentDescription = "上傳圖片",
                            tint = NuPttPopCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("上傳圖片（自動產生短網址）", color = NuPttPopCyan, fontSize = 13.sp)
                    }
                }
                if (uploadStatus != null && !isUploadingImage) {
                    Spacer(Modifier.height(4.dp))
                    Text(uploadStatus!!, color = NuPttPopCyan, fontSize = 12.sp)
                }
                if (uploadError != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(uploadError!!, color = NuPttHotRed, fontSize = 12.sp)
                }
                if (segments.size > 1) {
                    Spacer(Modifier.height(6.dp))
                    Text("將自動分成 ${segments.size} 段送出：", color = NuPttPushYellow, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    segments.take(5).forEachIndexed { idx, seg ->
                        val tag = if (idx == 0) selectedType.label else "[→]"
                        Text(
                            text = "${idx + 1}. $tag $seg",
                            color = NuPttTextSecondary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    PushType.entries.forEach { pt ->
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.clickable { selectedType = pt }
                        ) {
                            RadioButton(selected = selectedType == pt, onClick = { selectedType = pt })
                            Text(pt.label, color = Color.White, fontSize = 14.sp)
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.clickable { trackArticle = !trackArticle }
                ) {
                    Checkbox(checked = trackArticle, onCheckedChange = { trackArticle = it })
                    Text("加入推文追蹤", color = Color.White, fontSize = 14.sp)
                }
            }
        },
        confirmButton = {
            TextButton(
                enabled = !isSubmitting && !isUploadingImage && commentText.isNotBlank(),
                onClick = { onSubmit(selectedType, commentText, trackArticle) }
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(color = NuPttPopCyan, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                }
                Text("送出", color = NuPttPopCyan, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        },
        dismissButton = {
            TextButton(enabled = !isSubmitting && !isUploadingImage, onClick = onDismiss) {
                Text("取消", color = NuPttPopCyan, fontSize = 15.sp)
            }
        }
    )
}

@Composable
fun ReplyArticleDialog(
    detail: ArticleDetail,
    loggedInUser: String,
    isSubmitting: Boolean,
    onDismiss: () -> Unit,
    onSubmit: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var replyBody by remember { mutableStateOf("") }
    var isUploadingImage by remember { mutableStateOf(false) }
    var uploadStatus by remember { mutableStateOf<String?>(null) }
    var uploadError by remember { mutableStateOf<String?>(null) }

    val imagePicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia()
    ) { uri ->
        if (uri != null && !isUploadingImage) {
            isUploadingImage = true
            uploadError = null
            uploadStatus = "正在上傳圖片並產生短網址..."
            scope.launch {
                val result = ImageUploadService.uploadImageWithMeta(context, uri)
                isUploadingImage = false
                result.onSuccess { uploaded ->
                    replyBody = ImageUploadService.appendUploadedImageUrl(
                        currentText = replyBody,
                        imageUrl = uploaded.url,
                        singleLineMode = false
                    )
                    uploadStatus = if (uploaded.isTemporaryBackup) {
                        "已插入圖片短網址（備援臨時圖床，72 小時後失效）"
                    } else {
                        "已插入圖片短網址"
                    }
                }.onFailure { err ->
                    uploadStatus = null
                    uploadError = err.message ?: "圖片上傳失敗，請稍後再試"
                }
            }
        }
    }

    AlertDialog(
        onDismissRequest = { if (!isSubmitting && !isUploadingImage) onDismiss() },
        containerColor = NuPttCardBg,
        title = { Text("回覆至 ${detail.board} 板", color = NuPttTextPrimary, fontSize = 18.sp) },
        text = {
            Column {
                Text(
                    text = "Re: ${detail.title.removePrefix("Re: ").trim()}",
                    color = NuPttPopCyan,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = replyBody,
                    onValueChange = { replyBody = it },
                    label = { Text("輸入回文內容（以 $loggedInUser 發表）") },
                    minLines = 5,
                    maxLines = 9,
                    enabled = !isSubmitting && !isUploadingImage,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedButton(
                    enabled = !isSubmitting && !isUploadingImage,
                    onClick = {
                        imagePicker.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    if (isUploadingImage) {
                        CircularProgressIndicator(
                            color = NuPttPopCyan,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("圖片上傳中...", color = NuPttPopCyan, fontSize = 13.sp)
                    } else {
                        Icon(
                            imageVector = Icons.Default.AddPhotoAlternate,
                            contentDescription = "上傳圖片",
                            tint = NuPttPopCyan,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("上傳圖片（自動插入短網址）", color = NuPttPopCyan, fontSize = 13.sp)
                    }
                }
                if (uploadStatus != null && !isUploadingImage) {
                    Spacer(Modifier.height(4.dp))
                    Text(uploadStatus!!, color = NuPttPopCyan, fontSize = 12.sp)
                }
                if (uploadError != null) {
                    Spacer(Modifier.height(4.dp))
                    Text(uploadError!!, color = NuPttHotRed, fontSize = 12.sp)
                }
                Spacer(Modifier.height(6.dp))
                OutlinedButton(
                    onClick = { context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://term.ptt.cc"))) },
                    modifier = Modifier.fillMaxWidth()
                ) { Text("或開啟官方 term.ptt.cc 完整編輯器", fontSize = 12.sp) }
            }
        },
        confirmButton = {
            Button(
                enabled = !isSubmitting && !isUploadingImage && replyBody.isNotBlank(),
                onClick = { onSubmit(replyBody) },
                colors = ButtonDefaults.buttonColors(containerColor = NuPttTopBlue)
            ) {
                if (isSubmitting) {
                    CircularProgressIndicator(color = Color.White, strokeWidth = 2.dp, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text("送出回文", color = Color.White)
            }
        },
        dismissButton = {
            TextButton(enabled = !isSubmitting && !isUploadingImage, onClick = onDismiss) {
                Text("取消", color = NuPttTextSecondary)
            }
        }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ArticleListBottomSheet(
    title: String,
    emptyHint: String,
    articles: List<ArticleSummary>,
    onDismiss: () -> Unit,
    onOpenArticle: (ArticleSummary) -> Unit
) {
    ModalBottomSheet(onDismissRequest = onDismiss, containerColor = NuPttCardBg) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 28.dp)
        ) {
            Text(
                text = "$title（${articles.size}）",
                color = NuPttTextPrimary,
                fontSize = 18.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)
            )
            HorizontalDivider(color = NuPttDivider)
            if (articles.isEmpty()) {
                Text(emptyHint, color = NuPttTextSecondary, fontSize = 14.sp, modifier = Modifier.padding(20.dp))
            } else {
                LazyColumn {
                    items(articles, key = { it.url }) { item ->
                        NuPttBoardArticleRow(
                            article = item,
                            isRead = false,
                            showBoardPrefix = true,
                            onClick = {
                                onDismiss()
                                onOpenArticle(item)
                            }
                        )
                        HorizontalDivider(color = NuPttDivider, thickness = 0.6.dp)
                    }
                }
            }
        }
    }
}
