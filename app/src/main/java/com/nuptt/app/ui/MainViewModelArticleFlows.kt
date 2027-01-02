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

// Article reader, dual-channel / pure-PTT fetch & merge, live auto-follow flows.
// Extracted from MainViewModel; shares its internal state via extension functions.

// ---- Article Reader Layer ----

fun MainViewModel.openArticle(article: ArticleSummary) {
    val newHistory = localStore.addHistory(article)
    val layerId = nextLayerId("article")
    val cached = repository.getCachedArticleDetail(article.url)?.let(::applyLocalArticleOverrides)

    _uiState.update {
        it.copy(
            historyArticles = newHistory,
            readArticleUrls = it.readArticleUrls + article.url,
            layerStack = it.layerStack + ScreenLayer.Article(
                layerId = layerId,
                state = ArticleScreenState(
                    summary = article,
                    detail = cached,
                    isLoading = cached == null
                )
            )
        )
    }
    fetchArticleDetail(layerId, article, forceNetwork = cached != null)
}

fun MainViewModel.reloadArticleLayer(layerId: String) {
    val current = (_uiState.value.layerStack
        .firstOrNull { it.layerId == layerId } as? ScreenLayer.Article)?.state?.summary ?: return
    updateArticleLayer(layerId) { ArticleScreenState(summary = current, isLoading = true) }
    fetchArticleDetail(layerId, current, forceNetwork = true)
}

fun MainViewModel.pullRefreshArticleLayer(layerId: String) {
    val articleLayer = (_uiState.value.layerStack
        .firstOrNull { it.layerId == layerId } as? ScreenLayer.Article)?.state ?: return
    if (articleLayer.isLoading || articleLayer.isRefreshing || articleLayer.isSyncingLiveBbs) return

    val oldPushCount = articleLayer.detail?.pushes?.size ?: 0
    updateArticleLayer(layerId) { it.copy(isRefreshing = true, error = null) }
    fetchArticleDetail(
        layerId = layerId,
        article = articleLayer.summary,
        forceNetwork = true,
        isManualSync = true,
        scrollToNewestOnComplete = false,
        previousPushCount = oldPushCount
    )
}

fun MainViewModel.loadLatestPushesArticleLayer(layerId: String) {
    val articleLayer = (_uiState.value.layerStack
        .firstOrNull { it.layerId == layerId } as? ScreenLayer.Article)?.state ?: return
    if (articleLayer.isLoading || articleLayer.isRefreshing || articleLayer.isSyncingLiveBbs) return

    val oldPushCount = articleLayer.detail?.pushes?.size ?: 0
    updateArticleLayer(layerId) { it.copy(isSyncingLiveBbs = true, error = null) }
    fetchArticleDetail(
        layerId = layerId,
        article = articleLayer.summary,
        forceNetwork = true,
        isManualSync = true,
        scrollToNewestOnComplete = true,
        previousPushCount = oldPushCount
    )
}

internal inline fun MainViewModel.updateArticleLayer(
    layerId: String,
    crossinline transform: (ArticleScreenState) -> ArticleScreenState
) {
    _uiState.update { state ->
        state.copy(
            layerStack = state.layerStack.map { layer ->
                if (layer is ScreenLayer.Article && layer.layerId == layerId) {
                    layer.copy(state = transform(layer.state))
                } else layer
            }
        )
    }
}

