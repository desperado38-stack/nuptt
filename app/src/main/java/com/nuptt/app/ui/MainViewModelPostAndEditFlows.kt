package com.nuptt.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil.imageLoader
import com.nuptt.app.BuildConfig
import com.nuptt.app.NuPttApplication
import com.nuptt.app.data.AppUpdateManager
import com.nuptt.app.data.ImageGallerySaver
import com.nuptt.app.data.LocalStore
import com.nuptt.app.data.ProfileBackupManager
import com.nuptt.app.data.PttBbsSessionClient
import com.nuptt.app.data.PttDualChannelMerger
import com.nuptt.app.data.PttRepository
import com.nuptt.app.data.PttUrlAndImageHelper
import com.nuptt.app.model.ArticleBlock
import com.nuptt.app.model.ArticleDetail
import com.nuptt.app.model.ArticleSummary
import com.nuptt.app.model.BoardItem
import com.nuptt.app.model.BoardPage
import com.nuptt.app.model.BoardSearchMode
import com.nuptt.app.model.HotRankingMode
import com.nuptt.app.model.PttConnectionMode
import com.nuptt.app.model.PttMailSummary
import com.nuptt.app.model.PushType
import com.nuptt.app.model.SearchRecord
import com.nuptt.app.model.UiFontScalePreset
import com.nuptt.app.ui.components.prefetchCoverImage
import com.nuptt.app.ui.coordinator.ArticleSyncCoordinator
import com.nuptt.app.ui.coordinator.HotFeedCoordinator
import com.nuptt.app.ui.coordinator.ProfileAndUpdateCoordinator
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

// Compose new post, delete own article, edit title & body flows.
// Extracted from MainViewModel; shares its internal state via extension functions.

// ---- Compose New Post (發表文章) ----

internal inline fun MainViewModel.updateComposePostLayer(
    layerId: String,
    crossinline transform: (ComposePostScreenState) -> ComposePostScreenState
) {
    _uiState.update { state ->
        state.copy(
            layerStack = state.layerStack.map { layer ->
                if (layer is ScreenLayer.ComposePost && layer.layerId == layerId) {
                    layer.copy(state = transform(layer.state))
                } else layer
            }
        )
    }
}

fun MainViewModel.requestOpenComposePost(boardName: String, boardLabel: String) {
    val clean = boardName.trim()
    if (clean.isEmpty()) return
    if (sessionCredentials != null) {
        pushComposePostLayer(clean, boardLabel)
    } else {
        pendingAuthAction = PendingAuthAction.OpenComposePost(clean, boardLabel)
        _uiState.update { it.copy(showLoginDialog = true, authError = null) }
    }
}

internal fun MainViewModel.pushComposePostLayer(boardName: String, boardLabel: String) {
    if (sessionCredentials == null) return
    val layerId = nextLayerId("post")
    // Plan A: Open Compose immediately without locking the persistent BBS session to pre-fetch
    // categories. Fast preset/custom chips are shown right away, and submitNewPost() matches
    // the chosen category live against PTT's Ctrl+P prompt in a single clean BBS transaction.
    _uiState.update {
        it.copy(
            layerStack = it.layerStack + ScreenLayer.ComposePost(
                layerId = layerId,
                state = ComposePostScreenState(
                    boardName = boardName,
                    boardLabel = boardLabel,
                    categoryError = null
                )
            )
        )
    }
}

fun MainViewModel.submitNewPost(
    layerId: String,
    boardName: String,
    customCategory: String?,
    title: String,
    body: String,
    anonymous: Boolean
) {
    val creds = sessionCredentials ?: run {
        requestOpenComposePost(boardName, PttUrlAndImageHelper.resolveBoardLabel(boardName))
        return
    }
    updateComposePostLayer(layerId) { it.copy(isSubmitting = true, categoryError = null) }
    viewModelScope.launch {
        val res = bbsClient.submitNewPost(
            userId = creds.first,
            password = creds.second,
            board = boardName,
            categoryIndex = null,
            customCategory = customCategory,
            title = title,
            body = body,
            anonymous = anonymous
        )
        res.fold(
            onSuccess = { publishedSummary ->
                repository.invalidateBoardCache(boardName)
                if (publishedSummary != null) {
                    val boardKey = boardName.trim().lowercase(Locale.ROOT)
                    val list = recentlyPublishedByBoard.getOrPut(boardKey) { mutableListOf() }
                    list.removeAll { it.second.url == publishedSummary.url }
                    list.add(0, System.currentTimeMillis() to publishedSummary)
                }
                _uiState.update { state ->
                    val updatedStack = state.layerStack
                        .filterNot { it.layerId == layerId }
                        .map { layer ->
                            if (layer is ScreenLayer.Board &&
                                layer.state.boardName.equals(boardName, ignoreCase = true) &&
                                layer.state.appliedFilters.isEmpty()
                            ) {
                                layer.copy(
                                    state = layer.state.copy(
                                        articles = applyLocalBoardOverrides(layer.state.boardName, layer.state.articles)
                                    )
                                )
                            } else layer
                        }
                    state.copy(
                        layerStack = updatedStack,
                        toastMessage = "文章已發表至 $boardName 板！"
                    )
                }
                scrollStore.retainActiveLayers(_uiState.value.layerStack.map { it.layerId }.toSet())
                // Also refresh matching board layer in background (local override protects the brand-new post
                // even if www.ptt.cc Web CDN takes ~60s to catch up)
                val matchingBoardLayer = _uiState.value.layerStack
                    .filterIsInstance<ScreenLayer.Board>()
                    .lastOrNull {
                        it.state.boardName.equals(boardName, ignoreCase = true) &&
                            it.state.appliedFilters.isEmpty()
                    }
                if (matchingBoardLayer != null) {
                    pullRefreshBoardLayer(matchingBoardLayer.layerId)
                }
            },
            onFailure = { err ->
                val msg = err.localizedMessage ?: "發表文章失敗"
                updateComposePostLayer(layerId) { it.copy(isSubmitting = false, categoryError = msg) }
                _uiState.update {
                    it.copy(toastMessage = msg)
                }
            }
        )
    }
}

