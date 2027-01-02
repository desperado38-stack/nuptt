package com.nuptt.app.data

import android.content.Context
import com.nuptt.app.model.ArticleSummary
import com.nuptt.app.model.BoardItem
import com.nuptt.app.model.BoardSearchMode
import com.nuptt.app.model.CachedStartupFeed
import com.nuptt.app.model.HotRankingMode
import com.nuptt.app.model.PttConnectionMode
import com.nuptt.app.model.SearchRecord
import com.nuptt.app.model.UiFontScalePreset
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

class LocalStore(context: Context) {

    private val prefs = context.getSharedPreferences("nuptt_prefs_v2", Context.MODE_PRIVATE)

    companion object {
        private const val KEY_PTT_FAVORITES = "ptt_synced_favorites"
        private const val KEY_HAS_SYNCED_FAVS = "has_synced_ptt_favorites"
        private const val KEY_CUSTOM_HOT_BOARDS = "custom_hot_boards"
        private const val KEY_SHOW_COVER_IMAGES = "cover_show_images"
        private const val KEY_SHOW_COVER_SNIPPETS = "cover_show_snippets"
        private const val KEY_ARTICLE_FONT_SP = "article_font_size_sp"
        private const val KEY_UI_FONT_SCALE_PRESET = "ui_font_scale_preset"

        private const val KEY_CACHED_HOT_BOARDS = "cached_startup_hot_boards"
        private const val KEY_CACHED_NU_HOT = "cached_startup_nu_hot"
        private const val KEY_CACHED_CUSTOM_HOT = "cached_startup_custom_hot"
        private const val KEY_CACHED_AT_MS = "cached_startup_at_ms"

        private const val KEY_HISTORY = "reading_history"
        private const val KEY_BOOKMARKS = "bookmarks"
        private const val KEY_TRACKED_PUSHES = "tracked_push_articles"
        private const val KEY_GLOBAL_SEARCHES = "recent_global_searches"
        private const val KEY_BOARD_SEARCH_PREFIX = "recent_board_searches_"

        private const val KEY_SAVED_USER = "saved_ptt_user"
        private const val KEY_SAVED_PASS = "saved_ptt_pass"
        private const val ENC_PREFIX = "enc_v1:"
        private const val KEY_DUAL_CHANNEL_ENABLED = "dual_channel_hybrid_enabled"
        private const val KEY_CONNECTION_MODE = "ptt_connection_mode"
        private const val KEY_HOT_RANKING_MODE = "hot_ranking_mode"
        private const val KEY_CLOUD_IMAGE_PROXY_ENABLED = "cloud_image_proxy_enabled"
        private const val KEY_REMEMBERED_ACCOUNT_IDS = "remembered_account_ids"
        private const val KEY_REMEMBERED_ACTIVE_ACCOUNT = "remembered_active_account"

        val DEFAULT_CUSTOM_HOT_BOARDS = listOf(
            "gossiping",
            "stock",
            "c_chat",
            "baseball",
            "nba"
        )
    }

    // ---- Instant Startup Feed Cache (0s Cold-Start Display) ----

    fun getCachedStartupFeed(): CachedStartupFeed? {
        val nuHot = readArticleList(KEY_CACHED_NU_HOT)
        if (nuHot.isEmpty()) return null
        val boards = readBoardList(KEY_CACHED_HOT_BOARDS)
        val customHot = readArticleList(KEY_CACHED_CUSTOM_HOT)
        val savedAt = prefs.getLong(KEY_CACHED_AT_MS, 0L)
        return CachedStartupFeed(
            hotBoards = boards,
            nuHotArticles = nuHot,
            customHotArticles = customHot,
            savedAtMillis = savedAt
        )
    }

    fun saveCachedStartupFeed(
        hotBoards: List<BoardItem>,
        nuHotArticles: List<ArticleSummary>,
        customHotArticles: List<ArticleSummary>
    ) {
        if (nuHotArticles.isEmpty()) return
        val editor = prefs.edit()
        if (hotBoards.isNotEmpty()) {
            editor.putString(KEY_CACHED_HOT_BOARDS, serializeBoardList(hotBoards))
        }
        editor.putString(KEY_CACHED_NU_HOT, serializeArticleList(nuHotArticles.take(50)))
        if (customHotArticles.isNotEmpty()) {
            editor.putString(KEY_CACHED_CUSTOM_HOT, serializeArticleList(customHotArticles.take(60)))
        }
        editor.putLong(KEY_CACHED_AT_MS, System.currentTimeMillis())
        editor.apply()
    }

