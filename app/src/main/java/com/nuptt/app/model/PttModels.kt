package com.nuptt.app.model

data class BoardItem(
    val name: String,
    val chineseTag: String,
    val category: String,
    val title: String,
    val popularityText: String,
    val popularityCount: Int,
    val url: String
)

data class ArticleSummary(
    val id: String,
    val aid: String?,
    val board: String,
    val boardLabel: String,
    val category: String,
    val cleanTitle: String,
    val title: String,
    val author: String,
    val dateText: String,
    val mark: String = "",
    val isPinned: Boolean = false,
    val timestampSeconds: Long,
    val pushText: String,
    val pushScore: Int,
    val url: String,
    val coverImageUrl: String? = null,
    val previewSnippet: String = "",
    val coverFetched: Boolean = false
)

data class BoardPage(
    val board: String,
    val articles: List<ArticleSummary>,
    val prevPageUrl: String?,
    val newestPageUrl: String
)

data class AnsiSpan(
    val text: String,
    val fgCode: Int? = null,
    val isBright: Boolean = false
)

sealed interface ArticleBlock {
    data class TextLine(
        val text: String,
        val spans: List<AnsiSpan> = emptyList(),
        val isQuote: Boolean = false
    ) : ArticleBlock

    data class InlineImage(
        val originalUrl: String,
        val thumbnailUrl: String
    ) : ArticleBlock

    data class YoutubePreview(
        val videoId: String,
        val watchUrl: String,
        val thumbnailUrl: String
    ) : ArticleBlock

    data class ExternalLink(
        val url: String
    ) : ArticleBlock
}

data class PushComment(
    val floor: Int,
    val tag: String,
    val userId: String,
    val content: String,
    val dateTimeText: String,
    val ipText: String = "",
    val imageUrls: List<String> = emptyList(),
    val isGapMarker: Boolean = false
)

data class ArticleDetail(
    val id: String,
    val aid: String?,
    val board: String,
    val boardLabel: String,
    val title: String,
    val author: String,
    val authorId: String,
    val postTime: String,
    val url: String,
    val blocks: List<ArticleBlock>,
    val originLines: List<String>,
    val pushes: List<PushComment>
)

data class CachedStartupFeed(
    val hotBoards: List<BoardItem>,
    val nuHotArticles: List<ArticleSummary>,
    val customHotArticles: List<ArticleSummary>,
    val savedAtMillis: Long
)

enum class PushType(val code: String, val label: String) {
    PUSH("1", "[推]"),
    BOO("2", "[噓]"),
    ARROW("3", "[→]")
}

data class PushSubmitResult(
    val sentSegments: Int,
    val totalSegments: Int,
    val partialWarning: String? = null
)

enum class PushFilterMode(val label: String) {
    ALL("全部"),
    AUTHOR_ONLY("原PO"),
    PUSH_ONLY("只看推"),
    BOO_ONLY("只看噓"),
    WITH_IMAGE("含圖")
}

enum class BoardSearchMode(val label: String, val prefix: String) {
    TITLE("標題", ""),
    AUTHOR("作者", "author:"),
    PUSH_COUNT("推文數", "recommend:"),
    THREAD("同標題", "thread:")
}

data class SearchRecord(
    val mode: BoardSearchMode,
    val keyword: String
) {
    val displayChip: String get() = "${mode.label}:$keyword"
    val pttQuery: String get() = "${mode.prefix}$keyword"
}

/**
 * Three selectable hot-article ranking algorithms configurable under More settings:
 * - [AGGRESSIVE]: v2.1.0 velocity + surge + Re: thread cluster boost (best for breaking news / elections)
 * - [STANDARD]: exact v2.0.0 balanced push/age decay algorithm (no surge/cluster boost)
 * - [SLOW]: settled 24-hour high-push digest algorithm (high push floor, gentle decay inside 24h)
 */
