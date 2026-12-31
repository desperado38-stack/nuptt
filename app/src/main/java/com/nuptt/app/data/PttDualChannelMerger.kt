package com.nuptt.app.data

import com.nuptt.app.model.ArticleBlock
import com.nuptt.app.model.ArticleDetail
import com.nuptt.app.model.ArticleSummary
import com.nuptt.app.model.BoardPage
import com.nuptt.app.model.PttMailDetail
import com.nuptt.app.model.PushComment
import java.util.Locale

/**
 * Parses PTT BBS VT100 terminal screens (board article list & article reader) and merges
 * live PTT BBS data with Web HTML data so both channels complement each other:
 * - Web provides instant unauthenticated browsing, full untruncated titles/URLs, and ANSI HTML spans.
 * - Live PTT BBS provides zero-lag brand-new articles (even before Web exports HTML) and real-time pushes.
 */
object PttDualChannelMerger {

    private val BOARD_HEADER_REGEX = Regex("""看板《([^》]+)》""")

    private val BBS_BOARD_ROW_REGEX = Regex(
        """^[●>\s]*(\d+|★)\s+([+~mMsS!=*]?)\s*(爆|XX|X\d|\d{1,2})?(\s[1-9]/\d{2}|1[0-2]/\d{2})\s+([A-Za-z0-9_.\-]+)\s+(?:(□|R:|轉|◇)\s*)?(.*)$"""
    )

    private val READER_STATUS_REGEX = Regex(
        """瀏覽\s*第\s*([\d,]+)\s*/\s*([\d,]+)\s*頁\s*\(\s*(\d+)%\).*?第\s*([\d,]+)\s*[~～\-]\s*([\d,]+)\s*行"""
    )

    private val READER_LINE_RANGE_REGEX = Regex(
        """第\s*([\d,]+)\s*[~～\-]\s*([\d,]+)\s*行"""
    )

    private val READER_SIMPLE_PCT_REGEX = Regex("""\(\s*(\d+)%\)""")

    private val BBS_PUSH_LINE_REGEX = Regex(
        """^(推|噓|→)\s+([A-Za-z0-9_]+)\s*:\s?(.*?)(?:\s+(\d{1,3}(?:\.\d{1,3}){3}))?\s+(\d{2}/\d{2}(?:\s+\d{2}:\d{2})?)\s*$"""
    )

    private val AID_QUERY_REGEX = Regex("""文章代碼\(AID\):\s*(#[A-Za-z0-9_\-]{8})""")
    private val URL_QUERY_REGEX = Regex("""(https://www\.ptt\.cc/bbs/[A-Za-z0-9_.\-]+/[MG]\.\d+\.A\.[0-9A-Fa-f]{3}\.html)""")

    data class BbsRawBoardRow(
        val articleNumber: Int?, // null for bottom-pinned '★'
        val isPinned: Boolean,
        val mark: String,
        val pushText: String,
        val pushScore: Int,
        val dateText: String,
        val author: String,
        val fullTitle: String,
        val category: String,
        val cleanTitle: String
    )

    data class ReaderStatus(
        val currentPage: Int,
        val totalPages: Int,
        val percent: Int,
        val startLine: Int,
        val endLine: Int,
        val isFallbackPct: Boolean = false
    )

    data class BbsArticleResult(
        val detail: ArticleDetail,
        val isCompleteAllPushes: Boolean
    )

    fun extractCurrentBoardFromHeader(screenText: String): String? {
        val firstLine = screenText.lineSequence().firstOrNull().orEmpty()
        return BOARD_HEADER_REGEX.find(firstLine)?.groupValues?.get(1)?.trim()
    }

    fun parseAidPopup(screenText: String, board: String): Pair<String, String>? {
        val aid = AID_QUERY_REGEX.find(screenText)?.groupValues?.get(1) ?: return null
        val url = URL_QUERY_REGEX.find(screenText)?.groupValues?.get(1)
            ?: PttUrlAndImageHelper.aidToUrl(board, aid)
            ?: return null
        return aid to url
    }

