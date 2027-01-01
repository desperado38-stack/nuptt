package com.nuptt.app

import com.nuptt.app.data.NuPttProfileBackup
import com.nuptt.app.data.ProfileBackupManager
import com.nuptt.app.model.ArticleSummary
import com.nuptt.app.model.BoardSearchMode
import com.nuptt.app.model.HotRankingMode
import com.nuptt.app.model.PttConnectionMode
import com.nuptt.app.model.SearchRecord
import com.nuptt.app.model.UiFontScalePreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProfileBackupManagerTest {

    private fun sampleArticle(id: String): ArticleSummary {
        return ArticleSummary(
            id = id,
            aid = "1abc",
            board = "Gossiping",
            boardLabel = "八卦",
            category = "問卦",
            cleanTitle = "測試標題 $id",
            title = "[問卦] 測試標題 $id",
            author = "tester",
            dateText = "12/29",
            timestampSeconds = 1_767_000_000L,
            pushText = "爆",
            pushScore = 100,
            url = "https://www.ptt.cc/bbs/Gossiping/$id.html"
        )
    }

    @Test
    fun serializeAndParse_roundTripPreservesAllFieldsAndOrderWithoutPasswords() {
        val original = NuPttProfileBackup(
            exportedAtMs = 1_767_000_123_000L,
            accountIds = listOf("alice", "bob", "Alice"),
            activeAccountId = "alice",
            articleFontSizeSp = 20,
            uiFontScalePreset = UiFontScalePreset.LARGE,
            customHotBoards = listOf("nba", "stock", "gossiping", "c_chat"),
            showCoverImages = false,
            showCoverSnippets = true,
            connectionMode = PttConnectionMode.PTT_ONLY,
            hotRankingMode = HotRankingMode.UNIFIED,
            cloudImageProxyEnabled = true,
            bookmarks = listOf(sampleArticle("b1")),
            trackedArticles = listOf(sampleArticle("t1")),
            recentGlobalSearches = listOf(
                SearchRecord(
                    mode = BoardSearchMode.TITLE,
                    keyword = "Android"
                )
            )
        )

        val json = ProfileBackupManager.serialize(original)
        assertFalse(json.contains("\"password\"", ignoreCase = true))

        val parsed = ProfileBackupManager.parse(json).getOrThrow()
        assertEquals(listOf("alice", "bob"), parsed.accountIds)
        assertEquals("alice", parsed.activeAccountId)
        assertEquals(20, parsed.articleFontSizeSp)
        assertEquals(UiFontScalePreset.LARGE, parsed.uiFontScalePreset)
        assertEquals(listOf("nba", "stock", "gossiping", "c_chat"), parsed.customHotBoards)
        assertEquals(false, parsed.showCoverImages)
        assertEquals(true, parsed.showCoverSnippets)
        assertEquals(PttConnectionMode.PTT_ONLY, parsed.connectionMode)
        assertEquals(HotRankingMode.UNIFIED, parsed.hotRankingMode)
        assertEquals(true, parsed.cloudImageProxyEnabled)
        assertEquals(listOf("b1"), parsed.bookmarks.map { it.id })
        assertEquals(listOf("t1"), parsed.trackedArticles.map { it.id })
        assertEquals(listOf("Android"), parsed.recentGlobalSearches.map { it.keyword })
    }

    @Test
    fun parse_rejectsEmptyOrInvalidFormatOrFutureVersion() {
        assertTrue(ProfileBackupManager.parse("").isFailure)
        assertTrue(ProfileBackupManager.parse("{\"format\":\"other\",\"version\":1}").isFailure)
        assertTrue(ProfileBackupManager.parse("{\"format\":\"nuptt-profile-backup\",\"version\":99}").isFailure)
        assertTrue(ProfileBackupManager.parse("{not-valid-json").isFailure)
    }

    @Test
    fun parse_clampsFontSizeAndFallsBackUnknownEnums() {
        val raw = """
            {
              "format": "nuptt-profile-backup",
              "version": 1,
              "articleFontSizeSp": 99,
              "connectionMode": "UNKNOWN_MODE",
              "hotRankingMode": "UNKNOWN_RANK",
              "customHotBoards": ["stock", "invalid board!", "NBA"]
            }
        """.trimIndent()
        val parsed = ProfileBackupManager.parse(raw).getOrThrow()
        assertEquals(22, parsed.articleFontSizeSp)
        assertEquals(UiFontScalePreset.NORMAL, parsed.uiFontScalePreset)
        assertEquals(PttConnectionMode.DUAL_CHANNEL, parsed.connectionMode)
        assertEquals(HotRankingMode.AGGRESSIVE, parsed.hotRankingMode)
        assertEquals(listOf("stock", "NBA"), parsed.customHotBoards)
    }

    @Test
    fun resolveEffectiveFontScale_multipliesSystemScaleAndClampsSafely() {
        assertEquals(1.0f, UiFontScalePreset.resolveEffectiveFontScale(1.0f, UiFontScalePreset.NORMAL), 0.001f)
        assertEquals(1.15f, UiFontScalePreset.resolveEffectiveFontScale(1.0f, UiFontScalePreset.LARGE), 0.001f)
        assertEquals(1.5f, UiFontScalePreset.resolveEffectiveFontScale(1.3f, UiFontScalePreset.EXTRA_LARGE), 0.001f)
        assertEquals(0.8f, UiFontScalePreset.resolveEffectiveFontScale(0.8f, UiFontScalePreset.SMALL), 0.001f)
    }
}
