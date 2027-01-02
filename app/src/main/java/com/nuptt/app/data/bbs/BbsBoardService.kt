package com.nuptt.app.data.bbs

import com.nuptt.app.data.PttDualChannelMerger
import com.nuptt.app.data.PttUrlAndImageHelper
import com.nuptt.app.model.ArticleSummary
import com.nuptt.app.model.BoardItem
import com.nuptt.app.model.BoardPage
import kotlinx.coroutines.CancellationException
import java.util.Locale

/**
 * Board & Favorites domain parsers and live WebSocket terminal flows
 * (`fetchLiveBoardSupplement`, `fetchBbsBoardPage`, `fetchUserFavorites`, `addBoardToPttFavorites`).
 */
object BbsBoardService {

    private val FAV_ITEM_LINE_REGEX = Regex(
        """^[●>\s]*(\d+)\s+(?:[A-Za-z*=#!~-](?=\s|[ˇ~])\s*)?[ˇ~-]?\s*([A-Za-z0-9][A-Za-z0-9_\-.]{1,18})\s*(.*?)\s*([◎◯●◆Σ□◇⊕⊙])(.*)$"""
    )

    private val BBS_CURSOR_REGEX = Regex("""^bbs://([^/]+)/before/(\d+)$""")

    data class ParsedFavPage(
        val boards: List<Pair<Int, BoardItem>>,
        val folderIndices: List<Int>,
        val maxItemIndex: Int
    )

    data class LiveBoardSupplement(
        val boardName: String,
        val newArticles: List<ArticleSummary>,
        val rawRows: List<PttDualChannelMerger.BbsRawBoardRow>
    )

    fun normalizeBoardKey(boardName: String): String =
        boardName.trim().lowercase(Locale.ROOT)

    /**
     * Matches PTT's board article-list footer row across both classic (`文章選讀`) and
     * modern `pttbbs` (`文章列表  (^P)發表 (y)回應 (X)推文 (d)刪除 (→)閱讀 ...`).
     */
    fun isBoardArticleListFooter(bottomLine: String): Boolean {
        return bottomLine.contains("文章列表") ||
            bottomLine.contains("文章選讀") ||
            (bottomLine.contains("(X)推文") && bottomLine.contains("(y)回應"))
    }

    /**
     * Selects only live BBS rows strictly newer than the highest Web-matched article number
     * so boards that are already in sync perform zero redundant `Q` AID lookups.
     */
    fun selectUnmatchedBbsRowsForAidLookup(
        combinedRaw: List<PttDualChannelMerger.BbsRawBoardRow>,
        knownWeb: List<ArticleSummary>
    ): List<PttDualChannelMerger.BbsRawBoardRow> {
        val numbered = combinedRaw.filter { !it.isPinned && it.articleNumber != null }
        if (knownWeb.isEmpty()) {
            return numbered
                .sortedByDescending { it.articleNumber ?: 0 }
                .take(20)
        }

        val maxMatchedNum = numbered
            .filter { row ->
                knownWeb.any { w ->
                    w.author.equals(row.author, ignoreCase = true) &&
                        PttDualChannelMerger.titlesMatch(w.title, row.fullTitle)
                }
            }
            .maxOfOrNull { it.articleNumber ?: 0 }

        return numbered
            .filter { row ->
                val num = row.articleNumber ?: 0
                val strictlyNewer = if (maxMatchedNum != null) num > maxMatchedNum else true
                strictlyNewer && knownWeb.none { w ->
                    w.author.equals(row.author, ignoreCase = true) &&
                        PttDualChannelMerger.titlesMatch(w.title, row.fullTitle)
                }
            }
            .sortedByDescending { it.articleNumber ?: 0 }
            .take(5)
    }

    fun buildBbsPaginationCursor(board: String, beforeArticleNum: Int): String =
        "bbs://$board/before/$beforeArticleNum"

    fun parseBbsPaginationCursor(cursorUrl: String?): Pair<String, Int>? {
        if (cursorUrl.isNullOrBlank()) return null
        val m = BBS_CURSOR_REGEX.matchEntire(cursorUrl.trim()) ?: return null
        val board = m.groupValues[1]
        val beforeNum = m.groupValues[2].toIntOrNull() ?: return null
        return board to beforeNum
    }