    fun parseBbsBoardRows(screenText: String): List<BbsRawBoardRow> {
        val rows = mutableListOf<BbsRawBoardRow>()
        val lines = screenText.lines()
        for (i in lines.indices) {
            // Skip top 3 header rows and bottom status row if full 24-row screen
            if (lines.size >= 24 && (i < 3 || i >= 23)) continue
            val line = lines[i].trimEnd()
            if (line.isBlank()) continue

            val m = BBS_BOARD_ROW_REGEX.matchEntire(line) ?: continue
            val numOrStar = m.groupValues[1]
            val rawMark = m.groupValues[2].uppercase(Locale.ROOT)
            val pushText = m.groupValues[3].trim()
            val dateText = m.groupValues[4].trim()
            val author = m.groupValues[5].trim()
            val prefix = m.groupValues[6].trim()
            val rawBodyTitle = m.groupValues[7].trim()

            if (author == "-" ||
                rawBodyTitle.isEmpty() ||
                rawBodyTitle.startsWith("(本文已被刪除)") ||
                rawBodyTitle.startsWith("(已被")
            ) {
                continue
            }

            val normalizedTitle = when {
                prefix == "R:" && !rawBodyTitle.startsWith("Re:", ignoreCase = true) -> "Re: $rawBodyTitle"
                prefix == "轉" && !rawBodyTitle.startsWith("Fw:", ignoreCase = true) -> "Fw: $rawBodyTitle"
                else -> rawBodyTitle
            }
            val (category, cleanTitle) = PttUrlAndImageHelper.splitCategoryAndTitle(normalizedTitle)
            val isPinned = numOrStar == "★"
            val articleNum = if (isPinned) null else numOrStar.toIntOrNull()
            val cleanMark = if (rawMark == "M" || rawMark == "S" || rawMark == "!") rawMark else ""

            rows.add(
                BbsRawBoardRow(
                    articleNumber = articleNum,
                    isPinned = isPinned,
                    mark = cleanMark,
                    pushText = pushText,
                    pushScore = PttUrlAndImageHelper.parsePushScore(pushText),
                    dateText = dateText,
                    author = author,
                    fullTitle = normalizedTitle,
                    category = category,
                    cleanTitle = cleanTitle
                )
            )
        }
        return rows
    }

    fun parseReaderStatus(bottomLine: String): ReaderStatus? {
        READER_STATUS_REGEX.find(bottomLine)?.let { m ->
            return ReaderStatus(
                currentPage = m.groupValues[1].replace(",", "").toIntOrNull() ?: 1,
                totalPages = m.groupValues[2].replace(",", "").toIntOrNull() ?: 1,
                percent = m.groupValues[3].toIntOrNull() ?: 100,
                startLine = m.groupValues[4].replace(",", "").toIntOrNull() ?: 1,
                endLine = m.groupValues[5].replace(",", "").toIntOrNull() ?: 23,
                isFallbackPct = false
            )
        }
        val pctMatch = READER_SIMPLE_PCT_REGEX.find(bottomLine)
        READER_LINE_RANGE_REGEX.find(bottomLine)?.let { rangeMatch ->
            val start = rangeMatch.groupValues[1].replace(",", "").toIntOrNull() ?: 1
            val end = rangeMatch.groupValues[2].replace(",", "").toIntOrNull() ?: (start + 22)
            val pct = pctMatch?.groupValues?.get(1)?.toIntOrNull() ?: 100
            val curPage = ((start - 1) / 22) + 1
            // pmore.c omits `/allpages` when the file is huge (`瀏覽 第 1 頁 (  1%) 目前顯示: 第 01~23 行`).
            // Estimate totalPages from percent so `curPage = 1, pct = 1` never looks like a 1-page post!
            val estTotalPages = if (pct >= 100) {
                curPage
            } else {
                maxOf(curPage + 1, (curPage * 100) / pct.coerceAtLeast(1))
            }
            return ReaderStatus(
                currentPage = curPage,
                totalPages = estTotalPages,
                percent = pct,
                startLine = start,
                endLine = end,
                isFallbackPct = false
            )
        }
        pctMatch?.let { m ->
            val pct = m.groupValues[1].toIntOrNull() ?: 100
            return ReaderStatus(
                currentPage = 1,
                totalPages = if (pct >= 100) 1 else 2,
                percent = pct,
                startLine = 1,
                endLine = 23,
                isFallbackPct = true
            )
        }
        return null
    }

