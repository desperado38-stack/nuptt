package com.nuptt.app

import com.nuptt.app.data.bbs.BbsArticleService
import com.nuptt.app.data.bbs.BbsAuthService
import com.nuptt.app.data.bbs.BbsBoardService
import com.nuptt.app.data.bbs.BbsMailService
import com.nuptt.app.data.bbs.BbsPushAndReplyService
import com.nuptt.app.data.bbs.BbsWsSession
import com.nuptt.app.data.PttDualChannelMerger
import com.nuptt.app.data.PttHtmlParser
import com.nuptt.app.data.PttRepository
import com.nuptt.app.data.PttUrlAndImageHelper
import com.nuptt.app.data.Vt100TerminalBuffer
import com.nuptt.app.model.ArticleBlock
import com.nuptt.app.model.ArticleSummary
import com.nuptt.app.model.BoardPage
import com.nuptt.app.model.BoardSearchMode
import com.nuptt.app.model.HotRankingMode
import com.nuptt.app.model.PushComment
import com.nuptt.app.model.SearchRecord
import com.nuptt.app.ui.BoardScreenState
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets

class PttParserAndHelperTest {

    @Test
    fun `filenameToAid generates valid 8-char PTT AID starting with #1`() {
        val aid = PttUrlAndImageHelper.filenameToAid("https://www.ptt.cc/bbs/Gossiping/M.1795763032.A.B81.html")
        assertNotNull(aid)
        assertEquals(9, aid!!.length)
        assertTrue(aid.startsWith("#1"))
    }

    @Test
    fun `image URL normalization, cover thumbnails, GIF preservation, and fallback candidates`() {
        assertEquals(
            "https://i.imgur.com/F1yUWLI.jpg",
            PttUrlAndImageHelper.normalizeImageUrl("https://imgur.com/F1yUWLI")
        )
        assertEquals(
            "https://i.imgur.com/F1yUWLIh.jpg",
            PttUrlAndImageHelper.toThumbnailUrl("https://i.imgur.com/F1yUWLI.jpeg")
        )
        assertEquals(
            "https://i.imgur.com/F1yUWLIh.jpg".replace("h.jpg", "l.jpg"),
            PttUrlAndImageHelper.toCoverThumbnailUrl("https://i.imgur.com/F1yUWLI.jpeg")
        )
        assertEquals(
            "https://pbs.twimg.com/media/AbCdEfG?format=webp&name=medium",
            PttUrlAndImageHelper.toThumbnailUrl("https://pbs.twimg.com/media/AbCdEfG?format=jpg&name=orig")
        )
        assertEquals(
            "https://pbs.twimg.com/media/AbCdEfG?format=webp&name=small",
            PttUrlAndImageHelper.toCoverThumbnailUrl("https://pbs.twimg.com/media/AbCdEfG?format=jpg&name=orig")
        )
        assertEquals(
            "https://pbs.twimg.com/media/AbCdEfG?format=jpg&name=orig",
            PttUrlAndImageHelper.toOriginalHighResUrl("https://pbs.twimg.com/media/AbCdEfG?format=jpg&name=small")
        )
        assertEquals(
            "https://media.discordapp.net/attachments/123/456/pic.png?ex=abc&format=webp&width=1080",
            PttUrlAndImageHelper.toThumbnailUrl("https://cdn.discordapp.com/attachments/123/456/pic.png?ex=abc")
        )

        // GIFs must stay untouched for automatic animation playback and never routed through wsrv.nl
        val gifUrl = "https://i.imgur.com/AbCdE12.gif"
        assertEquals(gifUrl, PttUrlAndImageHelper.toThumbnailUrl(gifUrl))
        assertEquals(gifUrl, PttUrlAndImageHelper.toCoverThumbnailUrl(gifUrl))
        assertTrue(!PttUrlAndImageHelper.isEligibleForCloudProxy(gifUrl))
        val gifCandidates = PttUrlAndImageHelper.buildImageFallbackCandidates(gifUrl, gifUrl, useCloudProxy = true)
        assertEquals(listOf(gifUrl), gifCandidates)

        // meee.com.tw auto-fallback chain (.jpg -> .png -> .webp) with proxy OFF vs ON
        val meeeDirect = PttUrlAndImageHelper.normalizeImageUrl("https://meee.com.tw/AbCd123")!!
        assertEquals("https://i.meee.com.tw/AbCd123.jpg", meeeDirect)
        val directChain = PttUrlAndImageHelper.buildImageFallbackCandidates(meeeDirect, meeeDirect, useCloudProxy = false)
        assertEquals(
            listOf(
                "https://i.meee.com.tw/AbCd123.jpg",
                "https://i.meee.com.tw/AbCd123.png",
                "https://i.meee.com.tw/AbCd123.webp"
            ),
            directChain.take(3)
        )
        // Last-resort Cloudflare wsrv.nl rescue candidate is appended after all direct URLs
        assertEquals(4, directChain.size)
        assertTrue(directChain.last().startsWith("https://wsrv.nl/?url="))
        val proxyChain = PttUrlAndImageHelper.buildImageFallbackCandidates(meeeDirect, meeeDirect, useCloudProxy = true, proxyWidth = 1080)
        assertTrue(proxyChain.first().startsWith("https://wsrv.nl/?url="))
        assertEquals("https://i.meee.com.tw/AbCd123.jpg", proxyChain[1])
        assertTrue(proxyChain.contains("https://i.meee.com.tw/AbCd123.png"))
    }

    @Test
    fun `Vt100TerminalBuffer reconstructs CSI cursor-positioned PTT favorites across split UTF-8 frames`() {
        // Simulate real PTT WebSocket output: NO \r\n between rows, uses \u001B[row;colH & \u001B[nC,
        // includes voting board flag 'VˇGossiping', 'MˇMacShop', 'Broad_Band', 'mobilesales', 'e-shopping',
        // separator '------', and subfolder '目錄 ◆', split byte-by-byte across tiny frames!
        val rawVt100Stream = buildString {
            append("\u001B[2J\u001B[1;1H【看板列表】                 批踢踢實業坊               看板《我的最愛》")
            val sampleRows = listOf(
                4 to "●   1  VˇGossiping\u001B[4C綜合 ◎[八卦]信任投票開始          爆! mod1",
                5 to "    2   ˇBaseball\u001B[5C棒球 ◎[棒球] 黑豹旗4強賽         HOT mod2",
                6 to "    3   ˇNSwitch\u001B[6C電玩 ◎[NS] 薩爾達傳說             67 mod3",
                7 to "    4   ˇTaichungBun  台中 ◎[台中] 發文前請詳閱規定     53 mod4",
                8 to "    5    Tainan\u001B[7C台南 ◎[台南]                      72 mod5",
                9 to "    6    Lifeismoney  省錢 ◎[省錢] 省錢板              HOT mod6",
                10 to "    7    Japan_Travel 旅遊 ◎紅葉季                      95 mod7",
                11 to "    8    Kaohsiung    高雄 ◎高雄                        55 mod8",
                12 to "    9    Beauty\u001B[7C表特 ◎[表特] 使用前請閱讀板龜    HOT mod9",
                13 to "   10    C_Chat\u001B[7C閒談 ◎[希洽] 孤獨搖滾劇場版      爆! mod10",
                14 to "   11  MˇMacShop\u001B[6C資訊 ◎[麥蝦] 板主徵選中           84 mod11",
                15 to "   12    MobileComm   通訊 ◎[通訊] 本看板進行板主徵選  HOT mod12",
                16 to "   13    mobilesales  資訊 ◎[Mobile] 遵守版規           57 mod13",
                17 to "   14    Broad_Band   資訊 ◎[寬頻] 禁發廣告文            9 mod14",
                18 to "   15    Stock\u001B[8C學術 ◎[股票]                      爆! mod15",
                19 to "   16   ˇe-shopping   購物 ◎[ＥＳ] 網購板               32 mod16",
                20 to "   17    ------------      ------------------------------------",
                21 to "   18   ˇSubGroup     目錄 ◆自訂子目錄"
            )
            for ((row, content) in sampleRows) {
                append("\u001B[$row;1H\u001B[K$content")
            }
        }

        val vt = Vt100TerminalBuffer(rows = 24, cols = 160)
        val allBytes = rawVt100Stream.toByteArray(StandardCharsets.UTF_8)
        // Feed in 7-byte chunks so multi-byte UTF-8 chars ('◎', 'ˇ', Chinese) get split mid-character!
        var pos = 0
        while (pos < allBytes.size) {
            val end = minOf(pos + 7, allBytes.size)
            vt.feedBytes(allBytes.copyOfRange(pos, end))
            pos = end
        }

        val page = BbsBoardService.parseFavoriteScreen(vt.renderScreen())
        assertEquals(16, page.boards.size)
        assertEquals(listOf(18), page.folderIndices)
        assertEquals(18, page.maxItemIndex)
        assertEquals("Gossiping", page.boards[0].second.name)
        assertEquals("Baseball", page.boards[1].second.name)
        assertEquals("MacShop", page.boards[10].second.name)
        assertEquals("mobilesales", page.boards[12].second.name)
        assertEquals("Broad_Band", page.boards[13].second.name)
        assertEquals("Stock", page.boards[14].second.name)
        assertEquals("e-shopping", page.boards[15].second.name)
    }

