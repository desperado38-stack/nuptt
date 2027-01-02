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

// PTT favorites sync, board list, layered board search & pagination flows.
// Extracted from MainViewModel; shares its internal state via extension functions.

// ---- PTT Internal Favorites Sync ----

fun MainViewModel.requestSyncPttFavorites() {
    val creds = sessionCredentials
    if (creds != null) {
        performSyncPttFavorites(creds.first, creds.second)
    } else {
        pendingAuthAction = PendingAuthAction.SyncFavorites
        _uiState.update { it.copy(showLoginDialog = true, authError = null) }
    }
}

internal fun MainViewModel.performSyncPttFavorites(userId: String, password: String) {
    viewModelScope.launch {
        _uiState.update { it.copy(isSyncingFavorites = true) }
        val result = bbsClient.fetchUserFavorites(userId, password)
        result.fold(
            onSuccess = { boards ->
                localStore.savePttFavorites(boards)
                _uiState.update {
                    it.copy(
                        pttFavorites = boards,
                        hasSyncedPttFavorites = true,
                        isSyncingFavorites = false,
                        toastMessage = "已從 PTT 同步「我的最愛」（共 ${boards.size} 個看板）"
                    )
                }
            },
            onFailure = { err ->
                _uiState.update {
                    it.copy(
                        isSyncingFavorites = false,
                        toastMessage = err.localizedMessage ?: "同步 PTT 我的最愛失敗"
                    )
                }
            }
        )
    }
}

fun MainViewModel.setShowAddPttFavoriteDialog(show: Boolean) {
    _uiState.update { it.copy(showAddPttFavoriteDialog = show) }
}

fun MainViewModel.requestAddBoardToPttFavorites(boardName: String) {
    val clean = boardName.trim()
    if (clean.isEmpty()) return
    _uiState.update { it.copy(showAddPttFavoriteDialog = false) }

    val creds = sessionCredentials
    if (creds != null) {
        performAddBoardToPttFavorites(creds.first, creds.second, clean)
    } else {
        pendingAuthAction = PendingAuthAction.AddBoardToPttFavorites(clean)
        _uiState.update { it.copy(showLoginDialog = true, authError = null) }
    }
}

internal fun MainViewModel.performAddBoardToPttFavorites(userId: String, password: String, boardName: String) {
    viewModelScope.launch {
        _uiState.update { it.copy(isSyncingFavorites = true) }
        val res = bbsClient.addBoardToPttFavorites(userId, password, boardName)
        res.fold(
            onSuccess = { updated ->
                if (updated.isNotEmpty()) {
                    localStore.savePttFavorites(updated)
                    _uiState.update {
                        it.copy(
                            pttFavorites = updated,
                            hasSyncedPttFavorites = true,
                            isSyncingFavorites = false,
                            toastMessage = "已將 $boardName 加入 PTT 我的最愛"
                        )
                    }
                } else {
                    performSyncPttFavorites(userId, password)
                }
            },
            onFailure = { err ->
                _uiState.update {
                    it.copy(
                        isSyncingFavorites = false,
                        toastMessage = err.localizedMessage ?: "加入 PTT 我的最愛失敗"
                    )
                }
            }
        )
    }
}

// ---- Board & Layered Search Navigation ----

fun MainViewModel.updateBoardSearchQuery(query: String) {
    _uiState.update { it.copy(boardSearchQuery = query) }
}

fun MainViewModel.getFilteredBoards(query: String): List<BoardItem> {
    val s = _uiState.value
    return repository.filterKnownBoards(query, s.hotBoards, s.pttFavorites)
}

internal inline fun MainViewModel.updateBoardLayer(
    layerId: String,
    crossinline transform: (BoardScreenState) -> BoardScreenState
) {
    _uiState.update { state ->
        state.copy(
            layerStack = state.layerStack.map { layer ->
                if (layer is ScreenLayer.Board && layer.layerId == layerId) {
                    layer.copy(state = transform(layer.state))
                } else layer
            }
        )
    }
}

