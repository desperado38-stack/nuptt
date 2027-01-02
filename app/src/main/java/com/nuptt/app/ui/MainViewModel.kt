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

class MainViewModel(application: Application) : AndroidViewModel(application) {

    val scrollStore = NavigationScrollStore()

    internal val app = application as NuPttApplication
    internal val localStore = LocalStore(app)
    internal val profileCoordinator = ProfileAndUpdateCoordinator(localStore)
    internal val repository = PttRepository(app.sharedHttpClient)
    internal val bbsClient = PttBbsSessionClient(app.sharedHttpClient)

    internal val layerSeq = AtomicLong(1L)
    internal fun nextLayerId(prefix: String) = "${prefix}_${layerSeq.getAndIncrement()}"

    internal var sessionCredentials: Pair<String, String>? = localStore.getSavedAccount()
    internal var pendingAuthAction: PendingAuthAction? = null
    internal var customHotLoadedAtMs: Long = 0L

    // Short-TTL local overrides so freshly published, edited, or deleted own posts
    // reflect instantaneously even when www.ptt.cc Web CDN serves stale HTML cache (up to 15 min).
    internal val localOverrideTtlMs = 900_000L
    internal val recentlyPublishedByBoard = mutableMapOf<String, MutableList<Pair<Long, ArticleSummary>>>()
    internal val locallyDeletedUrls = mutableMapOf<String, Long>()
    internal val locallyEditedTitles = mutableMapOf<String, Pair<Long, String>>()
    internal val locallyEditedBodies = mutableMapOf<String, Pair<Long, List<ArticleBlock>>>()

    // Track URLs currently being enriched so overlapping tab/scroll triggers never duplicate work.
    // Must be declared before `init {}` because Dispatchers.Main.immediate starts coroutines synchronously.
    internal val enrichmentInFlightUrls = mutableSetOf<String>()

    internal fun applyLocalArticleOverrides(detail: ArticleDetail): ArticleDetail {
        val now = System.currentTimeMillis()
        locallyEditedTitles.entries.removeAll { now - it.value.first > localOverrideTtlMs }
        locallyEditedBodies.entries.removeAll { now - it.value.first > localOverrideTtlMs }
        var out = detail
        locallyEditedTitles[detail.url]?.second?.let { editedTitle ->
            if (editedTitle != out.title) {
                out = out.copy(title = editedTitle)
            }
        }
        locallyEditedBodies[detail.url]?.second?.let { editedBlocks ->
            out = out.copy(blocks = editedBlocks)
        }
        return out
    }

    internal fun applyLocalBoardOverrides(boardName: String, articles: List<ArticleSummary>): List<ArticleSummary> {
        val now = System.currentTimeMillis()
        locallyDeletedUrls.entries.removeAll { now - it.value > localOverrideTtlMs }
        locallyEditedTitles.entries.removeAll { now - it.value.first > localOverrideTtlMs }

        val boardKey = boardName.trim().lowercase(Locale.ROOT)
        val recentList = recentlyPublishedByBoard[boardKey]
        recentList?.removeAll { now - it.first > localOverrideTtlMs }

        val cleaned = articles
            .filterNot { locallyDeletedUrls.containsKey(it.url) }
            .map { art ->
                val edited = locallyEditedTitles[art.url]?.second
                if (edited != null && edited != art.title) {
                    val (cat, cleanT) = PttUrlAndImageHelper.splitCategoryAndTitle(edited)
                    art.copy(title = edited, category = cat, cleanTitle = cleanT)
                } else {
                    art
                }
            }

        val toPrepend = recentList.orEmpty()
            .map { it.second }
            .filterNot { locallyDeletedUrls.containsKey(it.url) }
            .map { art ->
                val edited = locallyEditedTitles[art.url]?.second
                if (edited != null && edited != art.title) {
                    val (cat, cleanT) = PttUrlAndImageHelper.splitCategoryAndTitle(edited)
                    art.copy(title = edited, category = cat, cleanTitle = cleanT)
                } else art
            }
            .filter { fresh -> cleaned.none { it.url == fresh.url } }
            .sortedByDescending { it.timestampSeconds }

        if (toPrepend.isEmpty()) return cleaned
        val pinned = cleaned.filter { it.isPinned }
        val regular = cleaned.filterNot { it.isPinned }
        return (pinned + toPrepend + regular).distinctBy { it.url }
    }

