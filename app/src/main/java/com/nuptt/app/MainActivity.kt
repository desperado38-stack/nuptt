package com.nuptt.app

import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import com.nuptt.app.model.BoardSearchMode
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.toArgb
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
import com.nuptt.app.ui.screens.WaterballScreen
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

                CompositionLocalProvider(
                    LocalCloudImageProxyEnabled provides state.cloudImageProxyEnabled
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
                            onOpenWaterball = vm::requestOpenWaterball,
                            onChangeFontSizeSp = vm::setArticleFontSizeSp,
                            onClearHistory = vm::clearHistory,
                            onClearCache = vm::clearImageAndWebCache,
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

                        is ScreenLayer.Waterball -> {
                            WaterballScreen(
                                state = layer.state,
                                loggedInUser = state.loggedInUser ?: "",
                                listState = vm.scrollStore.layerListState(layer.layerId),
                                onBack = vm::requestAnimatedPopLayer,
                                onRefresh = { vm.refreshWaterballs(layer.layerId) },
                                onRetry = { vm.retryWaterballs(layer.layerId) },
                                onPostAction = { action -> vm.applyWaterballPostAction(layer.layerId, action) },
                                onThrowWaterball = { targetId, content, onSent ->
                                    vm.submitThrowWaterball(layer.layerId, targetId, content, onSent)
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
                }
            }
        }
    }
}