    /**
     * Captures all content rows from a 24-row PTT `pmore` viewport into [lineMap] keyed by
     * 1-based file line number.
     *
     * Crucial `pmore.c` detail:
     * When the article header is visible (`startLine <= 3`), `pmore` injects a synthetic
     * `────────` separator row right after the 3rd header line (`時間: ...`), so file lines
     * `1..N` occupy `N + 1` screen rows (`rows[0..N]`). Simply reading `endLine - startLine + 1`
     * rows would drop `rows[N]` — i.e. the very last line / newest push!
     * Long wrapped lines can also push the final row past `endLine - startLine + 1`, so when
     * `percent >= 100` we always capture through the last non-blank content row.
     */
    fun captureReaderViewport(
        screenText: String,
        lineMap: MutableMap<Int, String>
    ): ReaderStatus? {
        val rows = screenText.lines()
        if (rows.isEmpty()) return null
        val bottom = rows.last()
        val status = parseReaderStatus(bottom) ?: return null
        val maxViewportRows = (rows.size - 1).coerceAtLeast(0)
        if (maxViewportRows == 0) return status

        // Percentage-only fallback has no reliable line numbers: append after existing lines
        // instead of overwriting captured head rows (keys 1..23).
        if (status.isFallbackPct && lineMap.isNotEmpty()) {
            val lastNonBlankRow = (0 until maxViewportRows).lastOrNull { rows[it].isNotBlank() } ?: return status
            val existingSet = lineMap.values.toHashSet()
            var nextKey = (lineMap.keys.maxOrNull() ?: 0) + 1
            for (r in 0..lastNonBlankRow) {
                val line = rows[r]
                if (line.isNotBlank() && !existingSet.contains(line)) {
                    lineMap[nextKey++] = line
                }
            }
            return status
        }

        val sepRowIdx = if (status.startLine <= 3 && !status.isFallbackPct) {
            (0 until minOf(5, maxViewportRows)).firstOrNull { r ->
                val trimmed = rows[r].trim()
                trimmed.length >= 20 && trimmed.all { it == '─' || it == '-' }
            }
        } else {
            null
        }

        val expectedRows = (status.endLine - status.startLine + 1) + (if (sepRowIdx != null) 1 else 0)
        val lastNonBlankRow = (0 until maxViewportRows).lastOrNull { rows[it].isNotBlank() } ?: -1
        val captureCount = if (status.percent >= 100 && lastNonBlankRow + 1 > expectedRows) {
            minOf(lastNonBlankRow + 1, maxViewportRows)
        } else {
            expectedRows.coerceIn(1, maxViewportRows)
        }

        for (r in 0 until captureCount) {
            // Align BOTH header page (with synthetic separator row) and body pages (no separator)
            // to exact 1-based file line numbers so multi-page overlap merges with zero duplication:
            // - Page 1 (`startLine = 1`, `sepRowIdx = 3`): r=0..3 -> keys 0..3; r=4..22 -> keys 4..22
            // - Page 2+ (`startLine = 8`, `sepRowIdx = null`): r=0..22 -> keys 8..30
            val key = if (sepRowIdx != null) status.startLine + r - 1 else status.startLine + r
            lineMap[key] = rows[r]
        }
        return status
    }