    @Test
    fun `parseBoardPage handles pinned announcements for board view vs hot feed`() {
        val html = """
            <div class="btn-group-paging">
                <a class="btn wide" href="/bbs/MacShop/index3999.html">&lsaquo; 上頁</a>
            </div>
            <div class="r-list-container">
                <div class="r-ent">
                    <div class="nrec"><span class="hl f2">9</span></div>
                    <div class="title"><a href="/bbs/MacShop/M.1795700000.A.111.html">[販售] 新竹 iPhone 14 pro</a></div>
                    <div class="meta"><div class="author">userA</div><div class="date">11/27</div><div class="mark">+</div></div>
                </div>
                <div class="r-ent">
                    <div class="nrec"><span class="hl f1">爆</span></div>
                    <div class="title"><a href="/bbs/MacShop/M.1795750000.A.222.html">[販售] 台北 Mac mini M4</a></div>
                    <div class="meta"><div class="author">userB</div><div class="date">11/27</div><div class="mark">M</div></div>
                </div>
                <div class="r-list-sep"></div>
                <div class="r-ent">
                    <div class="nrec"></div>
                    <div class="title"><a href="/bbs/MacShop/M.1600000000.A.000.html">[公告] MacShop 板規</a></div>
                    <div class="meta"><div class="author">mod</div><div class="date">8/07</div><div class="mark">M</div></div>
                </div>
            </div>
        """.trimIndent()

        val hotPage = PttHtmlParser.parseBoardPage("MacShop", html, isNewestIndex = true, includePinnedAtTop = false)
        assertEquals(2, hotPage.articles.size)
        assertEquals("販售", hotPage.articles[0].category)
        assertEquals("台北 Mac mini M4", hotPage.articles[0].cleanTitle)

        val boardView = PttHtmlParser.parseBoardPage("MacShop", html, isNewestIndex = true, includePinnedAtTop = true)
        assertEquals(3, boardView.articles.size)
        assertTrue(boardView.articles[0].isPinned)
        assertEquals("公告", boardView.articles[0].category)
        assertEquals("M", boardView.articles[0].mark)
    }

    @Test
    fun `parseArticleDetail preserves ANSI color spans, deduplicates images, and parses pushes`() {
        val html = """
            <html>
            <head><meta property="og:title" content="[閒聊] 盤後閒聊"></head>
            <body>
            <div id="main-content" class="bbs-screen bbs-content">
                <div class="article-metaline"><span class="article-meta-tag">作者</span><span class="article-meta-value">laptic (測試)</span></div>
                <div class="article-metaline-right"><span class="article-meta-tag">看板</span><span class="article-meta-value">Stock</span></div>
                <div class="article-metaline"><span class="article-meta-tag">標題</span><span class="article-meta-value">[閒聊] 盤後閒聊</span></div>
                <div class="article-metaline"><span class="article-meta-tag">時間</span><span class="article-meta-value">Fri Nov 27 14:00:04 2026</span></div>
                台股 <span class="f1 hl">▲156.27</span>
                <a href="https://i.imgur.com/F1yUWLI.jpeg">https://i.imgur.com/F1yUWLI.jpeg</a>
                <div class="richcontent"><img src="https://i.imgur.com/F1yUWLI.jpeg" /></div>
                ※ 發信站: 批踢踢實業坊(ptt.cc), 來自: 1.2.3.4 (臺灣)
                <div class="push"><span class="hl push-tag">推 </span><span class="f3 hl push-userid">alice</span><span class="f3 push-content">: 紅字測試</span><span class="push-ipdatetime"> 1.2.3.4 11/27 15:05</span></div>
            </div>
            </body>
            </html>
        """.trimIndent()

        val detail = PttHtmlParser.parseArticleDetail(
            url = "https://www.ptt.cc/bbs/Stock/M.1795762800.A.ABC.html",
            boardFallback = "Stock",
            html = html
        )

        assertEquals("laptic", detail.authorId)
        val coloredLine = detail.blocks.filterIsInstance<ArticleBlock.TextLine>()
            .first { it.text.contains("▲156.27") }
        val redSpan = coloredLine.spans.first { it.text.contains("▲156.27") }
        assertEquals(31, redSpan.fgCode)
        assertTrue(redSpan.isBright)

        val imageBlocks = detail.blocks.filterIsInstance<ArticleBlock.InlineImage>()
        assertEquals(1, imageBlocks.size)
        assertEquals("https://i.imgur.com/F1yUWLIh.jpg", imageBlocks[0].thumbnailUrl)
        assertEquals(1, detail.pushes.size)
    }

    @Test
    fun `stacked board search layers compose compound PTT search queries including thread`() {
        val state = BoardScreenState(
            boardName = "TaichungBun",
            boardLabel = "台中",
            appliedFilters = listOf(
                SearchRecord(BoardSearchMode.TITLE, "徵求"),
                SearchRecord(BoardSearchMode.AUTHOR, "kjartan"),
                SearchRecord(BoardSearchMode.PUSH_COUNT, "10")
            )
        )
        assertEquals("徵求 author:kjartan recommend:10", state.combinedPttQuery)

        val threadState = BoardScreenState(
            boardName = "Stock",
            boardLabel = "股票",
            appliedFilters = listOf(
                SearchRecord(BoardSearchMode.THREAD, "[閒聊] 盤後閒聊")
            )
        )
        assertEquals("thread:[閒聊] 盤後閒聊", threadState.combinedPttQuery)
    }

    @Test
    fun `helper extracts authorId, thread base title, YouTube ID, and splits long push segments`() {
        assertEquals("jason911152", PttUrlAndImageHelper.extractAuthorId("jason911152 (測試暱稱)"))
        assertEquals("alice", PttUrlAndImageHelper.extractAuthorId("alice"))
        assertEquals(
            "[新聞] 台積電營收創新高",
            PttUrlAndImageHelper.extractThreadBaseTitle("Re: Fw: Re: [新聞] 台積電營收創新高")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            PttUrlAndImageHelper.extractYoutubeVideoId("https://www.youtube.com/watch?v=dQw4w9WgXcQ&t=42s")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            PttUrlAndImageHelper.extractYoutubeVideoId("https://youtu.be/dQw4w9WgXcQ?si=12345")
        )
        assertEquals(
            "dQw4w9WgXcQ",
            PttUrlAndImageHelper.extractYoutubeVideoId("https://www.youtube.com/shorts/dQw4w9WgXcQ")
        )

        val longPush = "這是一段超過二十二個中文字的超長推文測試內容，用來驗證自動切分多段推文是否準確不會被批踢踢截斷！"
        val segments = PttUrlAndImageHelper.splitPushCommentSegments(longPush, maxColsPerSegment = 44)
        assertTrue(segments.size >= 2)
        for (seg in segments) {
            val cols = seg.fold(0) { acc, ch -> acc + if (ch.code < 0x80) 1 else 2 }
            assertTrue("Segment '$seg' exceeded 44 cols ($cols)", cols <= 44)
        }
    }

