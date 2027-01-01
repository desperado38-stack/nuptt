package com.nuptt.app.data

import com.nuptt.app.model.ArticleSummary
import com.nuptt.app.model.BoardSearchMode
import com.nuptt.app.model.HotRankingMode
import com.nuptt.app.model.PttConnectionMode
import com.nuptt.app.model.SearchRecord
import com.nuptt.app.model.UiFontScalePreset
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Snapshot of user-configurable profile & reading data exported/imported as JSON.
 *
 * Security invariant: ONLY account usernames (IDs) are included — passwords are NEVER
 * serialized into backup files.
 */
data class NuPttProfileBackup(
    val version: Int = ProfileBackupManager.CURRENT_VERSION,
    val exportedAtMs: Long = System.currentTimeMillis(),
    val accountIds: List<String> = emptyList(),
    val activeAccountId: String? = null,
    val articleFontSizeSp: Int = 17,
    val uiFontScalePreset: UiFontScalePreset = UiFontScalePreset.NORMAL,
    val customHotBoards: List<String> = emptyList(),
    val showCoverImages: Boolean = true,
    val showCoverSnippets: Boolean = true,
    val connectionMode: PttConnectionMode = PttConnectionMode.DUAL_CHANNEL,
    val hotRankingMode: HotRankingMode = HotRankingMode.AGGRESSIVE,
    val cloudImageProxyEnabled: Boolean = false,
    val bookmarks: List<ArticleSummary> = emptyList(),
    val trackedArticles: List<ArticleSummary> = emptyList(),
    val recentGlobalSearches: List<SearchRecord> = emptyList()
)

object ProfileBackupManager {

    const val FORMAT_ID = "nuptt-profile-backup"
    const val CURRENT_VERSION = 1

    fun serialize(backup: NuPttProfileBackup): String {
        val cleanAccountIds = backup.accountIds
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase(Locale.ROOT) }
        val cleanActive = backup.activeAccountId?.trim()?.takeIf { it.isNotEmpty() }
        val cleanBoards = sanitizeBoardNames(backup.customHotBoards)

        val root = JSONObject().apply {
            put("format", FORMAT_ID)
            put("version", CURRENT_VERSION)
            put("exportedAtMs", backup.exportedAtMs)
            put("accountIds", JSONArray().apply { cleanAccountIds.forEach { put(it) } })
            put("activeAccountId", cleanActive ?: "")
            put("articleFontSizeSp", backup.articleFontSizeSp.coerceIn(15, 22))
            put("uiFontScalePreset", backup.uiFontScalePreset.name)
            put("customHotBoards", JSONArray().apply { cleanBoards.forEach { put(it) } })
            put("showCoverImages", backup.showCoverImages)
            put("showCoverSnippets", backup.showCoverSnippets)
            put("connectionMode", backup.connectionMode.name)
            put("hotRankingMode", backup.hotRankingMode.name)
            put("cloudImageProxyEnabled", backup.cloudImageProxyEnabled)
            put("bookmarks", serializeArticles(backup.bookmarks))
            put("trackedArticles", serializeArticles(backup.trackedArticles))
            put("recentGlobalSearches", serializeSearches(backup.recentGlobalSearches))
        }
        return root.toString(2)
    }

    fun parse(rawJson: String): Result<NuPttProfileBackup> {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty()) {
            return Result.failure(IllegalArgumentException("設定檔內容是空的"))
        }
        return runCatching {
            val root = JSONObject(trimmed)
            val format = root.optString("format", "").trim()
            if (format != FORMAT_ID) {
                throw IllegalArgumentException("不是有效的 NuPTT 個人設定檔（format 不符）")
            }
            val version = root.optInt("version", 0)
            if (version <= 0 || version > CURRENT_VERSION) {
                throw IllegalArgumentException("不支援的設定檔版本：$version")
            }

            val accountIds = parseStringArray(root.optJSONArray("accountIds"))
                .distinctBy { it.lowercase(Locale.ROOT) }
            val activeAccountId = root.optString("activeAccountId", "").trim().takeIf { it.isNotEmpty() }
            val customBoards = sanitizeBoardNames(parseStringArray(root.optJSONArray("customHotBoards")))
            val fontSize = root.optInt("articleFontSizeSp", 17).coerceIn(15, 22)
            val uiFontScalePreset = UiFontScalePreset.fromNameOrDefault(
                root.optString("uiFontScalePreset", UiFontScalePreset.NORMAL.name)
            )
            val connectionMode = runCatching {
                PttConnectionMode.valueOf(root.optString("connectionMode", PttConnectionMode.DUAL_CHANNEL.name))
            }.getOrDefault(PttConnectionMode.DUAL_CHANNEL)
            val hotRankingMode = runCatching {
                HotRankingMode.valueOf(root.optString("hotRankingMode", HotRankingMode.AGGRESSIVE.name))
            }.getOrDefault(HotRankingMode.AGGRESSIVE)

            NuPttProfileBackup(
                version = version,
                exportedAtMs = root.optLong("exportedAtMs", 0L),
                accountIds = accountIds,
                activeAccountId = activeAccountId,
                articleFontSizeSp = fontSize,
                uiFontScalePreset = uiFontScalePreset,
                customHotBoards = customBoards,
                showCoverImages = root.optBoolean("showCoverImages", true),
                showCoverSnippets = root.optBoolean("showCoverSnippets", true),
                connectionMode = connectionMode,
                hotRankingMode = hotRankingMode,
                cloudImageProxyEnabled = root.optBoolean("cloudImageProxyEnabled", false),
                bookmarks = parseArticles(root.optJSONArray("bookmarks")),
                trackedArticles = parseArticles(root.optJSONArray("trackedArticles")),
                recentGlobalSearches = parseSearches(root.optJSONArray("recentGlobalSearches"))
            )
        }
    }

    private fun sanitizeBoardNames(raw: List<String>): List<String> {
        return raw
            .map { it.trim() }
            .filter { it.isNotEmpty() && it.all { ch -> ch.isLetterOrDigit() || ch == '_' || ch == '-' || ch == '.' } }
            .distinctBy { it.lowercase(Locale.ROOT) }
    }

    private fun parseStringArray(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val value = arr.optString(i).trim()
                if (value.isNotEmpty()) add(value)
            }
        }
    }

    private fun serializeArticles(list: List<ArticleSummary>): JSONArray {
        return JSONArray().apply {
            list.forEach { item ->
                put(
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
        }
    }

    private fun parseArticles(arr: JSONArray?): List<ArticleSummary> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val url = o.optString("url").trim()
                if (url.isEmpty()) continue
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
                        url = url,
                        coverImageUrl = o.optString("cover").takeIf { it.isNotEmpty() },
                        previewSnippet = o.optString("snippet"),
                        coverFetched = o.optBoolean("coverFetched", false)
                    )
                )
            }
        }
    }

    private fun serializeSearches(list: List<SearchRecord>): JSONArray {
        return JSONArray().apply {
            list.forEach { rec ->
                put(
                    JSONObject().apply {
                        put("mode", rec.mode.name)
                        put("keyword", rec.keyword)
                    }
                )
            }
        }
    }

    private fun parseSearches(arr: JSONArray?): List<SearchRecord> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val keyword = o.optString("keyword").trim()
                if (keyword.isEmpty()) continue
                val mode = runCatching {
                    BoardSearchMode.valueOf(o.optString("mode", BoardSearchMode.TITLE.name))
                }.getOrDefault(BoardSearchMode.TITLE)
                add(
                    SearchRecord(
                        mode = mode,
                        keyword = keyword
                    )
                )
            }
        }
    }
}