    fun parseFavoriteScreen(screenText: String): ParsedFavPage {
        val boards = mutableListOf<Pair<Int, BoardItem>>()
        val folders = mutableListOf<Int>()
        var maxIdx = 0

        for (rawLine in screenText.lines()) {
            val line = rawLine.trimEnd()
            if (line.isBlank()) continue
            if (line.startsWith("【") || line.startsWith("[←]") || (line.contains("瀏覽") && line.contains("選擇"))) {
                continue
            }

            val sepMatch = Regex("""^[●>\s]*(\d+)\s+-{4,}""").find(line)
            if (sepMatch != null) {
                val idx = sepMatch.groupValues[1].toIntOrNull() ?: 0
                if (idx > maxIdx) maxIdx = idx
                continue
            }

            val m = FAV_ITEM_LINE_REGEX.find(line) ?: continue
            val index = m.groupValues[1].toIntOrNull() ?: continue
            if (index > maxIdx) maxIdx = index

            val nameOrId = m.groupValues[2].trim()
            if (nameOrId.all { it == '-' }) continue

            val category = m.groupValues[3].trim()
            val marker = m.groupValues[4]
            val tail = m.groupValues[5].trim()

            if (marker == "◆" || category == "目錄") {
                folders.add(index)
                continue
            }

            val popMatch = Regex("""^(.*?)\s+(爆!|爆|HOT|\d{1,5})(?:\s+[A-Za-z0-9_/|\-]+)?\s*$""").find(tail)
            val rawTitle = (popMatch?.groupValues?.get(1) ?: tail).trim()
            val popRaw = popMatch?.groupValues?.get(2)?.removeSuffix("!") ?: ""
            val popCount = when {
                popRaw == "爆" -> 10000
                popRaw.equals("HOT", true) -> 2000
                else -> popRaw.toIntOrNull() ?: 0
            }

            boards.add(
                index to BoardItem(
                    name = nameOrId,
                    chineseTag = PttUrlAndImageHelper.resolveBoardLabel(nameOrId, rawTitle),
                    category = category,
                    title = rawTitle,
                    popularityText = popRaw,
                    popularityCount = popCount,
                    url = "https://www.ptt.cc/bbs/$nameOrId/index.html"
                )
            )
        }

        return ParsedFavPage(
            boards = boards,
            folderIndices = folders,
            maxItemIndex = maxIdx
        )
    }

    suspend fun fetchLiveBoardSupplement(
        session: BbsWsSession,
        board: String,
        isCancelled: () -> Boolean,
        awaitWebArticles: suspend () -> List<ArticleSummary>
    ): LiveBoardSupplement {
        if (isCancelled()) throw CancellationException("Layer popped")
        val resolvedBoard = session.ensureInBoardArticleList(board)

        val seqEnd = session.updateSequence()
        session.send("\u001B[4~")
        session.waitForScreenSettled(afterSequence = seqEnd, quietMs = 95L, maxWaitMs = 700L)
        val bottomScreen = session.snapshot()
        val bottomRows = PttDualChannelMerger.parseBbsBoardRows(bottomScreen)

        val knownWeb = awaitWebArticles()
        val prevRows = if (knownWeb.isEmpty()) {
            val seqPgUp = session.updateSequence()
            session.send("\u001B[5~")
            session.waitForScreenSettled(afterSequence = seqPgUp, quietMs = 95L, maxWaitMs = 650L)
            val rows = PttDualChannelMerger.parseBbsBoardRows(session.snapshot())

            val seqRestore = session.updateSequence()
            session.send("\u001B[4~")
            session.waitForScreenSettled(afterSequence = seqRestore, quietMs = 80L, maxWaitMs = 500L)
            rows
        } else {
            emptyList()
        }

        val combinedRaw = (prevRows + bottomRows)
            .distinctBy { "${it.isPinned}_${it.articleNumber}_${it.author}_${it.fullTitle}" }

        val unmatchedNewestNumbered = selectUnmatchedBbsRowsForAidLookup(combinedRaw, knownWeb)
        val boardLabel = PttUrlAndImageHelper.resolveBoardLabel(resolvedBoard)
        val newSummaries = mutableListOf<ArticleSummary>()

        for (row in unmatchedNewestNumbered) {
            if (isCancelled()) break
            val num = row.articleNumber ?: continue
            queryRowAidSummary(session, resolvedBoard, boardLabel, row, num, timeoutMs = 950L)?.let {
                newSummaries.add(it)
            }
        }

        return LiveBoardSupplement(
            boardName = resolvedBoard,
            newArticles = newSummaries,
            rawRows = combinedRaw
        )
    }