    /**
     * Parses ordered article lines captured from PTT BBS VT100 reader into an [ArticleDetail].
     */
    fun parseBbsArticleLines(
        url: String,
        boardFallback: String,
        aidFallback: String?,
        orderedLines: List<String>
    ): ArticleDetail {
        val id = PttUrlAndImageHelper.extractArticleId(url)
        val aid = aidFallback ?: PttUrlAndImageHelper.filenameToAid(id)

        var author = ""
        var board = boardFallback
        var title = ""
        var postTime = ""

        val blocks = mutableListOf<ArticleBlock>()
        val originLines = mutableListOf<String>()
        val pushes = mutableListOf<PushComment>()
        val seenImages = mutableSetOf<String>()
        val seenYoutube = mutableSetOf<String>()

        var headerFinished = false
        for ((lineIdx, rawLine) in orderedLines.withIndex()) {
            val trimmed = rawLine.trimEnd()
            val leading = trimmed.trimStart()

            // Parse top 4 PTT BBS header lines (" 作者  FunXin (...)   看板  Gossiping")
            if (!headerFinished && lineIdx <= 4) {
                if (leading.startsWith("作者 ")) {
                    val boardSplit = leading.indexOf("看板 ")
                    if (boardSplit > 0) {
                        author = leading.substring(2, boardSplit).trim()
                        val bVal = leading.substring(boardSplit + 2).trim()
                        if (bVal.isNotEmpty()) board = bVal
                    } else {
                        author = leading.removePrefix("作者").trim()
                    }
                    continue
                }
                if (leading.startsWith("標題 ")) {
                    title = leading.removePrefix("標題").trim()
                    continue
                }
                if (leading.startsWith("時間 ")) {
                    postTime = leading.removePrefix("時間").trim()
                    continue
                }
                if (leading.all { it == '─' || it == '-' } && leading.length >= 20) {
                    headerFinished = true
                    continue
                }
            }
            headerFinished = true

            // Check push comment line first
            val pushMatch = BBS_PUSH_LINE_REGEX.matchEntire(trimmed)
            if (pushMatch != null) {
                val tag = pushMatch.groupValues[1]
                val userId = pushMatch.groupValues[2]
                val content = pushMatch.groupValues[3].trim()
                val ip = pushMatch.groupValues[4].trim()
                val dateTime = pushMatch.groupValues[5].trim()
                val pushImgs = PttUrlAndImageHelper.extractUrlsFromText(content)
                    .mapNotNull { PttUrlAndImageHelper.normalizeImageUrl(it) }
                    .distinct()
                pushes.add(
                    PushComment(
                        floor = pushes.size + 1,
                        tag = tag,
                        userId = userId,
                        content = content,
                        dateTimeText = dateTime,
                        ipText = ip,
                        imageUrls = pushImgs
                    )
                )
                continue
            }

            if (leading.startsWith("※ 發信站:") ||
                leading.startsWith("※ 文章網址:") ||
                leading.startsWith("※ 編輯:") ||
                leading.startsWith("※ 轉錄者:")
            ) {
                originLines.add(leading)
                continue
            }
            if (leading == "--") continue

            val urls = PttUrlAndImageHelper.extractUrlsFromText(trimmed)
            if (urls.isNotEmpty()) {
                val remaining = trimmed.replace(Regex("""https?://[^\s<>"']+"""), "").trim()
                if (remaining.isNotEmpty()) {
                    val isQuote = remaining.startsWith(":") || remaining.startsWith("※ 引述")
                    blocks.add(ArticleBlock.TextLine(remaining, isQuote = isQuote))
                }
                for (u in urls) {
                    val img = PttUrlAndImageHelper.normalizeImageUrl(u)
                    val yt = if (img == null) PttUrlAndImageHelper.extractYoutubeVideoId(u) else null
                    blocks.add(ArticleBlock.ExternalLink(u))
                    if (img != null && seenImages.add(img)) {
                        blocks.add(ArticleBlock.InlineImage(img, PttUrlAndImageHelper.toThumbnailUrl(img)))
                    } else if (yt != null && seenYoutube.add(yt)) {
                        blocks.add(ArticleBlock.YoutubePreview(yt, u, PttUrlAndImageHelper.youtubeThumbnailUrl(yt)))
                    }
                }
            } else {
                val isQuote = leading.startsWith(":") || leading.startsWith("※ 引述")
                blocks.add(ArticleBlock.TextLine(trimmed, isQuote = isQuote))
            }
        }

        while (blocks.firstOrNull().let { it is ArticleBlock.TextLine && it.text.isBlank() }) {
            blocks.removeAt(0)
        }
        while (blocks.lastOrNull().let { it is ArticleBlock.TextLine && it.text.isBlank() }) {
            blocks.removeAt(blocks.lastIndex)
        }

        val cleanAuthor = author.ifEmpty { "未知作者" }
        return ArticleDetail(
            id = id,
            aid = aid,
            board = board,
            boardLabel = PttUrlAndImageHelper.resolveBoardLabel(board),
            title = title.ifEmpty { "(無標題)" },
            author = cleanAuthor,
            authorId = PttUrlAndImageHelper.extractAuthorId(cleanAuthor),
            postTime = postTime,
            url = url,
            blocks = blocks,
            originLines = originLines,
            pushes = pushes
        )
    }

