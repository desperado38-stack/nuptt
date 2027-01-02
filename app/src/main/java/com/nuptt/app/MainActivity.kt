package com.nuptt.app

import com.nuptt.app.ui.*
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.nuptt.app.model.BoardSearchMode
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.sp
import com.nuptt.app.model.UiFontScalePreset
import com.nuptt.app.ui.theme.LocalBaseFontScale
import com.nuptt.app.ui.theme.NuPttElevatedBg
import com.nuptt.app.ui.theme.NuPttPopCyan
import com.nuptt.app.ui.theme.NuPttTextPrimary
import com.nuptt.app.ui.theme.NuPttTextSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.nuptt.app.ui.MainTab
import com.nuptt.app.ui.MainViewModel
import com.nuptt.app.ui.ScreenLayer
import com.nuptt.app.ui.components.FullscreenZoomableImageDialog
import com.nuptt.app.ui.components.LocalCloudImageProxyEnabled
import com.nuptt.app.ui.components.SwipeBackStackContainer
import com.nuptt.app.ui.screens.AddPttFavoriteBoardDialog
import com.nuptt.app.ui.screens.ArticleDetailScreen
import com.nuptt.app.ui.screens.ArticleListBottomSheet
import com.nuptt.app.ui.screens.BoardArticleListScreen
import com.nuptt.app.ui.screens.ComposeMailScreen
import com.nuptt.app.ui.screens.ComposePostScreen
import com.nuptt.app.ui.screens.CoverStoryOptionsScreen
import com.nuptt.app.ui.screens.CustomHotPagerScreen
import com.nuptt.app.ui.screens.EditArticleScreen
import com.nuptt.app.ui.screens.EditCustomHotBoardsScreen
import com.nuptt.app.ui.screens.HomeRootScreen
import com.nuptt.app.ui.screens.MailDetailScreen
import com.nuptt.app.ui.screens.MailInboxScreen
import com.nuptt.app.ui.screens.NuHotFullScreen
import com.nuptt.app.ui.screens.PttLazyLoginDialog
import com.nuptt.app.ui.screens.PushCommentDialog
import com.nuptt.app.ui.screens.ReplyArticleDialog
import com.nuptt.app.ui.theme.NuPttBgDark
import com.nuptt.app.ui.theme.NuPttTopBlue
import com.nuptt.app.ui.theme.NuPttTheme

class MainActivity : ComponentActivity() {

    private val mainViewModel: MainViewModel by viewModels()

    override fun onStart() {
        super.onStart()
        mainViewModel.onAppForegrounded()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            mainViewModel.onAppBackgrounded()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(NuPttTopBlue.toArgb()),
            navigationBarStyle = SystemBarStyle.dark(NuPttBgDark.toArgb())
        )
        super.onCreate(savedInstanceState)