    internal val initialHistory = localStore.getHistory()
    internal val initialCachedFeed = localStore.getCachedStartupFeed()
    internal val initialRankingMode = localStore.getHotRankingMode()
    internal val initialCloudProxyEnabled = localStore.getCloudImageProxyEnabled()

    internal val _uiState = MutableStateFlow(
        NuPttUiState(
            isStartupLoading = initialCachedFeed == null,
            isBackgroundRefreshingStartup = initialCachedFeed != null &&
                HotFeedCoordinator.isCacheStale(initialCachedFeed.savedAtMillis, initialRankingMode),
            hotBoards = initialCachedFeed?.hotBoards.orEmpty(),
            jHotArticles = initialCachedFeed?.nuHotArticles.orEmpty(),
            customHotArticles = initialCachedFeed?.customHotArticles.orEmpty(),
            startupFetchedAtMillis = initialCachedFeed?.savedAtMillis ?: 0L,
            articleFontSizeSp = localStore.getArticleFontSizeSp(),
            uiFontScalePreset = localStore.getUiFontScalePreset(),
            customHotBoards = localStore.getCustomHotBoards(),
            showCoverImages = localStore.getShowCoverImages(),
            showCoverSnippets = localStore.getShowCoverSnippets(),
            hotRankingMode = initialRankingMode,
            cloudImageProxyEnabled = initialCloudProxyEnabled,
            pttFavorites = localStore.getPttFavorites(),
            hasSyncedPttFavorites = localStore.hasSyncedPttFavorites(),
            historyArticles = initialHistory,
            readArticleUrls = initialHistory.map { it.url }.toSet(),
            bookmarkedArticles = localStore.getBookmarks(),
            trackedArticles = localStore.getTrackedArticles(),
            loggedInUser = sessionCredentials?.first,
            savedAccountUsernames = localStore.getSavedAccounts().map { it.username },
            connectionMode = localStore.getConnectionMode()
        )
    )
    val uiState: StateFlow<NuPttUiState> = _uiState.asStateFlow()

    internal fun currentCacheFreshMs(): Long = _uiState.value.hotRankingMode.cacheFreshMs

    internal fun effectiveConnectionMode(): PttConnectionMode =
        if (sessionCredentials == null) PttConnectionMode.WEB_ONLY else _uiState.value.connectionMode

    init {
        val cacheAge = initialCachedFeed?.let { System.currentTimeMillis() - it.savedAtMillis } ?: Long.MAX_VALUE
        if (initialCachedFeed == null || cacheAge > initialRankingMode.cacheFreshMs) {
            loadStartupHotTopics(forceNetwork = false)
        } else {
            val missingCovers = initialCachedFeed.nuHotArticles.filter { !it.coverFetched }.take(12).map { it.url }
            if (missingCovers.isNotEmpty()) {
                viewModelScope.launch {
                    enrichArticlesProgressively(missingCovers)
                    persistCurrentStartupCache()
                }
            } else if (_uiState.value.showCoverImages) {
                // Warm first 6 cached cover banners into Coil RAM/disk cache on startup
                initialCachedFeed.nuHotArticles.mapNotNull { it.coverImageUrl }.take(6).forEach { url ->
                    prefetchCoverImage(app, url, initialCloudProxyEnabled)
                }
            }
        }
        scheduleBackgroundBbsPrewarm()
    }

    internal fun scheduleBackgroundBbsPrewarm() {
        val creds = sessionCredentials ?: return
        if (effectiveConnectionMode() == PttConnectionMode.WEB_ONLY) return
        viewModelScope.launch {
            delay(1400L)
            if (sessionCredentials != null && effectiveConnectionMode() != PttConnectionMode.WEB_ONLY) {
                runCatching { bbsClient.prewarmIfNeeded(creds.first, creds.second) }
            }
        }
    }

