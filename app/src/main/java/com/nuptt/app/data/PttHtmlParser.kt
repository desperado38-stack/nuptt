package com.nuptt.app.data

import com.nuptt.app.model.AnsiSpan
import com.nuptt.app.model.ArticleBlock
import com.nuptt.app.model.ArticleDetail
import com.nuptt.app.model.ArticleSummary
import com.nuptt.app.model.BoardItem
import com.nuptt.app.model.BoardPage
import com.nuptt.app.model.PushComment
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode

object PttHtmlParser {

    private const val PTT_BASE = "https://www.ptt.cc"
    private val FG_CLASS_REGEX = Regex("""^f([0-7])$""")

    fun parseHotBoards(html: String): List<BoardItem> {
        val doc = Jsoup.parse(html, PTT_BASE)
        return doc.select(".b-ent").mapNotNull { ent ->
            val linkEl = ent.selectFirst("a.board") ?: return@mapNotNull null
            val name = ent.selectFirst(".board-name")?.text()?.trim().orEmpty()
            if (name.isEmpty()) return@mapNotNull null

            val popText = ent.selectFirst(".board-nuser")?.text()?.trim().orEmpty()
            val popCount = when {
                popText == "爆" -> 10000
                popText.equals("HOT", ignoreCase = true) -> 5000
                else -> popText.filter { it.isDigit() }.toIntOrNull() ?: 0
            }
            val category = ent.selectFirst(".board-class")?.text()?.trim().orEmpty()
            val rawTitle = ent.selectFirst(".board-title")?.text()?.trim()
                ?.removePrefix("◎")?.trim().orEmpty()
            val href = linkEl.attr("href").let {
                if (it.startsWith("http")) it else "$PTT_BASE$it"
            }

            BoardItem(
                name = name,
                chineseTag = PttUrlAndImageHelper.resolveBoardLabel(name, rawTitle),
                category = category,
                title = rawTitle,
                popularityText = popText.ifEmpty { "0" },
                popularityCount = popCount,
                url = href
            )
        }
    }