        setContent {
            NuPttTheme {
                val vm = mainViewModel
                val state by vm.uiState.collectAsStateWithLifecycle()

                LaunchedEffect(state.toastMessage) {
                    state.toastMessage?.let { msg ->
                        val duration = if (msg.length > 22) Toast.LENGTH_LONG else Toast.LENGTH_SHORT
                        Toast.makeText(this@MainActivity, msg, duration).show()
                        vm.consumeToast()
                    }
                }

                val exportProfileLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.CreateDocument("application/json")
                ) { uri ->
                    if (uri == null) return@rememberLauncherForActivityResult
                    runCatching {
                        val json = vm.buildProfileBackupJson()
                        contentResolver.openOutputStream(uri)?.use { stream ->
                            stream.write(json.toByteArray(Charsets.UTF_8))
                            stream.flush()
                        } ?: error("無法開啟匯出檔案")
                    }.fold(
                        onSuccess = { vm.showToast("已匯出個人設定檔") },
                        onFailure = { err -> vm.showToast("匯出失敗：${err.localizedMessage ?: "未知錯誤"}") }
                    )
                }

                val importProfileLauncher = rememberLauncherForActivityResult(
                    contract = ActivityResultContracts.OpenDocument()
                ) { uri ->
                    if (uri == null) return@rememberLauncherForActivityResult
                    runCatching {
                        contentResolver.openInputStream(uri)?.use { stream ->
                            stream.bufferedReader(Charsets.UTF_8).readText()
                        } ?: error("無法讀取選取檔案")
                    }.fold(
                        onSuccess = { raw -> vm.prepareImportProfileBackup(raw) },
                        onFailure = { err -> vm.showToast("讀取失敗：${err.localizedMessage ?: "未知錯誤"}") }
                    )
                }

                // System back button pops one layer at a time with slide-out animation
                BackHandler(
                    enabled = state.fullscreenImageUrl != null ||
                        state.layerStack.isNotEmpty() ||
                        state.boardSearchQuery.isNotEmpty() ||
                        state.selectedTab != MainTab.COVER_STORIES
                ) {
                    when {
                        state.fullscreenImageUrl != null -> vm.closeFullscreenImage()
                        state.layerStack.isNotEmpty() -> vm.requestAnimatedPopLayer()
                        state.boardSearchQuery.isNotEmpty() -> vm.updateBoardSearchQuery("")
                        state.selectedTab != MainTab.COVER_STORIES -> vm.selectMainTab(MainTab.COVER_STORIES)
                    }
                }

                val filteredBoards = remember(state.boardSearchQuery, state.hotBoards, state.pttFavorites) {
                    vm.getFilteredBoards(state.boardSearchQuery)
                }

                val baseDensity = LocalDensity.current
                val effectiveFontScale = remember(baseDensity.fontScale, state.uiFontScalePreset) {
                    UiFontScalePreset.resolveEffectiveFontScale(baseDensity.fontScale, state.uiFontScalePreset)
                }

                CompositionLocalProvider(
                    LocalCloudImageProxyEnabled provides state.cloudImageProxyEnabled,
                    LocalBaseFontScale provides baseDensity.fontScale,
                    LocalDensity provides Density(density = baseDensity.density, fontScale = effectiveFontScale)
                ) {
                // NuPTT Multi-Layer Stack: swipe right anywhere in the middle of the screen to pop!
                SwipeBackStackContainer(
                    baseContent = {
                        HomeRootScreen(
                            state = state,
                            filteredBoards = filteredBoards,
                            getHomeTabListState = vm.scrollStore::homeListState,
                            onSearchQueryChange = vm::updateBoardSearchQuery,
                            onSelectMainTab = vm::selectMainTab,
                            onOpenNuHot = vm::openAndRefreshNuHot,
                            onOpenCustomHot = vm::pushCustomHotLayer,
                            onOpenCoverOptions = vm::pushCoverOptionsLayer,
                            onOpenBoard = vm::openBoard,
                            onSyncPttFavorites = vm::requestSyncPttFavorites,
                            onOpenAddPttFavoriteDialog = { vm.setShowAddPttFavoriteDialog(true) },
                            onOpenArticle = vm::openArticle,
                            onRetryStartup = vm::retryStartupLoadIfError,
                            onPullRefreshLanding = vm::pullRefreshLandingCoverStories,
                            onRequestLogin = vm::requestLoginOnly,
                            onLogout = vm::logout,
                            onSelectConnectionMode = vm::setConnectionMode,
                            onSelectHotRankingMode = vm::setHotRankingMode,
                            onToggleCloudImageProxy = vm::setCloudImageProxyEnabled,
                            onOpenBookmarks = { vm.setShowBookmarksSheet(true) },
                            onOpenTracked = { vm.setShowTrackedSheet(true) },
                            onOpenMailInbox = vm::requestOpenMailInbox,
                            onChangeFontSizeSp = vm::setArticleFontSizeSp,
                            onSelectUiFontScalePreset = vm::setUiFontScalePreset,
                            onClearHistory = vm::clearHistory,
                            onClearCache = vm::clearImageAndWebCache,
                            onExportProfile = {
                                val dateTag = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                                exportProfileLauncher.launch("nuptt-backup-$dateTag.json")
                            },
                            onImportProfile = {
                                importProfileLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                            },
                            onCheckForUpdate = vm::checkForAppUpdate,
                            onRequestCoverEnrichment = vm::requestCoverEnrichment,
                            getCustomHotTabListState = { tabKey ->
                                vm.scrollStore.customHotListState(com.nuptt.app.ui.NavigationScrollStore.HOME_HOT_FEED_KEY, tabKey)
                            },
                            onEnsureCustomHotBoardLoaded = vm::ensureCustomBoardLoaded,
                            onRefreshCustomHotTab = vm::refreshCustomHotTab
                        )
                    },
                    layers = state.layerStack,
                    layerKey = { it.layerId },
                    canLayerSwipeBack = { layer ->
                        state.fullscreenImageUrl == null && when (layer) {
                            is ScreenLayer.CustomHot -> layer.currentPageIndex == 0
                            is ScreenLayer.Board -> !layer.state.showSearchDialog
                            is ScreenLayer.ComposePost -> false
                            is ScreenLayer.EditArticle -> false
                            is ScreenLayer.ComposeMail -> false
                            else -> true
                        }
                    },
                    popTriggerToken = state.popAnimationToken,
                    onPopTopLayer = vm::commitPopTopLayer
                ) { layer ->
                    when (layer) {
                        is ScreenLayer.NuHot -> {
                            NuHotFullScreen(
                                articles = state.jHotArticles,
                                listState = vm.scrollStore.layerListState(layer.layerId),
                                isRefreshing = state.isRefreshingNuHot,
                                readUrls = state.readArticleUrls,
                                showImages = state.showCoverImages,
                                showSnippets = state.showCoverSnippets,
                                onBack = vm::requestAnimatedPopLayer,
                                onRefresh = vm::refreshNuHotArticles,
                                onOpenArticle = vm::openArticle,
                                onOpenBoard = vm::openBoard,
                                onRequestCoverEnrichment = vm::requestCoverEnrichment
                            )
                        }

                        is ScreenLayer.CustomHot -> {
                            CustomHotPagerScreen(
                                state = state,
                                initialPageIndex = layer.currentPageIndex,
                                getTabListState = { tabKey ->
                                    vm.scrollStore.customHotListState(layer.layerId, tabKey)
                                },
                                onBack = vm::requestAnimatedPopLayer,
                                onOpenSettings = vm::pushCoverOptionsLayer,
                                onPageChanged = { idx -> vm.updateCustomHotPageIndex(layer.layerId, idx) },
                                onEnsureBoardLoaded = vm::ensureCustomBoardLoaded,
                                onRefreshTab = vm::refreshCustomHotTab,
                                onOpenArticle = vm::openArticle,
                                onOpenBoard = vm::openBoard,
                                onRequestCoverEnrichment = vm::requestCoverEnrichment
                            )
                        }

                        is ScreenLayer.CoverOptions,
                        is ScreenLayer.EditCustomBoards -> {
                            EditCustomHotBoardsScreen(
                                currentBoards = state.customHotBoards,
                                availableBoards = state.hotBoards,
                                onBack = vm::requestAnimatedPopLayer,
                                onSave = vm::saveCustomHotBoardsText,
                                onResetPersonalization = vm::resetCoverPersonalization
                            )
                        }

                        is ScreenLayer.Board -> {
                            val boardState = layer.state
                            val inFav = state.pttFavorites.any {
                                it.name.equals(boardState.boardName, ignoreCase = true)
                            }
                            BoardArticleListScreen(
                                boardState = boardState,
                                listState = vm.scrollStore.layerListState(layer.layerId),
                                readArticleUrls = state.readArticleUrls,
                                inPttFavorites = inFav,
                                loggedInUser = state.loggedInUser,
                                isArticleActionBusy = state.isSubmittingInteraction,
                                onBack = vm::requestAnimatedPopLayer,
                                onAddBoardToPttFavorites = {
                                    vm.requestAddBoardToPttFavorites(boardState.boardName)
                                },
                                onOpenComposePost = {
                                    vm.requestOpenComposePost(boardState.boardName, boardState.boardLabel)
                                },
                                onOpenSearchDialog = {
                                    vm.setBoardSearchDialogVisible(layer.layerId, true)
                                },
                                onDismissSearchDialog = {
                                    vm.setBoardSearchDialogVisible(layer.layerId, false)
                                },
                                onPushSearchLayer = { mode, kw ->
                                    vm.pushBoardSearchLayer(layer.layerId, mode, kw)
                                },
                                onPullRefresh = { vm.pullRefreshBoardLayer(layer.layerId) },
                                onRetry = { vm.retryBoardLayer(layer.layerId) },
                                onLoadMore = { vm.loadMoreBoardArticles(layer.layerId) },
                                onOpenArticle = vm::openArticle,
                                onDeleteArticle = { article -> vm.deleteOwnArticle(article) },
                                onEditArticleTitle = { article, newTitle ->
                                    vm.editOwnArticleTitle(article, newTitle)
                                },
                                onEditArticleBody = { article -> vm.openEditArticleLayer(article) },
                                onSearchThread = { board, baseTitle ->
                                    vm.openBoardWithFilter(board, BoardSearchMode.THREAD, baseTitle)
                                },
                                onSearchAuthor = { board, authorId ->
                                    vm.openBoardWithFilter(board, BoardSearchMode.AUTHOR, authorId)
                                },
                                onSendMailToUser = { recipientId, initialTitle ->
                                    vm.requestOpenComposeMail(
                                        recipientId = recipientId,
                                        initialTitle = initialTitle
                                    )
                                }
                            )
                        }

                        is ScreenLayer.Article -> {
                            val articleState = layer.state
                            val isSaved = state.bookmarkedArticles.any {
                                it.url == articleState.summary.url
                            }
                            ArticleDetailScreen(
                                articleState = articleState,
                                listState = vm.scrollStore.layerListState(layer.layerId),
                                articleFontSizeSp = state.articleFontSizeSp,
                                isBookmarked = isSaved,
                                isLoggedIn = state.loggedInUser != null,
                                loggedInUser = state.loggedInUser,
                                isActionBusy = state.isSubmittingInteraction,
                                onBack = vm::requestAnimatedPopLayer,
                                onOpenBoard = vm::openBoard,
                                onSearchThread = { board, baseTitle ->
                                    vm.openBoardWithFilter(board, BoardSearchMode.THREAD, baseTitle)
                                },
                                onSearchAuthor = { board, authorId ->
                                    vm.openBoardWithFilter(board, BoardSearchMode.AUTHOR, authorId)
                                },
                                onChangeFontSizeSp = vm::setArticleFontSizeSp,
                                onToggleBookmark = { vm.toggleBookmark(articleState.summary) },
                                onOpenFullscreenImage = vm::openFullscreenImage,
                                onRequestLogin = vm::requestLoginOnly,
                                onRequestPush = { detail ->
                                    vm.requestPushComment(detail, articleState.summary)
                                },
                                onRequestReply = vm::requestReplyArticle,
                                onSendMailToUser = { recipientId, initialTitle ->
                                    vm.requestOpenComposeMail(
                                        recipientId = recipientId,
                                        initialTitle = initialTitle
                                    )
                                },
                                onEditArticleTitle = { article, newTitle ->
                                    vm.editOwnArticleTitle(article, newTitle)
                                },
                                onEditArticleBody = { article -> vm.openEditArticleLayer(article) },
                                onDeleteArticle = { article ->
                                    vm.deleteOwnArticle(article, popArticleLayerId = layer.layerId)
                                },
                                onPullRefresh = { vm.pullRefreshArticleLayer(layer.layerId) },
                                onLoadLatestPushes = { vm.loadLatestPushesArticleLayer(layer.layerId) },
                                onToggleLiveAutoFollow = { vm.toggleLiveAutoFollow(layer.layerId) },
                                onSilentLiveFollowTick = { vm.silentLiveFollowSync(layer.layerId) },
                                onClearUnseenNewPushes = { vm.clearUnseenNewPushes(layer.layerId) },
                                onRetry = { vm.reloadArticleLayer(layer.layerId) }
                            )
                        }

                        is ScreenLayer.ComposePost -> {
                            ComposePostScreen(
                                state = layer.state,
                                loggedInUser = state.loggedInUser ?: "",
                                onBack = vm::requestAnimatedPopLayer,
                                onSubmit = { customCategory, title, body, anonymous ->
                                    vm.submitNewPost(
                                        layerId = layer.layerId,
                                        boardName = layer.state.boardName,
                                        customCategory = customCategory,
                                        title = title,
                                        body = body,
                                        anonymous = anonymous
                                    )
                                }
                            )
                        }

                        is ScreenLayer.EditArticle -> {
                            EditArticleScreen(
                                state = layer.state,
                                loggedInUser = state.loggedInUser ?: "",
                                onBack = vm::requestAnimatedPopLayer,
                                onSubmit = { newBody ->
                                    vm.submitEditArticleBody(
                                        layerId = layer.layerId,
                                        article = layer.state.article,
                                        newBody = newBody
                                    )
                                }
                            )
                        }

                        is ScreenLayer.MailInbox -> {
                            MailInboxScreen(
                                state = layer.state,
                                loggedInUser = state.loggedInUser ?: "",
                                listState = vm.scrollStore.layerListState(layer.layerId),
                                onBack = vm::requestAnimatedPopLayer,
                                onRefresh = { vm.refreshMailInbox(layer.layerId) },
                                onRetry = { vm.retryMailInbox(layer.layerId) },
                                onLoadMore = { vm.loadMoreMails(layer.layerId) },
                                onOpenMail = vm::openMailDetail,
                                onComposeNewMail = { vm.requestOpenComposeMail() }
                            )
                        }

                        is ScreenLayer.MailDetail -> {
                            MailDetailScreen(
                                state = layer.state,
                                articleFontSizeSp = state.articleFontSizeSp,
                                onBack = vm::requestAnimatedPopLayer,
                                onRetry = { vm.reloadMailDetail(layer.layerId) },
                                onReply = { mailDetail ->
                                    val replyTitle = "Re: ${mailDetail.title.removePrefix("Re: ").trim()}"
                                    val quotedLines = mailDetail.rawBodyText
                                        .lines()
                                        .take(16)
                                        .joinToString("\n") { line -> ": $line" }
                                    val quoteBlock = if (quotedLines.isNotBlank()) {
                                        "※ 引述《${mailDetail.sender}》之銘言：\n$quotedLines"
                                    } else ""
                                    vm.requestOpenComposeMail(
                                        recipientId = mailDetail.senderId,
                                        initialTitle = replyTitle,
                                        initialBody = quoteBlock
                                    )
                                },
                                onDelete = { mailSummary ->
                                    vm.deleteMail(layer.layerId, mailSummary)
                                },
                                onOpenFullscreenImage = vm::openFullscreenImage
                            )
                        }

                        is ScreenLayer.ComposeMail -> {
                            ComposeMailScreen(
                                state = layer.state,
                                loggedInUser = state.loggedInUser ?: "",
                                onBack = vm::requestAnimatedPopLayer,
                                onSubmit = { recipientId, title, body, saveCopy ->
                                    vm.submitSendMail(
                                        layerId = layer.layerId,
                                        recipientId = recipientId,
                                        title = title,
                                        body = body,
                                        saveCopy = saveCopy
                                    )
                                }
                            )
                        }
                    }
                }

                state.fullscreenImageUrl?.let { imgUrl ->
                    FullscreenZoomableImageDialog(
                        imageUrl = imgUrl,
                        previewThumbnailUrl = state.fullscreenPreviewThumbnailUrl,
                        isSaving = state.isSavingImage,
                        onSaveToGallery = { vm.saveFullscreenImageToGallery(imgUrl) },
                        onShareUrl = {
                            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                type = "text/plain"
                                putExtra(Intent.EXTRA_TEXT, imgUrl)
                            }
                            startActivity(Intent.createChooser(shareIntent, "分享圖片連結"))
                        },
                        onDismiss = vm::closeFullscreenImage
                    )
                }

                if (state.showAddPttFavoriteDialog) {
                    AddPttFavoriteBoardDialog(
                        onDismiss = { vm.setShowAddPttFavoriteDialog(false) },
                        onConfirm = vm::requestAddBoardToPttFavorites
                    )
                }

                if (state.showLoginDialog) {
                    PttLazyLoginDialog(
                        isAuthenticating = state.isAuthenticating,
                        errorMessage = state.authError,
                        savedAccounts = state.savedAccountUsernames,
                        onSwitchSavedAccount = vm::switchSavedAccount,
                        onRemoveSavedAccount = vm::removeSavedAccount,
                        onDismiss = vm::dismissLoginDialog,
                        onConfirmLogin = vm::performLogin
                    )
                }

                state.showPushSheetFor?.let { (detail, summary) ->
                    PushCommentDialog(
                        loggedInUser = state.loggedInUser ?: "",
                        isSubmitting = state.isSubmittingInteraction,
                        onDismiss = vm::dismissInteractionSheets,
                        onSubmit = { type, comment, track ->
                            vm.submitPushComment(detail, summary, type, comment, track)
                        }
                    )
                }

                state.showReplySheetFor?.let { detail ->
                    ReplyArticleDialog(
                        detail = detail,
                        loggedInUser = state.loggedInUser ?: "",
                        isSubmitting = state.isSubmittingInteraction,
                        onDismiss = vm::dismissInteractionSheets,
                        onSubmit = { body -> vm.submitReply(detail, body) }
                    )
                }

                if (state.showingBookmarksSheet) {
                    ArticleListBottomSheet(
                        title = "收集冊",
                        emptyHint = "尚未收藏任何文章，閱讀文章時可點選上方書籤圖示收藏。",
                        articles = state.bookmarkedArticles,
                        onDismiss = { vm.setShowBookmarksSheet(false) },
                        onOpenArticle = vm::openArticle
                    )
                }

                if (state.showingTrackedSheet) {
                    ArticleListBottomSheet(
                        title = "推文追蹤",
                        emptyHint = "尚未追蹤任何文章，送出推文時勾選「加入推文追蹤」即可記錄。",
                        articles = state.trackedArticles,
                        onDismiss = { vm.setShowTrackedSheet(false) },
                        onOpenArticle = vm::openArticle
                    )
                }

                state.pendingImportBackup?.let { backup ->
                    val accountText = if (backup.accountIds.isEmpty()) {
                        "無"
                    } else {
                        backup.accountIds.joinToString("、")
                    }
                    AlertDialog(
                        onDismissRequest = vm::cancelImportProfileBackup,
                        containerColor = NuPttElevatedBg,
                        title = {
                            Text(
                                text = "確定匯入個人設定檔？",
                                color = NuPttTextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        },
                        text = {
                            Text(
                                text = buildString {
                                    appendLine("匯入後將「直接覆蓋」目前裝置上的設定：")
                                    appendLine("• 帳號 ID：$accountText（不含密碼）")
                                    appendLine("• 介面字體：${backup.uiFontScalePreset.label}（${backup.uiFontScalePreset.multiplier}x）")
                                    appendLine("• 內文與推文字體：${backup.articleFontSizeSp}sp")
                                    appendLine("• 自選熱門板：${backup.customHotBoards.size} 個（含順序）")
                                    appendLine("• 收集冊：${backup.bookmarks.size} 篇")
                                    appendLine("• 推文追蹤：${backup.trackedArticles.size} 篇")
                                    appendLine("• 最近搜尋：${backup.recentGlobalSearches.size} 筆")
                                    append("• 排序：${backup.hotRankingMode.label}／連線：${backup.connectionMode.label}")
                                },
                                color = NuPttTextSecondary,
                                fontSize = 13.sp,
                                lineHeight = 20.sp
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = vm::confirmImportProfileBackup) {
                                Text("確定覆蓋匯入", color = NuPttPopCyan, fontWeight = FontWeight.Bold)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = vm::cancelImportProfileBackup) {
                                Text("取消", color = NuPttTextSecondary)
                            }
                        }
                    )
                }

                state.availableUpdate?.let { release ->
                    AlertDialog(
                        onDismissRequest = vm::dismissUpdateDialog,
                        containerColor = NuPttElevatedBg,
                        title = {
                            Text(
                                text = "發現新版本",
                                color = NuPttTextPrimary,
                                fontWeight = FontWeight.Bold
                            )
                        },
                        text = {
                            Column(modifier = Modifier.fillMaxWidth()) {
                                Text(
                                    text = release.tagName,
                                    color = NuPttTextSecondary,
                                    fontSize = 14.sp
                                )
                                if (state.isDownloadingUpdate) {
                                    Spacer(Modifier.height(12.dp))
                                    LinearProgressIndicator(
                                        progress = { (state.updateDownloadProgress / 100f).coerceIn(0f, 1f) },
                                        color = NuPttPopCyan,
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Text(
                                        text = "下載中 ${state.updateDownloadProgress}%",
                                        color = NuPttTextSecondary,
                                        fontSize = 12.sp
                                    )
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(
                                onClick = vm::startDownloadAndInstallUpdate,
                                enabled = !state.isDownloadingUpdate
                            ) {
                                Text(
                                    text = if (state.isDownloadingUpdate) "下載中…" else "立即更新",
                                    color = NuPttPopCyan,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        },
                        dismissButton = {
                            TextButton(
                                onClick = vm::dismissUpdateDialog,
                                enabled = !state.isDownloadingUpdate
                            ) {
                                Text("取消", color = NuPttTextSecondary)
                            }
                        }
                    )
                }
                }
            }
        }
    }
}