    /**
     * Parses plain edited article body text into [ArticleBlock] items (text, quotes, inline images,
     * YouTube previews, links) so editing an article reflects instantaneously in the reader even
     * while Cloudflare still serves stale `max-age=900s` Web HTML.
     */
    fun parsePlainBodyToBlocks(body: String): List<ArticleBlock> {
        val blocks = mutableListOf<ArticleBlock>()
        val seenImages = mutableSetOf<String>()
        val seenYoutube = mutableSetOf<String>()

        for (rawLine in body.replace("\r\n", "\n").lines()) {
            val trimmed = rawLine.trimEnd()
            val leading = trimmed.trimStart()
            val urls = PttUrlAndImageHelper.extractUrlsFromText(trimmed)
            if (urls.isNotEmpty()) {
                val remaining = trimmed.replace(Regex("""https?://[^\s<>"']+"""), "").trim()
                if (remaining.isNotEmpty()) {
                    val isQuote = remaining.startsWith(":") || remaining.startsWith("※ 引述")
                    blocks.add(ArticleBlock.TextLine(remaining, isQuote = isQuote))
                }
                for (u in urls) {
                    val img = PttUrlAndImageHelper.normalizeImageUrl(u)
                    val yt = if (img == null) PttUrlAndImageHelper.extractYoutubeVideoId(u) else null
                    blocks.add(ArticleBlock.ExternalLink(u))
                    if (img != null && seenImages.add(img)) {
                        blocks.add(ArticleBlock.InlineImage(img, PttUrlAndImageHelper.toThumbnailUrl(img)))
                    } else if (yt != null && seenYoutube.add(yt)) {
                        blocks.add(ArticleBlock.YoutubePreview(yt, u, PttUrlAndImageHelper.youtubeThumbnailUrl(yt)))
                    }
                }
            } else {
                val isQuote = leading.startsWith(":") || leading.startsWith("※ 引述")
                blocks.add(ArticleBlock.TextLine(trimmed, isQuote = isQuote))
            }
        }
        while (blocks.firstOrNull().let { it is ArticleBlock.TextLine && it.text.isBlank() }) {
            blocks.removeAt(0)
        }
        while (blocks.lastOrNull().let { it is ArticleBlock.TextLine && it.text.isBlank() }) {
            blocks.removeAt(blocks.lastIndex)
        }
        return blocks
    }

    /**
     * Parses ordered private mail lines captured from PTT BBS VT100 `pmore` reader into a [PttMailDetail].
     */
    fun parseBbsMailLines(
        mailIndex: Int,
        fallbackSender: String,
        fallbackTitle: String,
        orderedLines: List<String>
    ): PttMailDetail {
        var sender = ""
        var title = ""
        var sentTime = ""

        val blocks = mutableListOf<ArticleBlock>()
        val originLines = mutableListOf<String>()
        val rawBodyLines = mutableListOf<String>()
        val seenImages = mutableSetOf<String>()
        val seenYoutube = mutableSetOf<String>()

        var headerFinished = false
        for ((lineIdx, rawLine) in orderedLines.withIndex()) {
            val trimmed = rawLine.trimEnd()
            val leading = trimmed.trimStart()

            if (!headerFinished && lineIdx <= 4) {
                if (leading.startsWith("作者 ")) {
                    sender = leading.removePrefix("作者").trim()
                    continue
                }
                if (leading.startsWith("標題 ")) {
                    title = leading.removePrefix("標題").trim()
                    continue
                }
                if (leading.startsWith("時間 ")) {
                    sentTime = leading.removePrefix("時間").trim()
                    continue
                }
                if (leading.all { it == '─' || it == '-' } && leading.length >= 20) {
                    headerFinished = true
                    continue
                }
            }
            headerFinished = true

            if (leading.startsWith("※ 發信站:") ||
                leading.startsWith("※ 文章網址:") ||
                leading.startsWith("※ 編輯:") ||
                leading.startsWith("※ 轉錄者:")
            ) {
                originLines.add(leading)
                continue
            }
            if (leading == "--") continue

            rawBodyLines.add(trimmed)

            val urls = PttUrlAndImageHelper.extractUrlsFromText(trimmed)
            if (urls.isNotEmpty()) {
                val remaining = trimmed.replace(Regex("""https?://[^\s<>"']+"""), "").trim()
                if (remaining.isNotEmpty()) {
                    val isQuote = remaining.startsWith(":") || remaining.startsWith("※ 引述")
                    blocks.add(ArticleBlock.TextLine(remaining, isQuote = isQuote))
                }
                for (u in urls) {
                    val img = PttUrlAndImageHelper.normalizeImageUrl(u)
                    val yt = if (img == null) PttUrlAndImageHelper.extractYoutubeVideoId(u) else null
                    blocks.add(ArticleBlock.ExternalLink(u))
                    if (img != null && seenImages.add(img)) {
                        blocks.add(ArticleBlock.InlineImage(img, PttUrlAndImageHelper.toThumbnailUrl(img)))
                    } else if (yt != null && seenYoutube.add(yt)) {
                        blocks.add(ArticleBlock.YoutubePreview(yt, u, PttUrlAndImageHelper.youtubeThumbnailUrl(yt)))
                    }
                }
            } else {
                val isQuote = leading.startsWith(":") || leading.startsWith("※ 引述")
                blocks.add(ArticleBlock.TextLine(trimmed, isQuote = isQuote))
            }
        }

        while (blocks.firstOrNull().let { it is ArticleBlock.TextLine && it.text.isBlank() }) {
            blocks.removeAt(0)
        }
        while (blocks.lastOrNull().let { it is ArticleBlock.TextLine && it.text.isBlank() }) {
            blocks.removeAt(blocks.lastIndex)
        }

        val cleanSender = sender.ifEmpty { fallbackSender.ifEmpty { "未知寄件人" } }
        return PttMailDetail(
            index = mailIndex,
            sender = cleanSender,
            senderId = PttUrlAndImageHelper.extractAuthorId(cleanSender),
            title = title.ifEmpty { fallbackTitle.ifEmpty { "(無標題)" } },
            sentTime = sentTime,
            blocks = blocks,
            originLines = originLines,
            rawBodyText = rawBodyLines.joinToString("\n").trim()
        )
    }