    @Test
    fun `parseArticleDetail converts YouTube links to static YoutubePreview blocks`() {
        val html = """
            <html><body>
            <div id="main-content" class="bbs-screen bbs-content">
                <div class="article-metaline"><span class="article-meta-tag">作者</span><span class="article-meta-value">bob (Bob)</span></div>
                <div class="article-metaline-right"><span class="article-meta-tag">看板</span><span class="article-meta-value">C_Chat</span></div>
                <div class="article-metaline"><span class="article-meta-tag">標題</span><span class="article-meta-value">[閒聊] PV預告</span></div>
                <div class="article-metaline"><span class="article-meta-tag">時間</span><span class="article-meta-value">Sat Nov 28 11:00:00 2026</span></div>
                最新預告：
                <a href="https://youtu.be/dQw4w9WgXcQ">https://youtu.be/dQw4w9WgXcQ</a>
                ※ 發信站: 批踢踢實業坊(ptt.cc), 來自: 1.2.3.4
            </div>
            </body></html>
        """.trimIndent()

        val detail = PttHtmlParser.parseArticleDetail(
            url = "https://www.ptt.cc/bbs/C_Chat/M.1795830000.A.999.html",
            boardFallback = "C_Chat",
            html = html
        )
        val ytBlocks = detail.blocks.filterIsInstance<ArticleBlock.YoutubePreview>()
        assertEquals(1, ytBlocks.size)
        assertEquals("dQw4w9WgXcQ", ytBlocks[0].videoId)
        assertEquals("https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg", ytBlocks[0].thumbnailUrl)
    }

    @Test
    fun `rankBalancedCustomHot caps mega-board at 4 slots and surfaces smaller boards fairly`() {
        val repo = PttRepository(OkHttpClient())
        val nowSec = 1_795_830_000L

        fun makePost(board: String, idx: Int, pushScore: Int): ArticleSummary = ArticleSummary(
            id = "M.${nowSec - 1800}.A.00$idx",
            aid = null,
            board = board,
            boardLabel = board,
            category = "閒聊",
            cleanTitle = "$board post $idx",
            title = "[閒聊] $board post $idx",
            author = "user$idx",
            dateText = "11/28",
            timestampSeconds = nowSec - 1800L,
            pushText = pushScore.toString(),
            pushScore = pushScore,
            url = "https://www.ptt.cc/bbs/$board/M.${nowSec - 1800}.A.00$idx.html"
        )

        val gossipList = (1..8).map { makePost("Gossiping", it, 100) }
        val macShopList = (1..3).map { makePost("MacShop", it, 18) }
        val ranked = repo.rankBalancedCustomHot(
            boardMap = linkedMapOf(
                "Gossiping" to gossipList,
                "MacShop" to macShopList
            ),
            nowSec = nowSec
        )

        val gossipCount = ranked.count { it.board == "Gossiping" }
        val macShopCount = ranked.count { it.board == "MacShop" }
        assertEquals(4, gossipCount)
        assertEquals(3, macShopCount)
        // With velocity-based scoring, Gossiping (100 pushes) normalization is higher than MacShop (18 pushes),
        // so MacShop appears just after the 4 Gossiping slots — but all 3 MacShop posts still make the list.
        val firstMacShopIndex = ranked.indexOfFirst { it.board == "MacShop" }
        assertTrue("Expected MacShop to appear within top 6 (after 4 Gossiping), got index $firstMacShopIndex", firstMacShopIndex in 0..5)
    }

    @Test
    fun `aidToUrl and filenameToAid form exact bijection matching real Gossiping post`() {
        val realUrl = "https://www.ptt.cc/bbs/Gossiping/M.1795857343.A.12C.html"
        val aid = PttUrlAndImageHelper.filenameToAid(realUrl)
        assertEquals("#1h2fk_4i", aid)
        assertEquals("M.1795857343.A.12C", PttUrlAndImageHelper.aidToArticleId("#1h2fk_4i"))
        assertEquals(realUrl, PttUrlAndImageHelper.aidToUrl("Gossiping", "#1h2fk_4i"))
    }

    @Test
    fun `PttDualChannelMerger parses BBS board rows and merges live articles and push counts`() {
        val bbsScreen = buildString {
            appendLine("【板主:test】                 批踢踢實業坊                 看板《Gossiping》")
            appendLine("[←]離開 [→]閱讀 [Ctrl-P]發表文章 [d]刪除 [z]精華區 [i]看板資訊/設定 [h]說明")
            appendLine("   編號    日 期 作  者       文  章  標  題                        人氣:12345")
            appendLine(" 783419      11/28 -            □ (本文已被刪除) [hunter0954]")
            appendLine(" 783420 +  2211/28 FunXin       □ [問卦] 台南人是這次最可憐的嗎？")
            appendLine("●783421 ~  爆11/28 mayday24     R: [問卦] 想看賤畜崩潰要看哪台？")
            appendLine(" 783422 +    11/28 brandnew     □ [爆卦] 剛剛發表的最新文章網頁版還沒有")
            appendLine("   ★   !  爆 7/04 ubcs         □ [公告] 八卦板板規")
            repeat(15) { appendLine("") }
            append(" 文章選讀  (y)回應(X)推文(^X)轉錄 (=[]<>)相關主題")
        }

        assertEquals("Gossiping", PttDualChannelMerger.extractCurrentBoardFromHeader(bbsScreen))
        val rows = PttDualChannelMerger.parseBbsBoardRows(bbsScreen)
        assertEquals(4, rows.size) // deleted row skipped
        assertEquals(783420, rows[0].articleNumber)
        assertEquals("22", rows[0].pushText)
        assertEquals("11/28", rows[0].dateText)
        assertEquals("FunXin", rows[0].author)

        assertEquals("Re: [問卦] 想看賤畜崩潰要看哪台？", rows[1].fullTitle)
        assertEquals("爆", rows[1].pushText)
        assertTrue(rows[3].isPinned)
        assertEquals("7/04", rows[3].dateText)

        // Simulate Web page where FunXin's post still has "" (0 pushes) and brandnew's post isn't exported yet
        val webPage = BoardPage(
            board = "Gossiping",
            articles = listOf(
                ArticleSummary(
                    id = "M.1700000000.A.001",
                    aid = "#1bXXXXXX",
                    board = "Gossiping",
                    boardLabel = "八卦",
                    category = "公告",
                    cleanTitle = "八卦板板規",
                    title = "[公告] 八卦板板規",
                    author = "ubcs",
                    dateText = "7/04",
                    isPinned = true,
                    timestampSeconds = 1700000000L,
                    pushText = "爆",
                    pushScore = 100,
                    url = "https://www.ptt.cc/bbs/Gossiping/M.1700000000.A.001.html"
                ),
                ArticleSummary(
                    id = "M.1795857343.A.12C",
                    aid = "#1h2fk_4i",
                    board = "Gossiping",
                    boardLabel = "八卦",
                    category = "問卦",
                    cleanTitle = "台南人是這次最可憐的嗎？",
                    title = "[問卦] 台南人是這次最可憐的嗎？",
                    author = "FunXin",
                    dateText = "11/28",
                    isPinned = false,
                    timestampSeconds = 1795857343L,
                    pushText = "",
                    pushScore = 0,
                    url = "https://www.ptt.cc/bbs/Gossiping/M.1795857343.A.12C.html"
                )
            ),
            prevPageUrl = "https://www.ptt.cc/bbs/Gossiping/index39000.html",
            newestPageUrl = "https://www.ptt.cc/bbs/Gossiping/index.html"
        )

        val brandNewSummary = ArticleSummary(
            id = "M.1795857400.A.999",
            aid = "#1h2fl0dZ",
            board = "Gossiping",
            boardLabel = "八卦",
            category = "爆卦",
            cleanTitle = "剛剛發表的最新文章網頁版還沒有",
            title = "[爆卦] 剛剛發表的最新文章網頁版還沒有",
            author = "brandnew",
            dateText = "11/28",
            isPinned = false,
            timestampSeconds = 1795857400L,
            pushText = "",
            pushScore = 0,
            url = "https://www.ptt.cc/bbs/Gossiping/M.1795857400.A.999.html"
        )

        val merged = PttDualChannelMerger.mergeBoardPage(
            webPage = webPage,
            bbsNewArticles = listOf(brandNewSummary),
            bbsRawRows = rows,
            boardFallback = "Gossiping"
        )
        assertEquals(3, merged.articles.size)
        // Pinned stays #0, brand-new BBS post is prepended at #1, FunXin's push count upgraded "" -> "22" at #2!
        assertTrue(merged.articles[0].isPinned)
        assertEquals("brandnew", merged.articles[1].author)
        assertEquals("FunXin", merged.articles[2].author)
        assertEquals("22", merged.articles[2].pushText)
        assertEquals(22, merged.articles[2].pushScore)
    }