fun MainViewModel.openBoard(boardName: String) {
    val cleanName = boardName.trim()
    if (cleanName.isEmpty()) return
    val s = _uiState.value
    val knownBoard = s.hotBoards.firstOrNull { it.name.equals(cleanName, true) }
        ?: s.pttFavorites.firstOrNull { it.name.equals(cleanName, true) }
    val resolvedName = knownBoard?.name ?: cleanName
    val label = knownBoard?.chineseTag ?: PttUrlAndImageHelper.resolveBoardLabel(resolvedName)
    val newId = nextLayerId("board")

    val cached = repository.getCachedBoardPage(resolvedName)
    val initialState = BoardScreenState(
        boardName = cached?.board ?: resolvedName,
        boardLabel = label,
        subtitle = knownBoard?.title.orEmpty(),
        appliedFilters = emptyList(),
        articles = applyLocalBoardOverrides(cached?.board ?: resolvedName, cached?.articles.orEmpty()),
        prevPageUrl = cached?.prevPageUrl,
        recentBoardSearches = localStore.getRecentBoardSearches(resolvedName),
        recentGlobalSearches = localStore.getRecentGlobalSearches(),
        isLoading = cached == null
    )

    _uiState.update {
        it.copy(
            boardSearchQuery = "",
            layerStack = it.layerStack + ScreenLayer.Board(newId, initialState)
        )
    }
    loadBoardLayerData(newId, resolvedName, filters = emptyList(), forceNetwork = cached != null)
}

fun MainViewModel.pushBoardSearchLayer(parentLayerId: String, mode: BoardSearchMode, keyword: String) {
    val trimmed = keyword.trim()
    if (trimmed.isEmpty()) return

    val parentBoard = (_uiState.value.layerStack
        .firstOrNull { it.layerId == parentLayerId } as? ScreenLayer.Board)?.state ?: return

    updateBoardLayer(parentLayerId) { it.copy(showSearchDialog = false) }

    val newRecord = SearchRecord(mode, trimmed)
    localStore.addSearchRecord(parentBoard.boardName, newRecord)

    val stackedFilters = (parentBoard.appliedFilters + newRecord)
        .distinctBy { "${it.mode.name}:${it.keyword.lowercase()}" }

    val searchLayerId = nextLayerId("bsearch")
    val searchState = BoardScreenState(
        boardName = parentBoard.boardName,
        boardLabel = parentBoard.boardLabel,
        subtitle = stackedFilters.joinToString(" ＋ ") { it.displayChip },
        appliedFilters = stackedFilters,
        recentBoardSearches = localStore.getRecentBoardSearches(parentBoard.boardName),
        recentGlobalSearches = localStore.getRecentGlobalSearches(),
        isLoading = true
    )

    _uiState.update {
        it.copy(layerStack = it.layerStack + ScreenLayer.Board(searchLayerId, searchState))
    }
    loadBoardLayerData(searchLayerId, parentBoard.boardName, stackedFilters)
}

fun MainViewModel.openBoardWithFilter(boardName: String, mode: BoardSearchMode, keyword: String) {
    val cleanBoard = boardName.trim()
    val cleanKeyword = keyword.trim()
    if (cleanBoard.isEmpty() || cleanKeyword.isEmpty()) return

    val record = SearchRecord(mode, cleanKeyword)
    localStore.addSearchRecord(cleanBoard, record)

    val newId = nextLayerId("bfilter")
    val label = PttUrlAndImageHelper.resolveBoardLabel(cleanBoard)
    val filterState = BoardScreenState(
        boardName = cleanBoard,
        boardLabel = label,
        subtitle = record.displayChip,
        appliedFilters = listOf(record),
        recentBoardSearches = localStore.getRecentBoardSearches(cleanBoard),
        recentGlobalSearches = localStore.getRecentGlobalSearches(),
        isLoading = true
    )
    _uiState.update {
        it.copy(layerStack = it.layerStack + ScreenLayer.Board(newId, filterState))
    }
    loadBoardLayerData(newId, cleanBoard, listOf(record))
}

fun MainViewModel.retryBoardLayer(layerId: String) {
    val boardLayer = (_uiState.value.layerStack
        .firstOrNull { it.layerId == layerId } as? ScreenLayer.Board)?.state ?: return
    updateBoardLayer(layerId) { it.copy(isLoading = true, error = null) }
    loadBoardLayerData(layerId, boardLayer.boardName, boardLayer.appliedFilters, forceNetwork = true)
}

fun MainViewModel.pullRefreshBoardLayer(layerId: String) {
    val boardLayer = (_uiState.value.layerStack
        .firstOrNull { it.layerId == layerId } as? ScreenLayer.Board)?.state ?: return
    if (boardLayer.isLoading || boardLayer.isRefreshing) return
    updateBoardLayer(layerId) { it.copy(isRefreshing = true, error = null) }
    loadBoardLayerData(
        layerId = layerId,
        boardName = boardLayer.boardName,
        filters = boardLayer.appliedFilters,
        forceNetwork = true,
        isPullRefresh = true
    )
}