    suspend fun fetchBbsBoardPage(
        session: BbsWsSession,
        board: String,
        beforeArticleNum: Int?,
        isCancelled: () -> Boolean
    ): BoardPage {
        if (isCancelled()) throw CancellationException("Layer popped")
        val resolvedBoard = session.ensureInBoardArticleList(board)

        val rawRows = if (beforeArticleNum == null) {
            val seqEnd = session.updateSequence()
            session.send("\u001B[4~")
            session.waitForScreenSettled(afterSequence = seqEnd, quietMs = 95L, maxWaitMs = 750L)
            PttDualChannelMerger.parseBbsBoardRows(session.snapshot())
        } else {
            val targetNum = (beforeArticleNum - 1).coerceAtLeast(1)
            val seqJump = session.updateSequence()
            session.send("$targetNum\r")
            session.waitForScreenSettled(afterSequence = seqJump, quietMs = 95L, maxWaitMs = 750L)
            var rows = PttDualChannelMerger.parseBbsBoardRows(session.snapshot())
                .filter { !it.isPinned && it.articleNumber != null && it.articleNumber < beforeArticleNum }
            if (rows.size < 10 && targetNum > 1) {
                val seqPgUp = session.updateSequence()
                session.send("\u001B[5~")
                session.waitForScreenSettled(afterSequence = seqPgUp, quietMs = 95L, maxWaitMs = 700L)
                val prevRows = PttDualChannelMerger.parseBbsBoardRows(session.snapshot())
                    .filter { !it.isPinned && it.articleNumber != null && it.articleNumber < beforeArticleNum }
                rows = (prevRows + rows).distinctBy { it.articleNumber }
            }
            rows
        }

        val numberedRows = rawRows
            .filter { !it.isPinned && it.articleNumber != null }
            .distinctBy { it.articleNumber }
            .sortedByDescending { it.articleNumber }
            .take(16)

        val boardLabel = PttUrlAndImageHelper.resolveBoardLabel(resolvedBoard)
        val summaries = mutableListOf<ArticleSummary>()

        for (row in numberedRows) {
            if (isCancelled()) break
            val num = row.articleNumber ?: continue
            queryRowAidSummary(session, resolvedBoard, boardLabel, row, num, timeoutMs = 900L)?.let {
                summaries.add(it)
            }
        }

        val minNum = numberedRows.minOfOrNull { it.articleNumber ?: Int.MAX_VALUE }
        val nextCursor = if (minNum != null && minNum > 1 && minNum < Int.MAX_VALUE) {
            buildBbsPaginationCursor(resolvedBoard, minNum)
        } else null

        return BoardPage(
            board = resolvedBoard,
            articles = summaries.distinctBy { it.url },
            prevPageUrl = nextCursor,
            newestPageUrl = "https://www.ptt.cc/bbs/$resolvedBoard/index.html"
        )
    }

    private suspend fun queryRowAidSummary(
        session: BbsWsSession,
        resolvedBoard: String,
        boardLabel: String,
        row: PttDualChannelMerger.BbsRawBoardRow,
        num: Int,
        timeoutMs: Long
    ): ArticleSummary? {
        val seqQ = session.updateSequence()
        session.send("$num\rQ")
        val popupScreen = session.waitForAny(
            tokens = listOf("文章代碼(AID):", "請按任意鍵繼續"),
            afterSequence = seqQ,
            timeoutMs = timeoutMs
        )
        val aidAndUrl = PttDualChannelMerger.parseAidPopup(popupScreen, resolvedBoard)
        val seqDismiss = session.updateSequence()
        session.send(" ")
        session.waitForBottomPredicate(afterSequence = seqDismiss, timeoutMs = 450L) {
            isBoardArticleListFooter(it)
        }

        val (aid, url) = aidAndUrl ?: return null
        return ArticleSummary(
            id = PttUrlAndImageHelper.extractArticleId(url),
            aid = aid,
            board = resolvedBoard,
            boardLabel = boardLabel,
            category = row.category,
            cleanTitle = row.cleanTitle,
            title = row.fullTitle,
            author = row.author,
            dateText = row.dateText,
            mark = row.mark,
            isPinned = false,
            timestampSeconds = PttUrlAndImageHelper.extractTimestampSeconds(url),
            pushText = row.pushText,
            pushScore = row.pushScore,
            url = url
        )
    }

