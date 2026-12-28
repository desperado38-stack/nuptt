package com.nuptt.app.ui

import com.nuptt.app.model.ArticleDetail
import com.nuptt.app.model.ArticleSummary
import com.nuptt.app.model.BoardItem
import com.nuptt.app.model.HotRankingMode
import com.nuptt.app.model.PttConnectionMode
import com.nuptt.app.model.PttMailDetail
import com.nuptt.app.model.PttMailSummary
import com.nuptt.app.model.PttWaterballItem
import com.nuptt.app.model.SearchRecord

enum class MainTab {
    FAVORITES,
    COVER_STORIES,
    HOT_BOARDS,
    HISTORY,
    MORE
}

sealed interface PendingAuthAction {
    object LoginOnly : PendingAuthAction
    data class SwitchConnectionMode(val mode: PttConnectionMode) : PendingAuthAction
    object SyncFavorites : PendingAuthAction
    data class AddBoardToPttFavorites(val boardName: String) : PendingAuthAction
    data class OpenPushDialog(val article: ArticleDetail, val summary: ArticleSummary) : PendingAuthAction
    data class OpenReplyDialog(val article: ArticleDetail) : PendingAuthAction
    data class OpenComposePost(val boardName: String, val boardLabel: String) : PendingAuthAction
    object OpenMailInbox : PendingAuthAction
    object OpenWaterball : PendingAuthAction
    data class OpenComposeMail(
        val recipientId: String = "",
        val initialTitle: String = "",
        val initialBody: String = ""
    ) : PendingAuthAction
}

data class BoardScreenState(
    val boardName: String,
    val boardLabel: String,
    val subtitle: String = "",
    val appliedFilters: List<SearchRecord> = emptyList(),
    val articles: List<ArticleSummary> = emptyList(),
    val prevPageUrl: String? = null,
    val recentBoardSearches: List<SearchRecord> = emptyList(),
    val recentGlobalSearches: List<SearchRecord> = emptyList(),
    val showSearchDialog: Boolean = false,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isSyncingLiveBbs: Boolean = false,
    val isLoadingMore: Boolean = false,
    val error: String? = null
) {
    val combinedPttQuery: String
        get() = appliedFilters.joinToString(" ") { it.pttQuery }.trim()
}

data class ArticleScreenState(
    val summary: ArticleSummary,
    val detail: ArticleDetail? = null,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isSyncingLiveBbs: Boolean = false,
    val syncedWithLiveBbs: Boolean = false,
    val liveAddedPushCount: Int = 0,
    val scrollToLatestPushToken: Int = 0,
    val error: String? = null
)

data class ComposePostScreenState(
    val boardName: String,
    val boardLabel: String,
    val categoryError: String? = null,
    val isSubmitting: Boolean = false
)

data class EditArticleScreenState(
    val article: ArticleSummary,
    val initialBody: String = "",
    val isLoadingBody: Boolean = true,
    val isSubmitting: Boolean = false,
    val error: String? = null
)

data class MailInboxScreenState(
    val mails: List<PttMailSummary> = emptyList(),
    val usedCount: Int? = null,
    val maxCount: Int? = null,
    val oldestIndex: Int? = null,
    val hasMoreOlder: Boolean = false,
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isLoadingMore: Boolean = false,
    val error: String? = null
)

data class MailDetailScreenState(
    val summary: PttMailSummary,
    val detail: PttMailDetail? = null,
    val isLoading: Boolean = true,
    val isDeleting: Boolean = false,
    val error: String? = null
)

data class ComposeMailScreenState(
    val initialRecipient: String = "",
    val initialTitle: String = "",
    val initialBody: String = "",
    val isSubmitting: Boolean = false
)

data class WaterballScreenState(
    val items: List<PttWaterballItem> = emptyList(),
    val lastBatchFingerprint: String = "",
    val isLoading: Boolean = true,
    val isRefreshing: Boolean = false,
    val isSending: Boolean = false,
    val isProcessingPostAction: Boolean = false,
    val error: String? = null
)

/**
 * Multi-layer navigation stack:
 * Home -> Board -> Search Layer 1 -> Search Layer 2 -> Article -> Thread/Author Search -> Forwarded Board -> ...
 */
sealed interface ScreenLayer {
    val layerId: String