    /**
     * Merges Web board page + live PTT BBS board supplement:
     * 1. Prepends brand-new PTT BBS articles (not yet exported to Web HTML) right after pinned posts.
     * 2. Updates push counts (`pushText` / `pushScore`) on Web articles with fresher live BBS counts.
     */
    fun mergeBoardPage(
        webPage: BoardPage?,
        bbsNewArticles: List<ArticleSummary>,
        bbsRawRows: List<BbsRawBoardRow>,
        boardFallback: String
    ): BoardPage {
        if (webPage == null) {
            return BoardPage(
                board = boardFallback,
                articles = bbsNewArticles.distinctBy { it.url },
                prevPageUrl = null,
                newestPageUrl = "https://www.ptt.cc/bbs/$boardFallback/index.html"
            )
        }

        val updatedWebArticles = webPage.articles.map { webArt ->
            // Match against live BBS row by AID/URL first, or (author + title prefix)
            val matchedBbsSummary = bbsNewArticles.firstOrNull {
                it.url == webArt.url || (it.aid != null && it.aid == webArt.aid)
            }
            val matchedRaw = bbsRawRows.lastOrNull { row ->
                row.isPinned == webArt.isPinned &&
                    row.author.equals(webArt.author, ignoreCase = true) &&
                    titlesMatch(webArt.title, row.fullTitle)
            }
            val livePushText = matchedBbsSummary?.pushText ?: matchedRaw?.pushText
            val livePushScore = matchedBbsSummary?.pushScore ?: matchedRaw?.pushScore
            if (livePushText != null && livePushScore != null &&
                (livePushText != webArt.pushText && livePushText.isNotEmpty())
            ) {
                webArt.copy(pushText = livePushText, pushScore = livePushScore)
            } else {
                webArt
            }
        }

        val existingUrls = updatedWebArticles.map { it.url }.toHashSet()
        val existingAids = updatedWebArticles.mapNotNull { it.aid }.toHashSet()
        val trulyNewFromBbs = bbsNewArticles.filter { bbsArt ->
            !existingUrls.contains(bbsArt.url) &&
                (bbsArt.aid == null || !existingAids.contains(bbsArt.aid)) &&
                updatedWebArticles.none { w ->
                    w.author.equals(bbsArt.author, ignoreCase = true) &&
                        titlesMatch(w.title, bbsArt.title)
                }
        }.sortedByDescending { it.timestampSeconds }

        if (trulyNewFromBbs.isEmpty()) {
            return webPage.copy(articles = updatedWebArticles)
        }

        val pinned = updatedWebArticles.filter { it.isPinned }
        val regular = updatedWebArticles.filterNot { it.isPinned }
        return webPage.copy(
            articles = (pinned + trulyNewFromBbs + regular).distinctBy { it.url }
        )
    }

    fun titlesMatch(webTitle: String, bbsTitle: String): Boolean {
        val w = webTitle.trim()
        val b = bbsTitle.trim()
        if (w.equals(b, ignoreCase = true)) return true
        val prefixLen = minOf(w.length, b.length, 14)
        if (prefixLen >= 6) {
            return w.take(prefixLen).equals(b.take(prefixLen), ignoreCase = true)
        }
        return false
    }