    @Test
    fun `PttDualChannelMerger parses BBS live pushes and merges both 0-push Web lag and tail overlap`() {
        val bbsLines = listOf(
            " 作者  FunXin ()                                             看板  Gossiping",
            " 標題  [問卦] 台南人是這次最可憐的嗎？",
            " 時間  Sat Nov 28 17:15:41 2026",
            "───────────────────────────────────────",
            "這幾天新聞一直報烏山頭光電板上樓梯",
            "--",
            "※ 發信站: 批踢踢實業坊(ptt.cc), 來自: 27.52.225.123 (臺灣)",
            "推 Chantie01: 已經很多人不想喝光電水了               27.52.1.1 11/28 17:16",
            "→ sos501201: 恭喜本省人                                       11/28 17:16",
            "噓 brokenlin: 早==                                             11/28 17:16"
        )
        val bbsDetail = PttDualChannelMerger.parseBbsArticleLines(
            url = "https://www.ptt.cc/bbs/Gossiping/M.1795857343.A.12C.html",
            boardFallback = "Gossiping",
            aidFallback = "#1h2fk_4i",
            orderedLines = bbsLines
        )
        assertEquals("FunXin", bbsDetail.authorId)
        assertEquals(3, bbsDetail.pushes.size)
        assertEquals("Chantie01", bbsDetail.pushes[0].userId)
        assertEquals("11/28 17:16", bbsDetail.pushes[0].dateTimeText)

        // 1) Web has 0 pushes (7.mp4 scenario), BBS has 3 pushes -> merged gets all 3!
        val staleWeb = bbsDetail.copy(pushes = emptyList())
        val (mergedFromZero, addedFromZero) = PttDualChannelMerger.mergeArticleDetails(
            webDetail = staleWeb,
            bbsResult = PttDualChannelMerger.BbsArticleResult(bbsDetail, isCompleteAllPushes = true)
        )
        assertEquals(3, mergedFromZero!!.pushes.size)
        assertEquals(3, addedFromZero)

        // 2) Sliding-window tail overlap: Web has floors 1..5, BBS tail window captured [floor4, floor5, floor6, floor7]
        val webFive = (1..5).map { f ->
            PushComment(f, "推", "user$f", "留言內容$f", "11/28 17:16")
        }
        val bbsTailWindow = (4..7).mapIndexed { idx, f ->
            PushComment(idx + 1, "推", "user$f", "留言內容$f", "11/28 17:17")
        }
        val (mergedOverlap, addedOverlap) = PttDualChannelMerger.mergePushLists(
            webPushes = webFive,
            bbsPushes = bbsTailWindow,
            bbsIsCompleteAllPushes = false
        )
        assertEquals(7, mergedOverlap.size)
        assertEquals(2, addedOverlap)
        assertEquals(6, mergedOverlap[5].floor)
        assertEquals("user6", mergedOverlap[5].userId)
        assertEquals(7, mergedOverlap[6].floor)
        assertEquals("user7", mergedOverlap[6].userId)

        // 3) Monotonic refresh: when existingDetail already has 5 pushes and stale Web returns 0 pushes
        // before live BBS (7 pushes) finishes, pushes NEVER shrink to 0 mid-flight!
        val existingWithFive = staleWeb.copy(pushes = webFive)
        val (midFlightMerged, _) = PttDualChannelMerger.mergeArticleDetails(
            webDetail = staleWeb, // 0 pushes on stale web!
            bbsResult = null,     // BBS still in flight!
            existingDetail = existingWithFive
        )
        assertEquals(5, midFlightMerged!!.pushes.size)

        val (finalMerged, _) = PttDualChannelMerger.mergeArticleDetails(
            webDetail = staleWeb,
            bbsResult = PttDualChannelMerger.BbsArticleResult(
                detail = staleWeb.copy(pushes = bbsTailWindow),
                isCompleteAllPushes = false
            ),
            existingDetail = midFlightMerged
        )
        assertEquals(7, finalMerged!!.pushes.size)
        assertEquals("user7", finalMerged.pushes.last().userId)
    }

    @Test
    fun `PttBbsSessionClient matches official mbbsd comment() vkey choices and y_N confirmation`() {
        // 1) Standard board prompt: 1.值得推薦 2.給它噓聲 3.只加→註解 [1]?
        val standardPrompt = "您覺得這篇文章 1.值得推薦 2.給它噓聲 3.只加→註解 [1]? "
        assertTrue(BbsPushAndReplyService.isPushChoicePrompt(standardPrompt))
        assertEquals("1", BbsPushAndReplyService.resolvePushChoiceKey(standardPrompt, com.nuptt.app.model.PushType.PUSH))
        assertEquals("2", BbsPushAndReplyService.resolvePushChoiceKey(standardPrompt, com.nuptt.app.model.PushType.BOO))
        assertEquals("3", BbsPushAndReplyService.resolvePushChoiceKey(standardPrompt, com.nuptt.app.model.PushType.ARROW))

        // 2) BRD_NO_DOWNVOTE board in mbbsd/bbs.c skips i==1 (`continue`), printing `1.值得推薦 3.只加→註解 [1]? `
        val noBooPrompt = "您覺得這篇文章 1.值得推薦 3.只加→註解 [1]? "
        assertEquals("1", BbsPushAndReplyService.resolvePushChoiceKey(noBooPrompt, com.nuptt.app.model.PushType.PUSH))
        assertEquals(null, BbsPushAndReplyService.resolvePushChoiceKey(noBooPrompt, com.nuptt.app.model.PushType.BOO))
        assertEquals("3", BbsPushAndReplyService.resolvePushChoiceKey(noBooPrompt, com.nuptt.app.model.PushType.ARROW))

        // 3) Official mbbsd/bbs.c line 3320 confirmation prompt & modern PTT `文章列表` footer
        val officialConfirm = "推 testuser: 有圖給推                                        確定[y/N]:"
        val modernBoardFooter = " 文章列表  (^P)發表 (y)回應 (X)推文 (d)刪除 (→)閱讀 (b)進板  (←)離開 (h)說明"
        val legacyBoardFooter = " 文章選讀  (y)回應(X)推文(^X)轉錄 (=[]<>)相關主題"
        assertTrue(BbsPushAndReplyService.isPushConfirmPrompt(officialConfirm))
        assertTrue(!BbsPushAndReplyService.isPushConfirmPrompt(modernBoardFooter))
        assertTrue(BbsBoardService.isBoardArticleListFooter(modernBoardFooter))
        assertTrue(BbsBoardService.isBoardArticleListFooter(legacyBoardFooter))

        // 4) Broken pipe IOException translates into clear user-facing Traditional Chinese
        val translated = BbsWsSession.formatBbsException(java.net.SocketException("Broken pipe"))
        assertTrue(translated.message!!.contains("PTT 即時連線已中斷"))

        // 5) Monotonic AID lookup selection skips all BBS rows <= maxMatchedNum (0 wasted Q popups!)
        val rawRows = listOf(
            PttDualChannelMerger.BbsRawBoardRow(101, false, "", "12", 12, "11/26", "msun", "[情報] 舊文1", "情報", "舊文1"),
            PttDualChannelMerger.BbsRawBoardRow(102, false, "", "20", 20, "11/26", "ryoma1", "Fw: [法米通]GTA6首週登頂", "法米通", "GTA6"),
            PttDualChannelMerger.BbsRawBoardRow(103, false, "", "", 0, "11/28", "newbie", "[閒聊] 剛發的新文", "閒聊", "剛發的新文")
        )
        val knownWeb = listOf(
            ArticleSummary(
                id = "M.1795700790.A.F5A",
                aid = "#1h2abcde",
                board = "NSwitch",
                boardLabel = "NSwitch",
                category = "法米通",
                cleanTitle = "GTA6首週登頂",
                title = "Fw: [法米通]GTA6首週登頂！桃鐵2靠體驗版重返銷售榜",
                author = "ryoma1",
                dateText = "11/26",
                timestampSeconds = 1795700790L,
                pushText = "20",
                pushScore = 20,
                url = "https://www.ptt.cc/bbs/NSwitch/M.1795700790.A.F5A.html"
            )
        )
        // Row #101 is older than #102 (`maxMatchedNum = 102`), so ONLY #103 needs `Q`!
        val toQuery = BbsBoardService.selectUnmatchedBbsRowsForAidLookup(rawRows, knownWeb)
        assertEquals(1, toQuery.size)
        assertEquals(103, toQuery[0].articleNumber)
    }