    suspend fun fetchUserFavorites(session: BbsWsSession): List<BoardItem> {
        session.returnToMainMenu()
        val seqBeforeF = session.updateSequence()
        session.send("F\r")
        val entryScreen = session.waitForAny(
            tokens = listOf("看板列表", "我的最愛", "請按任意鍵繼續"),
            afterSequence = seqBeforeF,
            timeoutMs = 6000L
        )
        if (entryScreen.contains("請按任意鍵繼續")) {
            val seqAck = session.updateSequence()
            session.send(" ")
            session.waitForScreenSettled(afterSequence = seqAck, quietMs = 300L, maxWaitMs = 2500L)
        } else {
            session.waitForScreenSettled(afterSequence = seqBeforeF, quietMs = 300L, maxWaitMs = 2500L)
        }

        val seqHome = session.updateSequence()
        session.send("\u001B[1~")
        session.waitForScreenSettled(afterSequence = seqHome, quietMs = 220L, maxWaitMs = 1500L)

        val rootResult = scanCurrentBoardListAllPages(session)
        val allBoards = mutableListOf<BoardItem>()
        allBoards.addAll(rootResult.first)

        for (folderIdx in rootResult.second) {
            val seqJump = session.updateSequence()
            session.send("$folderIdx\r")
            session.waitForScreenSettled(afterSequence = seqJump, quietMs = 180L, maxWaitMs = 1200L)

            val seqEnter = session.updateSequence()
            session.send("\u001B[C")
            session.waitForScreenSettled(afterSequence = seqEnter, quietMs = 260L, maxWaitMs = 2200L)

            val seqSubHome = session.updateSequence()
            session.send("\u001B[1~")
            session.waitForScreenSettled(afterSequence = seqSubHome, quietMs = 200L, maxWaitMs = 1200L)

            val (subBoards, _) = scanCurrentBoardListAllPages(session)
            allBoards.addAll(subBoards)

            val seqBack = session.updateSequence()
            session.send("\u001B[D")
            session.waitForScreenSettled(afterSequence = seqBack, quietMs = 250L, maxWaitMs = 2000L)
        }

        return allBoards.distinctBy { it.name.lowercase(Locale.ROOT) }
    }

    suspend fun addBoardToPttFavorites(
        session: BbsWsSession,
        markCommitted: () -> Unit,
        cleanBoard: String
    ): List<BoardItem> {
        session.returnToMainMenu()
        val seqF = session.updateSequence()
        session.send("F\r")
        session.waitForAny(listOf("我的最愛", "看板列表"), afterSequence = seqF, timeoutMs = 5000L)
        session.waitForScreenSettled(afterSequence = seqF, quietMs = 260L, maxWaitMs = 2000L)

        val seqA = session.updateSequence()
        session.send("a")
        session.waitForAny(listOf("請輸入看板名稱", "看板名稱"), afterSequence = seqA, timeoutMs = 3500L)

        markCommitted()
        val seqInput = session.updateSequence()
        session.send("$cleanBoard\r")
        session.waitForScreenSettled(afterSequence = seqInput, quietMs = 320L, maxWaitMs = 2000L)

        val seqHome = session.updateSequence()
        session.send("\u001B[1~")
        session.waitForScreenSettled(afterSequence = seqHome, quietMs = 220L, maxWaitMs = 1500L)

        return scanCurrentBoardListAllPages(session).first
            .distinctBy { it.name.lowercase(Locale.ROOT) }
    }

    private suspend fun scanCurrentBoardListAllPages(
        session: BbsWsSession
    ): Pair<List<BoardItem>, List<Int>> {
        val indexedBoards = linkedMapOf<Int, BoardItem>()
        val folderIndices = linkedSetOf<Int>()
        var highestIndexSeen = 0

        for (pageStep in 0 until 30) {
            val screen = session.snapshot()
            val page = parseFavoriteScreen(screen)
            for ((idx, item) in page.boards) {
                indexedBoards[idx] = item
            }
            folderIndices.addAll(page.folderIndices)

            if (pageStep > 0 && page.maxItemIndex <= highestIndexSeen) {
                break
            }
            if (page.maxItemIndex > highestIndexSeen) {
                highestIndexSeen = page.maxItemIndex
            }
            if (page.maxItemIndex == 0) {
                break
            }

            val seqBeforePgDn = session.updateSequence()
            session.send("\u001B[6~")
            session.waitForScreenSettled(afterSequence = seqBeforePgDn, quietMs = 260L, maxWaitMs = 2200L)
        }

        val ordered = indexedBoards.entries
            .sortedBy { it.key }
            .map { it.value }
        return ordered to folderIndices.sorted()
    }
}