    /**
     * Parses a PTT board index or search result page.
     * - When [includePinnedAtTop] is true (inside BoardArticleListScreen), pinned bottom rows
     *   after `.r-list-sep` are placed at the top with `isPinned = true` (matching NuPTT board UI).
     * - When [includePinnedAtTop] is false (hot topic aggregation), pinned announcements are omitted.
     */
    fun parseBoardPage(
        boardFallback: String,
        html: String,
        isNewestIndex: Boolean = false,
        includePinnedAtTop: Boolean = false
    ): BoardPage {
        val doc = Jsoup.parse(html, PTT_BASE)
        val boardName = doc.selectFirst("#topbar a.board")
            ?.ownText()?.trim()?.takeIf { it.isNotEmpty() }
            ?: boardFallback

        var prevPageUrl: String? = null
        var newestPageUrl = "$PTT_BASE/bbs/$boardName/index.html"
        doc.select(".btn-group-paging a.btn").forEach { btn ->
            val label = btn.text()
            val href = btn.attr("href").trim()
            if (href.isNotEmpty() && !btn.hasClass("disabled")) {
                val full = if (href.startsWith("http")) href else "$PTT_BASE$href"
                if (label.contains("上頁")) prevPageUrl = full
                if (label.contains("最新")) newestPageUrl = full
            }
        }

        val container = doc.selectFirst(".r-list-container")
        val regularElements = mutableListOf<Element>()
        val pinnedElements = mutableListOf<Element>()
        if (container != null) {
            var afterSep = false
            for (child in container.children()) {
                if (isNewestIndex && child.hasClass("r-list-sep")) {
                    afterSep = true
                    continue
                }
                if (child.hasClass("r-ent")) {
                    if (afterSep) pinnedElements.add(child) else regularElements.add(child)
                }
            }
        } else {
            regularElements.addAll(doc.select(".r-ent"))
        }

        val boardLabel = PttUrlAndImageHelper.resolveBoardLabel(boardName)

        fun Element.toSummary(pinned: Boolean): ArticleSummary? {
            val link = selectFirst(".title a") ?: return null
            val rawTitle = link.text().trim()
            if (rawTitle.isEmpty()) return null

            val href = link.attr("href").trim()
            val fullUrl = if (href.startsWith("http")) href else "$PTT_BASE$href"
            val id = PttUrlAndImageHelper.extractArticleId(fullUrl)
            val timestamp = PttUrlAndImageHelper.extractTimestampSeconds(fullUrl)
            val aid = PttUrlAndImageHelper.filenameToAid(id)

            val pushText = selectFirst(".nrec")?.text()?.trim().orEmpty()
            val pushScore = PttUrlAndImageHelper.parsePushScore(pushText)
            val author = selectFirst(".meta .author")?.text()?.trim().orEmpty()
            val dateText = selectFirst(".meta .date")?.text()?.trim().orEmpty()
            val mark = selectFirst(".meta .mark")?.text()?.trim().orEmpty()

            val (category, cleanTitle) = PttUrlAndImageHelper.splitCategoryAndTitle(rawTitle)

            return ArticleSummary(
                id = id,
                aid = aid,
                board = boardName,
                boardLabel = boardLabel,
                category = category,
                cleanTitle = cleanTitle,
                title = rawTitle,
                author = author,
                dateText = dateText,
                mark = mark,
                isPinned = pinned,
                timestampSeconds = timestamp,
                pushText = pushText,
                pushScore = pushScore,
                url = fullUrl
            )
        }

        val regularParsed = regularElements.mapNotNull { it.toSummary(pinned = false) }
        val orderedRegular = if (regularParsed.size >= 2 &&
            regularParsed.first().timestampSeconds > 0 &&
            regularParsed.last().timestampSeconds > regularParsed.first().timestampSeconds
        ) {
            regularParsed.asReversed()
        } else {
            regularParsed
        }

        val pinnedParsed = if (includePinnedAtTop) {
            pinnedElements.mapNotNull { it.toSummary(pinned = true) }
        } else {
            emptyList()
        }

        return BoardPage(
            board = boardName,
            articles = (pinnedParsed + orderedRegular).distinctBy { it.url },
            prevPageUrl = prevPageUrl,
            newestPageUrl = newestPageUrl
        )
    }

    fun extractCoverImageAndSnippet(html: String): Pair<String?, String> {
        val doc = Jsoup.parse(html, PTT_BASE)
        val metaDesc = doc.selectFirst("meta[property=og:description]")?.attr("content")
            ?: doc.selectFirst("meta[name=description]")?.attr("content")
            ?: ""

        val cleanSnippet = metaDesc.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("http") && !it.startsWith("※") }
            .take(5)
            .joinToString("\n")

        for (url in PttUrlAndImageHelper.extractUrlsFromText(metaDesc)) {
            val img = PttUrlAndImageHelper.normalizeImageUrl(url)
            if (img != null) {
                return PttUrlAndImageHelper.toCoverThumbnailUrl(img) to cleanSnippet
            }
            val ytId = PttUrlAndImageHelper.extractYoutubeVideoId(url)
            if (ytId != null) {
                return PttUrlAndImageHelper.youtubeThumbnailUrl(ytId) to cleanSnippet
            }
        }

        val main = doc.selectFirst("#main-content")
        if (main != null) {
            // Prioritize OP body images/links before checking push comments
            for (imgEl in main.select("img[src]")) {
                if (imgEl.parents().any { it.hasClass("push") }) continue
                val src = imgEl.attr("src")
                val normalized = PttUrlAndImageHelper.normalizeImageUrl(
                    if (src.startsWith("//")) "https:$src" else src
                )
                if (normalized != null) {
                    return PttUrlAndImageHelper.toCoverThumbnailUrl(normalized) to cleanSnippet
                }
            }
            for (a in main.select("a[href]")) {
                if (a.parents().any { it.hasClass("push") }) continue
                val href = a.attr("href")
                val normalized = PttUrlAndImageHelper.normalizeImageUrl(href)
                if (normalized != null) {
                    return PttUrlAndImageHelper.toCoverThumbnailUrl(normalized) to cleanSnippet
                }
                val ytId = PttUrlAndImageHelper.extractYoutubeVideoId(href)
                if (ytId != null) {
                    return PttUrlAndImageHelper.youtubeThumbnailUrl(ytId) to cleanSnippet
                }
            }
        }