// ---- Own Article Management: Delete (d), Edit Title (T), Edit Body (E) ----

internal inline fun MainViewModel.updateEditArticleLayer(
    layerId: String,
    crossinline transform: (EditArticleScreenState) -> EditArticleScreenState
) {
    _uiState.update { state ->
        state.copy(
            layerStack = state.layerStack.map { layer ->
                if (layer is ScreenLayer.EditArticle && layer.layerId == layerId) {
                    layer.copy(state = transform(layer.state))
                } else layer
            }
        )
    }
}

fun MainViewModel.deleteOwnArticle(article: ArticleSummary, popArticleLayerId: String? = null) {
    if (_uiState.value.isSubmittingInteraction) return
    val creds = sessionCredentials ?: run {
        requestLoginOnly()
        return
    }
    val aid = article.aid ?: PttUrlAndImageHelper.filenameToAid(article.url)
    if (aid.isNullOrBlank()) {
        _uiState.update { it.copy(toastMessage = "無法取得文章代碼 (AID)，請重新整理後再試") }
        return
    }
    _uiState.update { it.copy(isSubmittingInteraction = true) }
    viewModelScope.launch {
        val res = bbsClient.deleteArticle(
            userId = creds.first,
            password = creds.second,
            board = article.board,
            aid = aid
        )
        res.fold(
            onSuccess = {
                locallyDeletedUrls[article.url] = System.currentTimeMillis()
                recentlyPublishedByBoard[article.board.trim().lowercase(Locale.ROOT)]
                    ?.removeAll { it.second.url == article.url }
                repository.invalidateBoardCache(article.board)
                repository.invalidateArticleCache(article.url)

                _uiState.update { state ->
                    val updatedStack = state.layerStack
                        .filterNot { popArticleLayerId != null && it.layerId == popArticleLayerId }
                        .map { layer ->
                            if (layer is ScreenLayer.Board &&
                                layer.state.boardName.equals(article.board, ignoreCase = true)
                            ) {
                                layer.copy(
                                    state = layer.state.copy(
                                        articles = layer.state.articles.filterNot { it.url == article.url }
                                    )
                                )
                            } else layer
                        }
                    state.copy(
                        layerStack = updatedStack,
                        isSubmittingInteraction = false,
                        toastMessage = "已刪除文章「${article.cleanTitle.ifEmpty { article.title }}」"
                    )
                }
                scrollStore.retainActiveLayers(_uiState.value.layerStack.map { it.layerId }.toSet())
            },
            onFailure = { err ->
                _uiState.update {
                    it.copy(
                        isSubmittingInteraction = false,
                        toastMessage = err.localizedMessage ?: "刪除文章失敗"
                    )
                }
            }
        )
    }
}

fun MainViewModel.editOwnArticleTitle(article: ArticleSummary, newTitle: String) {
    if (_uiState.value.isSubmittingInteraction) return
    val creds = sessionCredentials ?: run {
        requestLoginOnly()
        return
    }
    val aid = article.aid ?: PttUrlAndImageHelper.filenameToAid(article.url)
    if (aid.isNullOrBlank()) {
        _uiState.update { it.copy(toastMessage = "無法取得文章代碼 (AID)，請重新整理後再試") }
        return
    }
    val cleanTitle = newTitle.trim()
    if (cleanTitle.isEmpty()) {
        _uiState.update { it.copy(toastMessage = "新標題不可為空") }
        return
    }
    _uiState.update { it.copy(isSubmittingInteraction = true) }
    viewModelScope.launch {
        val res = bbsClient.editArticleTitle(
            userId = creds.first,
            password = creds.second,
            board = article.board,
            aid = aid,
            newTitle = cleanTitle
        )
        res.fold(
            onSuccess = { updatedTitle ->
                locallyEditedTitles[article.url] = System.currentTimeMillis() to updatedTitle
                repository.invalidateBoardCache(article.board)
                repository.invalidateArticleCache(article.url)
                val (cat, cleanT) = PttUrlAndImageHelper.splitCategoryAndTitle(updatedTitle)

                _uiState.update { state ->
                    val updatedStack = state.layerStack.map { layer ->
                        when (layer) {
                            is ScreenLayer.Board -> {
                                if (layer.state.boardName.equals(article.board, ignoreCase = true)) {
                                    layer.copy(
                                        state = layer.state.copy(
                                            articles = layer.state.articles.map { item ->
                                                if (item.url == article.url) {
                                                    item.copy(title = updatedTitle, category = cat, cleanTitle = cleanT)
                                                } else item
                                            }
                                        )
                                    )
                                } else layer
                            }
                            is ScreenLayer.Article -> {
                                if (layer.state.summary.url == article.url) {
                                    layer.copy(
                                        state = layer.state.copy(
                                            summary = layer.state.summary.copy(
                                                title = updatedTitle,
                                                category = cat,
                                                cleanTitle = cleanT
                                            ),
                                            detail = layer.state.detail?.copy(title = updatedTitle)
                                        )
                                    )
                                } else layer
                            }
                            else -> layer
                        }
                    }
                    state.copy(
                        layerStack = updatedStack,
                        isSubmittingInteraction = false,
                        toastMessage = "已修改文章標題！"
                    )
                }
            },
            onFailure = { err ->
                _uiState.update {
                    it.copy(
                        isSubmittingInteraction = false,
                        toastMessage = err.localizedMessage ?: "修改標題失敗"
                    )
                }
            }
        )
    }
}

