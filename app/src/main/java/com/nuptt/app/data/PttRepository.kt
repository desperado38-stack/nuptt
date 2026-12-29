package com.nuptt.app.data

import com.nuptt.app.model.ArticleDetail
import com.nuptt.app.model.ArticleSummary
import com.nuptt.app.model.BoardItem
import com.nuptt.app.model.BoardPage
import com.nuptt.app.model.HotRankingMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import okhttp3.CacheControl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.net.URLEncoder
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.pow

class PttRepository(
    private val httpClient: OkHttpClient
) {
    companion object {
        private const val PTT_BASE = "https://www.ptt.cc"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15; Pixel) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
        private const val MEMORY_CACHE_TTL_MS = 45_000L
        private const val MAX_BOARD_CACHE_ENTRIES = 32
        private const val MAX_ARTICLE_CACHE_ENTRIES = 48
        private const val MAX_COVER_META_CACHE_ENTRIES = 500
    }

    private data class CacheEntry<T>(val value: T, val cachedAtMs: Long)

    // Session cache for article cover URLs & text snippets so refreshes reuse known covers in 0ms
    private val coverMetaCache = ConcurrentHashMap<String, Pair<String?, String>>()

    private val boardMemoryCache: MutableMap<String, CacheEntry<BoardPage>> =
        Collections.synchronizedMap(
            object : LinkedHashMap<String, CacheEntry<BoardPage>>(32, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry<BoardPage>>?): Boolean {
                    return size > MAX_BOARD_CACHE_ENTRIES
                }
            }
        )

    private val articleMemoryCache: MutableMap<String, CacheEntry<ArticleDetail>> =
        Collections.synchronizedMap(
            object : LinkedHashMap<String, CacheEntry<ArticleDetail>>(48, 0.75f, true) {
                override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry<ArticleDetail>>?): Boolean {
                    return size > MAX_ARTICLE_CACHE_ENTRIES
                }
            }
        )

    /**
     * Phase 1: Fetches hot boards + NU熱門 article titles ONLY using the selected [mode]:
     * - [HotRankingMode.AGGRESSIVE]: top 10 boards, prev-page rollover scan, velocity + cluster boost
     * - [HotRankingMode.STANDARD]: exact v2.0.0 algorithm (top 8 boards, push/age decay, no cluster boost)
     * - [HotRankingMode.SLOW]: top 10 boards, settled 24-hour high-push digest
     */
    suspend fun fetchNuHotListFast(
        mode: HotRankingMode = HotRankingMode.AGGRESSIVE,
        forceNetwork: Boolean = false
    ): Pair<List<BoardItem>, List<ArticleSummary>> = withContext(Dispatchers.IO) {
        val indexHtml = fetchHtml("$PTT_BASE/bbs/index.html", forceNetwork = forceNetwork)
        val hotBoards = PttHtmlParser.parseHotBoards(indexHtml)
        val topBoardCount = when (mode) {
            HotRankingMode.AGGRESSIVE -> 10
            HotRankingMode.STANDARD -> 8
            HotRankingMode.SLOW -> 10
            HotRankingMode.UNIFIED -> 10
        }
        val perBoardTake = when (mode) {
            HotRankingMode.AGGRESSIVE -> 14
            HotRankingMode.STANDARD -> 8
            HotRankingMode.SLOW -> 12
            HotRankingMode.UNIFIED -> 14
        }
        val maxTotal = when (mode) {
            HotRankingMode.AGGRESSIVE -> 50
            HotRankingMode.STANDARD -> 36
            HotRankingMode.SLOW -> 40
            HotRankingMode.UNIFIED -> 50
        }
        val siteTopBoards = hotBoards.take(topBoardCount).map { it.name }

        val requestSemaphore = Semaphore(4)
        val nowSec = System.currentTimeMillis() / 1000L

        val boardArticleLists = coroutineScope {
            siteTopBoards.map { board ->
                async {
                    runCatching {
                        fetchBoardHotArticlesParallel(board, nowSec, requestSemaphore, mode, forceNetwork)
                    }.getOrDefault(emptyList()).take(perBoardTake)
                }
            }.awaitAll()
        }

        val sorted = rankArticlesByHeatAndBurst(
            articles = boardArticleLists.flatten(),
            nowSec = nowSec,
            maxTotal = maxTotal,
            mode = mode
        ).map { applyCachedCoverIfAvailable(it) }

        hotBoards to sorted
    }

    /**
     * Fetches user-configured custom hot boards lazily with bounded concurrency (4) and produces
     * a balanced cross-board feed ranked with the selected [mode].
     */
    suspend fun fetchCustomHotListsFast(
        customHotBoards: List<String>,
        mode: HotRankingMode = HotRankingMode.AGGRESSIVE,
        forceNetwork: Boolean = false
    ): Pair<List<ArticleSummary>, Map<String, List<ArticleSummary>>> = withContext(Dispatchers.IO) {
        val requestSemaphore = Semaphore(4)
        val nowSec = System.currentTimeMillis() / 1000L

        val pairs = coroutineScope {
            customHotBoards.map { board ->
                async {
                    val list = runCatching {
                        fetchBoardHotArticlesParallel(board, nowSec, requestSemaphore, mode, forceNetwork = forceNetwork)
                    }.getOrDefault(emptyList()).map { applyCachedCoverIfAvailable(it) }
                    board to list
                }
            }.awaitAll()
        }

        val boardMap = linkedMapOf<String, List<ArticleSummary>>()
        for ((board, list) in pairs) {
            boardMap[board] = list
        }

        val maxTotal = if (mode == HotRankingMode.AGGRESSIVE || mode == HotRankingMode.UNIFIED) 60 else 45
        val combined = rankBalancedCustomHot(boardMap, nowSec, maxTotal = maxTotal, mode = mode)
        combined to boardMap
    }

    fun rankBalancedCustomHot(
        boardMap: Map<String, List<ArticleSummary>>,
        nowSec: Long,
        maxTotal: Int = 60,
        mode: HotRankingMode = HotRankingMode.AGGRESSIVE
    ): List<ArticleSummary> {
        if (mode == HotRankingMode.UNIFIED) {
            return rankArticlesByHeatAndBurst(
                articles = boardMap.values.flatten(),
                nowSec = nowSec,
                maxTotal = maxTotal,
                mode = HotRankingMode.UNIFIED
            )
        }

        data class ScoredEntry(val article: ArticleSummary, val balancedScore: Double)
        val scoredPool = mutableListOf<ScoredEntry>()

        // Thread cluster boost is ONLY applied in AGGRESSIVE mode (STANDARD strictly matches v2.0.0)
        val clusterCounts = if (mode == HotRankingMode.AGGRESSIVE) {
            val allRecent = boardMap.values.flatten().filter {
                it.timestampSeconds <= 0L || (nowSec - it.timestampSeconds) <= 4L * 3600L
            }
            buildThreadClusterCounts(allRecent)
        } else {
            emptyMap()
        }

        val normExp = when (mode) {
            HotRankingMode.AGGRESSIVE -> 0.50
            HotRankingMode.STANDARD -> 0.55
            HotRankingMode.SLOW -> 0.52
            HotRankingMode.UNIFIED -> 0.50
        }
        val decayStep = when (mode) {
            HotRankingMode.AGGRESSIVE -> 0.35
            HotRankingMode.STANDARD -> 0.38
            HotRankingMode.SLOW -> 0.38
            HotRankingMode.UNIFIED -> 0.35
        }

        for ((_, list) in boardMap) {
            if (list.isEmpty()) continue
            val rawScores = list.map { art ->
                val base = computeHeatScore(art, nowSec, mode)
                if (mode == HotRankingMode.AGGRESSIVE) {
                    val cluster = clusterCounts[normalizedClusterKey(art.title)] ?: 1
                    base * (1.0 + 0.25 * (cluster - 1).coerceIn(0, 4))
                } else {
                    base
                }
            }
            val boardPeak = (rawScores.maxOrNull() ?: 1.0).coerceAtLeast(1.0)
            val normDenom = boardPeak.pow(normExp).coerceAtLeast(1.0)
            list.take(4).forEachIndexed { idxWithinBoard, item ->
                val raw = rawScores[idxWithinBoard]
                val quotaDecay = 1.0 / (1.0 + idxWithinBoard * decayStep)
                val balanced = (raw / normDenom) * quotaDecay
                scoredPool.add(ScoredEntry(item, balanced))
            }
        }

        return scoredPool
            .distinctBy { it.article.url }
            .sortedByDescending { it.balancedScore }
            .take(maxTotal)
            .map { it.article }
    }

    suspend fun fetchSingleBoardHotFast(
        board: String,
        mode: HotRankingMode = HotRankingMode.AGGRESSIVE,
        forceNetwork: Boolean = false
    ): List<ArticleSummary> =
        withContext(Dispatchers.IO) {
            val nowSec = System.currentTimeMillis() / 1000L
            val sem = Semaphore(2)
            fetchBoardHotArticlesParallel(board, nowSec, sem, mode, forceNetwork = forceNetwork)
                .map { applyCachedCoverIfAvailable(it) }
        }

    suspend fun fetchCoverBatch(urls: List<String>): Map<String, Pair<String?, String>> =
        withContext(Dispatchers.IO) {
            val sem = Semaphore(6)
            coroutineScope {
                urls.map { url ->
                    async {
                        coverMetaCache[url]?.let { return@async url to it }
                        sem.withPermit {
                            val result = runCatching {
                                PttHtmlParser.extractCoverImageAndSnippet(fetchHtml(url, forceNetwork = false))
                            }
                            val pair = result.getOrNull()
                            if (pair != null) {
                                if (coverMetaCache.size >= MAX_COVER_META_CACHE_ENTRIES) {
                                    coverMetaCache.clear()
                                }
                                coverMetaCache[url] = pair
                                url to pair
                            } else {
                                // Do not permanently poison coverMetaCache on transient network errors,
                                // while still returning an empty pair so the UI exits the pending spinner.
                                url to (null to "")
                            }
                        }
                    }
                }.awaitAll().toMap()
            }
        }

    private fun applyCachedCoverIfAvailable(article: ArticleSummary): ArticleSummary {
        val cached = coverMetaCache[article.url] ?: return article
        return article.copy(
            coverImageUrl = cached.first ?: article.coverImageUrl,
            previewSnippet = cached.second.ifEmpty { article.previewSnippet },
            coverFetched = true
        )
    }

    private suspend fun fetchBoardHotArticlesParallel(
        board: String,
        nowSec: Long,
        semaphore: Semaphore,
        mode: HotRankingMode,
        forceNetwork: Boolean
    ): List<ArticleSummary> = coroutineScope {
        val recommendThreshold = when (mode) {
            HotRankingMode.AGGRESSIVE -> 15
            HotRankingMode.STANDARD -> 20
            HotRankingMode.SLOW -> 30
            HotRankingMode.UNIFIED -> 15
        }
        val recommendDeferred = async {
            semaphore.withPermit {
                runCatching {
                    val html = fetchHtml("$PTT_BASE/bbs/$board/search?q=recommend%3A$recommendThreshold", forceNetwork)
                    PttHtmlParser.parseBoardPage(board, html, isNewestIndex = false, includePinnedAtTop = false).articles
                }.getOrDefault(emptyList())
            }
        }
        val latestPageDeferred = async {
            semaphore.withPermit {
                runCatching {
                    val html = fetchHtml("$PTT_BASE/bbs/$board/index.html", forceNetwork)
                    PttHtmlParser.parseBoardPage(board, html, isNewestIndex = true, includePinnedAtTop = false)
                }.getOrNull()
            }
        }

        val recommendList = recommendDeferred.await()
        val latestPage = latestPageDeferred.await()
        val latestList = latestPage?.articles.orEmpty().toMutableList()

        // In AGGRESSIVE / UNIFIED mode, fast-moving boards (like Gossiping/HatePolitics on election night)
        // roll over index.html frequently, leaving < 16 posts; pull prevPageUrl (`上頁`) too!
        val prevUrl = latestPage?.prevPageUrl
        if ((mode == HotRankingMode.AGGRESSIVE || mode == HotRankingMode.UNIFIED) && latestList.size < 16 && prevUrl != null) {
            val prevArticles = semaphore.withPermit {
                runCatching {
                    val prevHtml = fetchHtml(prevUrl, forceNetwork)
                    PttHtmlParser.parseBoardPage(board, prevHtml, isNewestIndex = false, includePinnedAtTop = false).articles
                }.getOrDefault(emptyList())
            }
            latestList.addAll(prevArticles)
        }

        val candidates = ArrayList<ArticleSummary>(recommendList.size + latestList.size)
        when (mode) {
            HotRankingMode.AGGRESSIVE -> {
                candidates.addAll(
                    latestList.filter { art ->
                        val ageSec = if (art.timestampSeconds > 0L) (nowSec - art.timestampSeconds) else Long.MAX_VALUE
                        art.pushScore >= 4 ||
                            art.pushScore <= -20 ||
                            (ageSec in 0L..1200L && art.pushScore >= 1)
                    }
                )
                candidates.addAll(recommendList.take(20))
            }
            HotRankingMode.STANDARD -> {
                candidates.addAll(recommendList.take(16))
                candidates.addAll(latestList.filter { it.pushScore >= 6 })
            }
            HotRankingMode.SLOW -> {
                candidates.addAll(recommendList.take(24))
                candidates.addAll(latestList.filter { it.pushScore >= 20 })
                if (candidates.size < 6) {
                    candidates.addAll(latestList.filter { it.pushScore >= 10 })
                }
            }
            HotRankingMode.UNIFIED -> {
                candidates.addAll(
                    latestList.filter { art ->
                        val ageSec = if (art.timestampSeconds > 0L) (nowSec - art.timestampSeconds) else Long.MAX_VALUE
                        val heat = kotlin.math.abs(art.pushScore)
                        heat >= 4 || (ageSec in 0L..1200L && heat >= 1)
                    }
                )
                candidates.addAll(recommendList.take(24))
            }
        }
        if (candidates.isEmpty()) {
            candidates.addAll(latestList.take(14))
        }

        val maxBoardOut = when (mode) {
            HotRankingMode.AGGRESSIVE -> 24
            HotRankingMode.STANDARD -> 18
            HotRankingMode.SLOW -> 20
            HotRankingMode.UNIFIED -> 24
        }
        rankArticlesByHeatAndBurst(
            articles = candidates,
            nowSec = nowSec,
            maxTotal = maxBoardOut,
            mode = mode
        )
    }

    private fun normalizedClusterKey(title: String): String {
        return PttUrlAndImageHelper.extractThreadBaseTitle(title)
            .lowercase(Locale.ROOT)
            .trim()
    }

    private fun buildThreadClusterCounts(articles: List<ArticleSummary>): Map<String, Int> {
        val counts = HashMap<String, Int>()
        for (art in articles.distinctBy { it.url }) {
            val key = normalizedClusterKey(art.title)
            if (key.length >= 4) {
                counts[key] = (counts[key] ?: 0) + 1
            }
        }
        return counts
    }

    /**
     * Ranks articles according to [mode]:
     * - [HotRankingMode.AGGRESSIVE]: velocity + surge + Re: topic cluster multiplier
     * - [HotRankingMode.STANDARD]: exact v2.0.0 push/age heat score (no cluster multiplier)
     * - [HotRankingMode.SLOW]: settled 24-hour high-push digest (no cluster multiplier)
     */
    fun rankArticlesByHeatAndBurst(
        articles: List<ArticleSummary>,
        nowSec: Long,
        maxTotal: Int,
        mode: HotRankingMode = HotRankingMode.AGGRESSIVE
    ): List<ArticleSummary> {
        val deduped = articles
            .distinctBy { it.url }
            .filter {
                !it.isPinned &&
                    !it.category.equals("公告", true) &&
                    !it.title.contains("[公告]")
            }
        if (mode == HotRankingMode.UNIFIED) {
            return interleaveUnifiedSlots(deduped, nowSec, maxTotal)
        }

        val clusterCounts = if (mode == HotRankingMode.AGGRESSIVE) {
            val recentForClusters = deduped.filter {
                it.timestampSeconds <= 0L || (nowSec - it.timestampSeconds) <= 4L * 3600L
            }
            buildThreadClusterCounts(recentForClusters)
        } else {
            emptyMap()
        }

        return deduped
            .sortedByDescending { art ->
                val baseScore = computeHeatScore(art, nowSec, mode)
                if (mode == HotRankingMode.AGGRESSIVE) {
                    val clusterSize = clusterCounts[normalizedClusterKey(art.title)] ?: 1
                    baseScore * (1.0 + 0.25 * (clusterSize - 1).coerceIn(0, 4))
                } else {
                    baseScore
                }
            }
            .take(maxTotal)
    }

    /**
     * Interleaves articles across three time windows in a fixed `[SHORT, SHORT, MEDIUM, MEDIUM, LONG]`
     * cycle so short-term bursts, mid-term topics, and 24-hour classics are all visible without
     * hard board or `Re:` caps. When a bucket runs empty, the highest-scoring head among remaining
     * non-empty buckets fills the slot.
     */
    internal fun interleaveUnifiedSlots(
        articles: List<ArticleSummary>,
        nowSec: Long,
        maxTotal: Int
    ): List<ArticleSummary> {
        if (articles.isEmpty() || maxTotal <= 0) return emptyList()

        data class ScoredArticle(val article: ArticleSummary, val score: Double)

        val shortPool = ArrayDeque<ScoredArticle>()
        val mediumPool = ArrayDeque<ScoredArticle>()
        val longPool = ArrayDeque<ScoredArticle>()
        val overflowPool = ArrayDeque<ScoredArticle>()

        val shortTemp = mutableListOf<ScoredArticle>()
        val mediumTemp = mutableListOf<ScoredArticle>()
        val longTemp = mutableListOf<ScoredArticle>()
        val overflowTemp = mutableListOf<ScoredArticle>()

        for (art in articles) {
            val ageHours = if (art.timestampSeconds > 0L) {
                (nowSec - art.timestampSeconds).coerceAtLeast(60L) / 3600.0
            } else {
                Double.MAX_VALUE
            }
            val scored = ScoredArticle(art, computeHeatScore(art, nowSec, HotRankingMode.UNIFIED))
            when {
                ageHours <= 2.0 -> shortTemp.add(scored)
                ageHours <= 8.0 -> mediumTemp.add(scored)
                ageHours <= 24.0 -> longTemp.add(scored)
                else -> overflowTemp.add(scored)
            }
        }

        shortTemp.sortedByDescending { it.score }.forEach { shortPool.addLast(it) }
        mediumTemp.sortedByDescending { it.score }.forEach { mediumPool.addLast(it) }
        longTemp.sortedByDescending { it.score }.forEach { longPool.addLast(it) }
        overflowTemp.sortedByDescending { it.score }.forEach { overflowPool.addLast(it) }

        val pattern = listOf(shortPool, shortPool, mediumPool, mediumPool, longPool)
        val primaryPools = listOf(shortPool, mediumPool, longPool)
        val result = ArrayList<ArticleSummary>(minOf(maxTotal, articles.size))
        var slotIdx = 0

        while (result.size < maxTotal) {
            val targetPool = pattern[slotIdx % pattern.size]
            slotIdx++

            val picked = if (targetPool.isNotEmpty()) {
                targetPool.removeFirst()
            } else {
                val bestFallback = primaryPools
                    .filter { it.isNotEmpty() }
                    .maxByOrNull { it.first().score }
                    ?: overflowPool.takeIf { it.isNotEmpty() }
                bestFallback?.removeFirst()
            } ?: break

            result.add(picked.article)
        }
        return result
    }

    /**
     * Computes heat score according to the selected [mode]:
     * - [HotRankingMode.AGGRESSIVE]: velocity + surge boost (up to 4.5x in 90 min) + steep decay (`pow(1.48)`)
     * - [HotRankingMode.STANDARD]: exact v2.0.0 formula `(effectivePushes + 8) / (ageHours + 1.5)^1.15` (72h cutoff)
     * - [HotRankingMode.SLOW]: settled 24-hour digest favoring high-push/爆 posts with gentle decay (`age + 4.0`, `pow(0.85)`)
     * - [HotRankingMode.UNIFIED]: multi-window formula treating `X1`~`XX` identically to positive pushes via `abs(pushScore)`
     */
    fun computeHeatScore(
        article: ArticleSummary,
        nowSec: Long,
        mode: HotRankingMode = HotRankingMode.AGGRESSIVE
    ): Double {
        return when (mode) {
            HotRankingMode.AGGRESSIVE -> {
                val effectivePushes = when {
                    article.pushScore >= 0 -> article.pushScore.coerceAtLeast(1).toDouble()
                    article.pushScore <= -20 -> (-article.pushScore) * 0.65
                    else -> 1.0
                }
                val ageMinutes = if (article.timestampSeconds > 0L) {
                    ((nowSec - article.timestampSeconds).coerceAtLeast(60L) / 60.0)
                } else {
                    1080.0
                }
                val ageHours = ageMinutes / 60.0
                val velocityPerMin = effectivePushes / ageMinutes.coerceAtLeast(2.0)

                val surgeBoost = when {
                    ageMinutes <= 90.0 -> 1.0 + minOf(velocityPerMin * 0.90, 3.5)
                    ageMinutes <= 180.0 -> {
                        val fade = (180.0 - ageMinutes) / 90.0
                        1.0 + minOf(velocityPerMin * 0.65, 2.0) * fade
                    }
                    else -> 1.0
                }
                val freshnessBoost = when {
                    ageMinutes <= 20.0 && effectivePushes >= 5.0 -> 1.45
                    ageMinutes <= 45.0 && effectivePushes >= 8.0 -> 1.22
                    else -> 1.0
                }
                val stalenessPenalty = if (ageHours > 24.0) 0.12 else 1.0

                ((effectivePushes + 6.0) / (ageHours + 0.30).pow(1.48)) *
                    surgeBoost * freshnessBoost * stalenessPenalty
            }

            HotRankingMode.STANDARD -> {
                val effectivePushes = article.pushScore.coerceAtLeast(1).toDouble()
                val ageHours = if (article.timestampSeconds > 0L) {
                    ((nowSec - article.timestampSeconds).coerceAtLeast(180L) / 3600.0)
                } else {
                    18.0
                }
                val stalenessPenalty = if (ageHours > 72.0) 0.15 else 1.0
                ((effectivePushes + 8.0) / (ageHours + 1.5).pow(1.15)) * stalenessPenalty
            }

            HotRankingMode.SLOW -> {
                val effectivePushes = article.pushScore.coerceAtLeast(1).toDouble()
                val ageHours = if (article.timestampSeconds > 0L) {
                    ((nowSec - article.timestampSeconds).coerceAtLeast(180L) / 3600.0)
                } else {
                    18.0
                }
                val windowFactor = when {
                    ageHours <= 24.0 -> 1.0
                    ageHours <= 36.0 -> 0.18
                    else -> 0.04
                }
                val highVolumeBoost = when {
                    effectivePushes >= 99.0 -> 1.35
                    effectivePushes >= 50.0 -> 1.15
                    else -> 1.0
                }
                ((effectivePushes + 4.0) / (ageHours + 4.0).pow(0.85)) *
                    highVolumeBoost * windowFactor
            }

            HotRankingMode.UNIFIED -> {
                val heat = kotlin.math.abs(article.pushScore).coerceAtLeast(1).toDouble()
                val ageMinutes = if (article.timestampSeconds > 0L) {
                    ((nowSec - article.timestampSeconds).coerceAtLeast(60L) / 60.0)
                } else {
                    1800.0
                }
                val ageHours = ageMinutes / 60.0

                when {
                    ageHours <= 2.0 -> {
                        val velocityPerMin = heat / ageMinutes.coerceAtLeast(2.0)
                        val surge = 1.0 + minOf(velocityPerMin * 0.60, 2.2)
                        ((heat + 5.0) / (ageHours + 0.35).pow(1.25)) * surge
                    }
                    ageHours <= 8.0 -> {
                        (heat + 6.0) / (ageHours + 1.5).pow(1.05)
                    }
                    ageHours <= 24.0 -> {
                        val highVolumeBoost = when {
                            heat >= 99.0 -> 1.30
                            heat >= 50.0 -> 1.15
                            else -> 1.0
                        }
                        ((heat + 4.0) / (ageHours + 4.0).pow(0.70)) * highVolumeBoost
                    }
                    else -> {
                        val highVolumeBoost = when {
                            heat >= 99.0 -> 1.30
                            heat >= 50.0 -> 1.15
                            else -> 1.0
                        }
                        ((heat + 4.0) / (ageHours + 4.0).pow(0.70)) * highVolumeBoost * 0.08
                    }
                }
            }
        }
    }

    fun getCachedBoardPage(board: String): BoardPage? {
        val key = "$PTT_BASE/bbs/${board.lowercase(Locale.ROOT)}/index.html"
        val entry = boardMemoryCache[key] ?: return null
        return if (System.currentTimeMillis() - entry.cachedAtMs <= MEMORY_CACHE_TTL_MS) entry.value else null
    }

    suspend fun loadBoardPage(
        board: String,
        pageUrl: String? = null,
        forceNetwork: Boolean = false
    ): BoardPage =
        withContext(Dispatchers.IO) {
            val targetUrl = pageUrl ?: "$PTT_BASE/bbs/$board/index.html"
            val cacheKey = pageUrl ?: "$PTT_BASE/bbs/${board.lowercase(Locale.ROOT)}/index.html"
            if (!forceNetwork) {
                boardMemoryCache[cacheKey]?.let { entry ->
                    if (System.currentTimeMillis() - entry.cachedAtMs <= MEMORY_CACHE_TTL_MS) {
                        return@withContext entry.value
                    }
                }
            }
            val isNewest = pageUrl == null || targetUrl.endsWith("/index.html")
            var resolvedBoard = board
            val html = if (pageUrl != null) {
                fetchHtml(targetUrl, forceNetwork = forceNetwork)
            } else {
                val candidates = linkedSetOf(
                    board,
                    board.replaceFirstChar { it.titlecase(Locale.ROOT) },
                    board.uppercase(Locale.ROOT)
                )
                var fetched: String? = null
                var lastErr: Exception? = null
                for (candidate in candidates) {
                    try {
                        fetched = fetchHtml("$PTT_BASE/bbs/$candidate/index.html", forceNetwork = forceNetwork)
                        resolvedBoard = candidate
                        break
                    } catch (e: Exception) {
                        lastErr = e
                    }
                }
                fetched ?: throw (lastErr ?: IllegalStateException("找不到看板：$board"))
            }
            val parsed = PttHtmlParser.parseBoardPage(
                boardFallback = resolvedBoard,
                html = html,
                isNewestIndex = isNewest,
                includePinnedAtTop = isNewest
            )
            boardMemoryCache[cacheKey] = CacheEntry(parsed, System.currentTimeMillis())
            parsed
        }

    suspend fun searchBoardArticles(board: String, pttQuery: String): BoardPage =
        withContext(Dispatchers.IO) {
            val encoded = URLEncoder.encode(pttQuery.trim(), "UTF-8")
            val html = fetchHtml("$PTT_BASE/bbs/$board/search?q=$encoded")
            PttHtmlParser.parseBoardPage(
                boardFallback = board,
                html = html,
                isNewestIndex = false,
                includePinnedAtTop = false
            )
        }

    fun getCachedArticleDetail(url: String): ArticleDetail? {
        val entry = articleMemoryCache[url] ?: return null
        return if (System.currentTimeMillis() - entry.cachedAtMs <= MEMORY_CACHE_TTL_MS) entry.value else null
    }

    suspend fun loadArticleDetail(
        url: String,
        boardFallback: String,
        forceNetwork: Boolean = false
    ): ArticleDetail =
        withContext(Dispatchers.IO) {
            if (!forceNetwork) {
                articleMemoryCache[url]?.let { entry ->
                    if (System.currentTimeMillis() - entry.cachedAtMs <= MEMORY_CACHE_TTL_MS) {
                        return@withContext entry.value
                    }
                }
            }
            val html = fetchHtml(url, forceNetwork = forceNetwork)
            val parsed = PttHtmlParser.parseArticleDetail(url, boardFallback, html)
            articleMemoryCache[url] = CacheEntry(parsed, System.currentTimeMillis())
            parsed
        }

    fun invalidateBoardCache(board: String) {
        val key = "$PTT_BASE/bbs/${board.trim().lowercase(Locale.ROOT)}/index.html"
        boardMemoryCache.remove(key)
    }

    fun invalidateArticleCache(url: String) {
        articleMemoryCache.remove(url)
    }

    fun clearMemoryCaches() {
        coverMetaCache.clear()
        boardMemoryCache.clear()
        articleMemoryCache.clear()
    }

    fun filterKnownBoards(
        query: String,
        hotBoards: List<BoardItem>,
        pttFavorites: List<BoardItem>
    ): List<BoardItem> {
        val q = query.trim().lowercase(Locale.ROOT)
        val merged = linkedMapOf<String, BoardItem>()
        pttFavorites.forEach { merged[it.name.lowercase(Locale.ROOT)] = it }
        hotBoards.forEach { b ->
            merged[b.name.lowercase(Locale.ROOT)] = b
        }
        PttUrlAndImageHelper.BOARD_CHINESE_NAMES.forEach { (eng, ch) ->
            if (!merged.containsKey(eng)) {
                val properName = eng.replaceFirstChar { it.titlecase(Locale.ROOT) }
                merged[eng] = BoardItem(
                    name = properName,
                    chineseTag = ch,
                    category = "看板",
                    title = "[$ch]",
                    popularityText = "",
                    popularityCount = 0,
                    url = "$PTT_BASE/bbs/$properName/index.html"
                )
            }
        }
        if (q.isEmpty()) return merged.values.toList()
        return merged.values.filter {
            it.name.lowercase(Locale.ROOT).contains(q) ||
                it.chineseTag.lowercase(Locale.ROOT).contains(q) ||
                it.title.lowercase(Locale.ROOT).contains(q)
        }
    }

    private suspend fun fetchHtml(url: String, forceNetwork: Boolean = false): String {
        var lastError: Exception? = null
        repeat(2) { attempt ->
            try {
                val builder = Request.Builder()
                    .url(url)
                    .header("User-Agent", USER_AGENT)
                    .header("Cookie", "over18=1")
                    .header("Accept-Language", "zh-TW,zh;q=0.9,en;q=0.8")
                if (forceNetwork) {
                    builder.cacheControl(CacheControl.FORCE_NETWORK)
                }
                val req = builder.build()
                httpClient.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        throw IOException("HTTP ${resp.code} for $url")
                    }
                    return resp.body?.string() ?: throw IOException("Empty response from $url")
                }
            } catch (e: Exception) {
                lastError = e
                if (attempt == 0) {
                    delay(120L)
                }
            }
        }
        throw lastError ?: IOException("Failed to fetch $url")
    }
}
