package com.nuptt.app

import com.nuptt.app.data.PttRepository
import com.nuptt.app.model.ArticleSummary
import com.nuptt.app.model.HotRankingMode
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class UnifiedHotRankingTest {

    private val repo = PttRepository(OkHttpClient())
    private val nowSec = 1_767_000_000L

    private fun makeArticle(
        id: String,
        board: String = "Gossiping",
        title: String = "[問卦] 測試 $id",
        category: String = "問卦",
        ageMinutes: Long,
        pushScore: Int,
        isPinned: Boolean = false
    ): ArticleSummary {
        return ArticleSummary(
            id = id,
            aid = null,
            board = board,
            boardLabel = "八卦",
            category = category,
            cleanTitle = title,
            title = title,
            author = "tester",
            dateText = "12/29",
            isPinned = isPinned,
            timestampSeconds = nowSec - ageMinutes * 60L,
            pushText = if (pushScore == 100) "爆" else if (pushScore == -100) "XX" else pushScore.toString(),
            pushScore = pushScore,
            url = "https://www.ptt.cc/bbs/$board/$id.html"
        )
    }

    @Test
    fun unifiedRanking_interleavesShortMediumLongSlots() {
        val articles = listOf(
            makeArticle("s1", ageMinutes = 20, pushScore = 60),
            makeArticle("s2", ageMinutes = 30, pushScore = 40),
            makeArticle("s3", ageMinutes = 40, pushScore = 20),
            makeArticle("m1", ageMinutes = 180, pushScore = 90),
            makeArticle("m2", ageMinutes = 240, pushScore = 70),
            makeArticle("l1", ageMinutes = 720, pushScore = 100),
            makeArticle("l2", ageMinutes = 900, pushScore = 80)
        )

        val ranked = repo.rankArticlesByHeatAndBurst(
            articles = articles,
            nowSec = nowSec,
            maxTotal = 7,
            mode = HotRankingMode.UNIFIED
        )

        // First cycle MUST follow [SHORT, SHORT, MEDIUM, MEDIUM, LONG]
        assertEquals(listOf("s1", "s2", "m1", "m2", "l1"), ranked.take(5).map { it.id })
        assertEquals(7, ranked.size)
    }

    @Test
    fun unifiedRanking_fallsBackGracefullyWhenBucketIsEmpty() {
        val articles = listOf(
            makeArticle("s1", ageMinutes = 15, pushScore = 50),
            makeArticle("s2", ageMinutes = 45, pushScore = 30),
            makeArticle("m1", ageMinutes = 200, pushScore = 80)
        )

        val ranked = repo.rankArticlesByHeatAndBurst(
            articles = articles,
            nowSec = nowSec,
            maxTotal = 10,
            mode = HotRankingMode.UNIFIED
        )

        assertEquals(3, ranked.size)
        assertEquals(setOf("s1", "s2", "m1"), ranked.map { it.id }.toSet())
    }

    @Test
    fun unifiedScore_treatsControversialNegativePushEquallyToPositivePush() {
        val hotPos = makeArticle("pos", ageMinutes = 180, pushScore = 100)
        val hotNeg = makeArticle("neg", ageMinutes = 180, pushScore = -100)
        assertEquals(
            repo.computeHeatScore(hotPos, nowSec, HotRankingMode.UNIFIED),
            repo.computeHeatScore(hotNeg, nowSec, HotRankingMode.UNIFIED),
            1e-9
        )

        val midPos = makeArticle("mp", ageMinutes = 45, pushScore = 50)
        val midNeg = makeArticle("mn", ageMinutes = 45, pushScore = -50)
        assertEquals(
            repo.computeHeatScore(midPos, nowSec, HotRankingMode.UNIFIED),
            repo.computeHeatScore(midNeg, nowSec, HotRankingMode.UNIFIED),
            1e-9
        )
    }

    @Test
    fun unifiedRanking_doesNotCapSingleBoardOrReThreads() {
        val articles = listOf(
            makeArticle("r1", board = "Gossiping", title = "[新聞] 熱門話題", ageMinutes = 20, pushScore = 90),
            makeArticle("r2", board = "Gossiping", title = "Re: [新聞] 熱門話題", ageMinutes = 25, pushScore = 85),
            makeArticle("r3", board = "Gossiping", title = "Re: [新聞] 熱門話題", ageMinutes = 30, pushScore = 80),
            makeArticle("r4", board = "Gossiping", title = "Re: [新聞] 熱門話題", ageMinutes = 35, pushScore = 75)
        )

        val ranked = repo.rankArticlesByHeatAndBurst(
            articles = articles,
            nowSec = nowSec,
            maxTotal = 10,
            mode = HotRankingMode.UNIFIED
        )

        assertEquals(4, ranked.size)
        assertTrue(ranked.all { it.board == "Gossiping" })
    }

    @Test
    fun unifiedRanking_excludesPinnedAndAnnouncementsAndDedupesByUrl() {
        val a1 = makeArticle("a1", ageMinutes = 20, pushScore = 50)
        val pinned = makeArticle("pin", ageMinutes = 10, pushScore = 100, isPinned = true)
        val notice = makeArticle("ann", title = "[公告] 板規更新", category = "公告", ageMinutes = 15, pushScore = 100)

        val ranked = repo.rankArticlesByHeatAndBurst(
            articles = listOf(a1, a1, pinned, notice),
            nowSec = nowSec,
            maxTotal = 10,
            mode = HotRankingMode.UNIFIED
        )

        assertEquals(listOf("a1"), ranked.map { it.id })
    }
}