    @Test
    fun `three hot ranking modes (AGGRESSIVE, STANDARD v2_0, SLOW 24h) behave distinctly as designed`() {
        val repo = PttRepository(OkHttpClient())
        val nowSec = 1_795_900_000L

        fun post(id: String, title: String, pushScore: Int, ageMinutes: Long): ArticleSummary = ArticleSummary(
            id = "M.${nowSec - ageMinutes * 60}.A.$id",
            aid = null,
            board = "Gossiping",
            boardLabel = "八卦",
            category = "問卦",
            cleanTitle = title,
            title = title,
            author = "user_$id",
            dateText = "11/29",
            timestampSeconds = nowSec - ageMinutes * 60L,
            pushText = if (pushScore >= 100) "爆" else pushScore.toString(),
            pushScore = pushScore,
            url = "https://www.ptt.cc/bbs/Gossiping/M.${nowSec - ageMinutes * 60}.A.$id.html"
        )

        val freshSurge = post("001", "[爆卦] 剛發十分鐘衝25推快訊", pushScore = 25, ageMinutes = 10)
        val settledBao = post("002", "[問卦] 十小時前的經典爆文", pushScore = 100, ageMinutes = 600)
        val staleOver24h = post("003", "[問卦] 三十小時前的過期爆文", pushScore = 100, ageMinutes = 1800)

        // 1) AGGRESSIVE: 10-min 25-push surge beats 10-hour 爆 post
        assertTrue(
            repo.computeHeatScore(freshSurge, nowSec, HotRankingMode.AGGRESSIVE) >
                repo.computeHeatScore(settledBao, nowSec, HotRankingMode.AGGRESSIVE)
        )
        // AGGRESSIVE cluster boost: 3 Re: posts on same topic outrank a solo post with identical pushes & age
        val solo = post("101", "[問卦] 單一獨立話題測試", pushScore = 20, ageMinutes = 40)
        val wave1 = post("102", "[新聞] 選舉開票重大事件", pushScore = 20, ageMinutes = 40)
        val wave2 = post("103", "Re: [新聞] 選舉開票重大事件", pushScore = 12, ageMinutes = 30)
        val wave3 = post("104", "Re: [新聞] 選舉開票重大事件", pushScore = 10, ageMinutes = 20)
        val aggressiveRanked = repo.rankArticlesByHeatAndBurst(
            listOf(solo, wave1, wave2, wave3),
            nowSec = nowSec,
            maxTotal = 10,
            mode = HotRankingMode.AGGRESSIVE
        )
        // Cluster wave beats identical-age/identical-push solo post
        assertTrue(aggressiveRanked.first().url in setOf(wave1.url, wave2.url, wave3.url))
        assertTrue(
            aggressiveRanked.indexOfFirst { it.url == wave1.url } <
                aggressiveRanked.indexOfFirst { it.url == solo.url }
        )

        // 2) STANDARD (exact v2.0.0 restoration): NO cluster boost, so solo & wave1 tie on score
        val standardSolo = repo.computeHeatScore(solo, nowSec, HotRankingMode.STANDARD)
        val standardWave1 = repo.computeHeatScore(wave1, nowSec, HotRankingMode.STANDARD)
        assertEquals(standardSolo, standardWave1, 0.0001)
        // STANDARD balanced custom hot restores v2.0.0 MacShop placement in 0..3
        val gossipList = (1..8).map { post("G$it", "[問卦] Gossip $it", 100, 30).copy(board = "Gossiping") }
        val macShopList = (1..3).map { post("M$it", "[販售] Mac $it", 18, 30).copy(board = "MacShop") }
        val standardBalanced = repo.rankBalancedCustomHot(
            boardMap = linkedMapOf("Gossiping" to gossipList, "MacShop" to macShopList),
            nowSec = nowSec,
            mode = HotRankingMode.STANDARD
        )
        val firstMacIdx = standardBalanced.indexOfFirst { it.board == "MacShop" }
        assertTrue("STANDARD v2.0.0 should place MacShop in 0..3, got $firstMacIdx", firstMacIdx in 0..3)

        // 3) SLOW (24-hour settled digest): 10h 爆 post decisively beats 10m 25-push post,
        // and posts beyond 24h drop sharply below posts inside the 24h window.
        val slowSettled = repo.computeHeatScore(settledBao, nowSec, HotRankingMode.SLOW)
        val slowFresh = repo.computeHeatScore(freshSurge, nowSec, HotRankingMode.SLOW)
        val slowOver24h = repo.computeHeatScore(staleOver24h, nowSec, HotRankingMode.SLOW)
        assertTrue("SLOW should rank settled 10h 爆 ($slowSettled) above 10m 25-push ($slowFresh)", slowSettled > slowFresh)
        assertTrue("SLOW should penalize >24h post ($slowOver24h) below 24h window ($slowSettled)", slowSettled > slowOver24h * 3.0)
    }

    @Test
    fun `BBS pagination cursor round-trips cleanly for pure PTT connection mode`() {
        val cursor = BbsBoardService.buildBbsPaginationCursor("Gossiping", 783420)
        assertEquals("bbs://Gossiping/before/783420", cursor)
        assertEquals("Gossiping" to 783420, BbsBoardService.parseBbsPaginationCursor(cursor))
        assertEquals(null, BbsBoardService.parseBbsPaginationCursor("https://www.ptt.cc/bbs/Gossiping/index39000.html"))
        assertEquals(null, BbsBoardService.parseBbsPaginationCursor(null))
    }