    // ---- Font Size Preference ----

    fun getArticleFontSizeSp(): Int = prefs.getInt(KEY_ARTICLE_FONT_SP, 17).coerceIn(15, 22)

    fun setArticleFontSizeSp(sizeSp: Int) {
        prefs.edit().putInt(KEY_ARTICLE_FONT_SP, sizeSp.coerceIn(15, 22)).apply()
    }

    fun getUiFontScalePreset(): UiFontScalePreset =
        UiFontScalePreset.fromNameOrDefault(prefs.getString(KEY_UI_FONT_SCALE_PRESET, null))

    fun setUiFontScalePreset(preset: UiFontScalePreset) {
        prefs.edit().putString(KEY_UI_FONT_SCALE_PRESET, preset.name).apply()
    }

    // ---- PTT Internal Synced Favorites ----

    fun hasSyncedPttFavorites(): Boolean = prefs.getBoolean(KEY_HAS_SYNCED_FAVS, false)

    fun getPttFavorites(): List<BoardItem> = readBoardList(KEY_PTT_FAVORITES)

    fun savePttFavorites(boards: List<BoardItem>) {
        val deduped = boards.distinctBy { it.name.lowercase(Locale.ROOT) }
        prefs.edit()
            .putString(KEY_PTT_FAVORITES, serializeBoardList(deduped))
            .putBoolean(KEY_HAS_SYNCED_FAVS, true)
            .apply()
    }

    // ---- User-Configured Custom Hot Boards ----