    fun retryStartupLoadIfError() {
        loadStartupHotTopics(forceNetwork = true)
    }

    fun pullRefreshLandingCoverStories() {
        if (_uiState.value.isBackgroundRefreshingStartup) return
        loadStartupHotTopics(forceNetwork = true)
    }

    internal fun loadStartupHotTopics(forceNetwork: Boolean = false) {
        viewModelScope.launch {
            val hasCache = _uiState.value.jHotArticles.isNotEmpty()
            _uiState.update {
                it.copy(
                    isStartupLoading = !hasCache,
                    isBackgroundRefreshingStartup = hasCache,
                    startupError = null
                )
            }
            try {
                val mode = _uiState.value.hotRankingMode
                val (hotBoards, nuHotFast) = repository.fetchNuHotListFast(mode = mode, forceNetwork = forceNetwork)
                _uiState.update {
                    it.copy(
                        isStartupLoading = false,
                        isBackgroundRefreshingStartup = false,
                        startupError = null,
                        hotBoards = hotBoards,
                        jHotArticles = nuHotFast,
                        startupFetchedAtMillis = System.currentTimeMillis()
                    )
                }
                persistCurrentStartupCache()

                // Stream cover images only for top 14 NU熱門 items so board navigation stays instantaneous
                launch {
                    enrichArticlesProgressively(nuHotFast.take(14).map { it.url })
                    persistCurrentStartupCache()
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isStartupLoading = false,
                        isBackgroundRefreshingStartup = false,
                        startupError = if (it.jHotArticles.isEmpty()) {
                            e.localizedMessage ?: "無法取得 PTT 熱門話題，請檢查網路連線"
                        } else null
                    )
                }
            }
        }
    }

    internal fun persistCurrentStartupCache() {
        val s = _uiState.value
        localStore.saveCachedStartupFeed(
            hotBoards = s.hotBoards,
            nuHotArticles = s.jHotArticles,
            customHotArticles = s.customHotArticles
        )
    }

    fun setArticleFontSizeSp(sizeSp: Int) {
        val clamped = sizeSp.coerceIn(15, 22)
        localStore.setArticleFontSizeSp(clamped)
        _uiState.update { it.copy(articleFontSizeSp = clamped) }
    }

    fun setUiFontScalePreset(preset: UiFontScalePreset) {
        if (_uiState.value.uiFontScalePreset == preset) return
        localStore.setUiFontScalePreset(preset)
        _uiState.update { it.copy(uiFontScalePreset = preset) }
    }

    fun setHotRankingMode(mode: HotRankingMode) {
        if (_uiState.value.hotRankingMode == mode) return
        localStore.setHotRankingMode(mode)
        customHotLoadedAtMs = 0L
        val nowSec = System.currentTimeMillis() / 1000L
        // Immediately re-rank existing in-memory lists for 0ms responsiveness, then refresh with mode's fetch profile
        _uiState.update { state ->
            val rerankedNuHot = if (state.jHotArticles.isNotEmpty()) {
                repository.rankArticlesByHeatAndBurst(
                    articles = state.jHotArticles,
                    nowSec = nowSec,
                    maxTotal = state.jHotArticles.size,
                    mode = mode
                )
            } else {
                state.jHotArticles
            }
            val rerankedCustomHot = if (state.customBoardHotMap.isNotEmpty()) {
                repository.rankBalancedCustomHot(
                    boardMap = state.customBoardHotMap,
                    nowSec = nowSec,
                    maxTotal = if (mode == HotRankingMode.AGGRESSIVE || mode == HotRankingMode.UNIFIED) 60 else 45,
                    mode = mode
                )
            } else {
                state.customHotArticles
            }
            state.copy(
                hotRankingMode = mode,
                jHotArticles = rerankedNuHot,
                customHotArticles = rerankedCustomHot,
                customBoardHotMap = emptyMap(),
                toastMessage = "已切換為「${mode.label}」熱門演算法，正在依新條件更新…"
            )
        }
        loadStartupHotTopics(forceNetwork = true)
    }

    fun setCloudImageProxyEnabled(enabled: Boolean) {
        localStore.setCloudImageProxyEnabled(enabled)
        _uiState.update {
            it.copy(
                cloudImageProxyEnabled = enabled,
                toastMessage = if (enabled) {
                    "⚡ 已開啟「雲端極速縮圖代理」（失敗將自動退回直連）"
                } else {
                    "已關閉雲端縮圖代理，改用純直連開圖"
                }
            )
        }
    }

    fun requestCoverEnrichment(urls: List<String>) {
        if (urls.isEmpty()) return
        val state = _uiState.value
        if (!state.showCoverImages && !state.showCoverSnippets) return
        val alreadyFetched = buildSet {
            state.jHotArticles.forEach { if (it.coverFetched) add(it.url) }
            state.customHotArticles.forEach { if (it.coverFetched) add(it.url) }
            state.customBoardHotMap.values.forEach { list ->
                list.forEach { if (it.coverFetched) add(it.url) }
            }
        }
        val toFetch = urls.distinct()
            .filter { it.isNotBlank() && !alreadyFetched.contains(it) && enrichmentInFlightUrls.add(it) }
        if (toFetch.isEmpty()) return
        viewModelScope.launch {
            try {
                enrichArticlesProgressively(toFetch, alreadyReserved = true)
            } finally {
                enrichmentInFlightUrls.removeAll(toFetch.toSet())
            }
        }
    }

    internal suspend fun enrichArticlesProgressively(
        urls: List<String>,
        alreadyReserved: Boolean = false
    ) {
        val pending = if (alreadyReserved) {
            urls.distinct()
        } else {
            urls.distinct().filter { it.isNotBlank() && enrichmentInFlightUrls.add(it) }
        }
        if (pending.isEmpty()) return
        var prefetchedCoverCount = 0
        try {
            for (batch in pending.chunked(6)) {
                // Immediately yield bandwidth whenever the user is opening a Board or Article!
                while (_uiState.value.layerStack.any {
                        (it is ScreenLayer.Board && it.state.isLoading) ||
                            (it is ScreenLayer.Article && it.state.isLoading)
                    }
                ) {
                    delay(180)
                }
                val metaMap = repository.fetchCoverBatch(batch)
                if (metaMap.isEmpty()) continue
                val currentState = _uiState.value
                if (currentState.showCoverImages && prefetchedCoverCount < 14) {
                    for ((_, meta) in metaMap) {
                        val coverUrl = meta.first ?: continue
                        if (prefetchedCoverCount >= 14) break
                        prefetchCoverImage(app, coverUrl, currentState.cloudImageProxyEnabled)
                        prefetchedCoverCount++
                    }
                }
                _uiState.update { state ->
                    fun List<ArticleSummary>.applyMeta(): List<ArticleSummary> = map { item ->
                        val meta = metaMap[item.url] ?: return@map item
                        item.copy(
                            coverImageUrl = meta.first ?: item.coverImageUrl,
                            previewSnippet = meta.second.ifEmpty { item.previewSnippet },
                            coverFetched = true
                        )
                    }
                    state.copy(
                        jHotArticles = state.jHotArticles.applyMeta(),
                        customHotArticles = state.customHotArticles.applyMeta(),
                        customBoardHotMap = state.customBoardHotMap.mapValues { (_, list) -> list.applyMeta() }
                    )
                }
            }
        } finally {
            if (!alreadyReserved) {
                enrichmentInFlightUrls.removeAll(pending.toSet())
            }
        }
    }

    // ---- Layered Navigation Helpers ----

    fun requestAnimatedPopLayer() {
        if (_uiState.value.layerStack.isNotEmpty()) {
            _uiState.update { it.copy(popAnimationToken = it.popAnimationToken + 1) }
        }
    }

    fun commitPopTopLayer() {
        var remainingIds: Set<String>? = null
        _uiState.update { state ->
            if (state.layerStack.isEmpty()) state
            else {
                val updatedStack = state.layerStack.dropLast(1)
                remainingIds = updatedStack.map { it.layerId }.toSet()
                state.copy(layerStack = updatedStack)
            }
        }
        remainingIds?.let { scrollStore.retainActiveLayers(it) }
    }

    fun openAndRefreshNuHot() {
        val topIsNuHot = _uiState.value.layerStack.lastOrNull() is ScreenLayer.NuHot
        if (!topIsNuHot) {
            _uiState.update {
                it.copy(layerStack = it.layerStack + ScreenLayer.NuHot(nextLayerId("nuhot")))
            }
        }
        refreshNuHotArticles()
    }

    fun refreshNuHotArticles() {
        if (_uiState.value.isRefreshingNuHot) return
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshingNuHot = true) }
            try {
                val mode = _uiState.value.hotRankingMode
                val (freshBoards, freshArticles) = repository.fetchNuHotListFast(mode = mode, forceNetwork = true)
                _uiState.update {
                    it.copy(
                        isRefreshingNuHot = false,
                        startupError = null,
                        hotBoards = freshBoards,
                        jHotArticles = freshArticles,
                        startupFetchedAtMillis = System.currentTimeMillis(),
                        toastMessage = "已重新整理 NU熱門 文章（${mode.label}）"
                    )
                }
                persistCurrentStartupCache()
                enrichArticlesProgressively(freshArticles.take(18).map { it.url })
                persistCurrentStartupCache()
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isRefreshingNuHot = false,
                        toastMessage = e.localizedMessage ?: "重新整理 NU熱門 失敗"
                    )
                }
            }
        }
    }

    fun pushCustomHotLayer() {
        val topIsCustom = _uiState.value.layerStack.lastOrNull() is ScreenLayer.CustomHot
        if (!topIsCustom) {
            _uiState.update {
                it.copy(layerStack = it.layerStack + ScreenLayer.CustomHot(nextLayerId("customhot")))
            }
        }
        // Lazy-load balanced 自選熱門 only when user opens it (never clogging startup!)
        val stale = System.currentTimeMillis() - customHotLoadedAtMs > currentCacheFreshMs()
        if (_uiState.value.customHotArticles.isEmpty() || stale) {
            refreshCustomHotCombined(forceNetwork = false, silent = true)
        }
    }

    internal fun refreshCustomHotCombined(forceNetwork: Boolean, silent: Boolean = false) {
        if (_uiState.value.isRefreshingCustomHot) return
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshingCustomHot = true) }
            try {
                val boards = _uiState.value.customHotBoards
                val mode = _uiState.value.hotRankingMode
                val (combined, map) = repository.fetchCustomHotListsFast(
                    customHotBoards = boards,
                    mode = mode,
                    forceNetwork = forceNetwork
                )
                customHotLoadedAtMs = System.currentTimeMillis()
                _uiState.update { state ->
                    state.copy(
                        customHotArticles = combined,
                        customBoardHotMap = map,
                        isRefreshingCustomHot = false,
                        toastMessage = if (silent) state.toastMessage else "已更新「自選熱門」（整合 ${boards.size} 個看板）"
                    )
                }
                persistCurrentStartupCache()
                val coverUrls = (combined.take(14).map { it.url } +
                    map.values.flatMap { list -> list.take(2).map { it.url } }).distinct()
                enrichArticlesProgressively(coverUrls)
                persistCurrentStartupCache()
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isRefreshingCustomHot = false,
                        toastMessage = if (silent) it.toastMessage else (e.localizedMessage ?: "更新自選熱門失敗")
                    )
                }
            }
        }
    }

    fun updateCustomHotPageIndex(layerId: String, pageIndex: Int) {
        _uiState.update { state ->
            state.copy(
                layerStack = state.layerStack.map { layer ->
                    if (layer is ScreenLayer.CustomHot && layer.layerId == layerId) {
                        layer.copy(currentPageIndex = pageIndex)
                    } else layer
                }
            )
        }
    }

    fun pushCoverOptionsLayer() {
        _uiState.update {
            it.copy(layerStack = it.layerStack + ScreenLayer.CoverOptions(nextLayerId("coveropt")))
        }
    }

    fun pushEditCustomBoardsLayer() {
        _uiState.update {
            it.copy(layerStack = it.layerStack + ScreenLayer.EditCustomBoards(nextLayerId("editboards")))
        }
    }

    fun ensureCustomBoardLoaded(board: String) {
        val key = board.trim()
        if (key.isEmpty()) return
        val s = _uiState.value
        val existingList = s.customBoardHotMap[key]
        if (existingList != null) {
            // Custom board list may already be populated by refreshCustomHotCombined with only 2
            // pre-enriched items; immediately enrich the first visible window of un-fetched cards!
            val missing = existingList.filter { !it.coverFetched }.take(15).map { it.url }
            if (missing.isNotEmpty()) {
                requestCoverEnrichment(missing)
            }
            return
        }
        if (s.loadingCustomBoardTabs.contains(key)) return

        viewModelScope.launch {
            _uiState.update { it.copy(loadingCustomBoardTabs = it.loadingCustomBoardTabs + key) }
            try {
                val mode = _uiState.value.hotRankingMode
                val list = repository.fetchSingleBoardHotFast(key, mode = mode, forceNetwork = false)
                _uiState.update { state ->
                    state.copy(
                        customBoardHotMap = state.customBoardHotMap + (key to list),
                        loadingCustomBoardTabs = state.loadingCustomBoardTabs - key
                    )
                }
                enrichArticlesProgressively(list.take(15).map { it.url })
            } catch (_: Exception) {
                _uiState.update { it.copy(loadingCustomBoardTabs = it.loadingCustomBoardTabs - key) }
            }
        }
    }

    fun refreshCustomHotTab(tabKey: String) {
        if (tabKey == "NU_HOT") {
            refreshNuHotArticles()
        } else if (tabKey == "ALL_CUSTOM") {
            refreshCustomHotCombined(forceNetwork = true, silent = false)
        } else {
            if (_uiState.value.refreshingCustomBoardTabs.contains(tabKey)) return
            viewModelScope.launch {
                _uiState.update { it.copy(refreshingCustomBoardTabs = it.refreshingCustomBoardTabs + tabKey) }
                try {
                    val mode = _uiState.value.hotRankingMode
                    val freshBoardList = repository.fetchSingleBoardHotFast(tabKey, mode = mode, forceNetwork = true)
                    _uiState.update { state ->
                        state.copy(
                            customBoardHotMap = state.customBoardHotMap + (tabKey to freshBoardList),
                            refreshingCustomBoardTabs = state.refreshingCustomBoardTabs - tabKey,
                            toastMessage = "已重新整理 ${tabKey.uppercase()} 熱門"
                        )
                    }
                    enrichArticlesProgressively(freshBoardList.take(10).map { it.url })
                } catch (e: Exception) {
                    _uiState.update {
                        it.copy(
                            refreshingCustomBoardTabs = it.refreshingCustomBoardTabs - tabKey,
                            toastMessage = e.localizedMessage ?: "重新整理失敗"
                        )
                    }
                }
            }
        }
    }

    fun selectMainTab(tab: MainTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    // ---- Cover Story Settings ----

    fun setShowCoverImages(enabled: Boolean) {
        localStore.setShowCoverImages(enabled)
        _uiState.update { it.copy(showCoverImages = enabled) }
    }

    fun setShowCoverSnippets(enabled: Boolean) {
        localStore.setShowCoverSnippets(enabled)
        _uiState.update { it.copy(showCoverSnippets = enabled) }
    }

    fun saveCustomHotBoardsText(multilineText: String) {
        val updated = localStore.saveCustomHotBoards(multilineText.lines())
        customHotLoadedAtMs = 0L
        _uiState.update { state ->
            val poppedEdit = if (state.layerStack.lastOrNull() is ScreenLayer.EditCustomBoards) {
                state.layerStack.dropLast(1)
            } else state.layerStack
            state.copy(
                customHotBoards = updated,
                customBoardHotMap = emptyMap(),
                layerStack = poppedEdit,
                toastMessage = "自選熱門看板已儲存（共 ${updated.size} 個看板）"
            )
        }
        if (_uiState.value.layerStack.any { it is ScreenLayer.CustomHot }) {
            refreshCustomHotCombined(forceNetwork = true, silent = true)
        }
    }

    fun resetCoverPersonalization() {
        val defaults = localStore.resetCoverPersonalization()
        customHotLoadedAtMs = 0L
        _uiState.update {
            it.copy(
                customHotBoards = defaults,
                customBoardHotMap = emptyMap(),
                showCoverImages = true,
                showCoverSnippets = true,
                toastMessage = "已重設熱門動態個人化設定"
            )
        }
    }

    // ---- Images, Bookmarks, History & Cache ----

    fun openFullscreenImage(originalUrl: String, previewThumbnailUrl: String? = null) {
        _uiState.update {
            it.copy(
                fullscreenImageUrl = originalUrl,
                fullscreenPreviewThumbnailUrl = previewThumbnailUrl
            )
        }
    }

    fun closeFullscreenImage() {
        _uiState.update {
            it.copy(
                fullscreenImageUrl = null,
                fullscreenPreviewThumbnailUrl = null,
                isSavingImage = false
            )
        }
    }

    fun saveFullscreenImageToGallery(imageUrl: String) {
        if (_uiState.value.isSavingImage) return
        viewModelScope.launch {
            _uiState.update { it.copy(isSavingImage = true) }
            val resolvedUrl = PttUrlAndImageHelper.toOriginalHighResUrl(imageUrl)
            val result = ImageGallerySaver.saveImageToGallery(app, app.imageHttpClient, resolvedUrl)
            result.fold(
                onSuccess = { msg ->
                    _uiState.update { it.copy(isSavingImage = false, toastMessage = msg) }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isSavingImage = false,
                            toastMessage = err.localizedMessage ?: "儲存圖片失敗"
                        )
                    }
                }
            )
        }
    }

    fun toggleBookmark(article: ArticleSummary) {
        val updated = localStore.toggleBookmark(article)
        val saved = updated.any { it.url == article.url }
        _uiState.update {
            it.copy(
                bookmarkedArticles = updated,
                toastMessage = if (saved) "已加入收集冊" else "已從收集冊移除"
            )
        }
    }

    fun setShowBookmarksSheet(show: Boolean) {
        _uiState.update { it.copy(showingBookmarksSheet = show) }
    }

    fun setShowTrackedSheet(show: Boolean) {
        _uiState.update { it.copy(showingTrackedSheet = show) }
    }

    fun clearHistory() {
        localStore.clearHistory()
        _uiState.update {
            it.copy(
                historyArticles = emptyList(),
                readArticleUrls = emptySet(),
                toastMessage = "已清除歷史紀錄"
            )
        }
    }

    @OptIn(coil.annotation.ExperimentalCoilApi::class)
    fun clearImageAndWebCache() {
        viewModelScope.launch {
            runCatching {
                app.imageLoader.memoryCache?.clear()
                app.imageLoader.diskCache?.clear()
                app.sharedHttpClient.cache?.evictAll()
                repository.clearMemoryCaches()
            }
            _uiState.update { it.copy(toastMessage = "已清除圖片與網頁快取") }
        }
    }

    fun onAppBackgrounded() {
        bbsClient.closePersistentReaderSession()
    }

    fun onAppForegrounded() {
        scheduleBackgroundBbsPrewarm()
        val lastFetched = _uiState.value.startupFetchedAtMillis
        if (lastFetched > 0L && (System.currentTimeMillis() - lastFetched) > currentCacheFreshMs()) {
            loadStartupHotTopics(forceNetwork = true)
        }
    }

    override fun onCleared() {
        bbsClient.closePersistentReaderSession()
        super.onCleared()
    }

    fun showToast(message: String) {
        _uiState.update { it.copy(toastMessage = message) }
    }

    fun consumeToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }
}