    /**
     * Merges Web [ArticleDetail] and live PTT BBS [BbsArticleResult], while ALSO preserving
     * any already-displayed [existingDetail] pushes so a stale 0-push Web HTML response
     * NEVER shrinks the push list or resets LazyColumn scroll position mid-refresh!
     */
    fun mergeArticleDetails(
        webDetail: ArticleDetail?,
        bbsResult: BbsArticleResult?,
        existingDetail: ArticleDetail? = null
    ): Pair<ArticleDetail?, Int> {
        if (webDetail == null && bbsResult == null) {
            return existingDetail to 0
        }

        // Upgrade webDetail with existingDetail's pushes if Web HTML lags behind already-loaded pushes
        val monotonicWeb = if (webDetail != null && existingDetail != null &&
            existingDetail.pushes.size > webDetail.pushes.size
        ) {
            val (preserved, _) = mergePushLists(
                webPushes = webDetail.pushes,
                bbsPushes = existingDetail.pushes,
                bbsIsCompleteAllPushes = true
            )
            webDetail.copy(pushes = preserved)
        } else {
            webDetail ?: existingDetail
        }

        if (monotonicWeb == null) {
            return bbsResult!!.detail to bbsResult.detail.pushes.size
        }
        if (bbsResult == null) {
            val baselineWebCount = webDetail?.pushes?.size ?: 0
            val preservedExtra = (monotonicWeb.pushes.size - baselineWebCount).coerceAtLeast(0)
            return monotonicWeb to preservedExtra
        }

        val pureWebPushes = webDetail?.pushes.orEmpty()
        val (_, addedOverPureWeb) = mergePushLists(
            webPushes = pureWebPushes,
            bbsPushes = bbsResult.detail.pushes,
            bbsIsCompleteAllPushes = bbsResult.isCompleteAllPushes
        )
        val (mergedPushes, _) = mergePushLists(
            webPushes = monotonicWeb.pushes,
            bbsPushes = bbsResult.detail.pushes,
            bbsIsCompleteAllPushes = bbsResult.isCompleteAllPushes
        )
        val merged = monotonicWeb.copy(
            title = if (monotonicWeb.title == "(無標題)" && bbsResult.detail.title != "(無標題)") {
                bbsResult.detail.title
            } else monotonicWeb.title,
            pushes = mergedPushes
        )
        return merged to addedOverPureWeb
    }

    fun pushSignature(p: PushComment): String =
        "${p.tag}|${p.userId.lowercase(Locale.ROOT)}|${p.content.trim()}|${p.dateTimeText.trim()}"

    private fun pushContentSignature(p: PushComment): String =
        "${p.tag}|${p.userId.lowercase(Locale.ROOT)}|${p.content.trim()}"

    fun extractTailAnchorSigs(pushes: List<PushComment>, count: Int = 2): List<String> {
        return pushes
            .filterNot { it.isGapMarker }
            .takeLast(count)
            .map(::pushSignature)
    }

    /**
     * Checks whether the current 24x80 `pmore` viewport contains the known anchor push
     * sequence (full content + user + time) so `tailOnly` PgUp scanning can stop immediately
     * once it overlaps existing pushes.
     */
    fun screenContainsAnchorSequence(screenText: String, anchorSigs: List<String>): Boolean {
        if (anchorSigs.isEmpty()) return false
        val parsed = ArrayList<String>(24)
        for (rawLine in screenText.lines()) {
            val match = BBS_PUSH_LINE_REGEX.matchEntire(rawLine.trimEnd()) ?: continue
            val tag = match.groupValues[1]
            val userId = match.groupValues[2].lowercase(Locale.ROOT)
            val content = match.groupValues[3].trim()
            val dateTime = match.groupValues[5].trim()
            parsed.add("$tag|$userId|$content|$dateTime")
        }
        if (parsed.isEmpty()) return false
        if (anchorSigs.size == 1) {
            return parsed.contains(anchorSigs[0])
        }
        val anchorLast = anchorSigs.last()
        val anchorPrev = anchorSigs[anchorSigs.size - 2]
        for (i in 1 until parsed.size) {
            if (parsed[i] == anchorLast && parsed[i - 1] == anchorPrev) {
                return true
            }
        }
        return false
    }

