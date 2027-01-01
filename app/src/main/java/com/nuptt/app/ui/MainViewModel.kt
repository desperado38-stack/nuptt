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

    private val app = application as NuPttApplication
    private val localStore = LocalStore(app)
    private val repository = PttRepository(app.sharedHttpClient)
    private val bbsClient = PttBbsSessionClient(app.sharedHttpClient)

    private val layerSeq = AtomicLong(1L)
    private fun nextLayerId(prefix: String) = "${prefix}_${layerSeq.getAndIncrement()}"

    private var sessionCredentials: Pair<String, String>? = localStore.getSavedAccount()
    private var pendingAuthAction: PendingAuthAction? = null
    private var customHotLoadedAtMs: Long = 0L

    // Short-TTL local overrides so freshly published, edited, or deleted own posts
    // reflect instantaneously even when www.ptt.cc Web CDN serves stale HTML cache (up to 15 min).
    private val localOverrideTtlMs = 900_000L
    private val recentlyPublishedByBoard = mutableMapOf<String, MutableList<Pair<Long, ArticleSummary>>>()
    private val locallyDeletedUrls = mutableMapOf<String, Long>()
    private val locallyEditedTitles = mutableMapOf<String, Pair<Long, String>>()
    private val locallyEditedBodies = mutableMapOf<String, Pair<Long, List<ArticleBlock>>>()

    // Track URLs currently being enriched so overlapping tab/scroll triggers never duplicate work.
    // Must be declared before `init {}` because Dispatchers.Main.immediate starts coroutines synchronously.
    private val enrichmentInFlightUrls = mutableSetOf<String>()

    private fun applyLocalArticleOverrides(detail: ArticleDetail): ArticleDetail {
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

    private fun applyLocalBoardOverrides(boardName: String, articles: List<ArticleSummary>): List<ArticleSummary> {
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

    private val initialHistory = localStore.getHistory()
    private val initialCachedFeed = localStore.getCachedStartupFeed()
    private val initialRankingMode = localStore.getHotRankingMode()
    private val initialCloudProxyEnabled = localStore.getCloudImageProxyEnabled()

    private val _uiState = MutableStateFlow(
        NuPttUiState(
            isStartupLoading = initialCachedFeed == null,
            isBackgroundRefreshingStartup = initialCachedFeed != null &&
                (System.currentTimeMillis() - initialCachedFeed.savedAtMillis) > initialRankingMode.cacheFreshMs,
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

    private fun currentCacheFreshMs(): Long = _uiState.value.hotRankingMode.cacheFreshMs

    private fun effectiveConnectionMode(): PttConnectionMode =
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

    private fun scheduleBackgroundBbsPrewarm() {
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

    private fun loadStartupHotTopics(forceNetwork: Boolean = false) {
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

    private fun persistCurrentStartupCache() {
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

    private suspend fun enrichArticlesProgressively(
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

    private fun refreshCustomHotCombined(forceNetwork: Boolean, silent: Boolean = false) {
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

    // ---- PTT Internal Favorites Sync ----

    fun requestSyncPttFavorites() {
        val creds = sessionCredentials
        if (creds != null) {
            performSyncPttFavorites(creds.first, creds.second)
        } else {
            pendingAuthAction = PendingAuthAction.SyncFavorites
            _uiState.update { it.copy(showLoginDialog = true, authError = null) }
        }
    }

    private fun performSyncPttFavorites(userId: String, password: String) {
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

    fun setShowAddPttFavoriteDialog(show: Boolean) {
        _uiState.update { it.copy(showAddPttFavoriteDialog = show) }
    }

    fun requestAddBoardToPttFavorites(boardName: String) {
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

    private fun performAddBoardToPttFavorites(userId: String, password: String, boardName: String) {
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

    fun updateBoardSearchQuery(query: String) {
        _uiState.update { it.copy(boardSearchQuery = query) }
    }

    fun getFilteredBoards(query: String): List<BoardItem> {
        val s = _uiState.value
        return repository.filterKnownBoards(query, s.hotBoards, s.pttFavorites)
    }

    private inline fun updateBoardLayer(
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

    fun openBoard(boardName: String) {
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

    fun pushBoardSearchLayer(parentLayerId: String, mode: BoardSearchMode, keyword: String) {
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

    fun openBoardWithFilter(boardName: String, mode: BoardSearchMode, keyword: String) {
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

    fun retryBoardLayer(layerId: String) {
        val boardLayer = (_uiState.value.layerStack
            .firstOrNull { it.layerId == layerId } as? ScreenLayer.Board)?.state ?: return
        updateBoardLayer(layerId) { it.copy(isLoading = true, error = null) }
        loadBoardLayerData(layerId, boardLayer.boardName, boardLayer.appliedFilters, forceNetwork = true)
    }

    fun pullRefreshBoardLayer(layerId: String) {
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

    private fun isLayerActive(layerId: String): Boolean =
        _uiState.value.layerStack.any { it.layerId == layerId }

    private fun loadBoardLayerData(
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
            var bbsSupplement: PttBbsSessionClient.Companion.LiveBoardSupplement? = null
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

    fun setBoardSearchDialogVisible(layerId: String, visible: Boolean) {
        updateBoardLayer(layerId) { b ->
            b.copy(
                showSearchDialog = visible,
                recentBoardSearches = localStore.getRecentBoardSearches(b.boardName),
                recentGlobalSearches = localStore.getRecentGlobalSearches()
            )
        }
    }

    fun loadMoreBoardArticles(layerId: String) {
        val boardState = (_uiState.value.layerStack
            .firstOrNull { it.layerId == layerId } as? ScreenLayer.Board)?.state ?: return
        val nextUrl = boardState.prevPageUrl ?: return
        if (boardState.isLoading || boardState.isLoadingMore) return

        updateBoardLayer(layerId) { it.copy(isLoadingMore = true) }
        viewModelScope.launch {
            try {
                val bbsCursor = PttBbsSessionClient.parseBbsPaginationCursor(nextUrl)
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

    // ---- Article Reader Layer ----

    fun openArticle(article: ArticleSummary) {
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

    fun reloadArticleLayer(layerId: String) {
        val current = (_uiState.value.layerStack
            .firstOrNull { it.layerId == layerId } as? ScreenLayer.Article)?.state?.summary ?: return
        updateArticleLayer(layerId) { ArticleScreenState(summary = current, isLoading = true) }
        fetchArticleDetail(layerId, current, forceNetwork = true)
    }

    fun pullRefreshArticleLayer(layerId: String) {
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

    fun loadLatestPushesArticleLayer(layerId: String) {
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

    private inline fun updateArticleLayer(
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

    private fun fetchArticleDetail(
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

    // ---- Lazy Login, Dual-Channel Toggle & Push / Reply ----

    fun requestLoginOnly() {
        pendingAuthAction = PendingAuthAction.LoginOnly
        _uiState.update { it.copy(showLoginDialog = true, authError = null) }
    }

    fun requestPushComment(detail: ArticleDetail, summary: ArticleSummary) {
        if (sessionCredentials != null) {
            _uiState.update { it.copy(showPushSheetFor = detail to summary) }
        } else {
            pendingAuthAction = PendingAuthAction.OpenPushDialog(detail, summary)
            _uiState.update { it.copy(showLoginDialog = true, authError = null) }
        }
    }

    fun requestReplyArticle(detail: ArticleDetail) {
        if (sessionCredentials != null) {
            _uiState.update { it.copy(showReplySheetFor = detail) }
        } else {
            pendingAuthAction = PendingAuthAction.OpenReplyDialog(detail)
            _uiState.update { it.copy(showLoginDialog = true, authError = null) }
        }
    }

    fun dismissLoginDialog() {
        pendingAuthAction = null
        _uiState.update { it.copy(showLoginDialog = false, authError = null, isAuthenticating = false) }
    }

    fun setConnectionMode(mode: PttConnectionMode) {
        if (mode.requiresLogin && sessionCredentials == null) {
            pendingAuthAction = PendingAuthAction.SwitchConnectionMode(mode)
            _uiState.update { it.copy(showLoginDialog = true, authError = null) }
            return
        }
        if (_uiState.value.connectionMode == mode) return
        localStore.setConnectionMode(mode)
        if (mode == PttConnectionMode.WEB_ONLY) {
            bbsClient.closePersistentReaderSession()
        } else {
            scheduleBackgroundBbsPrewarm()
        }
        val msg = when (mode) {
            PttConnectionMode.WEB_ONLY -> "🌐 已切換為「Web」純網頁版模式"
            PttConnectionMode.DUAL_CHANNEL -> "⚡ 已切換為「混合」網頁＋PTT 雙通道互補"
            PttConnectionMode.PTT_ONLY -> "📡 已切換為「純 PTT」直連主機模式"
        }
        _uiState.update {
            it.copy(
                connectionMode = mode,
                toastMessage = msg
            )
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

    fun performLogin(userId: String, password: String, rememberMe: Boolean) {
        val cleanUser = userId.trim().removeSuffix(",")
        if (cleanUser.isEmpty() || password.isEmpty()) {
            _uiState.update { it.copy(authError = "請輸入 PTT 帳號與密碼") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isAuthenticating = true, authError = null) }
            val result = bbsClient.verifyLogin(cleanUser, password)
            result.fold(
                onSuccess = {
                    sessionCredentials = cleanUser to password
                    val action = pendingAuthAction
                    pendingAuthAction = null
                    val targetMode = when {
                        action is PendingAuthAction.SwitchConnectionMode -> action.mode
                        _uiState.value.connectionMode == PttConnectionMode.PTT_ONLY -> PttConnectionMode.PTT_ONLY
                        else -> PttConnectionMode.DUAL_CHANNEL
                    }
                    localStore.setConnectionMode(targetMode)
                    if (rememberMe) {
                        localStore.saveAccount(cleanUser, password)
                    } else {
                        localStore.deactivateCurrentAccount()
                    }
                    val updatedAccounts = localStore.getSavedAccounts().map { it.username }
                    val modeToast = when (targetMode) {
                        PttConnectionMode.PTT_ONLY -> "📡 已登入 PTT ($cleanUser)，已切換為「純 PTT」直連模式！"
                        PttConnectionMode.DUAL_CHANNEL -> "⚡ 已登入 PTT ($cleanUser)，已啟用「混合」雙通道即時互補！"
                        PttConnectionMode.WEB_ONLY -> "已登入 PTT ($cleanUser)"
                    }
                    _uiState.update { state ->
                        state.copy(
                            loggedInUser = cleanUser,
                            savedAccountUsernames = updatedAccounts,
                            connectionMode = targetMode,
                            showLoginDialog = false,
                            isAuthenticating = false,
                            authError = null,
                            showPushSheetFor = (action as? PendingAuthAction.OpenPushDialog)?.let { it.article to it.summary },
                            showReplySheetFor = (action as? PendingAuthAction.OpenReplyDialog)?.article,
                            toastMessage = modeToast
                        )
                    }

                    when (val topLayer = _uiState.value.layerStack.lastOrNull()) {
                        is ScreenLayer.Article -> pullRefreshArticleLayer(topLayer.layerId)
                        is ScreenLayer.Board -> pullRefreshBoardLayer(topLayer.layerId)
                        else -> {}
                    }

                    when (action) {
                        is PendingAuthAction.SyncFavorites -> performSyncPttFavorites(cleanUser, password)
                        is PendingAuthAction.AddBoardToPttFavorites -> performAddBoardToPttFavorites(cleanUser, password, action.boardName)
                        is PendingAuthAction.OpenComposePost -> pushComposePostLayer(action.boardName, action.boardLabel)
                        is PendingAuthAction.OpenMailInbox -> pushMailInboxLayer()
                        is PendingAuthAction.OpenComposeMail -> pushComposeMailLayer(
                            recipientId = action.recipientId,
                            initialTitle = action.initialTitle,
                            initialBody = action.initialBody
                        )
                        is PendingAuthAction.LoginOnly -> {
                            if (!_uiState.value.hasSyncedPttFavorites) {
                                performSyncPttFavorites(cleanUser, password)
                            }
                        }
                        else -> {}
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isAuthenticating = false,
                            authError = err.localizedMessage ?: "PTT 登入驗證失敗"
                        )
                    }
                }
            )
        }
    }

    fun switchSavedAccount(userId: String) {
        val creds = localStore.switchSavedAccount(userId)
        if (creds == null) {
            _uiState.update { it.copy(toastMessage = "找不到此已儲存帳號：$userId") }
            return
        }
        bbsClient.closePersistentReaderSession()
        performLogin(creds.first, creds.second, rememberMe = true)
    }

    fun removeSavedAccount(userId: String) {
        localStore.removeSavedAccount(userId)
        val remaining = localStore.getSavedAccounts().map { it.username }
        _uiState.update { state ->
            state.copy(
                savedAccountUsernames = remaining,
                toastMessage = "已移除已儲存帳號：$userId"
            )
        }
    }

    fun logout() {
        sessionCredentials = null
        bbsClient.closePersistentReaderSession()
        localStore.deactivateCurrentAccount()
        val savedUsers = localStore.getSavedAccounts().map { it.username }
        _uiState.update {
            it.copy(
                loggedInUser = null,
                savedAccountUsernames = savedUsers,
                unreadMailCount = 0,
                toastMessage = "已登出 PTT 帳號"
            )
        }
    }

    fun dismissInteractionSheets() {
        _uiState.update { it.copy(showPushSheetFor = null, showReplySheetFor = null) }
    }

    fun submitPushComment(
        detail: ArticleDetail,
        summary: ArticleSummary,
        pushType: PushType,
        text: String,
        trackArticle: Boolean
    ) {
        val creds = sessionCredentials ?: run {
            requestPushComment(detail, summary)
            return
        }
        val aid = detail.aid
        if (aid == null) {
            _uiState.update { it.copy(toastMessage = "此文章無法解析 AID，請點擊「網頁版」查看") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isSubmittingInteraction = true) }
            val res = bbsClient.submitPush(
                userId = creds.first,
                password = creds.second,
                board = detail.board,
                aid = aid,
                pushType = pushType,
                comment = text
            )
            res.fold(
                onSuccess = { pushResult ->
                    val newTracked = if (trackArticle) {
                        localStore.addTrackedArticle(summary)
                    } else {
                        _uiState.value.trackedArticles
                    }
                    val toastMsg = pushResult.partialWarning ?: run {
                        val suffix = if (pushResult.sentSegments > 1) {
                            "（共分段送出 ${pushResult.sentSegments} 則）"
                        } else {
                            "！"
                        }
                        "已送出${pushType.label}$suffix"
                    }
                    _uiState.update {
                        it.copy(
                            isSubmittingInteraction = false,
                            showPushSheetFor = null,
                            trackedArticles = newTracked,
                            toastMessage = toastMsg
                        )
                    }
                    val topArticleLayer = _uiState.value.layerStack.lastOrNull() as? ScreenLayer.Article
                    if (topArticleLayer != null) {
                        updateArticleLayer(topArticleLayer.layerId) { it.copy(isRefreshing = true, error = null) }
                        fetchArticleDetail(
                            layerId = topArticleLayer.layerId,
                            article = topArticleLayer.state.summary,
                            forceNetwork = true,
                            isManualSync = false,
                            scrollToNewestOnComplete = true,
                            previousPushCount = topArticleLayer.state.detail?.pushes?.size ?: 0,
                            forceLiveBbs = true
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isSubmittingInteraction = false,
                            toastMessage = err.localizedMessage ?: "送出推文失敗"
                        )
                    }
                }
            )
        }
    }

    fun submitReply(detail: ArticleDetail, replyBody: String) {
        val creds = sessionCredentials ?: run {
            requestReplyArticle(detail)
            return
        }
        val aid = detail.aid
        if (aid == null) {
            _uiState.update { it.copy(toastMessage = "此文章無法解析 AID") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isSubmittingInteraction = true) }
            val res = bbsClient.submitReply(
                userId = creds.first,
                password = creds.second,
                board = detail.board,
                aid = aid,
                replyContent = replyBody
            )
            res.fold(
                onSuccess = {
                    _uiState.update {
                        it.copy(
                            isSubmittingInteraction = false,
                            showReplySheetFor = null,
                            toastMessage = "回文已送出至 ${detail.board} 板！"
                        )
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isSubmittingInteraction = false,
                            toastMessage = err.localizedMessage ?: "送出回文失敗"
                        )
                    }
                }
            )
        }
    }

    // ---- Compose New Post (發表文章) ----

    private inline fun updateComposePostLayer(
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

    fun requestOpenComposePost(boardName: String, boardLabel: String) {
        val clean = boardName.trim()
        if (clean.isEmpty()) return
        if (sessionCredentials != null) {
            pushComposePostLayer(clean, boardLabel)
        } else {
            pendingAuthAction = PendingAuthAction.OpenComposePost(clean, boardLabel)
            _uiState.update { it.copy(showLoginDialog = true, authError = null) }
        }
    }

    private fun pushComposePostLayer(boardName: String, boardLabel: String) {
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

    fun submitNewPost(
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

    private inline fun updateEditArticleLayer(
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

    fun deleteOwnArticle(article: ArticleSummary, popArticleLayerId: String? = null) {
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

    fun editOwnArticleTitle(article: ArticleSummary, newTitle: String) {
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

    fun openEditArticleLayer(article: ArticleSummary) {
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

    fun submitEditArticleBody(layerId: String, article: ArticleSummary, newBody: String) {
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

    // ---- Private Mail / Station Messages (站內信 / 私訊) ----

    private inline fun updateMailInboxLayer(
        layerId: String,
        crossinline transform: (MailInboxScreenState) -> MailInboxScreenState
    ) {
        _uiState.update { state ->
            state.copy(
                layerStack = state.layerStack.map { layer ->
                    if (layer is ScreenLayer.MailInbox && layer.layerId == layerId) {
                        layer.copy(state = transform(layer.state))
                    } else layer
                }
            )
        }
    }

    private inline fun updateMailDetailLayer(
        layerId: String,
        crossinline transform: (MailDetailScreenState) -> MailDetailScreenState
    ) {
        _uiState.update { state ->
            state.copy(
                layerStack = state.layerStack.map { layer ->
                    if (layer is ScreenLayer.MailDetail && layer.layerId == layerId) {
                        layer.copy(state = transform(layer.state))
                    } else layer
                }
            )
        }
    }

    private inline fun updateComposeMailLayer(
        layerId: String,
        crossinline transform: (ComposeMailScreenState) -> ComposeMailScreenState
    ) {
        _uiState.update { state ->
            state.copy(
                layerStack = state.layerStack.map { layer ->
                    if (layer is ScreenLayer.ComposeMail && layer.layerId == layerId) {
                        layer.copy(state = transform(layer.state))
                    } else layer
                }
            )
        }
    }

    fun requestOpenMailInbox() {
        if (sessionCredentials != null) {
            pushMailInboxLayer()
        } else {
            pendingAuthAction = PendingAuthAction.OpenMailInbox
            _uiState.update { it.copy(showLoginDialog = true, authError = null) }
        }
    }

    private fun pushMailInboxLayer() {
        val existingTop = _uiState.value.layerStack.lastOrNull() as? ScreenLayer.MailInbox
        if (existingTop != null) {
            refreshMailInbox(existingTop.layerId)
            return
        }
        val layerId = nextLayerId("mailinbox")
        _uiState.update {
            it.copy(
                layerStack = it.layerStack + ScreenLayer.MailInbox(
                    layerId = layerId,
                    state = MailInboxScreenState(isLoading = true)
                )
            )
        }
        loadMailInboxPage(layerId, beforeMailIndex = null, isRefresh = false)
    }

    fun refreshMailInbox(layerId: String) {
        val current = (_uiState.value.layerStack
            .firstOrNull { it.layerId == layerId } as? ScreenLayer.MailInbox)?.state ?: return
        if (current.isLoading || current.isRefreshing) return
        updateMailInboxLayer(layerId) { it.copy(isRefreshing = true, error = null) }
        loadMailInboxPage(layerId, beforeMailIndex = null, isRefresh = true)
    }

    fun retryMailInbox(layerId: String) {
        updateMailInboxLayer(layerId) { it.copy(isLoading = true, error = null) }
        loadMailInboxPage(layerId, beforeMailIndex = null, isRefresh = false)
    }

    fun loadMoreMails(layerId: String) {
        val current = (_uiState.value.layerStack
            .firstOrNull { it.layerId == layerId } as? ScreenLayer.MailInbox)?.state ?: return
        val oldest = current.oldestIndex ?: return
        if (!current.hasMoreOlder || current.isLoading || current.isRefreshing || current.isLoadingMore) return
        updateMailInboxLayer(layerId) { it.copy(isLoadingMore = true) }
        loadMailInboxPage(layerId, beforeMailIndex = oldest, isRefresh = false)
    }

    private fun loadMailInboxPage(
        layerId: String,
        beforeMailIndex: Int?,
        isRefresh: Boolean
    ) {
        val creds = sessionCredentials ?: run {
            updateMailInboxLayer(layerId) {
                it.copy(isLoading = false, isRefreshing = false, isLoadingMore = false, error = "請先登入 PTT 帳號")
            }
            return
        }
        viewModelScope.launch {
            val res = bbsClient.fetchMailInbox(
                userId = creds.first,
                password = creds.second,
                beforeMailIndex = beforeMailIndex,
                isCancelled = { !isLayerActive(layerId) }
            )
            res.fold(
                onSuccess = { page ->
                    var unreadCount = 0
                    updateMailInboxLayer(layerId) { prev ->
                        val merged = if (beforeMailIndex == null) {
                            page.mails
                        } else {
                            (prev.mails + page.mails).distinctBy { it.index }.sortedByDescending { it.index }
                        }
                        unreadCount = merged.count { it.isUnread }
                        val oldest = merged.minOfOrNull { it.index }
                        prev.copy(
                            mails = merged,
                            usedCount = page.usedCount ?: prev.usedCount,
                            maxCount = page.maxCount ?: prev.maxCount,
                            oldestIndex = oldest,
                            hasMoreOlder = page.hasMoreOlder && oldest != null && oldest > 1,
                            isLoading = false,
                            isRefreshing = false,
                            isLoadingMore = false,
                            error = null
                        )
                    }
                    _uiState.update { it.copy(unreadMailCount = unreadCount) }
                },
                onFailure = { err ->
                    updateMailInboxLayer(layerId) { prev ->
                        prev.copy(
                            isLoading = false,
                            isRefreshing = false,
                            isLoadingMore = false,
                            error = if (prev.mails.isEmpty()) (err.localizedMessage ?: "讀取站內信箱失敗") else null
                        )
                    }
                    if (isRefresh) {
                        _uiState.update { it.copy(toastMessage = err.localizedMessage ?: "重新整理信箱失敗") }
                    }
                }
            )
        }
    }

    fun openMailDetail(mail: PttMailSummary) {
        val layerId = nextLayerId("maildetail")
        _uiState.update { state ->
            var remainingUnread: Int? = null
            val markedStack = state.layerStack.map { layer ->
                if (layer is ScreenLayer.MailInbox) {
                    val updatedMails = layer.state.mails.map { m ->
                        if (m.index == mail.index && m.isUnread) {
                            m.copy(isUnread = false, statusFlag = if (m.isMarked) "m" else "")
                        } else m
                    }
                    remainingUnread = updatedMails.count { it.isUnread }
                    layer.copy(state = layer.state.copy(mails = updatedMails))
                } else layer
            }
            state.copy(
                unreadMailCount = remainingUnread ?: state.unreadMailCount,
                layerStack = markedStack + ScreenLayer.MailDetail(
                    layerId = layerId,
                    state = MailDetailScreenState(summary = mail, isLoading = true)
                )
            )
        }
        loadMailDetail(layerId, mail)
    }

    fun reloadMailDetail(layerId: String) {
        val current = (_uiState.value.layerStack
            .firstOrNull { it.layerId == layerId } as? ScreenLayer.MailDetail)?.state?.summary ?: return
        updateMailDetailLayer(layerId) { it.copy(isLoading = true, error = null) }
        loadMailDetail(layerId, current)
    }

    private fun loadMailDetail(layerId: String, mail: PttMailSummary) {
        val creds = sessionCredentials ?: run {
            updateMailDetailLayer(layerId) { it.copy(isLoading = false, error = "請先登入 PTT 帳號") }
            return
        }
        viewModelScope.launch {
            val res = bbsClient.fetchMailDetail(
                userId = creds.first,
                password = creds.second,
                mailSummary = mail,
                isCancelled = { !isLayerActive(layerId) }
            )
            res.fold(
                onSuccess = { detail ->
                    updateMailDetailLayer(layerId) {
                        it.copy(detail = detail, isLoading = false, error = null)
                    }
                },
                onFailure = { err ->
                    updateMailDetailLayer(layerId) {
                        it.copy(isLoading = false, error = err.localizedMessage ?: "讀取信件失敗")
                    }
                }
            )
        }
    }

    fun deleteMail(detailLayerId: String, mail: PttMailSummary) {
        val creds = sessionCredentials ?: return
        updateMailDetailLayer(detailLayerId) { it.copy(isDeleting = true) }
        viewModelScope.launch {
            val res = bbsClient.deleteMail(creds.first, creds.second, mail)
            res.fold(
                onSuccess = {
                    _uiState.update { state ->
                        val updatedStack = state.layerStack.filterNot { it.layerId == detailLayerId }
                        state.copy(
                            layerStack = updatedStack,
                            toastMessage = "已刪除信件 #${mail.index}"
                        )
                    }
                    scrollStore.retainActiveLayers(_uiState.value.layerStack.map { it.layerId }.toSet())
                    val inboxLayer = _uiState.value.layerStack.filterIsInstance<ScreenLayer.MailInbox>().lastOrNull()
                    if (inboxLayer != null) {
                        refreshMailInbox(inboxLayer.layerId)
                    }
                },
                onFailure = { err ->
                    updateMailDetailLayer(detailLayerId) { it.copy(isDeleting = false) }
                    _uiState.update { it.copy(toastMessage = err.localizedMessage ?: "刪除信件失敗") }
                }
            )
        }
    }

    fun requestOpenComposeMail(
        recipientId: String = "",
        initialTitle: String = "",
        initialBody: String = ""
    ) {
        val cleanRecipient = PttUrlAndImageHelper.extractAuthorId(recipientId)
            .takeUnless { it == "未知作者" || it == "-" }.orEmpty()
        if (sessionCredentials != null) {
            pushComposeMailLayer(cleanRecipient, initialTitle, initialBody)
        } else {
            pendingAuthAction = PendingAuthAction.OpenComposeMail(cleanRecipient, initialTitle, initialBody)
            _uiState.update { it.copy(showLoginDialog = true, authError = null) }
        }
    }

    private fun pushComposeMailLayer(
        recipientId: String,
        initialTitle: String,
        initialBody: String
    ) {
        val layerId = nextLayerId("composemail")
        _uiState.update {
            it.copy(
                layerStack = it.layerStack + ScreenLayer.ComposeMail(
                    layerId = layerId,
                    state = ComposeMailScreenState(
                        initialRecipient = recipientId,
                        initialTitle = initialTitle,
                        initialBody = initialBody
                    )
                )
            )
        }
    }

    fun submitSendMail(
        layerId: String,
        recipientId: String,
        title: String,
        body: String,
        saveCopy: Boolean
    ) {
        val creds = sessionCredentials ?: run {
            requestOpenComposeMail(recipientId, title, body)
            return
        }
        updateComposeMailLayer(layerId) { it.copy(isSubmitting = true) }
        viewModelScope.launch {
            val res = bbsClient.sendMail(
                userId = creds.first,
                password = creds.second,
                recipientId = recipientId,
                title = title,
                body = body,
                saveCopy = saveCopy
            )
            res.fold(
                onSuccess = {
                    _uiState.update { state ->
                        val updatedStack = state.layerStack.filterNot { it.layerId == layerId }
                        state.copy(
                            layerStack = updatedStack,
                            toastMessage = "站內信已寄出給 ${recipientId.trim()}！"
                        )
                    }
                    scrollStore.retainActiveLayers(_uiState.value.layerStack.map { it.layerId }.toSet())
                    if (saveCopy) {
                        val inboxLayer = _uiState.value.layerStack
                            .filterIsInstance<ScreenLayer.MailInbox>()
                            .lastOrNull()
                        if (inboxLayer != null) {
                            refreshMailInbox(inboxLayer.layerId)
                        }
                    }
                },
                onFailure = { err ->
                    updateComposeMailLayer(layerId) { it.copy(isSubmitting = false) }
                    _uiState.update { it.copy(toastMessage = err.localizedMessage ?: "寄送站內信失敗") }
                }
            )
        }
    }

    // ---- Profile Backup & Restore (account IDs only; passwords never exported) ----

    fun buildProfileBackupJson(): String {
        return ProfileBackupManager.serialize(localStore.buildProfileBackup())
    }

    fun prepareImportProfileBackup(rawJson: String) {
        ProfileBackupManager.parse(rawJson).fold(
            onSuccess = { backup ->
                _uiState.update { it.copy(pendingImportBackup = backup) }
            },
            onFailure = { err ->
                _uiState.update {
                    it.copy(toastMessage = err.localizedMessage ?: "匯入失敗：設定檔格式錯誤")
                }
            }
        )
    }

    fun cancelImportProfileBackup() {
        _uiState.update { it.copy(pendingImportBackup = null) }
    }

    fun confirmImportProfileBackup() {
        val backup = _uiState.value.pendingImportBackup ?: return
        val prevBoards = _uiState.value.customHotBoards
        localStore.applyProfileBackup(backup)

        val restoredBoards = localStore.getCustomHotBoards()
        val restoredFontSp = localStore.getArticleFontSizeSp()
        val restoredUiFontScale = localStore.getUiFontScalePreset()
        val restoredShowImages = localStore.getShowCoverImages()
        val restoredShowSnippets = localStore.getShowCoverSnippets()
        val restoredConnMode = localStore.getConnectionMode()
        val restoredRankMode = localStore.getHotRankingMode()
        val restoredCloudProxy = localStore.getCloudImageProxyEnabled()
        val restoredBookmarks = localStore.getBookmarks()
        val restoredTracked = localStore.getTrackedArticles()
        val restoredAccountIds = localStore.getRememberedAccountIds()

        _uiState.update { state ->
            state.copy(
                pendingImportBackup = null,
                customHotBoards = restoredBoards,
                articleFontSizeSp = restoredFontSp,
                uiFontScalePreset = restoredUiFontScale,
                showCoverImages = restoredShowImages,
                showCoverSnippets = restoredShowSnippets,
                connectionMode = restoredConnMode,
                hotRankingMode = restoredRankMode,
                cloudImageProxyEnabled = restoredCloudProxy,
                bookmarkedArticles = restoredBookmarks,
                trackedArticles = restoredTracked,
                savedAccountUsernames = restoredAccountIds,
                toastMessage = "已匯入設定檔（${restoredBoards.size} 個自選板、介面 ${restoredUiFontScale.label}、內文 ${restoredFontSp}sp）"
            )
        }
        if (restoredBoards != prevBoards) {
            refreshCustomHotCombined(forceNetwork = false, silent = false)
        }
    }

    // ---- In-App Update (manual check against GitHub Releases v* tags) ----

    fun checkForAppUpdate() {
        if (_uiState.value.isCheckingUpdate || _uiState.value.isDownloadingUpdate) return
        _uiState.update { it.copy(isCheckingUpdate = true) }
        viewModelScope.launch {
            val res = AppUpdateManager.fetchLatestUpdate(
                httpClient = app.sharedHttpClient,
                currentVersion = BuildConfig.VERSION_NAME
            )
            res.fold(
                onSuccess = { release ->
                    if (release != null) {
                        _uiState.update {
                            it.copy(
                                isCheckingUpdate = false,
                                availableUpdate = release,
                                isDownloadingUpdate = false,
                                updateDownloadProgress = 0
                            )
                        }
                    } else {
                        _uiState.update {
                            it.copy(
                                isCheckingUpdate = false,
                                toastMessage = "目前已是最新版本（v${BuildConfig.VERSION_NAME}）"
                            )
                        }
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isCheckingUpdate = false,
                            toastMessage = err.localizedMessage ?: "檢查更新失敗，請稍後再試"
                        )
                    }
                }
            )
        }
    }

    fun dismissUpdateDialog() {
        if (_uiState.value.isDownloadingUpdate) return
        _uiState.update {
            it.copy(
                availableUpdate = null,
                isDownloadingUpdate = false,
                updateDownloadProgress = 0
            )
        }
    }

    fun startDownloadAndInstallUpdate() {
        val release = _uiState.value.availableUpdate ?: return
        if (_uiState.value.isDownloadingUpdate) return
        _uiState.update { it.copy(isDownloadingUpdate = true, updateDownloadProgress = 0) }
        viewModelScope.launch {
            val res = AppUpdateManager.downloadApk(
                context = app,
                httpClient = app.sharedHttpClient,
                release = release,
                onProgress = { pct ->
                    _uiState.update { it.copy(updateDownloadProgress = pct) }
                }
            )
            res.fold(
                onSuccess = { apkFile ->
                    _uiState.update {
                        it.copy(
                            isDownloadingUpdate = false,
                            availableUpdate = null,
                            updateDownloadProgress = 0
                        )
                    }
                    runCatching {
                        val started = AppUpdateManager.installApk(app, apkFile)
                        if (!started) {
                            _uiState.update {
                                it.copy(toastMessage = "請允許安裝不明應用程式後，再點一次「檢查更新」")
                            }
                        }
                    }.onFailure { err ->
                        _uiState.update {
                            it.copy(toastMessage = "啟動安裝失敗：${err.localizedMessage ?: "未知錯誤"}")
                        }
                    }
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isDownloadingUpdate = false,
                            updateDownloadProgress = 0,
                            toastMessage = err.localizedMessage ?: "下載更新檔失敗"
                        )
                    }
                }
            )
        }
    }

    // ---- Live Auto-Follow & Unseen Push Badge ----

    fun toggleLiveAutoFollow(layerId: String) {
        updateArticleLayer(layerId) { prev ->
            prev.copy(isLiveAutoFollow = !prev.isLiveAutoFollow)
        }
    }

    fun clearUnseenNewPushes(layerId: String) {
        updateArticleLayer(layerId) { prev ->
            if (prev.unseenNewPushCount == 0) prev else prev.copy(unseenNewPushCount = 0)
        }
    }

    fun silentLiveFollowSync(layerId: String) {
        val layer = _uiState.value.layerStack
            .firstOrNull { it.layerId == layerId } as? ScreenLayer.Article ?: return
        val state = layer.state
        if (!state.isLiveAutoFollow || state.isSyncingLiveBbs || state.isRefreshing || state.isLoading) return
        val detail = state.detail ?: return
        val creds = sessionCredentials ?: return
        val aid = detail.aid ?: PttUrlAndImageHelper.filenameToAid(detail.id) ?: return
        val anchors = PttDualChannelMerger.extractTailAnchorSigs(detail.pushes)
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
                            val delta = if (prev.detail != null) {
                                (nextDetail.pushes.count { !it.isGapMarker } -
                                    prev.detail.pushes.count { !it.isGapMarker }).coerceAtLeast(0)
                            } else 0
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

    fun showToast(message: String) {
        _uiState.update { it.copy(toastMessage = message) }
    }

    fun consumeToast() {
        _uiState.update { it.copy(toastMessage = null) }
    }
}