enum class HotRankingMode(
    val label: String,
    val subtitle: String,
    val cacheFreshMs: Long
) {
    AGGRESSIVE(
        label = "激進",
        subtitle = "追突發與飆升討論（推文增速＋同串加成），45 秒刷新",
        cacheFreshMs = 45_000L
    ),
    STANDARD(
        label = "標準",
        subtitle = "原版 v2.0 均衡演算法（推文數與時間平衡），3 分鐘刷新",
        cacheFreshMs = 180_000L
    ),
    SLOW(
        label = "緩慢",
        subtitle = "精選 24 小時內高推數沉澱爆文，8 分鐘刷新",
        cacheFreshMs = 480_000L
    ),
    UNIFIED(
        label = "綜合",
        subtitle = "單一演算法交錯呈現短／中／長時間熱門，並計入 X1～XX 爭議熱度，90 秒刷新",
        cacheFreshMs = 90_000L
    )
}

/**
 * UI font scale presets applied on top of Android system fontScale (clamped safely to 0.8x..1.5x).
 * Independent from `articleFontSizeSp` so article body & push comments are never double-scaled.
 */
enum class UiFontScalePreset(
    val label: String,
    val multiplier: Float
) {
    SMALL("小", 0.9f),
    NORMAL("標準", 1.0f),
    LARGE("大", 1.15f),
    EXTRA_LARGE("特大", 1.3f);

    companion object {
        const val MIN_EFFECTIVE_SCALE = 0.8f
        const val MAX_EFFECTIVE_SCALE = 1.5f

        fun fromNameOrDefault(raw: String?): UiFontScalePreset {
            if (raw.isNullOrBlank()) return NORMAL
            return entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) } ?: NORMAL
        }

        fun resolveEffectiveFontScale(systemFontScale: Float, preset: UiFontScalePreset): Float {
            return (systemFontScale * preset.multiplier).coerceIn(MIN_EFFECTIVE_SCALE, MAX_EFFECTIVE_SCALE)
        }
    }
}

/**
 * Three selectable PTT connection / data source modes configurable under More settings:
 * - [WEB_ONLY]: pure Web (`www.ptt.cc`) browsing; keeps BBS WebSocket closed until push/reply/sync
 * - [DUAL_CHANNEL]: Web + live PTT BBS simultaneous hybrid (instant Web layout + zero-lag BBS pushes/posts)
 * - [PTT_ONLY]: board article lists and article reader connect directly to PTT BBS without hitting Web HTML
 */
enum class PttConnectionMode(
    val label: String,
    val subtitle: String,
    val requiresLogin: Boolean
) {
    WEB_ONLY(
        label = "Web",
        subtitle = "純網頁版讀取，不維持 PTT 主機連線、最省電快速（推文與同步最愛才按需連線）",
        requiresLogin = false
    ),
    DUAL_CHANNEL(
        label = "混合",
        subtitle = "網頁版秒開圖文 ＋ PTT 主機雙通道即時互補新文章與零延遲推文（需登入）",
        requiresLogin = true
    ),
    PTT_ONLY(
        label = "純 PTT",
        subtitle = "看板與文章完全直連 PTT 主機讀取，不經網頁版（需登入；熱門精選與搜尋仍用網頁）",
        requiresLogin = true
    )
}

/**
 * A preset post category parsed from a PTT board's `Ctrl+P` (`選擇文章類別`) screen.
 */
data class BoardPostCategory(
    val index: Int, // 1-based PTT category number (e.g., 1..8)
    val label: String // e.g., "問卦", "新聞", "販售"
)

/**
 * Summary item representing a single mail row in PTT's `【郵件選單】` (私人信件區).
 */
data class PttMailSummary(
    val index: Int,
    val statusFlag: String, // "+", "r", "m", "M", "R", ""
    val isUnread: Boolean,
    val isReplied: Boolean,
    val isMarked: Boolean,
    val dateText: String,
    val senderId: String,
    val title: String
)

/**
 * Paginated response from PTT's Mail Inbox.
 */
data class PttMailInboxPage(
    val mails: List<PttMailSummary>,
    val usedCount: Int? = null,
    val maxCount: Int? = null,
    val oldestIndex: Int? = null,
    val hasMoreOlder: Boolean = false
)

/**
 * Full content of a single PTT private mail parsed from `pmore`.
 */
data class PttMailDetail(
    val index: Int,
    val sender: String,
    val senderId: String,
    val title: String,
    val sentTime: String,
    val blocks: List<ArticleBlock>,
    val originLines: List<String>,
    val rawBodyText: String
)