internal fun MainViewModel.isLayerActive(layerId: String): Boolean =
    _uiState.value.layerStack.any { it.layerId == layerId }

internal fun MainViewModel.loadBoardLayerData(
    layerId: String,
    boardName: String,
    filters: List<SearchRecord>,
    forceNetwork: Boolean = false,
    isPullRefresh: Boolean = false
) {
    val query = filters.joinToString(" ") { it.pttQuery }.trim()
    val creds = sessionCredentials
    val mode = if (query.isNotEmpty() || creds == null) {
        PttConnectionMode.WEB_ONLY
    } else {
        effectiveConnectionMode()
    }

    if (mode == PttConnectionMode.WEB_ONLY) {
        viewModelScope.launch {
            try {
                val page = if (query.isEmpty()) {
                    repository.loadBoardPage(boardName, forceNetwork = forceNetwork)
                } else {
                    repository.searchBoardArticles(boardName, query)
                }
                updateBoardLayer(layerId) {
                    it.copy(
                        boardName = page.board,
                        articles = if (query.isEmpty()) applyLocalBoardOverrides(page.board, page.articles) else page.articles.filterNot { a -> locallyDeletedUrls.containsKey(a.url) },
                        prevPageUrl = page.prevPageUrl,
                        isLoading = false,
                        isRefreshing = false,
                        isSyncingLiveBbs = false,
                        error = null
                    )
                }
            } catch (_: Exception) {
                updateBoardLayer(layerId) {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        isSyncingLiveBbs = false,
                        error = if (it.articles.isEmpty()) {
                            if (filters.isEmpty()) {
                                "無法開啟看板 $boardName（請確認看板英文名稱正確）"
                            } else {
                                "找不到符合條件的文章或連線失敗"
                            }
                        } else null
                    )
                }
            }
        }
        return
    }

    if (mode == PttConnectionMode.PTT_ONLY) {
        val (userId, password) = creds!!
        updateBoardLayer(layerId) { it.copy(isSyncingLiveBbs = true) }
        viewModelScope.launch {
            val res = bbsClient.fetchBbsBoardPage(
                userId = userId,
                password = password,
                board = boardName,
                beforeArticleNum = null,
                isCancelled = { !isLayerActive(layerId) }
            )
            res.fold(
                onSuccess = { page ->
                    updateBoardLayer(layerId) {
                        it.copy(
                            boardName = page.board,
                            articles = applyLocalBoardOverrides(page.board, page.articles),
                            prevPageUrl = page.prevPageUrl,
                            isLoading = false,
                            isRefreshing = false,
                            isSyncingLiveBbs = false,
                            error = if (page.articles.isEmpty()) "PTT 主機看板 $boardName 目前無文章" else null
                        )
                    }
                },
                onFailure = { err ->
                    updateBoardLayer(layerId) {
                        it.copy(
                            isLoading = false,
                            isRefreshing = false,
                            isSyncingLiveBbs = false,
                            error = if (it.articles.isEmpty()) (err.localizedMessage ?: "PTT 主機連線失敗") else null
                        )
                    }
                }
            )
        }
        return
    }

    // Dual-Channel Simultaneous Fetch: Web renders fast (~50ms), Live PTT BBS complements lag!
    val (userId, password) = creds!!
    updateBoardLayer(layerId) { it.copy(isSyncingLiveBbs = true) }

    viewModelScope.launch {
        val mergeMutex = Mutex()
        var webPage: BoardPage? = null
        var bbsSupplement: com.nuptt.app.data.bbs.BbsBoardService.LiveBoardSupplement? = null
        var webFinished = false
        var bbsFinished = false

        coroutineScope {
            val webDeferred = async {
                val fetchedWeb = runCatching {
                    repository.loadBoardPage(boardName, forceNetwork = forceNetwork)
                }.getOrNull()

                mergeMutex.withLock {
                    webPage = fetchedWeb
                    webFinished = true
                    if (fetchedWeb != null || bbsSupplement != null) {
                        val merged = PttDualChannelMerger.mergeBoardPage(
                            webPage = webPage,
                            bbsNewArticles = bbsSupplement?.newArticles.orEmpty(),
                            bbsRawRows = bbsSupplement?.rawRows.orEmpty(),
                            boardFallback = bbsSupplement?.boardName ?: boardName
                        )
                        updateBoardLayer(layerId) {
                            it.copy(
                                boardName = merged.board,
                                articles = applyLocalBoardOverrides(merged.board, merged.articles),
                                prevPageUrl = merged.prevPageUrl ?: it.prevPageUrl,
                                isLoading = false,
                                isRefreshing = false,
                                isSyncingLiveBbs = !bbsFinished,
                                error = null
                            )
                        }
                    } else if (bbsFinished) {
                        updateBoardLayer(layerId) {
                            it.copy(
                                isLoading = false,
                                isRefreshing = false,
                                isSyncingLiveBbs = false,
                                error = if (it.articles.isEmpty()) "無法開啟看板 $boardName" else null
                            )
                        }
                    }
                }
                fetchedWeb
            }

            launch {
                val fetchedBbs = bbsClient.fetchLiveBoardSupplement(
                    userId = userId,
                    password = password,
                    board = boardName,
                    isCancelled = { !isLayerActive(layerId) },
                    awaitWebArticles = {
                        webPage?.articles ?: withTimeoutOrNull(1800L) { webDeferred.await() }?.articles.orEmpty()
                    }
                ).getOrNull()

                mergeMutex.withLock {
                    bbsSupplement = fetchedBbs
                    bbsFinished = true
                    if (fetchedBbs != null || webPage != null) {
                        val merged = PttDualChannelMerger.mergeBoardPage(
                            webPage = webPage,
                            bbsNewArticles = fetchedBbs?.newArticles.orEmpty(),
                            bbsRawRows = fetchedBbs?.rawRows.orEmpty(),
                            boardFallback = fetchedBbs?.boardName ?: boardName
                        )
                        updateBoardLayer(layerId) {
                            it.copy(
                                boardName = merged.board,
                                articles = applyLocalBoardOverrides(merged.board, merged.articles),
                                prevPageUrl = merged.prevPageUrl ?: it.prevPageUrl,
                                isLoading = false,
                                isRefreshing = isPullRefresh && !webFinished,
                                isSyncingLiveBbs = false,
                                error = null
                            )
                        }
                    } else if (webFinished) {
                        updateBoardLayer(layerId) {
                            it.copy(
                                isLoading = false,
                                isRefreshing = false,
                                isSyncingLiveBbs = false,
                                error = if (it.articles.isEmpty()) "無法開啟看板 $boardName" else null
                            )
                        }
                    } else {
                        updateBoardLayer(layerId) { it.copy(isSyncingLiveBbs = false) }
                    }
                }
            }
        }
    }
}