fun MainViewModel.openEditArticleLayer(article: ArticleSummary) {
    val creds = sessionCredentials ?: run {
        requestLoginOnly()
        return
    }
    val aid = article.aid ?: PttUrlAndImageHelper.filenameToAid(article.url)
    if (aid.isNullOrBlank()) {
        _uiState.update { it.copy(toastMessage = "無法取得文章代碼 (AID)，請重新整理後再試") }
        return
    }
    val layerId = nextLayerId("edit_article")
    _uiState.update {
        it.copy(
            layerStack = it.layerStack + ScreenLayer.EditArticle(
                layerId = layerId,
                state = EditArticleScreenState(
                    article = article,
                    isLoadingBody = true
                )
            )
        )
    }
    viewModelScope.launch {
        val res = bbsClient.fetchEditableArticleBody(
            userId = creds.first,
            password = creds.second,
            board = article.board,
            aid = aid,
            isCancelled = { !isLayerActive(layerId) }
        )
        res.fold(
            onSuccess = { body ->
                updateEditArticleLayer(layerId) {
                    it.copy(
                        initialBody = body,
                        isLoadingBody = false,
                        error = null
                    )
                }
            },
            onFailure = { err ->
                updateEditArticleLayer(layerId) {
                    it.copy(
                        isLoadingBody = false,
                        error = err.localizedMessage ?: "無法讀取原文章內文"
                    )
                }
            }
        )
    }
}

fun MainViewModel.submitEditArticleBody(layerId: String, article: ArticleSummary, newBody: String) {
    val creds = sessionCredentials ?: run {
        requestLoginOnly()
        return
    }
    val aid = article.aid ?: PttUrlAndImageHelper.filenameToAid(article.url)
    if (aid.isNullOrBlank()) {
        updateEditArticleLayer(layerId) { it.copy(error = "無法取得文章代碼 (AID)") }
        return
    }
    updateEditArticleLayer(layerId) { it.copy(isSubmitting = true, error = null) }
    viewModelScope.launch {
        val res = bbsClient.editArticleBody(
            userId = creds.first,
            password = creds.second,
            board = article.board,
            aid = aid,
            newBody = newBody
        )
        res.fold(
            onSuccess = {
                val editedBlocks = PttDualChannelMerger.parsePlainBodyToBlocks(newBody)
                locallyEditedBodies[article.url] = System.currentTimeMillis() to editedBlocks
                repository.invalidateArticleCache(article.url)
                _uiState.update { state ->
                    val updatedStack = state.layerStack
                        .filterNot { it.layerId == layerId }
                        .map { layer ->
                            if (layer is ScreenLayer.Article && layer.state.summary.url == article.url) {
                                layer.copy(
                                    state = layer.state.copy(
                                        detail = layer.state.detail?.copy(blocks = editedBlocks)
                                    )
                                )
                            } else layer
                        }
                    state.copy(
                        layerStack = updatedStack,
                        toastMessage = "文章內容修改已儲存！"
                    )
                }
                scrollStore.retainActiveLayers(_uiState.value.layerStack.map { it.layerId }.toSet())
                // Also refresh open article layer in background (locallyEditedBodies protects new body
                // against Cloudflare's 15-minute Web HTML cache)
                val openArticle = _uiState.value.layerStack
                    .filterIsInstance<ScreenLayer.Article>()
                    .lastOrNull { it.state.summary.url == article.url }
                if (openArticle != null) {
                    pullRefreshArticleLayer(openArticle.layerId)
                }
            },
            onFailure = { err ->
                val msg = err.localizedMessage ?: "儲存修改失敗"
                updateEditArticleLayer(layerId) { it.copy(isSubmitting = false, error = msg) }
                _uiState.update { it.copy(toastMessage = msg) }
            }
        )
    }
}