        return null to cleanSnippet
    }

    fun parseArticleDetail(url: String, boardFallback: String, html: String): ArticleDetail {
        val doc = Jsoup.parse(html, PTT_BASE)
        val main = doc.selectFirst("#main-content")
        val id = PttUrlAndImageHelper.extractArticleId(url)
        val aid = PttUrlAndImageHelper.filenameToAid(id)

        var author = ""
        var board = boardFallback
        var title = doc.selectFirst("meta[property=og:title]")?.attr("content").orEmpty()
        var postTime = ""

        if (main != null) {
            main.select(".article-metaline, .article-metaline-right").forEach { meta ->
                val tag = meta.selectFirst(".article-meta-tag")?.text()?.trim().orEmpty()
                val value = meta.selectFirst(".article-meta-value")?.text()?.trim().orEmpty()
                when (tag) {
                    "作者" -> author = value
                    "看板" -> if (value.isNotEmpty()) board = value
                    "標題" -> if (value.isNotEmpty()) title = value
                    "時間" -> postTime = value
                }
            }
        }

        val pushes = mutableListOf<PushComment>()
        main?.select(".push")?.forEachIndexed { idx, pushEl ->
            val tag = pushEl.selectFirst(".push-tag")?.text()?.trim().orEmpty().ifEmpty { "→" }
            val userId = pushEl.selectFirst(".push-userid")?.text()?.trim().orEmpty()
            val rawContent = pushEl.selectFirst(".push-content")?.text()?.trim().orEmpty()
                .removePrefix(":").trim()
            val ipDate = pushEl.selectFirst(".push-ipdatetime")?.text()?.trim().orEmpty()

            val tokens = ipDate.split(Regex("""\s+""")).filter { it.isNotEmpty() }
            val dateTimeText = if (tokens.size >= 2) {
                tokens.takeLast(2).joinToString(" ")
            } else {
                ipDate
            }
            val ipText = if (tokens.size >= 3) tokens.first() else ""

            val pushImages = PttUrlAndImageHelper.extractUrlsFromText(rawContent)
                .mapNotNull { PttUrlAndImageHelper.normalizeImageUrl(it) }
                .distinct()

            if (userId.isNotEmpty() || rawContent.isNotEmpty()) {
                pushes.add(
                    PushComment(
                        floor = idx + 1,
                        tag = tag,
                        userId = userId,
                        content = rawContent,
                        dateTimeText = dateTimeText,
                        ipText = ipText,
                        imageUrls = pushImages
                    )
                )
            }
        }

        val blocks = mutableListOf<ArticleBlock>()
        val originLines = mutableListOf<String>()

        if (main != null) {
            val cleaned = main.clone()
            cleaned.select(
                ".article-metaline, .article-metaline-right, .push, .richcontent, script, style"
            ).remove()

            // Flatten DOM into ANSI-styled segments & split by newline to preserve BBS colors!
            val rawSpans = mutableListOf<AnsiSpan>()
            collectStyledSpans(cleaned, fgCode = null, isBright = false, out = rawSpans)
            val styledLines = splitSpansIntoLines(rawSpans)
            val seenInlineImages = mutableSetOf<String>()
            val seenYoutubeIds = mutableSetOf<String>()

            for (lineSpans in styledLines) {
                val rawLine = lineSpans.joinToString("") { it.text }
                val trimmed = rawLine.trimEnd()
                val leadingTrimmed = trimmed.trimStart()

                if (leadingTrimmed.startsWith("※ 發信站:") ||
                    leadingTrimmed.startsWith("※ 文章網址:") ||
                    leadingTrimmed.startsWith("※ 編輯:") ||
                    leadingTrimmed.startsWith("※ 轉錄者:")
                ) {
                    originLines.add(leadingTrimmed)
                    continue
                }
                if (leadingTrimmed == "--") continue

                val urlsInLine = PttUrlAndImageHelper.extractUrlsFromText(trimmed)
                if (urlsInLine.isNotEmpty()) {
                    val remainingText = trimmed.replace(Regex("""https?://[^\s<>"']+"""), "").trim()
                    if (remainingText.isNotEmpty()) {
                        val isQuote = remainingText.startsWith(":") || remainingText.startsWith("※ 引述")
                        blocks.add(ArticleBlock.TextLine(remainingText, isQuote = isQuote))
                    }
                    for (u in urlsInLine) {
                        val imgUrl = PttUrlAndImageHelper.normalizeImageUrl(u)
                        val ytId = if (imgUrl == null) PttUrlAndImageHelper.extractYoutubeVideoId(u) else null
                        blocks.add(ArticleBlock.ExternalLink(u))
                        if (imgUrl != null && seenInlineImages.add(imgUrl)) {
                            blocks.add(
                                ArticleBlock.InlineImage(
                                    originalUrl = imgUrl,
                                    thumbnailUrl = PttUrlAndImageHelper.toThumbnailUrl(imgUrl)
                                )
                            )
                        } else if (ytId != null && seenYoutubeIds.add(ytId)) {
                            blocks.add(
                                ArticleBlock.YoutubePreview(
                                    videoId = ytId,
                                    watchUrl = u,
                                    thumbnailUrl = PttUrlAndImageHelper.youtubeThumbnailUrl(ytId)
                                )
                            )
                        }
                    }
                } else {
                    val isQuote = leadingTrimmed.startsWith(":") || leadingTrimmed.startsWith("※ 引述")
                    val hasColor = lineSpans.any { it.fgCode != null || it.isBright }
                    blocks.add(
                        ArticleBlock.TextLine(
                            text = trimmed,
                            spans = if (hasColor) lineSpans else emptyList(),
                            isQuote = isQuote
                        )
                    )
                }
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

    private fun collectStyledSpans(
        node: Node,
        fgCode: Int?,
        isBright: Boolean,
        out: MutableList<AnsiSpan>
    ) {
        when (node) {
            is TextNode -> {
                val txt = node.wholeText
                if (txt.isNotEmpty()) {
                    out.add(AnsiSpan(txt, fgCode, isBright))
                }
            }
            is Element -> {
                var nextFg = fgCode
                var nextBright = isBright
                for (cls in node.classNames()) {
                    if (cls == "hl") nextBright = true
                    FG_CLASS_REGEX.matchEntire(cls)?.let { m ->
                        nextFg = 30 + m.groupValues[1].toInt()
                    }
                }
                if (node.tagName() == "br") {
                    out.add(AnsiSpan("\n", nextFg, nextBright))
                } else {
                    for (child in node.childNodes()) {
                        collectStyledSpans(child, nextFg, nextBright, out)
                    }
                }
            }
        }
    }

    private fun splitSpansIntoLines(spans: List<AnsiSpan>): List<List<AnsiSpan>> {
        val lines = mutableListOf<MutableList<AnsiSpan>>()
        var current = mutableListOf<AnsiSpan>()
        for (span in spans) {
            val parts = span.text.split('\n')
            parts.forEachIndexed { idx, part ->
                if (idx > 0) {
                    lines.add(current)
                    current = mutableListOf()
                }
                if (part.isNotEmpty()) {
                    current.add(AnsiSpan(part, span.fgCode, span.isBright))
                }
            }
        }
        if (current.isNotEmpty()) {
            lines.add(current)
        }
        return lines
    }
}