    @Test
    fun `captureReaderViewport captures very last newest push despite pmore synthetic header separator`() {
        // Real PTT pmore.c screen: 3 header lines + 1 synthetic `───` separator row + body + newest push.
        // File has 10 lines (`第 01~10 行`), so screen occupies rows 0..10 (11 rows, NOT 10!).
        val page1Rows = mutableListOf(
            " 作者  opuser (OP)                                           看板  C_Chat",
            " 標題  [閒聊] 測試文章",
            " 時間  Tue Dec  1 00:08:00 2026",
            "───────────────────────────────────────",
            "正文第一行",
            "https://imgur.com/T95SiBq",
            "--",
            "※ 發信站: 批踢踢實業坊(ptt.cc), 來自: 1.2.3.4",
            "※ 文章網址: https://www.ptt.cc/bbs/C_Chat/M.1796054880.A.123.html",
            "→ desperado38: 哈哈哈阿                                           12/01 00:09",
            "→ desperado38: 哈哈哈                                             12/01 00:09"
        )
        while (page1Rows.size < 23) page1Rows.add("")
        page1Rows.add(" 瀏覽 第 1/1 頁 (100%)  目前顯示: 第 01~10 行  (y)回應(X%)推文(h)說明(←)離開")

        val lineMap = java.util.TreeMap<Int, String>()
        val status = PttDualChannelMerger.captureReaderViewport(page1Rows.joinToString("\n"), lineMap)
        assertNotNull(status)
        val parsed = PttDualChannelMerger.parseBbsArticleLines(
            url = "https://www.ptt.cc/bbs/C_Chat/M.1796054880.A.123.html",
            boardFallback = "C_Chat",
            aidFallback = "#1h2XXXXX",
            orderedLines = lineMap.values.toList()
        )
        assertEquals(2, parsed.pushes.size)
        assertEquals("哈哈哈阿", parsed.pushes[0].content)
        assertEquals("哈哈哈", parsed.pushes[1].content)

        // Also verify multi-page overlap aligns cleanly with zero duplicate lines
        val multiPage1 = mutableListOf(
            " 作者  opuser (OP)                                           看板  C_Chat",
            " 標題  [閒聊] 多頁測試",
            " 時間  Tue Dec  1 00:08:00 2026",
            "───────────────────────────────────────"
        )
        for (lineNum in 4..22) {
            multiPage1.add("內文第 $lineNum 行")
        }
        multiPage1.add(" 瀏覽 第 1/2 頁 (75%)  目前顯示: 第 01~22 行  (y)回應(X%)推文(h)說明(←)離開")

        val multiPage2 = mutableListOf<String>()
        for (lineNum in 8..22) {
            multiPage2.add("內文第 $lineNum 行")
        }
        multiPage2.add("※ 發信站: 批踢踢實業坊(ptt.cc), 來自: 1.2.3.4")
        multiPage2.add("推 user1: 第一推                                                 12/01 00:09")
        multiPage2.add("推 user2: 最新第二推                                             12/01 00:10")
        while (multiPage2.size < 23) multiPage2.add("")
        multiPage2.add(" 瀏覽 第 2/2 頁 (100%)  目前顯示: 第 08~25 行  (y)回應(X%)推文(h)說明(←)離開")

        val multiMap = java.util.TreeMap<Int, String>()
        PttDualChannelMerger.captureReaderViewport(multiPage1.joinToString("\n"), multiMap)
        PttDualChannelMerger.captureReaderViewport(multiPage2.joinToString("\n"), multiMap)
        val multiParsed = PttDualChannelMerger.parseBbsArticleLines(
            url = "https://www.ptt.cc/bbs/C_Chat/M.1796054880.A.999.html",
            boardFallback = "C_Chat",
            aidFallback = "#1h2YYYYY",
            orderedLines = multiMap.values.toList()
        )
        assertEquals(2, multiParsed.pushes.size)
        assertEquals("最新第二推", multiParsed.pushes[1].content)
        val textBlocks = multiParsed.blocks.filterIsInstance<ArticleBlock.TextLine>().map { it.text }
        assertEquals(textBlocks.distinct().size, textBlocks.size) // zero duplicated overlap lines!
    }

    @Test
    fun `parsePostCategoriesFromScreen and extractPostRestrictionError handle real PTT Ctrl+P screens`() {
        val gossipPostScreen = buildString {
            appendLine("發表文章於【 Gossiping 】看板")
            appendLine("看板種類：1.問卦 2.新聞 3.爆卦 4.協尋 5.3C討論 6.    7.閒聊 8.其他")
            append("選擇文章類別 (1~8, 空白自訂): ")
        }
        val categories = BbsArticleService.parsePostCategoriesFromScreen(gossipPostScreen)
        assertEquals(7, categories.size) // slot 6 is empty and skipped
        assertEquals(1, categories[0].index)
        assertEquals("問卦", categories[0].label)
        assertEquals(5, categories[4].index)
        assertEquals("3C討論", categories[4].label)
        assertEquals(7, categories[5].index)
        assertEquals("閒聊", categories[5].label)
        assertEquals(null, BbsArticleService.extractPostRestrictionError(gossipPostScreen))

        val bucketScreen = "◆ 抱歉，您已被水桶中，尚無法發文！ 請按任意鍵繼續"
        val err = BbsArticleService.extractPostRestrictionError(bucketScreen)
        assertNotNull(err)
        assertTrue(err!!.contains("水桶"))

        // Exact real pttbbs mbbsd/bbs.c do_post_article() screen for Test board:
        // Row 19: 發表文章於【 Test 】 ... 看板
        // Row 21: 種類：1.問題 2.  QA 3.討論 ... (1-8或不選)
        val realPttbbsTestScreen = buildString {
            appendLine("┌─────────────────────────────────┐")
            appendLine("│ (1) 本板為測試用看板，請勿洗板。 │")
            appendLine("│ (4) 禁止發表同內容文章5篇以上。 │")
            appendLine("└─────────────────────────────────┘")
            appendLine("發表文章於【 Test 】 測試看板 看板")
            appendLine("")
            append("種類：1.測試 2.  QA 3.討論 4.心得 5.閒聊 6.請益 7.情報 8.公告 (1-8或不選)")
        }
        assertTrue(BbsArticleService.isPostCategoryOrTitlePrompt(realPttbbsTestScreen))
        assertTrue(BbsArticleService.hasCategorySelectionPrompt(realPttbbsTestScreen))
        assertEquals(null, BbsArticleService.extractPostRestrictionError(realPttbbsTestScreen))
        val realCategories = BbsArticleService.parsePostCategoriesFromScreen(realPttbbsTestScreen)
        assertEquals(8, realCategories.size)
        assertEquals("測試", realCategories[0].label)
        assertEquals("QA", realCategories[1].label)
        assertEquals("公告", realCategories[7].label)

        // Pure boxed post_note before category screen must ALSO not false-positive even if rules mention 標題： / 編輯文章
        val pureBoxedPostNote = buildString {
            appendLine("┌─────────────────────────────────┐")
            appendLine("│ (1) 請注意標題：不可空白，編輯文章請遵守板規。 │")
            appendLine("│ (4) 禁止發表同內容文章5篇以上。 │")
            appendLine("└─────────────────────────────────┘")
            append("請按任意鍵繼續")
        }
        assertEquals(null, BbsArticleService.extractPostRestrictionError(pureBoxedPostNote))
        assertTrue(!BbsArticleService.isPostCategoryOrTitlePrompt(pureBoxedPostNote))
        assertTrue(!BbsArticleService.hasCategorySelectionPrompt(pureBoxedPostNote))
        assertTrue(!BbsArticleService.hasTitleInputPrompt(pureBoxedPostNote))
        assertTrue(!BbsArticleService.isEditorScreen(pureBoxedPostNote))

        // Multi-page post_note pager mentioning 標題： must NOT trigger title prompt
        val pagedPostNote = buildString {
            appendLine("發文注意事項：標題：請務必包含分類")
            append(" 瀏覽 第 1/2 頁 (50%)  目前顯示: 第 01~22 行  (←)離開")
        }
        assertTrue(!BbsArticleService.isPostCategoryOrTitlePrompt(pagedPostNote))
        assertTrue(!BbsArticleService.hasTitleInputPrompt(pagedPostNote))

        // Once PTT advances to 標題： prompt below 種類：, hasTitleInputPrompt=true and hasCategorySelectionPrompt=false
        val titlePromptAfterCategory = buildString {
            appendLine("發表文章於【 Test 】 測試看板 看板")
            appendLine("種類：1.測試 2.  QA 3.討論 (1-8或不選)")
            append("標題：[測試] ")
        }
        assertTrue(BbsArticleService.isPostCategoryOrTitlePrompt(titlePromptAfterCategory))
        assertTrue(BbsArticleService.hasTitleInputPrompt(titlePromptAfterCategory))
        assertTrue(!BbsArticleService.hasCategorySelectionPrompt(titlePromptAfterCategory))

        // Post template selector prompt detection (both numbered menu and y/N style)
        val templateMenu = buildString {
            appendLine("選擇範本：")
            appendLine("0. 不使用範本")
            appendLine("1. 測試範本")
            append("請輸入範本編號 (0-1): ")
        }
        assertTrue(BbsArticleService.isPostTemplatePrompt(templateMenu))
        assertTrue(!BbsArticleService.isEditorScreen(templateMenu))

        val templateYesNo = "請問要套用範本嗎？[y/N]: "
        assertTrue(BbsArticleService.isPostTemplatePrompt(templateYesNo))

        // Real vedit screen
        val veditScreen = buildString {
            repeat(23) { appendLine("") }
            append(" 編輯文章  (^Z)說明 (^X)離開  [插入] [雙字元] 行:1,1")
        }
        assertTrue(BbsArticleService.isEditorScreen(veditScreen))
        assertTrue(!BbsArticleService.isPostTemplatePrompt(veditScreen))

        // Diagnostic screen tail summary skips box borders
        val tail = BbsArticleService.summarizeScreenTail(pureBoxedPostNote)
        assertTrue(tail.contains("請按任意鍵繼續"))
    }