    fun mergePushLists(
        webPushes: List<PushComment>,
        bbsPushes: List<PushComment>,
        bbsIsCompleteAllPushes: Boolean
    ): Pair<List<PushComment>, Int> {
        val cleanBbs = bbsPushes.filterNot { it.isGapMarker }
        if (cleanBbs.isEmpty()) return webPushes to 0
        if (webPushes.isEmpty()) {
            val reindexed = cleanBbs.mapIndexed { idx, p -> p.copy(floor = idx + 1) }
            return reindexed to reindexed.size
        }

        val realWeb = webPushes.filterNot { it.isGapMarker }
        if (realWeb.isEmpty()) {
            val reindexed = cleanBbs.mapIndexed { idx, p -> p.copy(floor = idx + 1) }
            return reindexed to reindexed.size
        }

        val lastWeb = realWeb.last()
        val secondLastWeb = realWeb.getOrNull(realWeb.size - 2)
        val lastSig = pushSignature(lastWeb)
        val secondLastSig = secondLastWeb?.let(::pushSignature)

        // 1. Anchor on the last 2 consecutive pushes (strong full content + timestamp)
        var anchorIdxInBbs = -1
        for (i in cleanBbs.indices.reversed()) {
            if (pushSignature(cleanBbs[i]) == lastSig) {
                if (secondLastSig == null || i == 0 || pushSignature(cleanBbs[i - 1]) == secondLastSig) {
                    anchorIdxInBbs = i
                    break
                }
            }
        }

        // Single-push strong fallback only if we had at least 2 pushes and the 2-push check missed
        if (anchorIdxInBbs < 0 && secondLastSig != null) {
            for (i in cleanBbs.indices.reversed()) {
                if (pushSignature(cleanBbs[i]) == lastSig) {
                    anchorIdxInBbs = i
                    break
                }
            }
        }

        // 1b. Consecutive 2-push content-only fallback (handles Web-vs-BBS minute rounding/timestamp skew
        //     without colliding on single repeated short pushes like "推"/"笑死")
        if (anchorIdxInBbs < 0 && secondLastWeb != null) {
            val lastContentSig = pushContentSignature(lastWeb)
            val prevContentSig = pushContentSignature(secondLastWeb)
            for (i in cleanBbs.lastIndex downTo 1) {
                if (pushContentSignature(cleanBbs[i]) == lastContentSig &&
                    pushContentSignature(cleanBbs[i - 1]) == prevContentSig
                ) {
                    anchorIdxInBbs = i
                    break
                }
            }
        }

        if (anchorIdxInBbs >= 0) {
            if (anchorIdxInBbs >= cleanBbs.lastIndex) {
                return webPushes to 0
            }
            val baseFloor = realWeb.size
            val appended = cleanBbs.subList(anchorIdxInBbs + 1, cleanBbs.size)
                .mapIndexed { offset, p ->
                    p.copy(floor = baseFloor + offset + 1)
                }
            return (webPushes + appended) to appended.size
        }

        // 2. If bbsIsCompleteAllPushes is true and BBS simply has more total pushes than Web
        if (bbsIsCompleteAllPushes && cleanBbs.size > realWeb.size) {
            val baseFloor = realWeb.size
            val appended = cleanBbs.drop(realWeb.size)
                .mapIndexed { offset, p ->
                    p.copy(floor = baseFloor + offset + 1)
                }
            return (webPushes + appended) to appended.size
        }

        // 3. Fast-moving Live thread where the burst exceeded the tail window (no overlap with existing tail).
        // Insert an explicit gap marker so unloaded middle pushes are never silently masked with fake contiguous floors!
        val existingFullSigs = realWeb.mapTo(HashSet(realWeb.size * 2)) { pushSignature(it) }
        var lastSeenIdx = -1
        for (i in cleanBbs.indices.reversed()) {
            if (pushSignature(cleanBbs[i]) in existingFullSigs) {
                lastSeenIdx = i
                break
            }
        }
        if (lastSeenIdx < cleanBbs.lastIndex) {
            val newSlice = cleanBbs.subList(lastSeenIdx + 1, cleanBbs.size)
            val gapMarker = if (lastSeenIdx < 0) {
                listOf(
                    PushComment(
                        floor = 0,
                        tag = "…",
                        userId = "",
                        content = "中間略過未載入推文",
                        dateTimeText = "",
                        isGapMarker = true
                    )
                )
            } else {
                emptyList()
            }
            val appended = newSlice.mapIndexed { offset, p ->
                // Leave floor numbers as 0 after a gap marker so we never fabricate misleading contiguous numbers
                val floorNum = if (gapMarker.isEmpty()) realWeb.size + offset + 1 else 0
                p.copy(floor = floorNum)
            }
            return (webPushes + gapMarker + appended) to appended.size
        }

        return webPushes to 0
    }
}