internal fun MainViewModel.fetchArticleDetail(
    layerId: String,
    article: ArticleSummary,
    forceNetwork: Boolean = false,
    isManualSync: Boolean = false,
    scrollToNewestOnComplete: Boolean = false,
    previousPushCount: Int = 0,
    forceLiveBbs: Boolean = false
) {
    val creds = sessionCredentials
    val resolvedAid = article.aid ?: PttUrlAndImageHelper.filenameToAid(article.url)
    val activeMode = when {
        creds == null || resolvedAid == null -> PttConnectionMode.WEB_ONLY
        forceLiveBbs && effectiveConnectionMode() == PttConnectionMode.WEB_ONLY -> PttConnectionMode.DUAL_CHANNEL
        else -> effectiveConnectionMode()
    }

    if (activeMode == PttConnectionMode.WEB_ONLY) {
        viewModelScope.launch {
            try {
                val webDetail = repository.loadArticleDetail(
                    url = article.url,
                    boardFallback = article.board,
                    forceNetwork = forceNetwork
                )
                updateArticleLayer(layerId) { prev ->
                    val (merged, _) = PttDualChannelMerger.mergeArticleDetails(
                        webDetail = webDetail,
                        bbsResult = null,
                        existingDetail = prev.detail
                    )
                    prev.copy(
                        detail = applyLocalArticleOverrides(merged ?: webDetail),
                        isLoading = false,
                        isRefreshing = false,
                        isSyncingLiveBbs = false,
                        scrollToLatestPushToken = if (scrollToNewestOnComplete) {
                            prev.scrollToLatestPushToken + 1
                        } else prev.scrollToLatestPushToken,
                        error = null
                    )
                }
                if (isManualSync) {
                    val latestCount = (_uiState.value.layerStack
                        .firstOrNull { it.layerId == layerId } as? ScreenLayer.Article)
                        ?.state?.detail?.pushes?.size ?: previousPushCount
                    val diff = latestCount - previousPushCount
                    _uiState.update {
                        it.copy(
                            toastMessage = if (diff > 0) "已更新內文（新增 $diff 則推文）" else "網頁版推文已是最新（可切換「混合」或「純 PTT」取得即時推文）"
                        )
                    }
                }
            } catch (e: Exception) {
                updateArticleLayer(layerId) {
                    it.copy(
                        isLoading = false,
                        isRefreshing = false,
                        isSyncingLiveBbs = false,
                        error = if (it.detail == null) (e.localizedMessage ?: "文章讀取失敗") else null
                    )
                }
            }
        }
        return
    }

    if (activeMode == PttConnectionMode.PTT_ONLY) {
        val (userId, password) = creds!!
        val aid = resolvedAid!!
        val existingDetail = (_uiState.value.layerStack
            .firstOrNull { it.layerId == layerId } as? ScreenLayer.Article)
            ?.state?.detail
        val hasExistingDetail = existingDetail != null
        val tailAnchors = existingDetail?.let {
            PttDualChannelMerger.extractTailAnchorSigs(it.pushes)
        }.orEmpty()
        updateArticleLayer(layerId) { it.copy(isSyncingLiveBbs = true) }
        viewModelScope.launch {
            val res = bbsClient.fetchLiveArticleSupplement(
                userId = userId,
                password = password,
                board = article.board,
                aid = aid,
                url = article.url,
                isCancelled = { !isLayerActive(layerId) },
                fullBbsOnly = true,
                tailOnly = hasExistingDetail,
                knownTailAnchors = tailAnchors,
                hasWebBodyProvider = { false }
            )
            res.fold(
                onSuccess = { liveBbs ->
                    if (liveBbs != null) {
                        updateArticleLayer(layerId) { prev ->
                            val (merged, addedFromBbs) = PttDualChannelMerger.mergeArticleDetails(
                                webDetail = null,
                                bbsResult = liveBbs,
                                existingDetail = prev.detail
                            )
                            val nextDetail = applyLocalArticleOverrides(merged ?: liveBbs.detail)
                            val deltaPushes = if (prev.detail != null) {
                                (nextDetail.pushes.count { !it.isGapMarker } -
                                    prev.detail.pushes.count { !it.isGapMarker }).coerceAtLeast(0)
                            } else {
                                0
                            }
                            prev.copy(
                                detail = nextDetail,
                                isLoading = false,
                                isRefreshing = false,
                                isSyncingLiveBbs = false,
                                syncedWithLiveBbs = true,
                                liveAddedPushCount = addedFromBbs,
                                unseenNewPushCount = if (!scrollToNewestOnComplete && deltaPushes > 0) {
                                    prev.unseenNewPushCount + deltaPushes
                                } else if (scrollToNewestOnComplete) {
                                    0
                                } else {
                                    prev.unseenNewPushCount
                                },
                                scrollToLatestPushToken = if (scrollToNewestOnComplete) {
                                    prev.scrollToLatestPushToken + 1
                                } else prev.scrollToLatestPushToken,
                                error = null
                            )
                        }
                        if (isManualSync) {
                            val latestCount = (_uiState.value.layerStack
                                .firstOrNull { it.layerId == layerId } as? ScreenLayer.Article)
                                ?.state?.detail?.pushes?.count { !it.isGapMarker } ?: previousPushCount
                            val diff = latestCount - previousPushCount
                            val msg = when {
                                diff > 0 -> "📡 PTT 主機已更新（新增 $diff 則推文）"
                                !liveBbs.isCompleteAllPushes -> "目前已載入 $latestCount 則（還有較早推文未載入，可點此補齊）"
                                else -> "📡 PTT 主機確認推文已是最新"
                            }
                            _uiState.update { it.copy(toastMessage = msg) }
                        }
                    } else {
                        updateArticleLayer(layerId) {
                            it.copy(
                                isLoading = false,
                                isRefreshing = false,
                                isSyncingLiveBbs = false,
                                error = if (it.detail == null) "PTT 主機找不到此篇文章（可能已被刪除）" else null
                            )
                        }
                    }
                },
                onFailure = { err ->
                    updateArticleLayer(layerId) {
                        it.copy(
                            isLoading = false,
                            isRefreshing = false,
                            isSyncingLiveBbs = false,
                            error = if (it.detail == null) (err.localizedMessage ?: "PTT 主機連線讀取失敗") else null
                        )
                    }
                }
            )
        }
        return
    }

    val (userId, password) = creds!!
    val aid = resolvedAid!!
    updateArticleLayer(layerId) { it.copy(isSyncingLiveBbs = true) }

    viewModelScope.launch {
        val mergeMutex = Mutex()
        var webDetail: ArticleDetail? = null
        var bbsResult: PttDualChannelMerger.BbsArticleResult? = null
        var webFinished = false
        var bbsFinished = false
        var webError: String? = null

        coroutineScope {
            launch {
                val webRes = runCatching {
                    repository.loadArticleDetail(
                        url = article.url,
                        boardFallback = article.board,
                        forceNetwork = forceNetwork
                    )
                }
                mergeMutex.withLock {
                    webDetail = webRes.getOrNull()
                    webError = webRes.exceptionOrNull()?.localizedMessage
                    webFinished = true

                    updateArticleLayer(layerId) { prev ->
                        val (merged, addedFromBbs) = PttDualChannelMerger.mergeArticleDetails(
                            webDetail = webDetail,
                            bbsResult = bbsResult,
                            existingDetail = prev.detail
                        )
                        if (merged != null) {
                            prev.copy(
                                detail = applyLocalArticleOverrides(merged),
                                isLoading = false,
                                isRefreshing = prev.isRefreshing && !bbsFinished,
                                isSyncingLiveBbs = !bbsFinished,
                                syncedWithLiveBbs = bbsResult != null || prev.syncedWithLiveBbs,
                                liveAddedPushCount = if (bbsResult != null) addedFromBbs else prev.liveAddedPushCount,
                                error = null
                            )
                        } else if (bbsFinished) {
                            prev.copy(
                                isLoading = false,
                                isRefreshing = false,
                                isSyncingLiveBbs = false,
                                error = if (prev.detail == null) (webError ?: "文章讀取失敗") else null
                            )
                        } else {
                            prev
                        }
                    }
                }
            }

            launch {
                val liveBbs = bbsClient.fetchLiveArticleSupplement(
                    userId = userId,
                    password = password,
                    board = article.board,
                    aid = aid,
                    url = article.url,
                    isCancelled = { !isLayerActive(layerId) },
                    hasWebBodyProvider = {
                        webDetail != null || (_uiState.value.layerStack
                            .firstOrNull { it.layerId == layerId } as? ScreenLayer.Article)
                            ?.state?.detail != null
                    }
                ).getOrNull()

                mergeMutex.withLock {
                    bbsResult = liveBbs
                    bbsFinished = true

                    updateArticleLayer(layerId) { prev ->
                        val (merged, addedFromBbs) = PttDualChannelMerger.mergeArticleDetails(
                            webDetail = webDetail,
                            bbsResult = bbsResult,
                            existingDetail = prev.detail
                        )
                        if (merged != null) {
                            prev.copy(
                                detail = applyLocalArticleOverrides(merged),
                                isLoading = false,
                                isRefreshing = false,
                                isSyncingLiveBbs = false,
                                syncedWithLiveBbs = liveBbs != null || prev.syncedWithLiveBbs,
                                liveAddedPushCount = if (liveBbs != null) addedFromBbs else prev.liveAddedPushCount,
                                error = null
                            )
                        } else if (webFinished) {
                            prev.copy(
                                isLoading = false,
                                isRefreshing = false,
                                isSyncingLiveBbs = false,
                                error = if (prev.detail == null) (webError ?: "文章讀取失敗") else null
                            )
                        } else {
                            prev.copy(isSyncingLiveBbs = false)
                        }
                    }
                }
            }
        }

        if (scrollToNewestOnComplete) {
            updateArticleLayer(layerId) {
                it.copy(scrollToLatestPushToken = it.scrollToLatestPushToken + 1)
            }
        }

        if (isManualSync) {
            val latestCount = (_uiState.value.layerStack
                .firstOrNull { it.layerId == layerId } as? ScreenLayer.Article)
                ?.state?.detail?.pushes?.size ?: previousPushCount
            val diff = latestCount - previousPushCount
            _uiState.update {
                it.copy(
                    toastMessage = if (diff > 0) "⚡ 已同步最新推文（新增 $diff 則）" else "⚡ 雙通道確認推文已是最新"
                )
            }
        }
    }
}