fun MainViewModel.setBoardSearchDialogVisible(layerId: String, visible: Boolean) {
    updateBoardLayer(layerId) { b ->
        b.copy(
            showSearchDialog = visible,
            recentBoardSearches = localStore.getRecentBoardSearches(b.boardName),
            recentGlobalSearches = localStore.getRecentGlobalSearches()
        )
    }
}

fun MainViewModel.loadMoreBoardArticles(layerId: String) {
    val boardState = (_uiState.value.layerStack
        .firstOrNull { it.layerId == layerId } as? ScreenLayer.Board)?.state ?: return
    val nextUrl = boardState.prevPageUrl ?: return
    if (boardState.isLoading || boardState.isLoadingMore) return

    updateBoardLayer(layerId) { it.copy(isLoadingMore = true) }
    viewModelScope.launch {
        try {
            val bbsCursor = com.nuptt.app.data.bbs.BbsBoardService.parseBbsPaginationCursor(nextUrl)
            val creds = sessionCredentials
            val olderPage = if (bbsCursor != null && creds != null) {
                bbsClient.fetchBbsBoardPage(
                    userId = creds.first,
                    password = creds.second,
                    board = bbsCursor.first,
                    beforeArticleNum = bbsCursor.second,
                    isCancelled = { !isLayerActive(layerId) }
                ).getOrThrow()
            } else {
                repository.loadBoardPage(boardState.boardName, nextUrl)
            }
            updateBoardLayer(layerId) { b ->
                val merged = (b.articles + olderPage.articles).distinctBy { a -> a.url }
                b.copy(
                    articles = merged,
                    prevPageUrl = olderPage.prevPageUrl,
                    isLoadingMore = false
                )
            }
        } catch (_: Exception) {
            updateBoardLayer(layerId) { it.copy(isLoadingMore = false) }
        }
    }
}