    @Test
    fun `parseMailInboxScreen and parseBbsMailLines parse PTT private mailbox and mail body accurately`() {
        val inboxScreen = buildString {
            appendLine("【郵件選單】                 批踢踢實業坊                 看板《Gossiping》")
            appendLine("[←]離開 [→]閱讀信件 [d]刪除 [m]標記 [r/y]回信 [s]寄信 [h]求助")
            appendLine("   編號    日 期 作  者       信  件  標  題                (容量:45/200篇)")
            appendLine("●   42 +  12/01 buyer123     □ [販售] 請問 Mac mini 還有嗎？")
            appendLine("    43 r  12/01 seller456    R: [販售] 台北面交時間")
            appendLine("    44 m   7/04 [系統]       ◇ 登入通知")
            appendLine("    45 M  12/01 vipUser      □ 重要未讀且標記")
            repeat(16) { appendLine("") }
            append(" 郵件選單  (r/y)回信 (d)刪除 (m)標記 (→)閱讀信件 (←)離開")
        }

        assertTrue(BbsMailService.isMailInboxFooter(inboxScreen.lines().last()))
        val (mails, used, max) = BbsMailService.parseMailInboxScreen(inboxScreen)
        assertEquals(45, used)
        assertEquals(200, max)
        assertEquals(4, mails.size)

        assertEquals(42, mails[0].index)
        assertTrue(mails[0].isUnread)
        assertTrue(!mails[0].isReplied)
        assertEquals("buyer123", mails[0].senderId)
        assertEquals("[販售] 請問 Mac mini 還有嗎？", mails[0].title)

        assertEquals(43, mails[1].index)
        assertTrue(!mails[1].isUnread)
        assertTrue(mails[1].isReplied)
        assertEquals("Re: [販售] 台北面交時間", mails[1].title)

        assertEquals(44, mails[2].index)
        assertTrue(mails[2].isMarked)
        assertEquals("[系統]", mails[2].senderId)
        assertEquals("7/04", mails[2].dateText)

        assertEquals(45, mails[3].index)
        assertTrue(mails[3].isUnread)
        assertTrue(mails[3].isMarked)

        // Parse full mail content including inline image, quote, and origin
        val mailLines = listOf(
            " 作者  buyer123 (小買家)",
            " 標題  [販售] 請問 Mac mini 還有嗎？",
            " 時間  Tue Dec  1 15:20:00 2026",
            "───────────────────────────────────────",
            "你好，請問這台還在嗎？",
            "參考圖片：https://i.imgur.com/F1yUWLI.jpeg",
            ": 台北捷運可面交",
            "--",
            "※ 發信站: 批踢踢實業坊(ptt.cc), 來自: 1.2.3.4 (臺灣)"
        )
        val mailDetail = PttDualChannelMerger.parseBbsMailLines(
            mailIndex = 42,
            fallbackSender = "buyer123",
            fallbackTitle = "[販售] 請問 Mac mini 還有嗎？",
            orderedLines = mailLines
        )
        assertEquals("buyer123", mailDetail.senderId)
        assertEquals("Tue Dec  1 15:20:00 2026", mailDetail.sentTime)
        assertEquals(1, mailDetail.blocks.filterIsInstance<ArticleBlock.InlineImage>().size)
        assertTrue(mailDetail.blocks.filterIsInstance<ArticleBlock.TextLine>().any { it.isQuote })
        assertEquals(1, mailDetail.originLines.size)
        assertTrue(mailDetail.rawBodyText.contains("你好，請問這台還在嗎？"))
    }

    @Test
    fun `vedit surgical article edit helpers preserve header, origin lines, and all pushes`() {
        val veditScreen = mutableListOf(
            "作者: desperado38 (測試者) 看板: Test",
            "標題: bbbb",
            "時間: Tue Dec  1 22:53:55 2026",
            "",
            "第一行內文",
            "",
            "第二行內文",
            "--",
            "※ 發信站: 批踢踢實業坊(ptt.cc), 來自: 1.2.3.4 (臺灣)",
            "※ 文章網址: https://www.ptt.cc/bbs/Test/M.1796136835.A.F09.html",
            "推 friend01: 幫推                                            12/01 22:55"
        )
        while (veditScreen.size < 23) veditScreen.add("")
        veditScreen.add(" 編輯文章  (^Z)說明 (^X)離開  [插入] [雙字元] 行:1,1")

        val fullScreen = veditScreen.joinToString("\n")
        assertEquals(4, BbsArticleService.countVeditHeaderLines(fullScreen))
        // Rows 4, 5, 6 are body lines; row 7 is `--` -> MUST delete exactly 3 lines and stop!
        assertEquals(3, BbsArticleService.planNextVeditBodyDeleteCount(fullScreen, cursorRow = 4))

        // After deleting 3 body lines, row 4 is `--` -> MUST return 0 so footer & pushes are untouched!
        val afterDeleteRows = veditScreen.toMutableList().apply {
            removeAt(4)
            removeAt(4)
            removeAt(4)
        }
        assertEquals(0, BbsArticleService.planNextVeditBodyDeleteCount(afterDeleteRows.joinToString("\n"), cursorRow = 4))

        // Editable body extraction strips header and footer/pushes cleanly
        val extracted = BbsArticleService.extractEditableBodyFromArticleLines(
            listOf(
                " 作者  desperado38 (測試者)                                 看板  Test",
                " 標題  bbbb",
                " 時間  Tue Dec  1 22:53:55 2026",
                "───────────────────────────────────────",
                "第一行內文",
                "",
                "第二行內文",
                "",
                "--",
                "※ 發信站: 批踢踢實業坊(ptt.cc), 來自: 1.2.3.4",
                "推 friend01: 幫推                                            12/01 22:55"
            )
        )
        assertEquals("第一行內文\n\n第二行內文", extracted)

        // Delete & edit-title prompt detection when PTT leaves trailing blank rows below the prompt
        val delPromptWithTrailingBlanks = buildString {
            appendLine("   688 +  12/03 desperado38  □ abcd")
            appendLine("請確定刪除(Y/N)?[N] ")
            repeat(18) { appendLine("") }
        }
        assertTrue(BbsArticleService.isDeleteArticleConfirmPrompt(delPromptWithTrailingBlanks))

        val delPromptShortForm = buildString {
            appendLine("   688 +  12/03 desperado38  □ abcd")
            appendLine("請確定[N]")
            repeat(18) { appendLine("") }
        }
        assertTrue(BbsArticleService.isDeleteArticleConfirmPrompt(delPromptShortForm))

        val editTitlePromptTop = buildString {
            appendLine("新標題：abcd")
            repeat(20) { appendLine("") }
        }
        assertTrue(BbsArticleService.isEditTitleInputPrompt(editTitlePromptTop))

        // Exact real mbbsd/bbs.c edit_title() screen: row 23 has `標題：abcd` WHILE row 24 keeps `文章列表`!
        val realMbbsdEditTitleInput = buildString {
            repeat(22) { appendLine("") }
            appendLine("標題：abcd")
            append(" 文章列表  (^P)發表 (y)回應 (X)推文 (d)刪除 (→)閱讀 (b)進板  (←)離開 (h)說明")
        }
        assertTrue(BbsArticleService.isEditTitleInputPrompt(realMbbsdEditTitleInput))

        // Exact real mbbsd/bbs.c edit_title() confirmation: row 23 has `確定(Y/N)?[n] ` WHILE row 24 keeps `文章列表`!
        val realMbbsdEditTitleConfirm = buildString {
            repeat(22) { appendLine("") }
            appendLine("確定(Y/N)?[n] ")
            append(" 文章列表  (^P)發表 (y)回應 (X)推文 (d)刪除 (→)閱讀 (b)進板  (←)離開 (h)說明")
        }
        assertTrue(BbsArticleService.isEditTitleConfirmPrompt(realMbbsdEditTitleConfirm))

        // Modern pttbbs bof_bbs_get_post_body() vedit screen: body only (no header/footer) + `~` EOF markers!
        val modernBofVeditScreen = mutableListOf(
            "是洋流非洋流",
            "",
            "-----",
            "Sent from NuPTT on my Vivo V2503."
        )
        while (modernBofVeditScreen.size < 23) modernBofVeditScreen.add("~")
        modernBofVeditScreen.add(" 編輯文章 (^X)存檔 (^C)色碼   (Esc-h)按鍵 (^Z)說明  ∥ 插入 | aipr |  1: 1")
        val bofFull = modernBofVeditScreen.joinToString("\n")
        assertEquals(0, BbsArticleService.countVeditHeaderLines(bofFull))
        // Must delete ONLY the 4 real body lines and STOP strictly at `~` (row 4)!
        assertEquals(4, BbsArticleService.planNextVeditBodyDeleteCount(bofFull, cursorRow = 0))

        // Once all 4 body lines are deleted and row 0 is `~`, MUST return 0!
        val bofEmptyAfterDelete = (List(23) { "~" } +
            " 編輯文章 (^X)存檔 (^C)色碼   (Esc-h)按鍵 (^Z)說明  ∥ 插入 | aipr |  1: 1").joinToString("\n")
        assertEquals(0, BbsArticleService.planNextVeditBodyDeleteCount(bofEmptyAfterDelete, cursorRow = 0))

        // PyPtt-matched login crash-recovery draft prompt MUST send `Q\r` instead of hanging!
        val unfinishedDraftLoginScreen = buildString {
            appendLine("您有一篇文章尚未完成，請問要如何處理？ (S)存入暫存檔 / (Q)放棄 [Q]:")
            appendLine(": -----")
            appendLine(": Sent from NuPTT on my Vivo V2503.")
        }
        assertEquals(
            BbsAuthService.LoginStepDecision.Send("Q\r"),
            BbsAuthService.resolveLoginStepDecision(unfinishedDraftLoginScreen, allowKickDuplicate = false)
        )
        assertEquals(
            BbsAuthService.LoginStepDecision.Send("\r"),
            BbsAuthService.resolveLoginStepDecision("請選擇暫存檔 (0-9)[0]: ", allowKickDuplicate = false)
        )
        assertEquals(
            BbsAuthService.LoginStepDecision.Send("y\r"),
            BbsAuthService.resolveLoginStepDecision("您要刪除以上錯誤嘗試的記錄嗎? [Y/n] ", allowKickDuplicate = false)
        )
        assertEquals(
            BbsAuthService.LoginStepDecision.ReachedMainMenu,
            BbsAuthService.resolveLoginStepDecision("【主功能表】 批踢踢實業坊", allowKickDuplicate = false)
        )
    }