// ---- Live Auto-Follow & Unseen Push Badge ----

fun MainViewModel.toggleLiveAutoFollow(layerId: String) {
    updateArticleLayer(layerId) { prev ->
        prev.copy(isLiveAutoFollow = !prev.isLiveAutoFollow)
    }
}

fun MainViewModel.clearUnseenNewPushes(layerId: String) {
    updateArticleLayer(layerId) { prev ->
        if (prev.unseenNewPushCount == 0) prev else prev.copy(unseenNewPushCount = 0)
    }
}

fun MainViewModel.silentLiveFollowSync(layerId: String) {
    val layer = _uiState.value.layerStack
        .firstOrNull { it.layerId == layerId } as? ScreenLayer.Article ?: return
    val state = layer.state
    if (!state.isLiveAutoFollow || state.isSyncingLiveBbs || state.isRefreshing || state.isLoading) return
    val detail = state.detail ?: return
    val creds = sessionCredentials ?: return
    val aid = detail.aid ?: PttUrlAndImageHelper.filenameToAid(detail.id) ?: return
    val anchors = ArticleSyncCoordinator.extractTailAnchors(detail)
    updateArticleLayer(layerId) { it.copy(isSyncingLiveBbs = true) }
    viewModelScope.launch {
        val res = bbsClient.fetchLiveArticleSupplement(
            userId = creds.first,
            password = creds.second,
            board = state.summary.board,
            aid = aid,
            url = state.summary.url,
            isCancelled = { !isLayerActive(layerId) },
            fullBbsOnly = effectiveConnectionMode() == PttConnectionMode.PTT_ONLY,
            tailOnly = true,
            knownTailAnchors = anchors,
            hasWebBodyProvider = { true }
        )
        res.fold(
            onSuccess = { liveBbs ->
                if (liveBbs != null) {
                    updateArticleLayer(layerId) { prev ->
                        val (merged, addedFromBbs) = PttDualChannelMerger.mergeArticleDetails(
                            webDetail = null,
                            bbsResult = liveBbs,
                            existingDetail = prev.detail
                        )
                        val nextDetail = applyLocalArticleOverrides(merged ?: liveBbs.detail)
                        val delta = ArticleSyncCoordinator.computeNewPushDelta(prev.detail, nextDetail)
                        prev.copy(
                            detail = nextDetail,
                            isSyncingLiveBbs = false,
                            syncedWithLiveBbs = true,
                            liveAddedPushCount = if (addedFromBbs > 0) prev.liveAddedPushCount + addedFromBbs else prev.liveAddedPushCount,
                            unseenNewPushCount = prev.unseenNewPushCount + delta
                        )
                    }
                } else {
                    updateArticleLayer(layerId) { it.copy(isSyncingLiveBbs = false) }
                }
            },
            onFailure = {
                updateArticleLayer(layerId) { it.copy(isSyncingLiveBbs = false) }
            }
        )
    }
}