    data class NuHot(override val layerId: String) : ScreenLayer
    data class CustomHot(
        override val layerId: String,
        val currentPageIndex: Int = 0
    ) : ScreenLayer
    data class CoverOptions(override val layerId: String) : ScreenLayer
    data class EditCustomBoards(override val layerId: String) : ScreenLayer
    data class Board(
        override val layerId: String,
        val state: BoardScreenState
    ) : ScreenLayer
    data class Article(
        override val layerId: String,
        val state: ArticleScreenState
    ) : ScreenLayer
    data class ComposePost(
        override val layerId: String,
        val state: ComposePostScreenState
    ) : ScreenLayer
    data class EditArticle(
        override val layerId: String,
        val state: EditArticleScreenState
    ) : ScreenLayer
    data class MailInbox(
        override val layerId: String,
        val state: MailInboxScreenState
    ) : ScreenLayer
    data class MailDetail(
        override val layerId: String,
        val state: MailDetailScreenState
    ) : ScreenLayer
    data class ComposeMail(
        override val layerId: String,
        val state: ComposeMailScreenState
    ) : ScreenLayer
    data class Waterball(
        override val layerId: String,
        val state: WaterballScreenState
    ) : ScreenLayer
}

data class NuPttUiState(
    val selectedTab: MainTab = MainTab.COVER_STORIES,
    val boardSearchQuery: String = "",

    // Layered Navigation Stack + Programmatic Pop Animation Token
    val layerStack: List<ScreenLayer> = emptyList(),
    val popAnimationToken: Int = 0,

    // Startup-organized hot data (with instant 0s local cache restore)
    val isStartupLoading: Boolean = true,
    val isBackgroundRefreshingStartup: Boolean = false,
    val isRefreshingNuHot: Boolean = false,
    val isRefreshingCustomHot: Boolean = false,
    val refreshingCustomBoardTabs: Set<String> = emptySet(),
    val startupError: String? = null,
    val hotBoards: List<BoardItem> = emptyList(),
    val jHotArticles: List<ArticleSummary> = emptyList(),
    val customHotArticles: List<ArticleSummary> = emptyList(),
    val customBoardHotMap: Map<String, List<ArticleSummary>> = emptyMap(),
    val loadingCustomBoardTabs: Set<String> = emptySet(),
    val startupFetchedAtMillis: Long = 0L,

    // Reading, Ranking & Cover Story settings
    val articleFontSizeSp: Int = 17,
    val customHotBoards: List<String> = emptyList(),
    val showCoverImages: Boolean = true,
    val showCoverSnippets: Boolean = true,
    val hotRankingMode: HotRankingMode = HotRankingMode.AGGRESSIVE,
    val cloudImageProxyEnabled: Boolean = false,

    // PTT internal synced Favorites (我的最愛)
    val pttFavorites: List<BoardItem> = emptyList(),
    val hasSyncedPttFavorites: Boolean = false,
    val isSyncingFavorites: Boolean = false,
    val showAddPttFavoriteDialog: Boolean = false,

    // Local reading lists
    val historyArticles: List<ArticleSummary> = emptyList(),
    val readArticleUrls: Set<String> = emptySet(),
    val bookmarkedArticles: List<ArticleSummary> = emptyList(),
    val trackedArticles: List<ArticleSummary> = emptyList(),
    val showingBookmarksSheet: Boolean = false,
    val showingTrackedSheet: Boolean = false,

    // Fullscreen image viewer & Gallery saver
    val fullscreenImageUrl: String? = null,
    val fullscreenPreviewThumbnailUrl: String? = null,
    val isSavingImage: Boolean = false,

    // On-demand Login, 3-Way Connection Mode (Web / Hybrid / Pure PTT) & Push/Reply
    val loggedInUser: String? = null,
    val savedAccountUsernames: List<String> = emptyList(),
    val unreadMailCount: Int = 0,
    val connectionMode: PttConnectionMode = PttConnectionMode.DUAL_CHANNEL,
    val showLoginDialog: Boolean = false,
    val isAuthenticating: Boolean = false,
    val authError: String? = null,

    val showPushSheetFor: Pair<ArticleDetail, ArticleSummary>? = null,
    val showReplySheetFor: ArticleDetail? = null,
    val isSubmittingInteraction: Boolean = false,
    val toastMessage: String? = null
)