    @Test
    fun `extractCoverImageAndSnippet prioritizes OP link image over push embedded img`() {
        val html = """
            <html><body>
            <div id="main-content">
                <a href="https://i.urusai.cc/BGTrK.jpg">https://i.urusai.cc/BGTrK.jpg</a>
                <div class="push">
                    <span class="push-tag">推</span>
                    <span class="push-userid">someone</span>
                    <span class="push-content">: <a href="https://i.imgur.com/push123.jpg">pic</a></span>
                    <div class="richcontent"><img src="https://i.imgur.com/push123.jpg" /></div>
                </div>
            </div>
            </body></html>
        """.trimIndent()
        val (coverUrl, _) = PttHtmlParser.extractCoverImageAndSnippet(html)
        assertEquals("https://i.urusai.cc/BGTrK.jpg", coverUrl)
    }

    @Test
    fun `shouldCommitSwipeBackPop triggers on light flick or short drag and cancels on reverse flick`() {
        val width = 1080f
        val startSlop = 14f
        // Short 18% drag with zero velocity -> commits pop
        assertTrue(com.nuptt.app.ui.components.shouldCommitSwipeBackPop(width * 0.18f, width, 0f, startSlop))
        // Gentle 350px/s flick after just 24px -> commits pop
        assertTrue(com.nuptt.app.ui.components.shouldCommitSwipeBackPop(24f, width, 350f, startSlop))
        // Tiny accidental move with low velocity -> cancels
        assertTrue(!com.nuptt.app.ui.components.shouldCommitSwipeBackPop(30f, width, 100f, startSlop))
        // Intentional strong reverse flick left -> cancels when under 35%
        assertTrue(!com.nuptt.app.ui.components.shouldCommitSwipeBackPop(width * 0.25f, width, -450f, startSlop))
        // Deep 45% drag with mild thumb-lift wobble -> still commits pop!
        assertTrue(com.nuptt.app.ui.components.shouldCommitSwipeBackPop(width * 0.45f, width, -300f, startSlop))
    }

    @Test
    fun `push cooldown and input prompt helpers guard multi-segment push against silent drops`() {
        val coolWait5 = "禁止快速連續推文，請等 5 秒後再試"
        val coolWait15 = "◆ 推文時間間隔太短，請再等 15 秒，請按任意鍵繼續"
        val coolWait10 = "距離上次推文間隔過短，請等待 10 秒"
        val coolNoSec = "無法在這麼短的時間內連續推文，請稍後再試"
        val partialPacket = "禁止快速連續推文"

        assertTrue(BbsPushAndReplyService.isPushCooldownMessage(coolWait5))
        assertTrue(BbsPushAndReplyService.isPushCooldownMessage(coolWait15))
        assertTrue(BbsPushAndReplyService.isPushCooldownMessage(coolWait10))
        assertTrue(BbsPushAndReplyService.isPushCooldownMessage(coolNoSec))

        assertEquals(5L, BbsPushAndReplyService.parsePushCooldownSeconds(coolWait5))
        assertEquals(15L, BbsPushAndReplyService.parsePushCooldownSeconds(coolWait15))
        assertEquals(10L, BbsPushAndReplyService.parsePushCooldownSeconds(coolWait10))
        assertEquals(null, BbsPushAndReplyService.parsePushCooldownSeconds(coolNoSec))

        // Must catch partial-packet cooldown notice BEFORE `請按任意鍵` finishes arriving
        assertTrue(BbsPushAndReplyService.isPushRejectionOrNotice(partialPacket))

        // Only real push input prompts are accepted; footers/choice/cooldowns must be rejected
        assertTrue(BbsPushAndReplyService.isPushInputPrompt("→ desperado38: "))
        assertTrue(BbsPushAndReplyService.isPushInputPrompt("推 desperado38: "))
        assertTrue(!BbsPushAndReplyService.isPushInputPrompt(" 文章列表  (^P)發表 (y)回應 (X)推文 (d)刪除"))
        assertTrue(!BbsPushAndReplyService.isPushInputPrompt("您覺得這篇文章 1.值得推薦 2.給它噓聲 3.只加→註解 [1]? "))
        assertTrue(!BbsPushAndReplyService.isPushInputPrompt(coolWait5))
    }

    @Test
    fun `resolvedImageUrlCache enforces LRU cap and keeps newest entries`() {
        val total = PttUrlAndImageHelper.MAX_RESOLVED_IMAGE_CACHE_ENTRIES + 120
        for (i in 1..total) {
            PttUrlAndImageHelper.rememberResolvedImageUrl(
                "https://meee.com.tw/captest$i",
                "https://i.meee.com.tw/captest$i.png"
            )
        }
        assertTrue(
            "Cache exceeded max size: ${PttUrlAndImageHelper.resolvedImageUrlCacheSize()}",
            PttUrlAndImageHelper.resolvedImageUrlCacheSize() <= PttUrlAndImageHelper.MAX_RESOLVED_IMAGE_CACHE_ENTRIES
        )
        val latestKey = "https://meee.com.tw/captest$total"
        val latestUrl = "https://i.meee.com.tw/captest$total.png"
        assertEquals(latestUrl, PttUrlAndImageHelper.toOriginalHighResUrl(latestKey))
    }
}