    fun getCustomHotBoards(): List<String> {
        val raw = prefs.getString(KEY_CUSTOM_HOT_BOARDS, null) ?: return DEFAULT_CUSTOM_HOT_BOARDS
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotEmpty()) add(v)
                }
            }.ifEmpty { DEFAULT_CUSTOM_HOT_BOARDS }
        }.getOrDefault(DEFAULT_CUSTOM_HOT_BOARDS)
    }

    fun saveCustomHotBoards(lines: List<String>): List<String> {
        val cleaned = lines
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.all { ch -> ch.isLetterOrDigit() || ch == '_' || ch == '-' || ch == '.' } }
            .distinctBy { it.lowercase(Locale.ROOT) }
            .ifEmpty { DEFAULT_CUSTOM_HOT_BOARDS }

        val arr = JSONArray()
        cleaned.forEach { arr.put(it) }
        prefs.edit().putString(KEY_CUSTOM_HOT_BOARDS, arr.toString()).apply()
        return cleaned
    }

    fun getShowCoverImages(): Boolean = prefs.getBoolean(KEY_SHOW_COVER_IMAGES, true)

    fun setShowCoverImages(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_COVER_IMAGES, enabled).apply()
    }

    fun getShowCoverSnippets(): Boolean = prefs.getBoolean(KEY_SHOW_COVER_SNIPPETS, true)

    fun setShowCoverSnippets(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_SHOW_COVER_SNIPPETS, enabled).apply()
    }

    fun resetCoverPersonalization(): List<String> {
        prefs.edit()
            .remove(KEY_CUSTOM_HOT_BOARDS)
            .putBoolean(KEY_SHOW_COVER_IMAGES, true)
            .putBoolean(KEY_SHOW_COVER_SNIPPETS, true)
            .apply()
        return DEFAULT_CUSTOM_HOT_BOARDS
    }

    // ---- Recent Board & Global Searches ----

    fun getRecentBoardSearches(board: String): List<SearchRecord> {
        return readSearchList(KEY_BOARD_SEARCH_PREFIX + board.lowercase(Locale.ROOT))
    }

    fun getRecentGlobalSearches(): List<SearchRecord> {
        return readSearchList(KEY_GLOBAL_SEARCHES)
    }

    fun addSearchRecord(board: String, record: SearchRecord) {
        val cleanKey = record.keyword.trim()
        if (cleanKey.isEmpty()) return
        val normalized = record.copy(keyword = cleanKey)

        val boardPrefKey = KEY_BOARD_SEARCH_PREFIX + board.lowercase(Locale.ROOT)
        val boardList = getRecentBoardSearches(board)
            .filterNot { it.mode == normalized.mode && it.keyword.equals(normalized.keyword, true) }
            .toMutableList()
        boardList.add(0, normalized)
        writeSearchList(boardPrefKey, boardList.take(10))

        val globalList = getRecentGlobalSearches()
            .filterNot { it.mode == normalized.mode && it.keyword.equals(normalized.keyword, true) }
            .toMutableList()
        globalList.add(0, normalized)
        writeSearchList(KEY_GLOBAL_SEARCHES, globalList.take(12))
    }

    private fun readSearchList(key: String): List<SearchRecord> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val modeName = o.optString("mode")
                    val kw = o.optString("kw").trim()
                    if (kw.isEmpty()) continue
                    val mode = runCatching { BoardSearchMode.valueOf(modeName) }
                        .getOrDefault(BoardSearchMode.TITLE)
                    add(SearchRecord(mode, kw))
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun writeSearchList(key: String, list: List<SearchRecord>) {
        val arr = JSONArray()
        list.forEach { item ->
            arr.put(JSONObject().apply {
                put("mode", item.mode.name)
                put("kw", item.keyword)
            })
        }
        prefs.edit().putString(key, arr.toString()).apply()
    }

    // ---- History, Bookmarks, Tracked Pushes ----

    fun getHistory(): List<ArticleSummary> = readArticleList(KEY_HISTORY)

    fun addHistory(article: ArticleSummary): List<ArticleSummary> {
        val list = getHistory().filterNot { it.url == article.url }.toMutableList()
        list.add(0, article)
        val trimmed = list.take(100)
        writeArticleList(KEY_HISTORY, trimmed)
        return trimmed
    }

    fun clearHistory() {
        prefs.edit().remove(KEY_HISTORY).apply()
    }

    fun getBookmarks(): List<ArticleSummary> = readArticleList(KEY_BOOKMARKS)

    fun toggleBookmark(article: ArticleSummary): List<ArticleSummary> {
        val list = getBookmarks().toMutableList()
        val idx = list.indexOfFirst { it.url == article.url }
        if (idx >= 0) list.removeAt(idx) else list.add(0, article)
        writeArticleList(KEY_BOOKMARKS, list)
        return list
    }

    fun getTrackedArticles(): List<ArticleSummary> = readArticleList(KEY_TRACKED_PUSHES)

    fun addTrackedArticle(article: ArticleSummary): List<ArticleSummary> {
        val list = getTrackedArticles().filterNot { it.url == article.url }.toMutableList()
        list.add(0, article)
        val trimmed = list.take(50)
        writeArticleList(KEY_TRACKED_PUSHES, trimmed)
        return trimmed
    }

    // ---- Saved Accounts (Hardware-backed AndroidKeyStore AES-256-GCM vault; allowBackup=false) ----

    private val secureStore = SecureCredentialStore(context)

    fun getSavedAccount(): Pair<String, String>? {
        val active = secureStore.getActiveAccount()
        if (active != null) return active.username to active.password

        // One-time seamless migration from legacy plaintext SharedPreferences entry
        val legacyUser = prefs.getString(KEY_SAVED_USER, null)?.trim().orEmpty()
        val legacyPass = prefs.getString(KEY_SAVED_PASS, null).orEmpty()
        if (legacyUser.isEmpty() || legacyPass.isEmpty()) return null
        if (legacyPass.startsWith(ENC_PREFIX)) {
            clearLegacyPlaintextAccount()
            return null
        }
        if (secureStore.saveAccount(legacyUser, legacyPass)) {
            clearLegacyPlaintextAccount()
        }
        return legacyUser to legacyPass
    }

    fun getSavedAccounts(): List<SavedAccountEntry> = secureStore.loadVault().accounts

    fun saveAccount(userId: String, password: String): Boolean {
        val saved = secureStore.saveAccount(userId, password)
        if (saved) {
            clearLegacyPlaintextAccount()
        }
        return saved
    }

    fun switchSavedAccount(userId: String): Pair<String, String>? {
        return secureStore.switchActiveAccount(userId)?.let { it.username to it.password }
    }

    /**
     * Logs out the current session while keeping saved accounts encrypted in Keystore for quick switch.
     */
    fun deactivateCurrentAccount(): Boolean {
        val ok = secureStore.deactivateCurrentAccount()
        if (ok) {
            clearLegacyPlaintextAccount()
        }
        return ok
    }

    fun removeSavedAccount(userId: String): Boolean {
        return secureStore.removeAccount(userId)
    }

    fun clearSavedAccount() {
        secureStore.clearAll()
        clearLegacyPlaintextAccount()
    }

    private fun clearLegacyPlaintextAccount() {
        prefs.edit()
            .remove(KEY_SAVED_USER)
            .remove(KEY_SAVED_PASS)
            .apply()
    }

    fun getConnectionMode(): PttConnectionMode {
        val raw = prefs.getString(KEY_CONNECTION_MODE, null)
        if (raw != null) {
            return runCatching { PttConnectionMode.valueOf(raw) }
                .getOrDefault(PttConnectionMode.DUAL_CHANNEL)
        }
        // Seamless migration from legacy boolean toggle
        return if (prefs.getBoolean(KEY_DUAL_CHANNEL_ENABLED, true)) {
            PttConnectionMode.DUAL_CHANNEL
        } else {
            PttConnectionMode.WEB_ONLY
        }
    }

    fun setConnectionMode(mode: PttConnectionMode) {
        prefs.edit()
            .putString(KEY_CONNECTION_MODE, mode.name)
            .putBoolean(KEY_DUAL_CHANNEL_ENABLED, mode != PttConnectionMode.WEB_ONLY)
            .apply()
    }

    fun getHotRankingMode(): HotRankingMode {
        val raw = prefs.getString(KEY_HOT_RANKING_MODE, null) ?: return HotRankingMode.AGGRESSIVE
        return runCatching { HotRankingMode.valueOf(raw) }.getOrDefault(HotRankingMode.AGGRESSIVE)
    }

    fun setHotRankingMode(mode: HotRankingMode) {
        prefs.edit().putString(KEY_HOT_RANKING_MODE, mode.name).apply()
    }

    fun getCloudImageProxyEnabled(): Boolean = prefs.getBoolean(KEY_CLOUD_IMAGE_PROXY_ENABLED, false)

    fun setCloudImageProxyEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_CLOUD_IMAGE_PROXY_ENABLED, enabled).apply()
    }

    // ---- Profile Backup & Restore (account IDs only; passwords never exported) ----

    fun getRememberedAccountIds(): List<String> {
        val fromVault = getSavedAccounts().map { it.username.trim() }.filter { it.isNotEmpty() }
        val fromPrefs = runCatching {
            val raw = prefs.getString(KEY_REMEMBERED_ACCOUNT_IDS, null) ?: return@runCatching emptyList()
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val v = arr.optString(i).trim()
                    if (v.isNotEmpty()) add(v)
                }
            }
        }.getOrDefault(emptyList())
        return (fromVault + fromPrefs).distinctBy { it.lowercase(Locale.ROOT) }
    }

    fun getRememberedActiveAccountId(): String? {
        return getSavedAccount()?.first
            ?: prefs.getString(KEY_REMEMBERED_ACTIVE_ACCOUNT, null)?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun buildProfileBackup(): NuPttProfileBackup {
        return NuPttProfileBackup(
            version = ProfileBackupManager.CURRENT_VERSION,
            exportedAtMs = System.currentTimeMillis(),
            accountIds = getRememberedAccountIds(),
            activeAccountId = getRememberedActiveAccountId(),
            articleFontSizeSp = getArticleFontSizeSp(),
            uiFontScalePreset = getUiFontScalePreset(),
            customHotBoards = getCustomHotBoards(),
            showCoverImages = getShowCoverImages(),
            showCoverSnippets = getShowCoverSnippets(),
            connectionMode = getConnectionMode(),
            hotRankingMode = getHotRankingMode(),
            cloudImageProxyEnabled = getCloudImageProxyEnabled(),
            bookmarks = getBookmarks(),
            trackedArticles = getTrackedArticles(),
            recentGlobalSearches = getRecentGlobalSearches()
        )
    }

    /**
     * Full overwrite restore of all profile backup fields.
     * Note: Saved passwords in Keystore are only cleared if you explicitly log out;
     * imported account IDs are stored in [KEY_REMEMBERED_ACCOUNT_IDS] for quick re-login.
     */
    fun applyProfileBackup(backup: NuPttProfileBackup) {
        val cleanBoards = backup.customHotBoards.ifEmpty { DEFAULT_CUSTOM_HOT_BOARDS }
        val boardsArr = JSONArray().apply { cleanBoards.forEach { put(it) } }
        val idsArr = JSONArray().apply {
            backup.accountIds
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinctBy { it.lowercase(Locale.ROOT) }
                .forEach { put(it) }
        }
        val searchArr = JSONArray().apply {
            backup.recentGlobalSearches.forEach { rec ->
                put(
                    JSONObject().apply {
                        put("mode", rec.mode.name)
                        put("keyword", rec.keyword)
                    }
                )
            }
        }

        prefs.edit()
            .putString(KEY_CUSTOM_HOT_BOARDS, boardsArr.toString())
            .putInt(KEY_ARTICLE_FONT_SP, backup.articleFontSizeSp.coerceIn(15, 22))
            .putString(KEY_UI_FONT_SCALE_PRESET, backup.uiFontScalePreset.name)
            .putBoolean(KEY_SHOW_COVER_IMAGES, backup.showCoverImages)
            .putBoolean(KEY_SHOW_COVER_SNIPPETS, backup.showCoverSnippets)
            .putString(KEY_CONNECTION_MODE, backup.connectionMode.name)
            .putBoolean(KEY_DUAL_CHANNEL_ENABLED, backup.connectionMode != PttConnectionMode.WEB_ONLY)
            .putString(KEY_HOT_RANKING_MODE, backup.hotRankingMode.name)
            .putBoolean(KEY_CLOUD_IMAGE_PROXY_ENABLED, backup.cloudImageProxyEnabled)
            .putString(KEY_REMEMBERED_ACCOUNT_IDS, idsArr.toString())
            .putString(KEY_REMEMBERED_ACTIVE_ACCOUNT, backup.activeAccountId.orEmpty())
            .putString(KEY_BOOKMARKS, serializeArticleList(backup.bookmarks))
            .putString(KEY_TRACKED_PUSHES, serializeArticleList(backup.trackedArticles))
            .putString(KEY_GLOBAL_SEARCHES, searchArr.toString())
            .apply()
    }

    private fun readBoardList(key: String): List<BoardItem> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val name = o.optString("name").trim()
                    if (name.isEmpty()) continue
                    add(
                        BoardItem(
                            name = name,
                            chineseTag = o.optString("chineseTag")
                                .ifEmpty { PttUrlAndImageHelper.resolveBoardLabel(name) },
                            category = o.optString("category"),
                            title = o.optString("title"),
                            popularityText = o.optString("popText"),
                            popularityCount = o.optInt("popCount", 0),
                            url = "https://www.ptt.cc/bbs/$name/index.html"
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun serializeBoardList(boards: List<BoardItem>): String {
        val arr = JSONArray()
        boards.forEach { b ->
            arr.put(
                JSONObject().apply {
                    put("name", b.name)
                    put("chineseTag", b.chineseTag)
                    put("category", b.category)
                    put("title", b.title)
                    put("popText", b.popularityText)
                    put("popCount", b.popularityCount)
                }
            )
        }
        return arr.toString()
    }

    private fun readArticleList(key: String): List<ArticleSummary> {
        val raw = prefs.getString(key, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val title = o.optString("title")
                    add(
                        ArticleSummary(
                            id = o.optString("id"),
                            aid = o.optString("aid").takeIf { it.isNotEmpty() },
                            board = o.optString("board"),
                            boardLabel = o.optString("boardLabel"),
                            category = o.optString("category"),
                            cleanTitle = o.optString("cleanTitle").ifEmpty { title },
                            title = title,
                            author = o.optString("author"),
                            dateText = o.optString("dateText"),
                            mark = o.optString("mark"),
                            isPinned = o.optBoolean("isPinned", false),
                            timestampSeconds = o.optLong("ts"),
                            pushText = o.optString("pushText"),
                            pushScore = o.optInt("pushScore"),
                            url = o.optString("url"),
                            coverImageUrl = o.optString("cover").takeIf { it.isNotEmpty() },
                            previewSnippet = o.optString("snippet"),
                            coverFetched = o.optBoolean("coverFetched", false)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    private fun serializeArticleList(list: List<ArticleSummary>): String {
        val arr = JSONArray()
        list.forEach { item ->
            arr.put(
                JSONObject().apply {
                    put("id", item.id)
                    put("aid", item.aid.orEmpty())
                    put("board", item.board)
                    put("boardLabel", item.boardLabel)
                    put("category", item.category)
                    put("cleanTitle", item.cleanTitle)
                    put("title", item.title)
                    put("author", item.author)
                    put("dateText", item.dateText)
                    put("mark", item.mark)
                    put("isPinned", item.isPinned)
                    put("ts", item.timestampSeconds)
                    put("pushText", item.pushText)
                    put("pushScore", item.pushScore)
                    put("url", item.url)
                    put("cover", item.coverImageUrl.orEmpty())
                    put("snippet", item.previewSnippet)
                    put("coverFetched", item.coverFetched)
                }
            )
        }
        return arr.toString()
    }

    private fun writeArticleList(key: String, list: List<ArticleSummary>) {
        prefs.edit().putString(key, serializeArticleList(list)).apply()
    }
}
