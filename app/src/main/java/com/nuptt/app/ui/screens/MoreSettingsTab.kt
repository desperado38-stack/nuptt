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
import androidx.compose.material.icons.filled.BugReport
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
internal fun MoreTabContent(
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
            val context = androidx.compose.ui.platform.LocalContext.current
            MoreMenuRow(
                Icons.Default.BugReport,
                "匯出錯誤紀錄",
                "僅儲存在本機，回報閃退問題時可手動分享",
                onClick = {
                    val logs = com.nuptt.app.data.CrashLogStore.readLogs().trim()
                    if (logs.isEmpty()) {
                        android.widget.Toast.makeText(context, "目前沒有錯誤紀錄", android.widget.Toast.LENGTH_SHORT).show()
                    } else {
                        val share = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(android.content.Intent.EXTRA_SUBJECT, "NuPTT v${BuildConfig.VERSION_NAME} 錯誤紀錄")
                            putExtra(android.content.Intent.EXTRA_TEXT, logs)
                        }
                        context.startActivity(android.content.Intent.createChooser(share, "分享錯誤紀錄"))
                    }
                }
            )
            MoreMenuRow(Icons.Default.Info, "關於 NuPTT v${BuildConfig.VERSION_NAME}", "零廣告・無背景排程・Live追更・多圖床懶解析・四種熱門演算法・雙通道/純PTT連線", {})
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
