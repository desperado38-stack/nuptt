package com.nuptt.app.data

import com.nuptt.app.model.ArticleSummary
import com.nuptt.app.model.BoardItem
import com.nuptt.app.model.BoardPage
import com.nuptt.app.model.BoardPostCategory
import com.nuptt.app.data.bbs.BbsWaterballHelpers
import com.nuptt.app.model.PttMailDetail
import com.nuptt.app.model.PttMailInboxPage
import com.nuptt.app.model.PttMailSummary
import com.nuptt.app.model.PttWaterballItem
import com.nuptt.app.model.PushSubmitResult
import com.nuptt.app.model.PushType
import com.nuptt.app.model.WaterballPostAction
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.TreeMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class PttBbsSessionClient(
    okHttpClient: OkHttpClient
) {
    /**
     * Dedicated OkHttpClient for long-lived PTT WebSockets (`wss://ws.ptt.cc/bbs`):
     * - `readTimeout(0)`: prevents HTTP readTimeout from killing the socket while typing/reading.
     * - `pingInterval(20s)`: sends WebSocket PING keepalives every 20s so 4G/5G carrier NAT stays open.
     */
    private val wsOkHttpClient: OkHttpClient = okHttpClient.newBuilder()
        .dns(Dns.SYSTEM)
        .connectTimeout(8, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    companion object {
        private const val PTT_WS_URL = "wss://ws.ptt.cc/bbs"
        private const val PTT_ORIGIN = "https://term.ptt.cc"
        private const val PERSISTENT_IDLE_MAX_MS = 600_000L // 10 min with 20s WS ping keepalive

        /**
         * Selects which live BBS rows strictly need a `Q` (AID/URL) lookup:
         * - When [knownWeb] is non-empty, finds the highest `articleNumber` already present on Web
         *   (`maxMatchedNum`) and ONLY selects rows with `articleNumber > maxMatchedNum` (0 redundant
         *   `Q` popups on boards where Web has already caught up!).
         * - When [knownWeb] is empty (Web unavailable), returns up to 20 latest rows so boards stay full.
         */
        fun selectUnmatchedBbsRowsForAidLookup(
            combinedRaw: List<PttDualChannelMerger.BbsRawBoardRow>,
            knownWeb: List<ArticleSummary>
        ): List<PttDualChannelMerger.BbsRawBoardRow> =
            com.nuptt.app.data.bbs.BbsBoardHelpers.selectUnmatchedBbsRowsForAidLookup(combinedRaw, knownWeb)

        /**
         * Matches PTT's board article-list footer row across both classic (`文章選讀`) and
         * modern `pttbbs` (`文章列表  (^P)發表 (y)回應 (X)推文 (d)刪除 (→)閱讀 ...`).
         */
        fun isBoardArticleListFooter(bottomLine: String): Boolean =
            com.nuptt.app.data.bbs.BbsBoardHelpers.isBoardArticleListFooter(bottomLine)

        fun isPushChoicePrompt(bottomLine: String): Boolean =
            com.nuptt.app.data.bbs.BbsArticleHelpers.isPushChoicePrompt(bottomLine)

        /**
         * Maps user's desired [PushType] to the single-character `vkey()` keystroke in `mbbsd/bbs.c`.
         */
        fun resolvePushChoiceKey(bottomPrompt: String, pushType: PushType): String? =
            com.nuptt.app.data.bbs.BbsArticleHelpers.resolvePushChoiceKey(bottomPrompt, pushType)

        /**
         * Matches PTT's confirmation prompt in `mbbsd/bbs.c` line 3320 (`確定[y/N]:`).
         */
        fun isPushConfirmPrompt(bottomLine: String): Boolean =
            com.nuptt.app.data.bbs.BbsArticleHelpers.isPushConfirmPrompt(bottomLine)

        fun isPushCooldownMessage(message: String): Boolean =
            com.nuptt.app.data.bbs.BbsArticleHelpers.isPushCooldownMessage(message)

        fun parsePushCooldownSeconds(message: String): Long? =
            com.nuptt.app.data.bbs.BbsArticleHelpers.parsePushCooldownSeconds(message)

        fun isPushRejectionOrNotice(bottomLine: String): Boolean {
            return bottomLine.contains("請按任意鍵") ||
                bottomLine.contains("按任意鍵") ||
                bottomLine.contains("禁止推薦") ||
                bottomLine.contains("無法推文") ||
                bottomLine.contains("本文已刪除") ||
                bottomLine.contains("未達看板") ||
                bottomLine.contains("限定管理人員") ||
                bottomLine.contains("檔案太大") ||
                bottomLine.contains("大量推文") ||
                isPushCooldownMessage(bottomLine)
        }

        fun isPushInputPrompt(bottomLine: String): Boolean {
            if (bottomLine.isBlank()) return false
            if (isBoardArticleListFooter(bottomLine) || isPushChoicePrompt(bottomLine) || isPushRejectionOrNotice(bottomLine)) {
                return false
            }
            return bottomLine.contains("推 ") ||
                bottomLine.contains("噓 ") ||
                bottomLine.contains("→ ") ||
                bottomLine.contains(": ") ||
                bottomLine.contains("請輸入留言")
        }

        fun formatBbsException(error: Throwable): Exception {
            if (error is IllegalArgumentException || error is IllegalStateException) {
                return error as Exception
            }
            val raw = error.message.orEmpty()
            return when {
                raw.contains("Broken pipe", ignoreCase = true) ||
                    raw.contains("Connection reset", ignoreCase = true) ||
                    raw.contains("Socket closed", ignoreCase = true) ||
                    raw.contains("WebSocket closed", ignoreCase = true) ||
                    raw.contains("EOF", ignoreCase = true) -> {
                    IOException("PTT 即時連線已中斷（可能因行動網路切換或重複登入達上限），請再試一次", error)
                }
                raw.contains("timeout", ignoreCase = true) -> {
                    IOException("連線至 PTT 伺服器逾時，請檢查網路後再試", error)
                }
                else -> if (error is Exception) error else IOException("PTT 連線發生錯誤", error)
            }
        }

        private val FAV_ITEM_LINE_REGEX = Regex(
            """^[●>\s]*(\d+)\s+(?:[A-Za-z*=#!~-](?=\s|[ˇ~])\s*)?[ˇ~-]?\s*([A-Za-z0-9][A-Za-z0-9_\-.]{1,18})\s*(.*?)\s*([◎◯●◆Σ□◇⊕⊙])(.*)$"""
        )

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

        private val BBS_CURSOR_REGEX = Regex("""^bbs://([^/]+)/before/(\d+)$""")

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

        private val POST_CATEGORY_ITEM_REGEX = Regex("""(?:^|[\s：:])([1-9])\.\s{0,3}([^\s()（）]{1,12})""")
        private val MAIL_CAPACITY_REGEX = Regex("""容量\s*[:：]\s*(\d+)\s*/\s*(\d+)""")
        private val BBS_MAIL_ROW_REGEX = Regex(
            """^[●>\s]*(\d+)\s+([+rRmMdD~!=*])?\s*(\s?[1-9]/\d{2}|1[0-2]/\d{2})\s+(\S+)\s+(?:(□|R:|轉|◇|●)\s*)?(.*)$"""
        )

        private fun isBoxBorderLine(line: String): Boolean {
            val t = line.trim()
            if (t.isEmpty()) return false
            return t.startsWith("│") || t.startsWith("║") ||
                t.startsWith("┌") || t.startsWith("└") ||
                t.startsWith("├") || t.startsWith("┤") ||
                t.endsWith("│") || t.endsWith("║")
        }

        private fun isBottomNoticeOrPager(screenText: String): Boolean {
            val bottom = screenText.lines().lastOrNull().orEmpty()
            return bottom.contains("請按任意鍵") ||
                bottom.contains("按任意鍵") ||
                bottom.contains("瀏覽 第") ||
                isBoardArticleListFooter(bottom)
        }

        private fun nonBoxedPromptLines(screenText: String, tailLimit: Int = 10): List<String> {
            val allLines = screenText.lines().map { it.trimEnd() }
            val anchorIdx = allLines.indexOfLast {
                !isBoxBorderLine(it) && (it.contains("發表文章於【") || it.contains("發表文章於 "))
            }
            val slice = if (anchorIdx >= 0) {
                allLines.subList(anchorIdx, allLines.size)
            } else {
                allLines.filter { it.isNotBlank() }.takeLast(tailLimit)
            }
            return slice.filter { it.isNotBlank() && !isBoxBorderLine(it) }
        }

        fun summarizeScreenTail(screenText: String): String {
            val meaningful = screenText.lines()
                .map { it.trim() }
                .filter { line ->
                    line.isNotEmpty() &&
                        !line.all { ch -> ch in "─═┌┐└┘├┤┬┴┼│║ -_=" }
                }
            val joined = meaningful.takeLast(2).joinToString(" / ").trim()
            return if (joined.length > 90) joined.take(89) + "…" else joined.ifEmpty { "空畫面" }
        }

        fun extractNonBlankTail(screenText: String, maxLines: Int = 4): String {
            return screenText.lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .takeLast(maxLines)
                .joinToString("\n")
        }

        /**
         * Returns the last non-blank lines EXCLUDING the bottom `文章列表` / `文章選讀` status row.
         * Critical for `mbbsd/bbs.c` `edit_title()` (`T`), which prints `標題：` and `確定(Y/N)?[n]`
         * on row `b_lines - 1` while row `b_lines` keeps displaying `文章列表`.
         */
        fun extractPromptLinesAboveFooter(screenText: String, maxLines: Int = 4): String {
            return screenText.lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !isBoardArticleListFooter(it) }
                .takeLast(maxLines)
                .joinToString("\n")
        }

        fun isDeleteArticleConfirmPrompt(screenText: String): Boolean {
            val above = extractPromptLinesAboveFooter(screenText, maxLines = 4)
            return above.contains("請確定") ||
                above.contains("確定刪除") ||
                above.contains("(Y/N)", ignoreCase = true) ||
                above.contains("[y/n]", ignoreCase = true)
        }

        fun isEditTitleInputPrompt(screenText: String): Boolean {
            val above = extractPromptLinesAboveFooter(screenText, maxLines = 4)
            val nonBlank = screenText.lines().map { it.trim() }.filter { it.isNotEmpty() && !isBoardArticleListFooter(it) }
            val candidates = (nonBlank.take(3) + nonBlank.takeLast(4)).joinToString("\n")
            return above.contains("標題：") ||
                above.contains("標題:") ||
                above.contains("新標題") ||
                candidates.contains("新標題")
        }

        sealed interface LoginStepDecision {
            object ReachedMainMenu : LoginStepDecision
            object WaitMore : LoginStepDecision
            data class Send(val keys: String) : LoginStepDecision
            data class Fail(val error: Exception) : LoginStepDecision
        }

        /**
         * Complete PTT login prompt state machine matching `PyPtt/_api_loginout.py` and `ptt/pttbbs/mbbsd/mbbsd.c`.
         * Handles crash-recovery draft (`有一篇文章尚未完成` -> `Q\r`), temp buffer (`請選擇暫存檔`),
         * bad-login logs, duplicate logins, full-mailbox redirects, 2FA, and welcome notices.
         */
        fun resolveLoginStepDecision(
            screenText: String,
            allowKickDuplicate: Boolean
        ): LoginStepDecision {
            return when {
                screenText.contains("密碼不對") || screenText.contains("無此代號") || screenText.contains("請重新輸入") -> {
                    LoginStepDecision.Fail(IllegalArgumentException("PTT 帳號或密碼錯誤"))
                }
                screenText.contains("兩階段") || screenText.contains("2FA") -> {
                    LoginStepDecision.Fail(IllegalStateException("此帳號開啟了新 IP 兩階段驗證 (2FA)，請先登入一次認證該網路"))
                }
                screenText.contains("請重新設定您的聯絡信箱") -> {
                    LoginStepDecision.Fail(IllegalStateException("PTT 要求您先重新設定聯絡信箱，請先至網頁終端完成設定"))
                }
                screenText.contains("只能使用安全連線") -> {
                    LoginStepDecision.Fail(IllegalStateException("此帳號限制安全連線，請確認 PTT 安全設定"))
                }
                screenText.contains("請勿頻繁登入") || screenText.contains("系統過載") -> {
                    LoginStepDecision.Fail(IOException("PTT 提示系統忙碌或頻繁登入，請稍候幾秒再試"))
                }
                // Crash-recovery draft prompt MUST be checked BEFORE generic catch-all & main menu!
                screenText.contains("有一篇文章尚未完成") -> {
                    LoginStepDecision.Send("Q\r")
                }
                screenText.contains("請選擇暫存檔") -> {
                    LoginStepDecision.Send("\r")
                }
                screenText.contains("主功能表") || screenText.contains("人, 我是") -> {
                    LoginStepDecision.ReachedMainMenu
                }
                screenText.contains("您想刪除其他重複登入的連線嗎") ||
                    screenText.contains("重複登入") ||
                    screenText.contains("過多") -> {
                    LoginStepDecision.Send(if (allowKickDuplicate) "y\r" else "n\r")
                }
                screenText.contains("您要刪除以上錯誤嘗試的記錄嗎") || screenText.contains("錯誤嘗試") -> {
                    LoginStepDecision.Send("y\r")
                }
                screenText.contains("登入太頻繁") -> {
                    LoginStepDecision.Send(" ")
                }
                screenText.contains("您確定要填寫註冊單嗎") -> {
                    LoginStepDecision.Send("\r\r\r")
                }
                screenText.contains("以上資料是否正確") -> {
                    LoginStepDecision.Send("y\r")
                }
                screenText.contains("註冊申請單尚在處理中") -> {
                    LoginStepDecision.Send("\r")
                }
                screenText.contains("【郵件選單】") ||
                    screenText.contains("【看板列表】") ||
                    screenText.contains("【分類看板】") ||
                    screenText.contains("信 件 標 題") ||
                    screenText.contains("信  件  標  題") ||
                    screenText.contains("熱門話題") -> {
                    LoginStepDecision.Send("\u001B[D\u001B[D")
                }
                screenText.contains("正在更新與同步線上使用者") -> {
                    LoginStepDecision.WaitMore
                }
                screenText.contains("任意鍵") -> {
                    LoginStepDecision.Send(" ")
                }
                else -> {
                    LoginStepDecision.Send(" ")
                }
            }
        }

        fun isEditTitleConfirmPrompt(screenText: String): Boolean {
            val above = extractPromptLinesAboveFooter(screenText, maxLines = 4)
            return above.contains("確定(Y/N)", ignoreCase = true) ||
                above.contains("確定修改") ||
                above.contains("確定[", ignoreCase = true) ||
                above.contains("稿費") && above.contains("確定") ||
                above.contains("(Y/N)", ignoreCase = true) ||
                above.contains("[y/n]", ignoreCase = true)
        }

        fun hasTitleInputPrompt(screenText: String): Boolean {
            if (isBottomNoticeOrPager(screenText) || isEditorScreen(screenText)) return false
            val lines = nonBoxedPromptLines(screenText, tailLimit = 8)
            return lines.any { line ->
                line.contains("標題：") ||
                    line.contains("標題:") ||
                    line.contains("請輸入標題") ||
                    line.contains("文章標題：") ||
                    line.contains("文章標題:")
            }
        }

        fun hasCategorySelectionPrompt(screenText: String): Boolean {
            if (isBottomNoticeOrPager(screenText) || isEditorScreen(screenText)) return false
            if (hasTitleInputPrompt(screenText)) return false
            val lines = nonBoxedPromptLines(screenText, tailLimit = 10)
            return lines.any { line ->
                line.contains("種類：") ||
                    line.contains("或不選)") ||
                    line.contains("選擇文章類別") ||
                    line.contains("看板種類")
            }
        }

        fun isPostCategoryOrTitlePrompt(screenText: String): Boolean {
            if (isBottomNoticeOrPager(screenText) || isEditorScreen(screenText)) return false
            if (hasCategorySelectionPrompt(screenText) || hasTitleInputPrompt(screenText)) return true
            val lines = nonBoxedPromptLines(screenText, tailLimit = 10)
            return lines.any { it.contains("發表文章於【") }
        }

        fun isPostTemplatePrompt(screenText: String): Boolean {
            if (isEditorScreen(screenText)) return false
            val bottom = screenText.lines().lastOrNull().orEmpty()
            if (isBoardArticleListFooter(bottom)) return false
            val lines = screenText.lines()
                .map { it.trim() }
                .filter { it.isNotEmpty() && !isBoxBorderLine(it) }
                .takeLast(12)
            return lines.any { line ->
                line.contains("選擇範本") ||
                    line.contains("使用範本") ||
                    line.contains("不用範本") ||
                    line.contains("不使用範本") ||
                    line.contains("套用範本") ||
                    line.contains("發文範本") ||
                    line.contains("樣板")
            }
        }

        fun isEditorScreen(screenText: String): Boolean {
            val bottom = screenText.lines().lastOrNull().orEmpty()
            return bottom.contains("編輯文章") ||
                bottom.contains("Ctrl-Z") ||
                bottom.contains("^Z") ||
                (bottom.contains("插入") && bottom.contains("雙字元"))
        }

        private val VEDIT_PUSH_LINE_REGEX = Regex("""^(推|噓|→)\s+\S+\s*:""")

        /**
         * Identifies protected PTT article footer / signature / origin / push lines that
         * MUST NEVER be deleted when editing an article body in `vedit` (`E`).
         */
        fun isArticleFooterOrPushLine(line: String): Boolean {
            val trimmedEnd = line.trimEnd()
            val trimmed = trimmedEnd.trimStart()
            return trimmedEnd == "--" ||
                trimmed == "--" ||
                trimmed.startsWith("※ 發信站:") ||
                trimmed.startsWith("※ 文章網址:") ||
                trimmed.startsWith("※ 編輯:") ||
                trimmed.startsWith("※ 轉錄者:") ||
                VEDIT_PUSH_LINE_REGEX.containsMatchIn(trimmed)
        }

        /**
         * Counts the protected top header lines in `vedit` (`作者:`, `標題:`, `時間:`, plus the
         * single blank separator line right below `時間:`). Usually 4 on standard PTT articles.
         */
        fun countVeditHeaderLines(screenText: String): Int {
            val lines = screenText.lines()
            if (lines.size < 4) return 0
            val l0 = lines[0].trimStart()
            val l1 = lines[1].trimStart()
            val l2 = lines[2].trimStart()
            if ((l0.startsWith("作者:") || l0.startsWith("作者 ")) &&
                (l1.startsWith("標題:") || l1.startsWith("標題 ")) &&
                (l2.startsWith("時間:") || l2.startsWith("時間 "))
            ) {
                return if (lines[3].isBlank()) 4 else 3
            }
            return 0
        }

        fun isVeditEofLine(line: String): Boolean {
            return line.trim() == "~"
        }

        /**
         * Plans how many body lines can be safely deleted with `Ctrl+Y` from [cursorRow] on the
         * current 24-row `vedit` screen without EVER touching `--`, `※ 發信站:`, `※ 文章網址:`,
         * `※ 編輯:`, existing push comments, OR `vedit`'s `~` EOF marker lines.
         * Returns `0` when [cursorRow] has reached the footer/pushes or `~` EOF.
         */
        fun planNextVeditBodyDeleteCount(screenText: String, cursorRow: Int): Int {
            val lines = screenText.lines()
            val lastBodyRow = (lines.size - 2).coerceAtMost(22)
            if (cursorRow < 0 || cursorRow > lastBodyRow) return 0

            for (row in cursorRow..lastBodyRow) {
                if (isArticleFooterOrPushLine(lines[row]) || isVeditEofLine(lines[row])) {
                    return (row - cursorRow).coerceAtLeast(0)
                }
            }

            // No footer or `~` EOF visible in the remaining 18..19 viewport rows
            val remainingAllBlank = (cursorRow..lastBodyRow).all { lines[it].isBlank() }
            if (remainingAllBlank) return 0
            return minOf(10, lastBodyRow - cursorRow + 1)
        }

        /**
         * Extracts ONLY the editable body text from full PTT article lines (stripping top
         * `作者/標題/時間` header and stopping right before `--` / `※ 發信站:` / pushes).
         */
        fun extractEditableBodyFromArticleLines(orderedLines: List<String>): String {
            var startIdx = 0
            if (orderedLines.size >= 3) {
                val l0 = orderedLines[0].trimStart()
                val l1 = orderedLines[1].trimStart()
                val l2 = orderedLines[2].trimStart()
                if ((l0.startsWith("作者") || l0.startsWith("作者:")) &&
                    (l1.startsWith("標題") || l1.startsWith("標題:")) &&
                    (l2.startsWith("時間") || l2.startsWith("時間:"))
                ) {
                    startIdx = 3
                    if (startIdx < orderedLines.size) {
                        val sep = orderedLines[startIdx].trim()
                        if (sep.isEmpty() || (sep.length >= 20 && sep.all { it == '─' || it == '-' })) {
                            startIdx++
                        }
                    }
                }
            }

            val bodyLines = mutableListOf<String>()
            for (i in startIdx until orderedLines.size) {
                val line = orderedLines[i].trimEnd()
                if (isArticleFooterOrPushLine(line)) break
                bodyLines.add(line)
            }
            while (bodyLines.isNotEmpty() && bodyLines.last().isBlank()) {
                bodyLines.removeAt(bodyLines.lastIndex)
            }
            return bodyLines.joinToString("\n")
        }

        /**
         * Parses numbered board post categories from PTT's `Ctrl+P` (`mbbsd/bbs.c` `do_post_article`)
         * screen, e.g. `種類：1.問題 2.建議 3.討論 ... (1-8或不選)`.
         * Handles right-aligned `%4.4s` short ASCII labels (`1.  QA`) and empty slots (`6.     7.閒聊`),
         * while ignoring box-bordered `post_note` rule lines (e.g. `│ (4) 禁止發表... │`).
         */
        fun parsePostCategoriesFromScreen(screenText: String): List<BoardPostCategory> {
            val allLines = screenText.lines()
            val anchorIdx = allLines.indexOfLast {
                it.contains("種類：") || it.contains("看板種類") || it.contains("發表文章於")
            }.takeIf { it >= 0 } ?: 0

            val candidateLines = allLines.subList(anchorIdx, allLines.size)
            val byIndex = linkedMapOf<Int, String>()
            for (rawLine in candidateLines) {
                val line = rawLine.trimEnd()
                if (line.isBlank()) continue
                if (line.startsWith("【") || line.startsWith("[←]") || line.contains("文章列表")) continue
                if (line.contains("│") || line.contains("║") || line.contains("┌") || line.contains("└")) continue
                if (!line.contains("1.") && !line.contains("2.") && !line.contains("種類：") && !line.contains("看板種類")) continue

                val cutIdx = listOf(
                    line.indexOf("(1-"),
                    line.indexOf("(1~"),
                    line.indexOf("選擇文章類別")
                ).filter { it >= 0 }.minOrNull() ?: line.length
                val targetSegment = line.substring(0, cutIdx)
                for (m in POST_CATEGORY_ITEM_REGEX.findAll(targetSegment)) {
                    val idx = m.groupValues[1].toIntOrNull() ?: continue
                    val label = m.groupValues[2].trim()
                    if (label.isEmpty() || Regex("""^[1-9]\.""").containsMatchIn(label)) continue
                    if (label == "不選" || label.startsWith("(")) continue
                    byIndex.putIfAbsent(idx, label)
                }
            }
            return byIndex.entries
                .sortedBy { it.key }
                .map { BoardPostCategory(index = it.key, label = it.value) }
        }

        /**
         * Detects genuine PTT posting restrictions/errors.
         * Never triggers when the screen is already prompting for category/title or inside the editor,
         * and ignores board `post_note` rule boxes (`│ ... │` / `║ ... ║`).
         */
        fun extractPostRestrictionError(screenText: String): String? {
            if (isPostCategoryOrTitlePrompt(screenText) || isEditorScreen(screenText)) {
                return null
            }
            val errorTokens = listOf(
                "未達看板",
                "權限不足",
                "無法發表",
                "無法發文",
                "禁止發表",
                "禁止發文",
                "水桶",
                "尚無法發文",
                "唯讀",
                "限定管理人員",
                "發文次數過多",
                "尚未通過認證",
                "尚未註冊",
                "字數不足",
                "過短",
                "發表失敗",
                "登入次數不足",
                "退文過多"
            )
            val lines = screenText.lines().map { it.trim() }.filter { it.isNotEmpty() }
            // Prefer PTT vmsg bottom line (`◆ ... 請按任意鍵繼續`) or non-boxed restriction lines
            val nonBoxedLines = lines.filterNot { line ->
                line.startsWith("│") || line.startsWith("║") || line.startsWith("┌") || line.startsWith("└") ||
                    line.endsWith("│") || line.endsWith("║")
            }
            val matchedLine = nonBoxedLines.lastOrNull { line ->
                errorTokens.any { token -> line.contains(token) }
            } ?: return null

            return matchedLine
                .replace("請按任意鍵繼續", "")
                .replace("◆", "")
                .trim()
                .ifEmpty { "您的帳號目前無法在此看板發表文章" }
        }

        /**
         * Extracts the most descriptive error message from a screen that ALREADY proved to be a
         * rejection (because dismissing it returned PTT back to the board article list).
         */
        fun extractConfirmedPostRejectionReason(screenText: String): String {
            extractPostRestrictionError(screenText)?.let { return it }
            val lines = screenText.lines().map { it.trim() }.filter { it.isNotEmpty() }
            val vmsgLine = lines.lastOrNull {
                it.contains("請按任意鍵") || it.startsWith("◆")
            }?.replace("請按任意鍵繼續", "")
                ?.replace("請按任意鍵", "")
                ?.replace("◆", "")
                ?.trim()
            if (!vmsgLine.isNullOrEmpty()) return vmsgLine
            return "您的帳號目前無法在此看板發表文章（可能未達門檻、水桶中或唯讀看板）"
        }

        /**
         * Matches PTT's `mbbsd/mail.c` inbox list footer row.
         */
        fun isMailInboxFooter(bottomLine: String): Boolean {
            return bottomLine.contains("郵件選單") ||
                bottomLine.contains("信件選讀") ||
                bottomLine.contains("閱讀信件") ||
                (bottomLine.contains("(d)刪除") && (bottomLine.contains("(r") || bottomLine.contains("(y)")))
        }

        /**
         * Parses PTT's `我的信箱` (Mail Inbox) VT100 screen into mail summaries plus optional `(used, max)` capacity.
         */
        fun parseMailInboxScreen(screenText: String): Triple<List<PttMailSummary>, Int?, Int?> {
            val lines = screenText.lines()
            var usedCount: Int? = null
            var maxCount: Int? = null
            for (i in 0 until minOf(4, lines.size)) {
                MAIL_CAPACITY_REGEX.find(lines[i])?.let { m ->
                    usedCount = m.groupValues[1].toIntOrNull()
                    maxCount = m.groupValues[2].toIntOrNull()
                }
            }

            val mails = mutableListOf<PttMailSummary>()
            for (i in lines.indices) {
                if (lines.size >= 24 && (i < 3 || i >= 23)) continue
                val line = lines[i].trimEnd()
                if (line.isBlank()) continue

                val m = BBS_MAIL_ROW_REGEX.matchEntire(line) ?: continue
                val idx = m.groupValues[1].toIntOrNull() ?: continue
                val flag = m.groupValues[2].trim()
                val dateText = m.groupValues[3].trim()
                val senderId = m.groupValues[4].trim()
                val prefix = m.groupValues[5].trim()
                val rawTitle = m.groupValues[6].trim()
                if (senderId.isEmpty() && rawTitle.isEmpty()) continue

                val normalizedTitle = when {
                    prefix == "R:" && !rawTitle.startsWith("Re:", ignoreCase = true) -> "Re: $rawTitle"
                    prefix == "轉" && !rawTitle.startsWith("Fw:", ignoreCase = true) -> "Fw: $rawTitle"
                    else -> rawTitle.ifEmpty { "(無標題)" }
                }

                mails.add(
                    PttMailSummary(
                        index = idx,
                        statusFlag = flag,
                        isUnread = flag == "+" || flag == "M",
                        isReplied = flag == "r" || flag == "R",
                        isMarked = flag == "m" || flag == "M" || flag == "R",
                        dateText = dateText,
                        senderId = senderId,
                        title = normalizedTitle
                    )
                )
            }
            return Triple(mails, usedCount, maxCount)
        }
    }

    private val readerMutex = Mutex()
    private val operationQueue = BbsOperationQueue()
    private var persistentReaderSession: ActiveWsSession? = null
    private var persistentUser: String? = null
    private var lastReaderUsedAtMs: Long = 0L

    @Volatile
    private var loginBlockCooldownUntilMs: Long = 0L

    @Volatile
    var accountState: AccountConnectionState = AccountConnectionState.LOGGED_OUT
        private set

    fun isInLoginBlockCooldown(nowMs: Long = System.currentTimeMillis()): Boolean {
        return nowMs < loginBlockCooldownUntilMs
    }

    fun remainingLoginBlockCooldownMs(nowMs: Long = System.currentTimeMillis()): Long {
        return (loginBlockCooldownUntilMs - nowMs).coerceAtLeast(0L)
    }

    fun recordLoginBlockIfDetected(screenText: String): PttLoginBlockInfo? {
        val info = PttProtocolGuards.detectPttLoginBlock(screenText) ?: return null
        loginBlockCooldownUntilMs = System.currentTimeMillis() + info.cooldownMs
        accountState = AccountConnectionState.OFFLINE_READY
        return info
    }

    fun hasWarmSession(userId: String): Boolean {
        val existing = persistentReaderSession ?: return false
        return !existing.isClosed() &&
            persistentUser.equals(userId.trim().removeSuffix(","), ignoreCase = true) &&
            (System.currentTimeMillis() - lastReaderUsedAtMs) < PERSISTENT_IDLE_MAX_MS
    }

    fun closePersistentReaderSession(graceful: Boolean = true) {
        val old = persistentReaderSession
        persistentReaderSession = null
        persistentUser = null
        accountState = AccountConnectionState.LOGGED_OUT
        if (graceful) {
            old?.gracefulLogoutAndClose()
        } else {
            old?.close()
        }
    }

    suspend fun prewarmIfNeeded(userId: String, password: String) {
        if (hasWarmSession(userId) || isInLoginBlockCooldown()) return
        withPersistentReader(userId, password) { _, _ -> }
    }

    private suspend fun <T> withPersistentReader(
        userId: String,
        password: String,
        isCancelled: () -> Boolean = { false },
        block: suspend (ActiveWsSession, () -> Unit) -> T
    ): Result<T> = withContext(Dispatchers.IO) {
        if (isCancelled()) return@withContext Result.failure(CancellationException("Navigation cancelled"))
        if (isInLoginBlockCooldown()) {
            val mins = ((remainingLoginBlockCooldownMs() + 59_999L) / 60_000L).coerceAtLeast(1L)
            return@withContext Result.failure(
                IOException("PTT 防護系統冷卻中（約 $mins 分鐘後恢復），已暫停自動重連以避免延長限制")
            )
        }

        readerMutex.withLock {
            if (isCancelled()) return@withContext Result.failure(CancellationException("Navigation cancelled"))

            val cleanUser = userId.trim().removeSuffix(",")
            var sideEffectCommitted = false
            val markCommitted = { sideEffectCommitted = true }

            // Phase 0: Try existing warm persistent session first (does NOT consume fresh retry budget!)
            val now = System.currentTimeMillis()
            val existing = persistentReaderSession
            val canReuse = existing != null &&
                !existing.isClosed() &&
                persistentUser.equals(cleanUser, ignoreCase = true) &&
                (now - lastReaderUsedAtMs) < PERSISTENT_IDLE_MAX_MS

            if (canReuse) {
                try {
                    val out = block(existing, markCommitted)
                    lastReaderUsedAtMs = System.currentTimeMillis()
                    return@withLock Result.success(out)
                } catch (e: CancellationException) {
                    closePersistentReaderSession(graceful = false)
                    throw e
                } catch (e: Exception) {
                    closePersistentReaderSession(graceful = false)
                    if (sideEffectCommitted || e is IllegalArgumentException || e is IllegalStateException) {
                        return@withLock Result.failure(formatBbsException(e))
                    }
                    delay(180)
                }
            } else if (existing != null) {
                closePersistentReaderSession()
            }

            if (isCancelled()) return@withContext Result.failure(CancellationException("Navigation cancelled"))

            // Phase 1: Up to 2 fresh WebSocket login attempts (polite `n\r` first, zombie-slot recovery `y\r` second)
            var lastError: Throwable? = null
            for (freshAttempt in 0..1) {
                if (isCancelled()) return@withContext Result.failure(CancellationException("Navigation cancelled"))
                val fresh = ActiveWsSession(wsOkHttpClient)
                try {
                    loginSessionToMenu(
                        session = fresh,
                        userId = cleanUser,
                        password = password,
                        allowKickDuplicate = (freshAttempt == 1)
                    )
                    persistentReaderSession = fresh
                    persistentUser = cleanUser
                    lastReaderUsedAtMs = System.currentTimeMillis()
                    val out = block(fresh, markCommitted)
                    lastReaderUsedAtMs = System.currentTimeMillis()
                    return@withLock Result.success(out)
                } catch (e: CancellationException) {
                    fresh.close()
                    throw e
                } catch (e: Exception) {
                    lastError = e
                    persistentReaderSession = null
                    persistentUser = null
                    fresh.close()
                    if (sideEffectCommitted || e is IllegalArgumentException || e is IllegalStateException) {
                        return@withLock Result.failure(formatBbsException(e))
                    }
                    if (freshAttempt == 0) {
                        delay(300)
                    }
                }
            }
            Result.failure(formatBbsException(lastError ?: IOException("PTT 即時連線失敗")))
        }
    }

    suspend fun fetchLiveBoardSupplement(
        userId: String,
        password: String,
        board: String,
        isCancelled: () -> Boolean = { false },
        awaitWebArticles: suspend () -> List<ArticleSummary>
    ): Result<LiveBoardSupplement> {
        return withPersistentReader(userId, password, isCancelled) { session, _ ->
            if (isCancelled()) throw CancellationException("Layer popped")
            val resolvedBoard = session.ensureInBoardArticleList(board)

            // Jump to bottom ('$' / End) to view the latest ~20 posts in live shm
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
                val seqQ = session.updateSequence()
                session.send("$num\rQ")
                val popupScreen = session.waitForAny(
                    tokens = listOf("文章代碼(AID):", "請按任意鍵繼續"),
                    afterSequence = seqQ,
                    timeoutMs = 950L
                )
                val aidAndUrl = PttDualChannelMerger.parseAidPopup(popupScreen, resolvedBoard)
                val seqDismiss = session.updateSequence()
                session.send(" ")
                session.waitForBottomPredicate(afterSequence = seqDismiss, timeoutMs = 450L) {
                    isBoardArticleListFooter(it)
                }

                if (aidAndUrl != null) {
                    val (aid, url) = aidAndUrl
                    val id = PttUrlAndImageHelper.extractArticleId(url)
                    val ts = PttUrlAndImageHelper.extractTimestampSeconds(url)
                    newSummaries.add(
                        ArticleSummary(
                            id = id,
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
                            timestampSeconds = ts,
                            pushText = row.pushText,
                            pushScore = row.pushScore,
                            url = url
                        )
                    )
                }
            }

            LiveBoardSupplement(
                boardName = resolvedBoard,
                newArticles = newSummaries,
                rawRows = combinedRaw
            )
        }
    }

    /**
     * Pure PTT BBS board loader for [com.nuptt.app.model.PttConnectionMode.PTT_ONLY]:
     * Fetches a full page of articles directly from PTT BBS shm (no Web HTML requests)
     * and returns a virtual `bbs://<board>/before/<num>` pagination cursor for scrolling older pages.
     */
    suspend fun fetchBbsBoardPage(
        userId: String,
        password: String,
        board: String,
        beforeArticleNum: Int? = null,
        isCancelled: () -> Boolean = { false }
    ): Result<BoardPage> {
        return withPersistentReader(userId, password, isCancelled) { session, _ ->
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
                val seqQ = session.updateSequence()
                session.send("$num\rQ")
                val popupScreen = session.waitForAny(
                    tokens = listOf("文章代碼(AID):", "請按任意鍵繼續"),
                    afterSequence = seqQ,
                    timeoutMs = 900L
                )
                val aidAndUrl = PttDualChannelMerger.parseAidPopup(popupScreen, resolvedBoard)
                val seqDismiss = session.updateSequence()
                session.send(" ")
                session.waitForBottomPredicate(afterSequence = seqDismiss, timeoutMs = 450L) {
                    isBoardArticleListFooter(it)
                }

                if (aidAndUrl != null) {
                    val (aid, url) = aidAndUrl
                    val id = PttUrlAndImageHelper.extractArticleId(url)
                    val ts = PttUrlAndImageHelper.extractTimestampSeconds(url)
                    summaries.add(
                        ArticleSummary(
                            id = id,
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
                            timestampSeconds = ts,
                            pushText = row.pushText,
                            pushScore = row.pushScore,
                            url = url
                        )
                    )
                }
            }

            val minNum = numberedRows.minOfOrNull { it.articleNumber ?: Int.MAX_VALUE }
            val nextCursor = if (minNum != null && minNum > 1 && minNum < Int.MAX_VALUE) {
                buildBbsPaginationCursor(resolvedBoard, minNum)
            } else null

            BoardPage(
                board = resolvedBoard,
                articles = summaries.distinctBy { it.url },
                prevPageUrl = nextCursor,
                newestPageUrl = "https://www.ptt.cc/bbs/$resolvedBoard/index.html"
            )
        }
    }

    suspend fun fetchLiveArticleSupplement(
        userId: String,
        password: String,
        board: String,
        aid: String,
        url: String,
        isCancelled: () -> Boolean = { false },
        fullBbsOnly: Boolean = false,
        hasWebBodyProvider: () -> Boolean
    ): Result<PttDualChannelMerger.BbsArticleResult?> {
        if (!aid.startsWith("#")) {
            return Result.success(null)
        }
        return withPersistentReader(userId, password, isCancelled) { session, _ ->
            if (isCancelled()) throw CancellationException("Layer popped")
            val resolvedBoard = session.ensureInBoardArticleList(board)

            val seqAid = session.updateSequence()
            session.send("$aid\r")
            val afterAidScreen = session.waitForScreenSettled(
                afterSequence = seqAid,
                quietMs = 130L,
                maxWaitMs = 1000L
            )
            if (afterAidScreen.contains("找不到這個文章代碼")) {
                return@withPersistentReader null
            }

            val seqEnter = session.updateSequence()
            session.send("\u001B[C")
            val firstReaderScreen = session.waitForAny(
                tokens = listOf("瀏覽 第", "目前顯示:", "(100%)"),
                afterSequence = seqEnter,
                timeoutMs = 2000L
            )
            session.waitForScreenSettled(afterSequence = seqEnter, quietMs = 100L, maxWaitMs = 550L)

            val lineMap = TreeMap<Int, String>()
            fun captureCurrentViewport(): PttDualChannelMerger.ReaderStatus? =
                PttDualChannelMerger.captureReaderViewport(session.snapshot(), lineMap)

            val firstStatus = captureCurrentViewport()
            if (firstStatus == null) {
                if (!isBoardArticleListFooter(firstReaderScreen.lines().lastOrNull().orEmpty())) {
                    session.send("\u001B[D")
                    delay(100)
                }
                return@withPersistentReader null
            }

            var isComplete = firstStatus.percent >= 100 || firstStatus.totalPages <= 1

            try {
                if (!isComplete) {
                    val maxSequentialPages = if (fullBbsOnly) 24 else 6
                    if (firstStatus.totalPages <= maxSequentialPages) {
                        for (step in 0 until maxSequentialPages) {
                            if (isCancelled()) break
                            val seqNext = session.updateSequence()
                            session.send("\u001B[6~")
                            session.waitForScreenSettled(afterSequence = seqNext, quietMs = 90L, maxWaitMs = 680L)
                            val st = captureCurrentViewport()
                            if (st == null || st.percent >= 100) {
                                isComplete = true
                                break
                            }
                        }
                    } else {
                        if (!hasWebBodyProvider() || fullBbsOnly) {
                            val headPages = if (fullBbsOnly) 12 else 3
                            for (step in 0 until headPages) {
                                if (isCancelled()) break
                                val seqNext = session.updateSequence()
                                session.send("\u001B[6~")
                                session.waitForScreenSettled(afterSequence = seqNext, quietMs = 90L, maxWaitMs = 680L)
                                val st = captureCurrentViewport()
                                if (st == null || st.percent >= 100) {
                                    isComplete = true
                                    break
                                }
                            }
                        }
                        if (!isComplete) {
                            val seqEnd = session.updateSequence()
                            session.send("\u001B[4~")
                            session.waitForScreenSettled(afterSequence = seqEnd, quietMs = 110L, maxWaitMs = 800L)
                            captureCurrentViewport()

                            val tailPages = if (fullBbsOnly) 8 else 4
                            for (upStep in 0 until tailPages) {
                                if (isCancelled()) break
                                val seqUp = session.updateSequence()
                                session.send("\u001B[5~")
                                session.waitForScreenSettled(afterSequence = seqUp, quietMs = 90L, maxWaitMs = 680L)
                                val st = captureCurrentViewport()
                                if (st != null && st.startLine <= 1) {
                                    isComplete = true
                                    break
                                }
                            }
                        }
                    }
                }
            } finally {
                val seqExit = session.updateSequence()
                session.send("\u001B[D")
                session.waitForBottomPredicate(afterSequence = seqExit, timeoutMs = 700L) {
                    isBoardArticleListFooter(it)
                }
            }

            val orderedLines = lineMap.values.toList()
            val parsedDetail = PttDualChannelMerger.parseBbsArticleLines(
                url = url,
                boardFallback = resolvedBoard,
                aidFallback = aid,
                orderedLines = orderedLines
            )
            PttDualChannelMerger.BbsArticleResult(
                detail = parsedDetail,
                isCompleteAllPushes = isComplete
            )
        }
    }

    suspend fun verifyLogin(userId: String, password: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            withPersistentReader(userId, password) { _, _ -> }
        }

    suspend fun fetchUserFavorites(userId: String, password: String): Result<List<BoardItem>> =
        withContext(Dispatchers.IO) {
            withPersistentReader(userId, password) { session, _ ->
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

                allBoards.distinctBy { it.name.lowercase(Locale.ROOT) }
            }
        }

    private suspend fun scanCurrentBoardListAllPages(
        session: ActiveWsSession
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

    suspend fun addBoardToPttFavorites(
        userId: String,
        password: String,
        boardName: String
    ): Result<List<BoardItem>> = withContext(Dispatchers.IO) {
        val cleanBoard = boardName.trim()
        if (cleanBoard.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("請輸入看板名稱"))
        }
        withPersistentReader(userId, password) { session, markCommitted ->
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

            scanCurrentBoardListAllPages(session).first
                .distinctBy { it.name.lowercase(Locale.ROOT) }
        }
    }

    suspend fun submitPush(
        userId: String,
        password: String,
        board: String,
        aid: String,
        pushType: PushType,
        comment: String
    ): Result<PushSubmitResult> = withContext(Dispatchers.IO) {
        val segments = PttUrlAndImageHelper.splitPushCommentSegments(comment)
        if (segments.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("推文內容不可為空"))
        }
        if (!aid.startsWith("#")) {
            return@withContext Result.failure(IllegalArgumentException("無法解析文章代碼 (AID)"))
        }

        withPersistentReader(userId, password) { session, markCommitted ->
            session.ensureInBoardArticleList(board)

            suspend fun selectTargetAid() {
                var seqAid = session.updateSequence()
                session.send("$aid\r")
                var aidScreen = session.waitForScreenSettled(afterSequence = seqAid, quietMs = 180L, maxWaitMs = 1400L)

                if (aidScreen.contains("此狀態下無法使用搜尋")) {
                    if (aidScreen.contains("請按任意鍵")) {
                        val seqAck = session.updateSequence()
                        session.send(" ")
                        session.waitForScreenSettled(afterSequence = seqAck, quietMs = 110L, maxWaitMs = 600L)
                    }
                    val seqExitFilter = session.updateSequence()
                    session.send("\u001B[D")
                    session.waitForScreenSettled(afterSequence = seqExitFilter, quietMs = 160L, maxWaitMs = 900L)

                    seqAid = session.updateSequence()
                    session.send("$aid\r")
                    aidScreen = session.waitForScreenSettled(afterSequence = seqAid, quietMs = 180L, maxWaitMs = 1400L)
                }

                if (aidScreen.contains("找不到這個文章代碼") || aidScreen.contains("未搜尋")) {
                    if (aidScreen.contains("請按任意鍵")) {
                        session.send(" ")
                        delay(120)
                    }
                    throw IllegalStateException("看板中找不到此篇文章（可能已被刪除）")
                }
            }

            selectTargetAid()

            var sentCount = 0
            for ((idx, segText) in segments.withIndex()) {
                val activeType = if (idx == 0) pushType else PushType.ARROW
                if (idx > 0) {
                    delay(1500)
                }

                var sentSegment = false
                var partialStopReason: String? = null

                for (attempt in 0..2) {
                    if (attempt > 0 || (idx > 0 && !isBoardArticleListFooter(session.snapshotBottomLine()))) {
                        if (!isBoardArticleListFooter(session.snapshotBottomLine())) {
                            val seqRecover = session.updateSequence()
                            session.send(" ")
                            session.waitForScreenSettled(afterSequence = seqRecover, quietMs = 110L, maxWaitMs = 500L)
                        }
                        if (!isBoardArticleListFooter(session.snapshotBottomLine())) {
                            session.ensureInBoardArticleList(board)
                        }
                        selectTargetAid()
                    }

                    val seqX = session.updateSequence()
                    session.send("X")
                    var bottomPrompt = session.waitForBottomAny(
                        tokens = listOf(
                            "您覺得這篇文章",
                            "值得推薦",
                            "推 ",
                            "噓 ",
                            "→ ",
                            ": ",
                            "請輸入留言",
                            "強制推文嗎",
                            "小天使匿名推文",
                            "請按任意鍵",
                            "按任意鍵",
                            "禁止推薦",
                            "無法推文",
                            "本文已刪除",
                            "未達看板",
                            "連續推文",
                            "推文間隔",
                            "間隔太短",
                            "間隔過短",
                            "禁止快速",
                            "太頻繁",
                            "稍後再推",
                            "稍後再試",
                            "請再等",
                            "請等",
                            "大量推文",
                            "檔案太大",
                            "限定管理人員"
                        ),
                        afterSequence = seqX,
                        timeoutMs = 5500L
                    )

                    if (bottomPrompt.contains("強制推文嗎")) {
                        val seqCancel = session.updateSequence()
                        session.send("n\r")
                        session.waitForScreenSettled(afterSequence = seqCancel, quietMs = 120L, maxWaitMs = 700L)
                        val msg = "此看板目前禁止推文"
                        if (sentCount > 0) {
                            partialStopReason = msg
                            break
                        }
                        throw IllegalStateException(msg)
                    }

                    // If a rejection/cooldown token matched mid-packet, wait briefly so the full
                    // message (including exact cooldown seconds and `請按任意鍵繼續`) finishes arriving.
                    if (isPushRejectionOrNotice(bottomPrompt)) {
                        session.waitForScreenSettled(afterSequence = seqX, quietMs = 120L, maxWaitMs = 500L)
                        bottomPrompt = session.snapshotBottomLine()
                        val reason = bottomPrompt
                            .replace("請按任意鍵繼續", "")
                            .replace("按任意鍵繼續", "")
                            .replace("◆", "")
                            .trim()
                        if (bottomPrompt.contains("任意鍵") || !isBoardArticleListFooter(bottomPrompt)) {
                            val seqDismiss = session.updateSequence()
                            session.send(" ")
                            session.waitForScreenSettled(afterSequence = seqDismiss, quietMs = 120L, maxWaitMs = 800L)
                        }
                        if (isPushCooldownMessage(reason)) {
                            val waitSec = parsePushCooldownSeconds(reason)
                            if (attempt < 2 && (waitSec == null || waitSec <= 25L)) {
                                delay(((waitSec ?: 5L) * 1000L + 600L).coerceIn(2500L, 26_000L))
                                continue
                            }
                            val msg = reason.ifEmpty { "看板限制連續推文間隔時間" }
                            if (sentCount > 0) {
                                partialStopReason = msg
                                break
                            }
                            throw IllegalStateException(msg)
                        }
                        val msg = reason.ifEmpty { "此看板目前不開放推文或帳號未達門檻" }
                        if (sentCount > 0) {
                            partialStopReason = msg
                            break
                        }
                        throw IllegalStateException(msg)
                    }

                    if (isPushChoicePrompt(bottomPrompt)) {
                        val choiceKey = resolvePushChoiceKey(bottomPrompt, activeType)
                        if (choiceKey == null) {
                            val seqEsc = session.updateSequence()
                            session.send("\u001B")
                            session.waitForScreenSettled(afterSequence = seqEsc, quietMs = 110L, maxWaitMs = 500L)
                            if (!isBoardArticleListFooter(session.snapshotBottomLine())) {
                                val seqCtrlC = session.updateSequence()
                                session.send("\u0003")
                                session.waitForScreenSettled(afterSequence = seqCtrlC, quietMs = 110L, maxWaitMs = 600L)
                            }
                            throw IllegalStateException("此看板不開放「噓文」，請改選「推」或「→」")
                        }

                        val seqChoice = session.updateSequence()
                        session.send(choiceKey)
                        bottomPrompt = session.waitForBottomAny(
                            tokens = listOf(
                                ": ", "推 ", "噓 ", "→ ",
                                "小天使匿名推文", "請輸入留言",
                                "請按任意鍵", "按任意鍵", "連續推文", "間隔", "請等", "請再等"
                            ),
                            afterSequence = seqChoice,
                            timeoutMs = 3500L
                        )
                    }

                    if (bottomPrompt.contains("小天使匿名推文")) {
                        val seqAngel = session.updateSequence()
                        session.send("n\r")
                        bottomPrompt = session.waitForBottomAny(
                            tokens = listOf(": ", "推 ", "噓 ", "→ ", "請輸入留言", "請按任意鍵", "按任意鍵"),
                            afterSequence = seqAngel,
                            timeoutMs = 2500L
                        )
                    }

                    if (isPushRejectionOrNotice(bottomPrompt)) {
                        val reason = bottomPrompt
                            .replace("請按任意鍵繼續", "")
                            .replace("按任意鍵繼續", "")
                            .replace("◆", "")
                            .trim()
                        val seqDismiss = session.updateSequence()
                        session.send(" ")
                        session.waitForScreenSettled(afterSequence = seqDismiss, quietMs = 120L, maxWaitMs = 700L)
                        if (isPushCooldownMessage(reason)) {
                            val waitSec = parsePushCooldownSeconds(reason)
                            if (attempt < 2 && (waitSec == null || waitSec <= 25L)) {
                                delay(((waitSec ?: 5L) * 1000L + 600L).coerceIn(2500L, 26_000L))
                                continue
                            }
                        }
                        val msg = "PTT 拒絕推文：${reason.ifEmpty { "冷卻中或無權限" }}"
                        if (sentCount > 0) {
                            partialStopReason = msg
                            break
                        }
                        throw IllegalStateException(msg)
                    }

                    // Strict guard: never blindly type segText unless PTT is actually waiting for push text!
                    if (!isPushInputPrompt(bottomPrompt)) {
                        if (!isBoardArticleListFooter(bottomPrompt)) {
                            val seqAbort = session.updateSequence()
                            session.send("\u0003")
                            session.waitForScreenSettled(afterSequence = seqAbort, quietMs = 120L, maxWaitMs = 600L)
                        }
                        if (attempt < 2) {
                            delay(1500)
                            continue
                        }
                        val msg = "未進入推文輸入列（狀態：${bottomPrompt.trim().take(24)}）"
                        if (sentCount > 0) {
                            partialStopReason = msg
                            break
                        }
                        throw IllegalStateException(msg)
                    }

                    val seqMsg = session.updateSequence()
                    session.send("$segText\r")
                    var confirmBottom = session.waitForBottomPredicate(
                        afterSequence = seqMsg,
                        timeoutMs = 4500L
                    ) { line ->
                        isPushConfirmPrompt(line) ||
                            isBoardArticleListFooter(line) ||
                            line.contains("請按任意鍵") ||
                            line.contains("按任意鍵")
                    }

                    var sawConfirmPrompt = false
                    if (isPushConfirmPrompt(confirmBottom)) {
                        sawConfirmPrompt = true
                        markCommitted()
                        val seqConfirm = session.updateSequence()
                        session.send("y\r")
                        confirmBottom = session.waitForBottomPredicate(
                            afterSequence = seqConfirm,
                            timeoutMs = 5000L
                        ) { line ->
                            isBoardArticleListFooter(line) || line.contains("請按任意鍵") || line.contains("按任意鍵")
                        }
                    }

                    if (confirmBottom.contains("任意鍵")) {
                        val errMsg = confirmBottom
                            .replace("請按任意鍵繼續", "")
                            .replace("按任意鍵繼續", "")
                            .replace("◆", "")
                            .trim()
                        val seqDismiss = session.updateSequence()
                        session.send(" ")
                        session.waitForScreenSettled(afterSequence = seqDismiss, quietMs = 120L, maxWaitMs = 700L)
                        if (!sawConfirmPrompt && isPushCooldownMessage(errMsg) && attempt < 2) {
                            val waitSec = parsePushCooldownSeconds(errMsg)
                            if (waitSec == null || waitSec <= 25L) {
                                delay(((waitSec ?: 5L) * 1000L + 600L).coerceIn(2500L, 26_000L))
                                continue
                            }
                        }
                        val msg = "推文未成功：${errMsg.ifEmpty { "PTT 拒絕寫入" }}"
                        if (sentCount > 0) {
                            partialStopReason = msg
                            break
                        }
                        throw IllegalStateException(msg)
                    }

                    // Strict confirmation check: PTT ALWAYS asks `確定[y/N]` before writing.
                    // Returning straight to `文章列表` without seeing `確定[y/N]` means nothing was written!
                    if (!sawConfirmPrompt) {
                        if (attempt < 2) {
                            delay(1500)
                            continue
                        }
                        val msg = "第 ${idx + 1} 段推文未收到 PTT 確認提示"
                        if (sentCount > 0) {
                            partialStopReason = msg
                            break
                        }
                        throw IllegalStateException(msg)
                    }

                    if (!isBoardArticleListFooter(confirmBottom)) {
                        val seqAbort = session.updateSequence()
                        session.send("\u0003")
                        session.waitForScreenSettled(afterSequence = seqAbort, quietMs = 120L, maxWaitMs = 600L)
                        val hint = confirmBottom.trim().take(24)
                        val msg = if (hint.isNotEmpty()) "推文未完成確認（狀態：$hint）" else "推文未完成確認，請稍候再試"
                        if (sentCount > 0) {
                            partialStopReason = msg
                            break
                        }
                        throw IllegalStateException(msg)
                    }

                    markCommitted()
                    delay(260)
                    sentCount++
                    sentSegment = true
                    break
                }

                if (!sentSegment) {
                    if (sentCount > 0) {
                        val reasonSuffix = partialStopReason?.let { "（$it）" }.orEmpty()
                        return@withPersistentReader PushSubmitResult(
                            sentSegments = sentCount,
                            totalSegments = segments.size,
                            partialWarning = "已送出 $sentCount/${segments.size} 段，第 ${idx + 1} 段未送出$reasonSuffix"
                        )
                    }
                    throw IllegalStateException(partialStopReason ?: "第 ${idx + 1} 段推文送出失敗")
                }
            }
            PushSubmitResult(sentSegments = sentCount, totalSegments = segments.size)
        }
    }

    suspend fun submitReply(
        userId: String,
        password: String,
        board: String,
        aid: String,
        replyContent: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanBody = replyContent.trim()
        if (cleanBody.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("回文內容不可為空"))
        }
        if (!aid.startsWith("#")) {
            return@withContext Result.failure(IllegalArgumentException("無法解析文章代碼 (AID)"))
        }

        withPersistentReader(userId, password) { session, markCommitted ->
            session.enterBoardAndSelectAid(board, aid)

            val seqY = session.updateSequence()
            session.send("y")
            val wherePrompt = session.waitForAny(
                tokens = listOf("回應至", "(F)看板", "採用標題", "權限不足", "未達看板"),
                afterSequence = seqY,
                timeoutMs = 4500L
            )
            if (wherePrompt.contains("權限不足") || wherePrompt.contains("未達看板")) {
                if (wherePrompt.contains("請按任意鍵")) {
                    session.send(" ")
                    delay(150)
                }
                throw IllegalStateException("您的帳號在此看板無發文/回文權限")
            }
            if (wherePrompt.contains("回應至") || wherePrompt.contains("(F)看板")) {
                val seqF = session.updateSequence()
                session.send("F\r")
                session.waitForAny(listOf("採用標題", "標題"), afterSequence = seqF, timeoutMs = 3500L)
            }

            val seqTitle = session.updateSequence()
            session.send("\r")
            val quotePrompt = session.waitForAny(
                tokens = listOf("請問要引用原文嗎", "引用原文"),
                afterSequence = seqTitle,
                timeoutMs = 3500L
            )
            if (quotePrompt.contains("引用")) {
                session.send("y\r")
                delay(450)
            }

            val normalizedLines = cleanBody.replace("\r\n", "\n").replace("\n", "\r")
            session.send("\r$normalizedLines\r")
            delay(350)

            val seqSave = session.updateSequence()
            session.send("\u0018")
            session.waitForAny(listOf("檔案處理", "(S)儲存"), afterSequence = seqSave, timeoutMs = 3500L)

            markCommitted()
            val seqConfirm = session.updateSequence()
            session.send("s\r")
            val sigPrompt = session.waitForAny(
                tokens = listOf("選擇簽名檔", "請按任意鍵繼續", "順利寄出"),
                afterSequence = seqConfirm,
                timeoutMs = 4000L
            )
            if (sigPrompt.contains("簽名檔")) {
                session.send("0\r")
                delay(500)
            }
            val seqDone = session.updateSequence()
            session.send(" ")
            session.waitForScreenSettled(afterSequence = seqDone, quietMs = 200L, maxWaitMs = 1200L)
            Unit
        }
    }

    /**
     * Publishes a new article to [board] via PTT's `Ctrl+P` (`mbbsd/bbs.c` `do_post_article`),
     * matching `ptt/pttbbs` and `PyPtt` live prompt transitions including `max_match=1` guards
     * so echoed prompts never double-fire.
     */
    suspend fun submitNewPost(
        userId: String,
        password: String,
        board: String,
        categoryIndex: Int?,
        customCategory: String?,
        title: String,
        body: String,
        signFile: Int = 0,
        anonymous: Boolean = false
    ): Result<ArticleSummary?> = withContext(Dispatchers.IO) {
        val cleanTitle = title.trim()
        val cleanBody = body.trimEnd()
        if (cleanTitle.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("文章標題不可為空"))
        }
        if (cleanBody.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("文章內文不可為空"))
        }

        withPersistentReader(userId, password) { session, markCommitted ->
            var screen = session.enterPostPromptScreen(board)

            val cleanCustomCat = customCategory?.trim()?.trim('[', ']').orEmpty()
            var usedPresetCategory = false

            if (hasCategorySelectionPrompt(screen)) {
                val liveCategories = parsePostCategoriesFromScreen(screen)
                val resolvedIdx = when {
                    categoryIndex != null && categoryIndex in 1..9 -> categoryIndex
                    cleanCustomCat.isNotEmpty() -> liveCategories.firstOrNull {
                        it.label.equals(cleanCustomCat, ignoreCase = true)
                    }?.index
                    else -> null
                }

                val seqCat = session.updateSequence()
                if (resolvedIdx != null) {
                    usedPresetCategory = true
                    session.send("$resolvedIdx\r")
                } else {
                    session.send("\r")
                }
                session.waitForAny(
                    tokens = listOf(
                        "標題：",
                        "標題:",
                        "請輸入標題",
                        "文章標題",
                        "保留給板主使用",
                        "範本",
                        "樣板",
                        "請按任意鍵",
                        "文章列表",
                        "文章選讀"
                    ),
                    afterSequence = seqCat,
                    timeoutMs = 3500L
                )
                screen = session.waitForScreenSettled(afterSequence = seqCat, quietMs = 130L, maxWaitMs = 800L)

                if (screen.contains("保留給板主使用")) {
                    session.send("\r\r")
                    delay(200)
                    throw IllegalStateException("此分類（例如 [公告]）保留給板主使用，請改選其他分類")
                }

                // Dismiss any post-category notice before title prompt if present
                if (!hasTitleInputPrompt(screen) && (screen.contains("請按任意鍵") || screen.lines().lastOrNull().orEmpty().contains("按任意鍵"))) {
                    val seqAck = session.updateSequence()
                    session.send(" ")
                    screen = session.waitForScreenSettled(afterSequence = seqAck, quietMs = 140L, maxWaitMs = 900L)
                }

                if (isBoardArticleListFooter(screen.lines().lastOrNull().orEmpty())) {
                    throw IllegalStateException("看板拒絕了此分類選擇，請改選其他分類")
                }
            }

            val titleToSend = if (!usedPresetCategory && cleanCustomCat.isNotEmpty() &&
                !cleanTitle.startsWith("[")
            ) {
                "[$cleanCustomCat] $cleanTitle"
            } else {
                cleanTitle
            }

            val seqTitle = session.updateSequence()
            session.send("$titleToSend\r")
            session.waitForAny(
                tokens = listOf(
                    "編輯文章",
                    "Ctrl-Z",
                    "^Z",
                    "^X",
                    "插入",
                    "雙字元",
                    "保留給板主使用",
                    "選擇範本",
                    "使用範本",
                    "不用範本",
                    "不使用範本",
                    "套用範本",
                    "樣板",
                    "暫存檔",
                    "請按任意鍵",
                    "按任意鍵",
                    "瀏覽 第",
                    "文章列表",
                    "文章選讀"
                ),
                afterSequence = seqTitle,
                timeoutMs = 4500L
            )
            screen = session.waitForScreenSettled(afterSequence = seqTitle, quietMs = 150L, maxWaitMs = 950L)

            // Handle post-title prompts (post template selector, stale crash draft, post-title notices)
            var lastPreEditorNotice = ""
            for (step in 0 until 6) {
                if (isEditorScreen(screen)) break
                val bottom = screen.lines().lastOrNull().orEmpty()
                if (screen.contains("保留給板主使用")) {
                    session.send("\r")
                    delay(180)
                    throw IllegalStateException("標題中的 [公告] 標籤保留給板主使用")
                }
                if (isBoardArticleListFooter(bottom)) {
                    throw IllegalStateException(
                        extractConfirmedPostRejectionReason(lastPreEditorNotice.ifEmpty { screen })
                    )
                }
                when {
                    isPostTemplatePrompt(screen) -> {
                        val seqTpl = session.updateSequence()
                        val askYesNo = screen.contains("[y/n]", ignoreCase = true) ||
                            screen.contains("[y/N]") ||
                            screen.contains("[Y/n]")
                        session.send(if (askYesNo) "n\r" else "0\r")
                        screen = session.waitForScreenSettled(afterSequence = seqTpl, quietMs = 160L, maxWaitMs = 1100L)
                    }
                    screen.contains("暫存檔") -> {
                        val seqDraft = session.updateSequence()
                        session.send("n\r")
                        screen = session.waitForScreenSettled(afterSequence = seqDraft, quietMs = 150L, maxWaitMs = 1000L)
                    }
                    bottom.contains("瀏覽 第") && !bottom.contains("(100%)") -> {
                        lastPreEditorNotice = screen
                        val seqPager = session.updateSequence()
                        session.send("q")
                        screen = session.waitForScreenSettled(afterSequence = seqPager, quietMs = 150L, maxWaitMs = 1000L)
                    }
                    screen.contains("請按任意鍵") || bottom.contains("按任意鍵") || bottom.contains("瀏覽 第") -> {
                        lastPreEditorNotice = screen
                        val seqNotice = session.updateSequence()
                        session.send(" ")
                        screen = session.waitForScreenSettled(afterSequence = seqNotice, quietMs = 150L, maxWaitMs = 1000L)
                    }
                    else -> break
                }
            }

            // Strictly verify we reached vedit BEFORE typing body text
            if (!isEditorScreen(screen)) {
                val tail = summarizeScreenTail(screen)
                runCatching {
                    session.send("\u0003")
                    delay(120)
                    session.send("\u001B[D")
                }
                throw IllegalStateException("無法進入文章編輯器（PTT 畫面：$tail）")
            }

            // Only clear pre-loaded board postsample template lines if the editor body is non-empty
            val editorBodyLines = screen.lines().dropLast(1)
            if (editorBodyLines.any { it.isNotBlank() }) {
                session.send("\u0019".repeat(45))
                delay(150)
            }

            val normalizedBody = cleanBody.replace("\r\n", "\n").replace("\n", "\r")
            session.sendTextChunked("$normalizedBody\r")
            delay(280)

            val seqSave = session.updateSequence()
            session.send("\u0018") // Ctrl+X
            val saveScreen = session.waitForAny(
                tokens = listOf("確定要儲存檔案嗎", "檔案處理", "(S)儲存", "[S]儲存", "儲存檔案"),
                afterSequence = seqSave,
                timeoutMs = 4500L
            )
            if (!saveScreen.contains("檔案處理") && !saveScreen.contains("儲存")) {
                throw IllegalStateException("無法開啟發文存檔選單（PTT 畫面：${summarizeScreenTail(saveScreen)}）")
            }

            markCommitted()
            var seqConfirm = session.updateSequence()
            session.send("s\r")

            // max_match=1 guards matching PyPtt (pttbbs leaves previously answered prompts visible on screen)
            var sentSignFile = false
            var sentAnonId = false
            var sentAnonConfirm = false
            var sawPostSuccessBanner = false
            var lastConfirmScreen = saveScreen

            for (step in 0 until 8) {
                session.waitForAny(
                    tokens = listOf(
                        "x=隨機",
                        "選擇簽名檔",
                        "簽名檔",
                        "請輸入你想用的ID",
                        "確定[y/N]",
                        "轉信",
                        "存底",
                        "順利貼出",
                        "獲得",
                        "任意鍵繼續",
                        "請按任意鍵",
                        "文章列表",
                        "文章選讀",
                        "無法發表",
                        "字數不足",
                        "過短",
                        "發表失敗",
                        "過快",
                        "冷卻"
                    ),
                    afterSequence = seqConfirm,
                    timeoutMs = 4500L
                )
                val latest = session.waitForScreenSettled(afterSequence = seqConfirm, quietMs = 150L, maxWaitMs = 950L)
                lastConfirmScreen = latest
                val bottom = latest.lines().lastOrNull().orEmpty()

                if (isBoardArticleListFooter(bottom)) {
                    return@withPersistentReader captureNewlyPublishedSummary(
                        session = session,
                        board = board,
                        authorUserId = userId.trim().removeSuffix(","),
                        anonymous = anonymous
                    )
                }

                // Check ONLY bottom prompt / status lines (never article body / template lines) for post-save status
                val promptTail = latest.lines().takeLast(4).joinToString("\n")
                if (latest.contains("順利貼出") || promptTail.contains("獲得")) {
                    sawPostSuccessBanner = true
                }

                val postSaveErr = listOf(
                    "無法發表",
                    "字數不足",
                    "過短",
                    "發表失敗",
                    "水桶",
                    "禁止發表",
                    "過快",
                    "冷卻",
                    "未達",
                    "權限不足"
                ).firstOrNull { promptTail.contains(it) }
                if (postSaveErr != null && !promptTail.contains("簽名檔") && !promptTail.contains("順利貼出")) {
                    val errText = latest.lines().takeLast(4).map { it.trim() }
                        .lastOrNull { it.contains(postSaveErr) }
                        ?.replace("請按任意鍵繼續", "")
                        ?.replace("◆", "")
                        ?.trim()
                    if (latest.contains("任意鍵") || bottom.contains("任意鍵")) {
                        val seqDismiss = session.updateSequence()
                        session.send(" ")
                        session.waitForScreenSettled(afterSequence = seqDismiss, quietMs = 120L, maxWaitMs = 700L)
                    }
                    throw IllegalStateException(errText?.ifEmpty { null } ?: "發表文章未成功（$postSaveErr）")
                }

                seqConfirm = session.updateSequence()
                when {
                    !sentSignFile && (latest.contains("x=隨機") || latest.contains("選擇簽名檔")) -> {
                        sentSignFile = true
                        session.send("${signFile.coerceIn(0, 9)}\r")
                    }
                    !sentAnonId && latest.contains("請輸入你想用的ID") -> {
                        sentAnonId = true
                        session.send(if (anonymous) "\r" else "r\r")
                    }
                    !sentAnonConfirm && latest.contains("確定[y/N]") -> {
                        sentAnonConfirm = true
                        session.send("y\r")
                    }
                    promptTail.contains("轉信") || promptTail.contains("存底") -> {
                        session.send("\r")
                    }
                    latest.contains("任意鍵繼續") || promptTail.contains("任意鍵") -> {
                        session.send(" ")
                    }
                    promptTail.contains("確定") || promptTail.contains("[y/n]", ignoreCase = true) -> {
                        session.send("y\r")
                    }
                    else -> {
                        session.send(" ")
                    }
                }
            }

            if (isBoardArticleListFooter(session.snapshotBottomLine()) || sawPostSuccessBanner) {
                captureNewlyPublishedSummary(
                    session = session,
                    board = board,
                    authorUserId = userId.trim().removeSuffix(","),
                    anonymous = anonymous
                )
            } else {
                throw IllegalStateException("無法確認發文結果（PTT 畫面：${summarizeScreenTail(lastConfirmScreen)}）")
            }
        }
    }

    /**
     * Immediately queries the just-published article's exact AID & URL from the live PTT BBS board
     * right after `submitNewPost` returns to the article list so the UI displays the new post
     * instantaneously without waiting for `www.ptt.cc` Web CDN cache refresh.
     */
    private suspend fun captureNewlyPublishedSummary(
        session: ActiveWsSession,
        board: String,
        authorUserId: String,
        anonymous: Boolean
    ): ArticleSummary? = runCatching {
        if (!isBoardArticleListFooter(session.snapshotBottomLine())) {
            val seqAck = session.updateSequence()
            session.send(" ")
            session.waitForBottomPredicate(afterSequence = seqAck, timeoutMs = 800L) {
                isBoardArticleListFooter(it)
            }
        }
        val seqEnd = session.updateSequence()
        session.send("\u001B[4~") // End -> ensure newest rows at bottom are visible
        val bottomScreen = session.waitForScreenSettled(afterSequence = seqEnd, quietMs = 110L, maxWaitMs = 750L)
        val resolvedBoard = PttDualChannelMerger.extractCurrentBoardFromHeader(bottomScreen) ?: board.trim()
        val rows = PttDualChannelMerger.parseBbsBoardRows(bottomScreen)
            .filter { !it.isPinned && it.articleNumber != null }

        val targetRow = if (!anonymous) {
            rows.filter { it.author.equals(authorUserId, ignoreCase = true) }
                .maxByOrNull { it.articleNumber ?: 0 }
        } else {
            null
        } ?: rows.maxByOrNull { it.articleNumber ?: 0 } ?: return null

        val num = targetRow.articleNumber ?: return null
        val seqQ = session.updateSequence()
        session.send("$num\rQ")
        val popupScreen = session.waitForAny(
            tokens = listOf("文章代碼(AID):", "請按任意鍵繼續"),
            afterSequence = seqQ,
            timeoutMs = 1200L
        )
        val aidAndUrl = PttDualChannelMerger.parseAidPopup(popupScreen, resolvedBoard)
        val seqDismiss = session.updateSequence()
        session.send(" ")
        session.waitForBottomPredicate(afterSequence = seqDismiss, timeoutMs = 500L) {
            isBoardArticleListFooter(it)
        }

        val (aid, url) = aidAndUrl ?: return null
        val id = PttUrlAndImageHelper.extractArticleId(url)
        val ts = PttUrlAndImageHelper.extractTimestampSeconds(url)
        ArticleSummary(
            id = id,
            aid = aid,
            board = resolvedBoard,
            boardLabel = PttUrlAndImageHelper.resolveBoardLabel(resolvedBoard),
            category = targetRow.category,
            cleanTitle = targetRow.cleanTitle,
            title = targetRow.fullTitle,
            author = targetRow.author,
            dateText = targetRow.dateText,
            mark = targetRow.mark,
            isPinned = false,
            timestampSeconds = ts,
            pushText = targetRow.pushText,
            pushScore = targetRow.pushScore,
            url = url
        )
    }.getOrNull()

    /**
     * Deletes the user's own article on [board] via PTT's `d` -> `y\r` (`mbbsd/bbs.c` `del_post`).
     */
    suspend fun deleteArticle(
        userId: String,
        password: String,
        board: String,
        aid: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanAid = aid.trim()
        if (cleanAid.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("無法取得文章代碼 (AID)"))
        }
        withPersistentReader(userId, password) { session, markCommitted ->
            session.enterBoardAndSelectAid(board, cleanAid)

            val seqDel = session.updateSequence()
            session.send("d")
            val promptScreen = session.waitForAny(
                tokens = listOf(
                    "請確定",
                    "請確定刪除",
                    "確定刪除",
                    "刪除文章",
                    "(Y/N)",
                    "(y/N)",
                    "[y/N]",
                    "[Y/n]",
                    "標記",
                    "不可刪除",
                    "無法刪除",
                    "禁止自刪",
                    "沒有權限",
                    "權限不足",
                    "唯讀",
                    "請按任意鍵"
                ),
                afterSequence = seqDel,
                timeoutMs = 3500L
            )
            val settledPrompt = session.waitForScreenSettled(afterSequence = seqDel, quietMs = 120L, maxWaitMs = 700L)
            val tail = extractPromptLinesAboveFooter(settledPrompt, maxLines = 4)

            if (tail.contains("標記") || tail.contains("不可刪除") || tail.contains("無法刪除") ||
                tail.contains("禁止自刪") || tail.contains("沒有權限") || tail.contains("權限不足") || tail.contains("唯讀")
            ) {
                if (settledPrompt.contains("任意鍵")) {
                    val seqAck = session.updateSequence()
                    session.send(" ")
                    session.waitForScreenSettled(afterSequence = seqAck, quietMs = 110L, maxWaitMs = 600L)
                }
                val errLine = settledPrompt.lines().map { it.trim() }.filter { it.isNotEmpty() && !isBoardArticleListFooter(it) }
                    .lastOrNull()
                    ?.replace("請按任意鍵繼續", "")
                    ?.replace("◆", "")
                    ?.trim()
                throw IllegalStateException(errLine?.ifEmpty { null } ?: "無法刪除此文章（可能已標記保護、禁止自刪或無權限）")
            }

            if (!isDeleteArticleConfirmPrompt(settledPrompt) && !isDeleteArticleConfirmPrompt(promptScreen)) {
                throw IllegalStateException("無法刪除文章（PTT 畫面：${summarizeScreenTail(settledPrompt)}）")
            }

            markCommitted()
            var seqConfirm = session.updateSequence()
            session.send("y\r")

            // mbbsd/bbs.c del_post() prints `已刪除文章。` + `pressanykey()` (`請按任意鍵繼續`), OR
            // `您身上的Ptt幣不夠...` / `無法刪除檔案記錄`. Wait explicitly for that result!
            var sawDeletedBanner = false
            var lastAfterScreen = settledPrompt
            for (step in 0 until 5) {
                session.waitForAny(
                    tokens = listOf(
                        "已刪除文章",
                        "已移除文章",
                        "不夠",
                        "無法刪除",
                        "請按任意鍵",
                        "任意鍵繼續",
                        "文章列表",
                        "文章選讀"
                    ),
                    afterSequence = seqConfirm,
                    timeoutMs = 5000L
                )
                val afterScreen = session.waitForScreenSettled(afterSequence = seqConfirm, quietMs = 140L, maxWaitMs = 950L)
                lastAfterScreen = afterScreen
                val afterBottom = afterScreen.lines().lastOrNull().orEmpty()
                val afterTail = extractNonBlankTail(afterScreen, maxLines = 4)

                if (afterScreen.contains("已刪除文章") || afterScreen.contains("已移除文章")) {
                    sawDeletedBanner = true
                }
                if (!sawDeletedBanner && (afterTail.contains("不夠") || afterTail.contains("無法刪除"))) {
                    val errLine = afterScreen.lines().map { it.trim() }.filter { it.isNotEmpty() }
                        .lastOrNull { it.contains("不夠") || it.contains("無法刪除") }
                        ?.replace("請按任意鍵繼續", "")
                        ?.replace("◆", "")
                        ?.trim()
                    if (afterScreen.contains("任意鍵")) {
                        val seqAck = session.updateSequence()
                        session.send(" ")
                        session.waitForScreenSettled(afterSequence = seqAck, quietMs = 110L, maxWaitMs = 600L)
                    }
                    throw IllegalStateException(errLine?.ifEmpty { null } ?: "刪除文章失敗")
                }

                if (isBoardArticleListFooter(afterBottom) && !afterBottom.contains("任意鍵")) {
                    return@withPersistentReader Unit
                }

                if (afterTail.contains("任意鍵") || afterScreen.contains("請按任意鍵") || sawDeletedBanner) {
                    seqConfirm = session.updateSequence()
                    session.send(" ")
                } else {
                    break
                }
            }
            if (sawDeletedBanner || isBoardArticleListFooter(session.snapshotBottomLine())) {
                Unit
            } else {
                throw IllegalStateException("無法確認刪文結果（PTT 畫面：${summarizeScreenTail(lastAfterScreen)}）")
            }
        }
    }

    /**
     * Edits the title of the user's own article on [board] via PTT's `T` (`mbbsd/bbs.c` `edit_title`).
     * Note: `mbbsd/bbs.c` prints BOTH `標題：` and `確定(Y/N)?[n]` on row `b_lines - 1` while row
     * `b_lines` keeps displaying `文章列表`, so prompt detection strictly inspects the lines above footer!
     */
    suspend fun editArticleTitle(
        userId: String,
        password: String,
        board: String,
        aid: String,
        newTitle: String
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanAid = aid.trim()
        val cleanTitle = newTitle.trim()
        if (cleanAid.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("無法取得文章代碼 (AID)"))
        }
        if (cleanTitle.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("新標題不可為空"))
        }

        withPersistentReader(userId, password) { session, markCommitted ->
            session.enterBoardAndSelectAid(board, cleanAid)

            val seqT = session.updateSequence()
            session.send("T")
            session.waitForAny(
                tokens = listOf("標題：", "標題:", "新標題", "無法修改", "不可修改", "未達看板", "權限不足", "沒有權限", "請按任意鍵"),
                afterSequence = seqT,
                timeoutMs = 3500L
            )
            val promptScreen = session.waitForScreenSettled(afterSequence = seqT, quietMs = 120L, maxWaitMs = 750L)
            val promptAbove = extractPromptLinesAboveFooter(promptScreen, maxLines = 4)
            if (promptAbove.contains("無法修改") || promptAbove.contains("不可修改") ||
                promptAbove.contains("未達看板") || promptAbove.contains("權限不足") || promptAbove.contains("沒有權限")
            ) {
                if (promptScreen.contains("任意鍵")) {
                    session.send(" ")
                    delay(120)
                }
                val errLine = promptScreen.lines().map { it.trim() }.filter { it.isNotEmpty() && !isBoardArticleListFooter(it) }
                    .lastOrNull()
                    ?.replace("請按任意鍵繼續", "")
                    ?.replace("◆", "")
                    ?.trim()
                throw IllegalStateException(errLine?.ifEmpty { null } ?: "無法修改此文章標題（可能無權限或看板限制）")
            }
            if (!isEditTitleInputPrompt(promptScreen)) {
                throw IllegalStateException("無法進入修改標題模式（PTT 畫面：${summarizeScreenTail(promptScreen)}）")
            }

            // Ctrl+E (end of line) + Ctrl+U (clear line buffer) cleanly wipes prefilled old title in mbbsd getdata_buf()
            val seqSend = session.updateSequence()
            session.send("\u0005\u0015$cleanTitle\r")
            // Do NOT include "文章列表" in waitForAny: row b_lines ALWAYS keeps "文章列表" during edit_title()!
            session.waitForAny(
                tokens = listOf("確定(Y/N)", "確定修改", "確定", "(Y/N)", "(y/N)", "稿費", "不夠", "保留給板主使用", "請按任意鍵"),
                afterSequence = seqSend,
                timeoutMs = 3500L
            )
            val confirmScreen = session.waitForScreenSettled(afterSequence = seqSend, quietMs = 140L, maxWaitMs = 850L)
            val confirmAbove = extractPromptLinesAboveFooter(confirmScreen, maxLines = 4)

            if (confirmScreen.contains("保留給板主使用")) {
                session.send(" ")
                delay(150)
                throw IllegalStateException("此標題標籤（例如 [公告]）保留給板主使用")
            }
            if (confirmAbove.contains("不夠")) {
                val errLine = confirmScreen.lines().map { it.trim() }.filter { it.isNotEmpty() }
                    .lastOrNull { it.contains("不夠") }
                    ?.replace("請按任意鍵繼續", "")
                    ?.replace("◆", "")
                    ?.trim()
                if (confirmScreen.contains("任意鍵")) {
                    session.send(" ")
                    delay(120)
                }
                throw IllegalStateException(errLine?.ifEmpty { null } ?: "Ptt幣不足，無法修改此標題")
            }

            if (isEditTitleConfirmPrompt(confirmScreen)) {
                markCommitted()
                var seqYes = session.updateSequence()
                session.send("y\r")
                for (step in 0 until 4) {
                    val after = session.waitForScreenSettled(afterSequence = seqYes, quietMs = 150L, maxWaitMs = 1000L)
                    val afterAbove = extractPromptLinesAboveFooter(after, maxLines = 3)
                    if (!isEditTitleConfirmPrompt(after) && !after.contains("請按任意鍵")) {
                        return@withPersistentReader cleanTitle
                    }
                    if (afterAbove.contains("任意鍵") || after.contains("請按任意鍵")) {
                        seqYes = session.updateSequence()
                        session.send(" ")
                    } else {
                        break
                    }
                }
            } else if (confirmAbove.contains("任意鍵")) {
                val errLine = confirmScreen.lines().map { it.trim() }.filter { it.isNotEmpty() && !isBoardArticleListFooter(it) }
                    .lastOrNull()
                    ?.replace("請按任意鍵繼續", "")
                    ?.replace("◆", "")
                    ?.trim()
                session.send(" ")
                delay(120)
                throw IllegalStateException(errLine?.ifEmpty { null } ?: "修改標題失敗")
            }
            cleanTitle
        }
    }

    /**
     * Fetches the current editable body text (excluding PTT header, `--`, origin lines, and pushes)
     * of an article directly from PTT BBS `pmore` so editing starts with the freshest live text.
     */
    suspend fun fetchEditableArticleBody(
        userId: String,
        password: String,
        board: String,
        aid: String,
        isCancelled: () -> Boolean = { false }
    ): Result<String> = withContext(Dispatchers.IO) {
        val cleanAid = aid.trim()
        if (cleanAid.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("無法取得文章代碼 (AID)"))
        }
        withPersistentReader(userId, password, isCancelled) { session, _ ->
            if (isCancelled()) throw CancellationException("Layer popped")
            session.enterBoardAndSelectAid(board, cleanAid)

            val seqOpen = session.updateSequence()
            session.send("\r")
            val firstReaderScreen = session.waitForAny(
                tokens = listOf("瀏覽 第", "目前顯示:", "請按任意鍵繼續", "文章列表", "文章選讀"),
                afterSequence = seqOpen,
                timeoutMs = 3500L
            )
            session.waitForScreenSettled(afterSequence = seqOpen, quietMs = 110L, maxWaitMs = 700L)

            val lineMap = TreeMap<Int, String>()
            fun captureCurrentViewport(): PttDualChannelMerger.ReaderStatus? =
                PttDualChannelMerger.captureReaderViewport(session.snapshot(), lineMap)

            val firstStatus = captureCurrentViewport()
                ?: throw IllegalStateException("無法讀取文章內容（PTT 畫面：${summarizeScreenTail(firstReaderScreen)}）")

            try {
                var reachedEndOrFooter = firstStatus.percent >= 100 ||
                    firstStatus.totalPages <= 1 ||
                    lineMap.values.any { isArticleFooterOrPushLine(it) }

                if (!reachedEndOrFooter) {
                    for (step in 0 until 28) {
                        if (isCancelled()) break
                        val seqNext = session.updateSequence()
                        session.send("\u001B[6~")
                        session.waitForScreenSettled(afterSequence = seqNext, quietMs = 95L, maxWaitMs = 700L)
                        val st = captureCurrentViewport()
                        if (st == null || st.percent >= 100 || lineMap.values.any { isArticleFooterOrPushLine(it) }) {
                            reachedEndOrFooter = true
                            break
                        }
                    }
                }
            } finally {
                val seqExit = session.updateSequence()
                session.send("\u001B[D")
                session.waitForBottomPredicate(afterSequence = seqExit, timeoutMs = 800L) {
                    isBoardArticleListFooter(it)
                }
            }

            extractEditableBodyFromArticleLines(lineMap.values.toList())
        }
    }

    /**
     * Edits ONLY the body section of the user's own article via PTT's `E` (`mbbsd/bbs.c` `edit_post`),
     * surgically preserving the top `作者/標題/時間` header, `--`, `※ 發信站:`, `※ 文章網址:`, and ALL
     * existing push comments (including original ANSI color codes).
     */
    suspend fun editArticleBody(
        userId: String,
        password: String,
        board: String,
        aid: String,
        newBody: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanAid = aid.trim()
        val cleanBody = newBody.trimEnd()
        if (cleanAid.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("無法取得文章代碼 (AID)"))
        }
        if (cleanBody.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("文章內文不可為空"))
        }

        withPersistentReader(userId, password) { session, markCommitted ->
            session.enterBoardAndSelectAid(board, cleanAid)

            val seqEdit = session.updateSequence()
            session.send("E")
            session.waitForAny(
                tokens = listOf(
                    "編輯文章",
                    "Ctrl-Z",
                    "^Z",
                    "雙字元",
                    "[1] 文章內文",
                    "正在載入檔案",
                    "暫存檔",
                    "無法修改",
                    "不可修改",
                    "權限不足",
                    "沒有權限",
                    "請按任意鍵",
                    "文章列表",
                    "文章選讀"
                ),
                afterSequence = seqEdit,
                timeoutMs = 4500L
            )
            var screen = session.waitForScreenSettled(afterSequence = seqEdit, quietMs = 160L, maxWaitMs = 1000L)

            for (step in 0 until 5) {
                if (isEditorScreen(screen)) break
                val bottom = screen.lines().lastOrNull().orEmpty()
                when {
                    screen.contains("[1] 文章內文") -> {
                        val seqChoice = session.updateSequence()
                        session.send("1\r")
                        session.waitForAny(
                            tokens = listOf("編輯文章", "Ctrl-Z", "^Z", "雙字元", "正在載入檔案", "暫存檔", "請按任意鍵"),
                            afterSequence = seqChoice,
                            timeoutMs = 4000L
                        )
                        screen = session.waitForScreenSettled(afterSequence = seqChoice, quietMs = 160L, maxWaitMs = 1000L)
                    }
                    screen.contains("正在載入檔案") -> {
                        val seqLoad = session.updateSequence()
                        session.waitForAny(
                            tokens = listOf("編輯文章", "Ctrl-Z", "^Z", "雙字元", "暫存檔", "請按任意鍵"),
                            afterSequence = seqLoad,
                            timeoutMs = 4000L
                        )
                        screen = session.waitForScreenSettled(afterSequence = seqLoad, quietMs = 160L, maxWaitMs = 1000L)
                    }
                    screen.contains("暫存檔") -> {
                        val seqDraft = session.updateSequence()
                        session.send("n\r")
                        screen = session.waitForScreenSettled(afterSequence = seqDraft, quietMs = 150L, maxWaitMs = 950L)
                    }
                    screen.contains("請按任意鍵") || bottom.contains("按任意鍵") -> {
                        val errMsg = screen.lines().map { it.trim() }.filter { it.isNotEmpty() && !isBoardArticleListFooter(it) }
                            .lastOrNull()
                            ?.replace("請按任意鍵繼續", "")
                            ?.replace("◆", "")
                            ?.trim()
                        val seqAck = session.updateSequence()
                        session.send(" ")
                        screen = session.waitForScreenSettled(afterSequence = seqAck, quietMs = 140L, maxWaitMs = 900L)
                        if (isBoardArticleListFooter(screen.lines().lastOrNull().orEmpty())) {
                            throw IllegalStateException(errMsg?.ifEmpty { null } ?: "無法編輯此文章")
                        }
                    }
                    isBoardArticleListFooter(bottom) -> {
                        throw IllegalStateException("無法編輯此文章（可能非本人文章或看板禁止編修）")
                    }
                    else -> break
                }
            }

            if (!isEditorScreen(screen)) {
                val tail = summarizeScreenTail(screen)
                throw IllegalStateException("無法進入文章編輯器（PTT 畫面：$tail）")
            }

            // Step 1: Move cursor past the protected top header (`作者/標題/時間` + blank line)
            val headerLines = countVeditHeaderLines(screen)
            if (headerLines > 0) {
                val seqDown = session.updateSequence()
                session.send("\u001B[B".repeat(headerLines))
                screen = session.waitForScreenSettled(afterSequence = seqDown, quietMs = 130L, maxWaitMs = 800L)
            }

            // Step 2: Surgically delete ONLY old body lines, stopping strictly before `--` / `※ 發信站:` / pushes
            for (batch in 0 until 40) {
                val delCount = planNextVeditBodyDeleteCount(screen, cursorRow = headerLines)
                if (delCount <= 0) break
                val seqDel = session.updateSequence()
                session.send("\u0019".repeat(delCount))
                screen = session.waitForScreenSettled(afterSequence = seqDel, quietMs = 140L, maxWaitMs = 900L)
            }

            // Step 3: Insert the updated body cleanly ABOVE `--` (leaving header, origin & all pushes untouched)
            val normalizedBody = cleanBody.replace("\r\n", "\n").replace("\n", "\r")
            session.sendTextChunked("$normalizedBody\r")
            delay(280)

            // Step 4: Save via Ctrl+X -> s\r
            val seqSave = session.updateSequence()
            session.send("\u0018")
            session.waitForAny(
                tokens = listOf("確定要儲存檔案嗎", "檔案處理", "[S/V]儲存", "(S)儲存", "[S]儲存"),
                afterSequence = seqSave,
                timeoutMs = 4500L
            )
            val saveScreen = session.waitForScreenSettled(afterSequence = seqSave, quietMs = 130L, maxWaitMs = 700L)
            if (!saveScreen.contains("檔案處理") && !saveScreen.contains("儲存")) {
                throw IllegalStateException("無法開啟編輯存檔選單（PTT 畫面：${summarizeScreenTail(saveScreen)}）")
            }

            markCommitted()
            var seqConfirm = session.updateSequence()
            session.send("s\r")
            var lastConfirmScreen = saveScreen
            // mbbsd/edit.c sleeps 1s (CONFIG_SAVE_WAIT) + checks version before returning to board list!
            for (step in 0 until 6) {
                session.waitForAny(
                    tokens = listOf(
                        "文章列表",
                        "文章選讀",
                        "檔案全被其他人修改過",
                        "請按任意鍵",
                        "任意鍵繼續",
                        "確定(Y/N)",
                        "確定修改",
                        "不夠",
                        "強制寫入"
                    ),
                    afterSequence = seqConfirm,
                    timeoutMs = 6500L
                )
                val latest = session.waitForScreenSettled(afterSequence = seqConfirm, quietMs = 160L, maxWaitMs = 1100L)
                lastConfirmScreen = latest
                val bottom = latest.lines().lastOrNull().orEmpty()
                if (isBoardArticleListFooter(bottom)) {
                    return@withPersistentReader Unit
                }
                if (latest.contains("檔案全被其他人修改過")) {
                    if (latest.contains("任意鍵")) {
                        val seqAck = session.updateSequence()
                        session.send(" ")
                        session.waitForScreenSettled(afterSequence = seqAck, quietMs = 120L, maxWaitMs = 700L)
                    }
                    throw IllegalStateException("文章剛剛被其他人修改，無法寫入（新內容已存至暫存檔[0]）")
                }
                val promptTail = extractNonBlankTail(latest, maxLines = 4)
                seqConfirm = session.updateSequence()
                when {
                    latest.contains("強制寫入") -> session.send("w\r")
                    promptTail.contains("確定") || promptTail.contains("[y/n]", ignoreCase = true) || promptTail.contains("(Y/N)", ignoreCase = true) -> session.send("y\r")
                    promptTail.contains("任意鍵") || latest.contains("請按任意鍵") -> session.send(" ")
                    else -> break
                }
            }

            if (isBoardArticleListFooter(session.snapshotBottomLine())) {
                Unit
            } else {
                throw IllegalStateException("無法確認編輯存檔結果（PTT 畫面：${summarizeScreenTail(lastConfirmScreen)}）")
            }
        }
    }

    /**
     * Loads a page of private mails from PTT's `【郵件選單】` -> `(R)ead 我的信箱`.
     * Returns newest-first [PttMailInboxPage] with optional capacity info and pagination index.
     */
    suspend fun fetchMailInbox(
        userId: String,
        password: String,
        beforeMailIndex: Int? = null,
        isCancelled: () -> Boolean = { false }
    ): Result<PttMailInboxPage> = withContext(Dispatchers.IO) {
        withPersistentReader(userId, password, isCancelled) { session, _ ->
            if (isCancelled()) throw CancellationException("Layer popped")
            val hasMails = session.ensureInMailInbox()
            if (!hasMails) {
                return@withPersistentReader PttMailInboxPage(
                    mails = emptyList(),
                    hasMoreOlder = false
                )
            }

            var usedCount: Int? = null
            var maxCount: Int? = null

            val collected = if (beforeMailIndex == null) {
                val seqEnd = session.updateSequence()
                session.send("\u001B[4~") // End -> jump to newest mails at bottom
                val screen = session.waitForScreenSettled(afterSequence = seqEnd, quietMs = 110L, maxWaitMs = 850L)
                val (rows, u, m) = parseMailInboxScreen(screen)
                usedCount = u
                maxCount = m
                rows
            } else {
                val targetIdx = (beforeMailIndex - 1).coerceAtLeast(1)
                val seqJump = session.updateSequence()
                session.send("$targetIdx\r")
                val screen = session.waitForScreenSettled(afterSequence = seqJump, quietMs = 110L, maxWaitMs = 850L)
                val (firstRows, u, m) = parseMailInboxScreen(screen)
                usedCount = u
                maxCount = m
                var rows = firstRows.filter { it.index < beforeMailIndex }
                if (rows.size < 10 && targetIdx > 1) {
                    val seqPgUp = session.updateSequence()
                    session.send("\u001B[5~") // PageUp
                    val prevScreen = session.waitForScreenSettled(afterSequence = seqPgUp, quietMs = 110L, maxWaitMs = 800L)
                    val (prevRows, _, _) = parseMailInboxScreen(prevScreen)
                    rows = (prevRows.filter { it.index < beforeMailIndex } + rows)
                        .distinctBy { it.index }
                }
                rows
            }

            val sorted = collected
                .distinctBy { it.index }
                .sortedByDescending { it.index }
            val oldest = sorted.minOfOrNull { it.index }
            PttMailInboxPage(
                mails = sorted,
                usedCount = usedCount,
                maxCount = maxCount,
                oldestIndex = oldest,
                hasMoreOlder = oldest != null && oldest > 1
            )
        }
    }

    /**
     * Reads full content of a private mail from PTT's `我的信箱` via `pmore`.
     */
    suspend fun fetchMailDetail(
        userId: String,
        password: String,
        mailSummary: PttMailSummary,
        isCancelled: () -> Boolean = { false }
    ): Result<PttMailDetail> = withContext(Dispatchers.IO) {
        withPersistentReader(userId, password, isCancelled) { session, _ ->
            if (isCancelled()) throw CancellationException("Layer popped")
            val hasMails = session.ensureInMailInbox()
            if (!hasMails) {
                throw IllegalStateException("信箱目前沒有任何信件")
            }

            val seqJump = session.updateSequence()
            session.send("${mailSummary.index}\r")
            session.waitForScreenSettled(afterSequence = seqJump, quietMs = 120L, maxWaitMs = 850L)

            val seqEnter = session.updateSequence()
            session.send("\u001B[C") // Right arrow -> open mail
            val firstReaderScreen = session.waitForAny(
                tokens = listOf("瀏覽 第", "目前顯示:", "(100%)"),
                afterSequence = seqEnter,
                timeoutMs = 2500L
            )
            session.waitForScreenSettled(afterSequence = seqEnter, quietMs = 110L, maxWaitMs = 600L)

            val lineMap = TreeMap<Int, String>()
            fun captureViewport(): PttDualChannelMerger.ReaderStatus? =
                PttDualChannelMerger.captureReaderViewport(session.snapshot(), lineMap)

            val firstStatus = captureViewport()
            if (firstStatus == null) {
                if (!isMailInboxFooter(firstReaderScreen.lines().lastOrNull().orEmpty())) {
                    session.send("\u001B[D")
                    delay(120)
                }
                throw IllegalStateException("無法開啟第 #${mailSummary.index} 封信件（可能已被刪除）")
            }

            try {
                if (firstStatus.percent < 100 && firstStatus.totalPages > 1) {
                    val maxPages = minOf(firstStatus.totalPages, 20)
                    for (step in 0 until maxPages) {
                        if (isCancelled()) break
                        val seqNext = session.updateSequence()
                        session.send("\u001B[6~") // PageDown
                        session.waitForScreenSettled(afterSequence = seqNext, quietMs = 95L, maxWaitMs = 700L)
                        val st = captureViewport()
                        if (st == null || st.percent >= 100) break
                    }
                }
            } finally {
                val seqExit = session.updateSequence()
                session.send("\u001B[D") // Left arrow -> back to mail inbox
                session.waitForBottomPredicate(afterSequence = seqExit, timeoutMs = 800L) {
                    isMailInboxFooter(it)
                }
            }

            PttDualChannelMerger.parseBbsMailLines(
                mailIndex = mailSummary.index,
                fallbackSender = mailSummary.senderId,
                fallbackTitle = mailSummary.title,
                orderedLines = lineMap.values.toList()
            )
        }
    }

    /**
     * Sends a private mail (`站內寄信`) to [recipientId] via `Main Menu -> (M)ail -> (S)end`,
     * matching `ptt/pttbbs` (`mbbsd/mail.c`) prompts including signature & `自存底稿`.
     */
    suspend fun sendMail(
        userId: String,
        password: String,
        recipientId: String,
        title: String,
        body: String,
        saveCopy: Boolean = true,
        signFile: Int = 0
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanRecipient = recipientId.trim()
        val cleanTitle = title.trim()
        val cleanBody = body.trimEnd()
        if (cleanRecipient.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("請輸入收件人 PTT 帳號"))
        }
        if (cleanTitle.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("請輸入信件主旨"))
        }
        if (cleanBody.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("信件內容不可為空"))
        }

        withPersistentReader(userId, password) { session, markCommitted ->
            session.returnToMainMenu()

            val seqM = session.updateSequence()
            session.send("M\r")
            session.waitForAny(
                tokens = listOf("郵件選單", "私人信件區", "站內寄信", "讀取信件"),
                afterSequence = seqM,
                timeoutMs = 5000L
            )
            session.waitForScreenSettled(afterSequence = seqM, quietMs = 150L, maxWaitMs = 900L)

            val seqS = session.updateSequence()
            session.send("S\r")
            session.waitForAny(
                tokens = listOf("收信人", "使用者代號", "請輸入代號", "權限不足", "信箱", "請按任意鍵"),
                afterSequence = seqS,
                timeoutMs = 4500L
            )
            var screen = session.waitForScreenSettled(afterSequence = seqS, quietMs = 140L, maxWaitMs = 800L)
            if (screen.contains("權限不足") || screen.contains("無法寄信") || screen.contains("尚未通過認證")) {
                if (screen.contains("請按任意鍵")) {
                    session.send(" ")
                    delay(120)
                }
                throw IllegalStateException("您的帳號目前沒有寄送站內信的權限")
            }

            val seqTo = session.updateSequence()
            session.send("$cleanRecipient\r")
            session.waitForAny(
                tokens = listOf(
                    "主題：",
                    "主題:",
                    "請輸入主題",
                    "標題：",
                    "標題:",
                    "無此使用者",
                    "找不到",
                    "拒收",
                    "黑名單",
                    "信箱已滿",
                    "郵件選單",
                    "站內寄信",
                    "請按任意鍵"
                ),
                afterSequence = seqTo,
                timeoutMs = 4500L
            )
            screen = session.waitForScreenSettled(afterSequence = seqTo, quietMs = 150L, maxWaitMs = 900L)

            if (screen.contains("無此使用者") || screen.contains("找不到") ||
                screen.contains("拒收") || screen.contains("黑名單") || screen.contains("信箱已滿")
            ) {
                val errLine = screen.lines().map { it.trim() }.firstOrNull {
                    it.contains("無此") || it.contains("找不到") || it.contains("拒收") || it.contains("黑名單") || it.contains("已滿")
                }?.replace("請按任意鍵繼續", "")?.trim()
                if (screen.contains("請按任意鍵")) {
                    session.send(" ")
                    delay(120)
                }
                throw IllegalArgumentException(errLine?.ifEmpty { null } ?: "無法寄信給「$cleanRecipient」（帳號不存在或對方拒收）")
            }

            if (!screen.contains("主題") && !screen.contains("標題")) {
                throw IllegalArgumentException("找不到收件人「$cleanRecipient」，請確認 PTT 帳號是否正確")
            }

            val seqSubject = session.updateSequence()
            session.send("$cleanTitle\r")
            session.waitForAny(
                tokens = listOf("編輯文章", "Ctrl-Z", "^Z", "^X", "游標", "請按任意鍵", "拒收", "無法寄信"),
                afterSequence = seqSubject,
                timeoutMs = 4500L
            )
            screen = session.waitForScreenSettled(afterSequence = seqSubject, quietMs = 160L, maxWaitMs = 950L)
            if (screen.contains("拒收") || screen.contains("無法寄信")) {
                if (screen.contains("請按任意鍵")) {
                    session.send(" ")
                    delay(120)
                }
                throw IllegalStateException("對方拒收站內信或無法寄送")
            }

            val normalizedBody = cleanBody.replace("\r\n", "\n").replace("\n", "\r")
            session.sendTextChunked("$normalizedBody\r")
            delay(300)

            val seqSave = session.updateSequence()
            session.send("\u0018") // Ctrl+X
            val saveScreen = session.waitForAny(
                tokens = listOf("檔案處理", "(S)儲存", "[S]儲存"),
                afterSequence = seqSave,
                timeoutMs = 4500L
            )
            if (!saveScreen.contains("檔案處理") && !saveScreen.contains("儲存")) {
                throw IllegalStateException("無法開啟寄信存檔選單，請稍候再試")
            }

            markCommitted()
            var seqConfirm = session.updateSequence()
            session.send("s\r")

            // max_match=1 guards matching PyPtt (_api_mail.py) so echoed prompts never double-trigger
            var sentSignFile = false
            var sentBackup = false

            for (step in 0 until 8) {
                session.waitForAny(
                    tokens = listOf(
                        "x=隨機",
                        "選擇簽名檔",
                        "簽名檔",
                        "是否自存底稿",
                        "自存底稿",
                        "順利寄出",
                        "請按任意鍵",
                        "確定",
                        "[Y/n]",
                        "[y/N]",
                        "郵件選單",
                        "站內寄信",
                        "失敗",
                        "拒收",
                        "爆滿",
                        "信箱已滿"
                    ),
                    afterSequence = seqConfirm,
                    timeoutMs = 4500L
                )
                val latest = session.waitForScreenSettled(afterSequence = seqConfirm, quietMs = 150L, maxWaitMs = 900L)
                val promptTail = latest.lines().takeLast(4).joinToString("\n")

                if (promptTail.contains("失敗") || promptTail.contains("拒收") || promptTail.contains("爆滿") || promptTail.contains("信箱已滿")) {
                    val reason = latest.lines().takeLast(4).map { it.trim() }.firstOrNull {
                        it.contains("失敗") || it.contains("拒收") || it.contains("爆滿") || it.contains("信箱已滿")
                    }?.replace("請按任意鍵繼續", "")?.trim()
                    if (latest.contains("請按任意鍵")) {
                        session.send(" ")
                        delay(120)
                    }
                    throw IllegalStateException(reason?.ifEmpty { null } ?: "站內信寄送失敗")
                }

                if (latest.contains("【郵件選單】") && latest.contains("站內寄信") && !latest.contains("自存底稿")) {
                    return@withPersistentReader Unit
                }

                seqConfirm = session.updateSequence()
                when {
                    !sentSignFile && (latest.contains("x=隨機") || latest.contains("選擇簽名檔")) -> {
                        sentSignFile = true
                        session.send("${signFile.coerceIn(0, 9)}\r")
                    }
                    !sentBackup && (latest.contains("是否自存底稿") || latest.contains("自存底稿")) -> {
                        sentBackup = true
                        session.send(if (saveCopy) "y\r" else "n\r")
                    }
                    latest.contains("請按任意鍵") -> {
                        session.send("\r")
                        if (latest.contains("順利寄出") || sentBackup) {
                            session.waitForScreenSettled(afterSequence = seqConfirm, quietMs = 140L, maxWaitMs = 800L)
                            return@withPersistentReader Unit
                        }
                    }
                    latest.contains("順利寄出") -> {
                        return@withPersistentReader Unit
                    }
                    promptTail.contains("確定") || promptTail.contains("[y/n]", ignoreCase = true) -> {
                        session.send("y\r")
                    }
                    else -> {
                        session.send(" ")
                    }
                }
            }
            Unit
        }
    }

    /**
     * Deletes a private mail at [mailSummary.index] after verifying cursor row integrity.
     */
    suspend fun deleteMail(
        userId: String,
        password: String,
        mailSummary: PttMailSummary
    ): Result<Unit> = withContext(Dispatchers.IO) {
        withPersistentReader(userId, password) { session, markCommitted ->
            val hasMails = session.ensureInMailInbox()
            if (!hasMails) {
                throw IllegalStateException("信箱目前沒有任何信件")
            }

            val seqJump = session.updateSequence()
            session.send("${mailSummary.index}\r")
            val screen = session.waitForScreenSettled(afterSequence = seqJump, quietMs = 150L, maxWaitMs = 900L)

            val highlightedLine = screen.lines().firstOrNull { line ->
                val trimmed = line.trimStart()
                trimmed.startsWith("●") || trimmed.startsWith(">")
            }.orEmpty()
            val highlightedNum = Regex("""^[●>\s]*(\d+)\s+""").find(highlightedLine)?.groupValues?.get(1)?.toIntOrNull()
            if (highlightedNum != null && highlightedNum != mailSummary.index) {
                throw IllegalStateException("信箱清單已變動，請先重新整理後再刪除")
            }

            val seqDel = session.updateSequence()
            session.send("d")
            val prompt = session.waitForBottomAny(
                tokens = listOf("確定刪除", "刪除", "[y/N]", "[Y/n]", "已標記", "保留", "請按任意鍵"),
                afterSequence = seqDel,
                timeoutMs = 3500L
            )
            if (prompt.contains("標記") || prompt.contains("保留") || prompt.contains("無法刪除")) {
                if (prompt.contains("請按任意鍵")) {
                    session.send(" ")
                    delay(120)
                }
                throw IllegalStateException("此信件已標記保護 (m)，無法直接刪除")
            }

            markCommitted()
            val seqConfirm = session.updateSequence()
            session.send("y\r")
            session.waitForScreenSettled(afterSequence = seqConfirm, quietMs = 180L, maxWaitMs = 1000L)
            Unit
        }
    }

    /**
     * Fetches PTT waterball (`熱訊`) history via `Main Menu -> (T)alk -> (D)顯示上幾次熱訊`,
     * following PyPtt's `_api_get_waterball.py` pagination (`Ctrl+F`) and post-action (`C/M/R`) flow.
     */
    suspend fun fetchWaterballs(
        userId: String,
        password: String,
        postAction: WaterballPostAction = WaterballPostAction.KEEP,
        isCancelled: () -> Boolean = { false }
    ): Result<List<PttWaterballItem>> = withContext(Dispatchers.IO) {
        withPersistentReader(userId, password, isCancelled) { session, markCommitted ->
            if (isCancelled()) throw CancellationException("Layer popped")
            session.returnToMainMenu()

            val seqT = session.updateSequence()
            session.send("T\r")
            session.waitForAny(
                tokens = listOf("顯示上幾次熱訊", "顯示訊息記錄", "線上使用者列表", "查詢網友", "聊天說話"),
                afterSequence = seqT,
                timeoutMs = 4500L
            )

            val seqD = session.updateSequence()
            session.send("D\r")
            var screen = session.waitForScreenSettled(afterSequence = seqD, quietMs = 140L, maxWaitMs = 1200L)

            if (BbsWaterballHelpers.isNoWaterballRecordScreen(screen)) {
                session.send("q")
                delay(120)
                session.returnToMainMenu()
                return@withPersistentReader emptyList()
            }

            val collectedScreens = mutableListOf<String>()
            var reachedEnd = false
            for (page in 0 until 10) {
                if (isCancelled()) {
                    session.send("q")
                    delay(100)
                    session.returnToMainMenu()
                    throw CancellationException("Layer popped")
                }
                if (BbsWaterballHelpers.isNoWaterballRecordScreen(screen)) {
                    session.send("q")
                    delay(120)
                    session.returnToMainMenu()
                    return@withPersistentReader emptyList()
                }
                collectedScreens.add(screen)

                if (BbsWaterballHelpers.isWaterballListEnd(screen) || !BbsWaterballHelpers.isInWaterballList(screen)) {
                    reachedEnd = true
                    break
                }

                val seqNext = session.updateSequence()
                session.send("\u0006") // Ctrl+F next page
                screen = session.waitForScreenSettled(afterSequence = seqNext, quietMs = 140L, maxWaitMs = 1000L)
            }

            if (reachedEnd || collectedScreens.isNotEmpty()) {
                val seqQ = session.updateSequence()
                session.send("q")
                var exitScreen = session.waitForScreenSettled(afterSequence = seqQ, quietMs = 150L, maxWaitMs = 1000L)

                if (BbsWaterballHelpers.isWaterballPostActionPrompt(exitScreen)) {
                    if (postAction != WaterballPostAction.KEEP) {
                        markCommitted()
                    }
                    val seqAction = session.updateSequence()
                    session.send("${postAction.bbsKey}\r")
                    exitScreen = session.waitForScreenSettled(afterSequence = seqAction, quietMs = 150L, maxWaitMs = 1000L)
                }

                if (BbsWaterballHelpers.isWaterballCleanupPrompt(exitScreen)) {
                    val confirmKey = if (postAction == WaterballPostAction.CLEAR) "y\r" else "n\r"
                    val seqConfirm = session.updateSequence()
                    session.send(confirmKey)
                    session.waitForScreenSettled(afterSequence = seqConfirm, quietMs = 150L, maxWaitMs = 1000L)
                }
            }

            session.returnToMainMenu()
            BbsWaterballHelpers.parseWaterballScreens(collectedScreens)
        }
    }

    /**
     * Throws a single-line PTT waterball to an online user via
     * `Main Menu -> (T)alk -> (U)線上使用者列表 -> s<targetId> -> w`,
     * following PTTLibrary's `throwWaterBall` sequence.
     */
    suspend fun throwWaterball(
        userId: String,
        password: String,
        targetId: String,
        content: String
    ): Result<Unit> = withContext(Dispatchers.IO) {
        val cleanTarget = targetId.trim()
        val cleanContent = BbsWaterballHelpers.sanitizeWaterballContent(content)
        if (cleanTarget.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("請輸入對方 PTT 帳號"))
        }
        if (cleanTarget.equals(userId.trim(), ignoreCase = true)) {
            return@withContext Result.failure(IllegalArgumentException("無法丟水球給自己"))
        }
        if (cleanContent.isEmpty()) {
            return@withContext Result.failure(IllegalArgumentException("水球內容不可為空"))
        }

        withPersistentReader(userId, password) { session, markCommitted ->
            session.returnToMainMenu()

            val seqT = session.updateSequence()
            session.send("T\r")
            session.waitForAny(
                tokens = listOf("顯示上幾次熱訊", "顯示訊息記錄", "找人聊聊", "多人聊天室", "聊天說話"),
                afterSequence = seqT,
                timeoutMs = 4500L
            )

            // Wait explicitly for actual t_users() screen (NOT the Talk submenu label!)
            val seqU = session.updateSequence()
            session.send("U\r")
            var userListScreen = session.waitForScreenSettled(afterSequence = seqU, quietMs = 200L, maxWaitMs = 2200L)
            if (!BbsWaterballHelpers.isOnlineUserListScreen(userListScreen)) {
                val seqRetryU = session.updateSequence()
                session.send("\r")
                userListScreen = session.waitForScreenSettled(afterSequence = seqRetryU, quietMs = 220L, maxWaitMs = 2500L)
            }
            if (!BbsWaterballHelpers.isOnlineUserListScreen(userListScreen)) {
                val summary = BbsWaterballHelpers.summarizeScreenForError(userListScreen)
                session.returnToMainMenu()
                throw IllegalStateException("無法進入線上使用者列表（$summary）")
            }

            // In pttbbs (mbbsd/talk.c), userlist_search_online_user() returns immediately in UF_FRIEND mode.
            if (BbsWaterballHelpers.isFriendOnlyUserList(userListScreen)) {
                val seqToggle = session.updateSequence()
                session.send("f")
                userListScreen = session.waitForScreenSettled(afterSequence = seqToggle, quietMs = 220L, maxWaitMs = 1500L)
            }

            val seqSearch = session.updateSequence()
            session.send("s")
            val searchPromptScreen = session.waitForScreenSettled(afterSequence = seqSearch, quietMs = 150L, maxWaitMs = 1200L)
            if (!BbsWaterballHelpers.isSearchUserIdPrompt(searchPromptScreen)) {
                val summary = BbsWaterballHelpers.summarizeScreenForError(searchPromptScreen)
                session.returnToMainMenu()
                throw IllegalStateException("搜尋使用者畫面未開啟（$summary）")
            }

            val seqId = session.updateSequence()
            session.send("$cleanTarget\r")
            val afterSearch = session.waitForScreenSettled(afterSequence = seqId, quietMs = 240L, maxWaitMs = 1800L)
            if (BbsWaterballHelpers.isTargetUnavailableText(afterSearch)) {
                session.returnToMainMenu()
                throw IllegalStateException("找不到使用者或對方不在線上：$cleanTarget")
            }

            val seqW = session.updateSequence()
            session.send("w")
            var afterW = session.waitForScreenSettled(afterSequence = seqW, quietMs = 240L, maxWaitMs = 1600L)

            if (BbsWaterballHelpers.isPagerClosedPrompt(afterW)) {
                val seqPager = session.updateSequence()
                session.send("y\r")
                afterW = session.waitForScreenSettled(afterSequence = seqPager, quietMs = 220L, maxWaitMs = 1400L)
            }

            if (BbsWaterballHelpers.isTargetUnavailableText(afterW)) {
                val summary = BbsWaterballHelpers.summarizeScreenForError(afterW)
                session.returnToMainMenu()
                throw IllegalStateException("對方目前無法接收水球（$summary）")
            }
            if (!BbsWaterballHelpers.isThrowWaterballPrompt(afterW, cleanTarget)) {
                val summary = BbsWaterballHelpers.summarizeScreenForError(afterW)
                session.returnToMainMenu()
                throw IllegalStateException("未開啟「$cleanTarget」的水球輸入框（$summary）")
            }

            markCommitted()
            val seqSend = session.updateSequence()
            session.send("$cleanContent\r")
            val afterMsg = session.waitForScreenSettled(afterSequence = seqSend, quietMs = 240L, maxWaitMs = 1500L)

            if (BbsWaterballHelpers.isVerifySendPrompt(afterMsg)) {
                val seqVerify = session.updateSequence()
                session.send("y\r")
                session.waitForScreenSettled(afterSequence = seqVerify, quietMs = 240L, maxWaitMs = 1500L)
            }

            session.returnToMainMenu()
            Unit
        }
    }

    private suspend fun loginSessionToMenu(
        session: ActiveWsSession,
        userId: String,
        password: String,
        allowKickDuplicate: Boolean = false
    ) {
        session.connect()
        val banner = session.waitForAny(
            tokens = listOf("請輸入代號", "guest", "系統過載", "人數過多"),
            afterSequence = 0L,
            timeoutMs = 9000L
        )
        if (banner.contains("系統過載") || banner.contains("人數過多")) {
            throw IOException("PTT 目前系統忙碌或人數過多，請稍候再試")
        }
        if (!banner.contains("請輸入代號") && !banner.contains("guest")) {
            throw IOException("無法連線至 PTT WebSocket 伺服器")
        }

        val seqUser = session.updateSequence()
        session.send("${userId.trim().removeSuffix(",")},\r")
        session.waitForAny(
            tokens = listOf("請輸入您的密碼", "密碼"),
            afterSequence = seqUser,
            timeoutMs = 6500L
        )

        var seqStep = session.updateSequence()
        session.send("$password\r")

        var reachedMenu = false
        for (step in 0 until 16) {
            session.waitForAny(
                tokens = listOf(
                    "密碼不對",
                    "無此代號",
                    "請重新輸入",
                    "請勿頻繁登入",
                    "登入太頻繁",
                    "系統過載",
                    "有一篇文章尚未完成",
                    "請選擇暫存檔",
                    "重複登入",
                    "過多",
                    "兩階段",
                    "2FA",
                    "聯絡信箱",
                    "錯誤嘗試",
                    "註冊申請單",
                    "填寫註冊單",
                    "以上資料是否正確",
                    "請按任意鍵繼續",
                    "任意鍵",
                    "主功能表",
                    "人, 我是",
                    "【郵件選單】",
                    "【看板列表】",
                    "【分類看板】",
                    "信 件 標 題",
                    "信  件  標  題",
                    "熱門話題"
                ),
                afterSequence = seqStep,
                timeoutMs = 5000L
            )
            session.waitForScreenSettled(afterSequence = seqStep, quietMs = 140L, maxWaitMs = 800L)
            val latest = session.snapshot()
            val decision = resolveLoginStepDecision(latest, allowKickDuplicate)

            when (decision) {
                is LoginStepDecision.Fail -> throw decision.error
                LoginStepDecision.ReachedMainMenu -> {
                    reachedMenu = true
                    break
                }
                LoginStepDecision.WaitMore -> {
                    seqStep = session.updateSequence()
                    delay(250)
                }
                is LoginStepDecision.Send -> {
                    seqStep = session.updateSequence()
                    session.send(decision.keys)
                }
            }
        }

        if (!reachedMenu) {
            throw IOException("登入逾時，未進入 PTT 主功能表")
        }
    }

    private class ActiveWsSession(private val client: OkHttpClient) {
        private val vt100 = Vt100TerminalBuffer(rows = 24, cols = 160)
        private val closed = AtomicBoolean(false)
        @Volatile
        private var failure: Throwable? = null
        private var webSocket: WebSocket? = null

        fun isClosed(): Boolean = closed.get() || failure != null

        fun connect() {
            val req = Request.Builder()
                .url(PTT_WS_URL)
                .header("Origin", PTT_ORIGIN)
                .header("User-Agent", "Mozilla/5.0 (Android) NuPTT/2.0")
                .build()

            webSocket = client.newWebSocket(req, object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    vt100.feedBytes(bytes.toByteArray())
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    vt100.feedText(text)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    failure = t
                    closed.set(true)
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    closed.set(true)
                }
            })
        }

        fun send(raw: String) {
            failure?.let { throw IOException(it.message ?: "WebSocket failure", it) }
            val ws = webSocket ?: throw IOException("WebSocket not connected")
            val bytes = raw.toByteArray(StandardCharsets.UTF_8)
            if (!ws.send(bytes.toByteString(0, bytes.size))) {
                closed.set(true)
                throw IOException("WebSocket send failed")
            }
        }

        /**
         * Sends long editor body text in small UTF-8 chunks so PTT's PTY input buffer never drops characters.
         */
        suspend fun sendTextChunked(raw: String, chunkChars: Int = 180) {
            if (raw.length <= chunkChars) {
                send(raw)
                return
            }
            var idx = 0
            while (idx < raw.length) {
                val end = minOf(idx + chunkChars, raw.length)
                send(raw.substring(idx, end))
                idx = end
                if (idx < raw.length) {
                    delay(30)
                }
            }
        }

        fun snapshot(): String = vt100.renderScreen()

        fun snapshotBottomLine(): String = vt100.renderScreen().lines().lastOrNull().orEmpty()

        fun updateSequence(): Long = vt100.updateSequence

        suspend fun returnToMainMenu() {
            for (step in 0 until 8) {
                val snap = snapshot()
                if (snap.contains("主功能表") || snap.contains("主選單") || snap.contains("人, 我是")) {
                    return
                }
                val seq = updateSequence()
                val tail = extractNonBlankTail(snap, maxLines = 3)
                when {
                    isEditorScreen(snap) -> {
                        send("\u0018")
                        waitForScreenSettled(afterSequence = seq, quietMs = 120L, maxWaitMs = 650L)
                        val seqA = updateSequence()
                        send("a\r")
                        waitForScreenSettled(afterSequence = seqA, quietMs = 130L, maxWaitMs = 750L)
                        continue
                    }
                    tail.contains("請確定") || tail.contains("確定(") || tail.contains("[y/N]") || tail.contains("(Y/N)") -> {
                        send("n\r")
                    }
                    snap.contains("請按任意鍵") || tail.contains("任意鍵") -> {
                        send(" ")
                    }
                    else -> {
                        send("\u001B[D")
                    }
                }
                waitForScreenSettled(afterSequence = seq, quietMs = 130L, maxWaitMs = 750L)
            }
        }

        /**
         * Navigates to `【郵件選單】 -> (R)ead 我的信箱`.
         * Returns `true` if the inbox list is ready, or `false` if the mailbox is empty.
         */
        suspend fun ensureInMailInbox(): Boolean {
            var snap = snapshot()
            val lastLine = snap.lines().lastOrNull().orEmpty()

            if (snap.contains("請按任意鍵繼續")) {
                val seq = updateSequence()
                send(" ")
                snap = waitForScreenSettled(afterSequence = seq, quietMs = 110L, maxWaitMs = 650L)
            } else if (lastLine.contains("瀏覽 第") || lastLine.contains("目前顯示:")) {
                val seq = updateSequence()
                send("\u001B[D")
                snap = waitForScreenSettled(afterSequence = seq, quietMs = 110L, maxWaitMs = 700L)
            }

            val currentBottom = snap.lines().lastOrNull().orEmpty()
            if ((snap.contains("信 件 標 題") || snap.contains("信  件  標  題")) &&
                isMailInboxFooter(currentBottom)
            ) {
                return true
            }

            returnToMainMenu()
            val seqM = updateSequence()
            send("M\r")
            waitForAny(
                tokens = listOf("郵件選單", "私人信件區", "讀取信件", "站內寄信", "請按任意鍵"),
                afterSequence = seqM,
                timeoutMs = 5000L
            )
            waitForScreenSettled(afterSequence = seqM, quietMs = 150L, maxWaitMs = 950L)

            val seqR = updateSequence()
            send("R\r")
            waitForAny(
                tokens = listOf("信 件 標 題", "信  件  標  題", "編號", "沒有任何信件", "信箱是空的", "請按任意鍵"),
                afterSequence = seqR,
                timeoutMs = 5000L
            )
            snap = waitForScreenSettled(afterSequence = seqR, quietMs = 160L, maxWaitMs = 1100L)

            if (snap.contains("沒有任何信件") || snap.contains("信箱是空的")) {
                if (snap.contains("請按任意鍵")) {
                    val seqAck = updateSequence()
                    send(" ")
                    waitForScreenSettled(afterSequence = seqAck, quietMs = 120L, maxWaitMs = 700L)
                }
                return false
            }

            // Dismiss optional full-mailbox / unread notice if shown before mail list
            if (snap.contains("請按任意鍵")) {
                val seqAck = updateSequence()
                send(" ")
                snap = waitForScreenSettled(afterSequence = seqAck, quietMs = 160L, maxWaitMs = 1100L)
                if (snap.contains("沒有任何信件") || snap.contains("信箱是空的")) {
                    return false
                }
            }

            return true
        }

        suspend fun ensureInBoardArticleList(board: String): String {
            var snap = snapshot()
            val lastLine = snap.lines().lastOrNull().orEmpty()

            // Recover cleanly if a prior operation left the persistent terminal in an editor or compose prompt
            if (isEditorScreen(snap)) {
                val seqAbort = updateSequence()
                send("\u0018")
                waitForScreenSettled(afterSequence = seqAbort, quietMs = 130L, maxWaitMs = 700L)
                val seqDiscard = updateSequence()
                send("a\r")
                snap = waitForScreenSettled(afterSequence = seqDiscard, quietMs = 150L, maxWaitMs = 900L)
            } else if (isPostCategoryOrTitlePrompt(snap) || isPostTemplatePrompt(snap)) {
                val seqCancel = updateSequence()
                send("\r\r")
                snap = waitForScreenSettled(afterSequence = seqCancel, quietMs = 150L, maxWaitMs = 900L)
            } else if (snap.contains("文章代碼(AID):") || snap.contains("請按任意鍵繼續")) {
                val seq = updateSequence()
                send(" ")
                snap = waitForScreenSettled(afterSequence = seq, quietMs = 100L, maxWaitMs = 650L)
            } else if (lastLine.contains("瀏覽 第") || lastLine.contains("目前顯示:")) {
                val seq = updateSequence()
                send("\u001B[D")
                snap = waitForScreenSettled(afterSequence = seq, quietMs = 100L, maxWaitMs = 700L)
            }

            // Inside Mail Inbox / Mail Menu, 's' opens Mail Send instead of Jump-to-Board!
            // Return to Main Menu first before sending 's'.
            if (snap.contains("郵件選單") || snap.contains("私人信件區") ||
                snap.contains("信 件 標 題") || snap.contains("信  件  標  題")
            ) {
                returnToMainMenu()
                snap = snapshot()
            }

            val currentBoard = PttDualChannelMerger.extractCurrentBoardFromHeader(snap)
            val currentBottom = snap.lines().lastOrNull().orEmpty()
            if (currentBoard != null && currentBoard.equals(board.trim(), ignoreCase = true) &&
                !currentBoard.equals("我的最愛", ignoreCase = true) &&
                isBoardArticleListFooter(currentBottom) &&
                !isEditTitleInputPrompt(snap) &&
                !isEditTitleConfirmPrompt(snap)
            ) {
                return currentBoard
            }

            var seqS = updateSequence()
            send("s")
            var sScreen = waitForAny(
                tokens = listOf("請輸入看板名稱", "看板名稱"),
                afterSequence = seqS,
                timeoutMs = 1800L
            )
            if (!sScreen.contains("看板名稱")) {
                returnToMainMenu()
                seqS = updateSequence()
                send("s")
                sScreen = waitForAny(
                    tokens = listOf("請輸入看板名稱", "看板名稱"),
                    afterSequence = seqS,
                    timeoutMs = 2200L
                )
            }
            if (!sScreen.contains("看板名稱")) {
                throw IOException("無法開啟看板跳轉提示（PTT 畫面：${summarizeScreenTail(sScreen)}）")
            }

            var seqBoard = updateSequence()
            send("${board.trim()}\r")
            for (step in 0 until 4) {
                waitForAny(
                    tokens = listOf("請按任意鍵繼續", "按任意鍵", "文章列表", "文章選讀", "看板《", "動畫播放中", "十八歲", "18歲", "瀏覽 第"),
                    afterSequence = seqBoard,
                    timeoutMs = 4500L
                )
                snap = waitForScreenSettled(afterSequence = seqBoard, quietMs = 150L, maxWaitMs = 1000L)
                val bottom = snap.lines().lastOrNull().orEmpty()
                if (isBoardArticleListFooter(bottom)) break

                seqBoard = updateSequence()
                when {
                    snap.contains("十八歲") || snap.contains("未滿18歲") || snap.contains("已滿18歲") -> send("y\r")
                    bottom.contains("瀏覽 第") && !bottom.contains("(100%)") -> send("q")
                    snap.contains("請按任意鍵") || bottom.contains("按任意鍵") || snap.contains("動畫播放中") || bottom.contains("瀏覽 第") -> send(" ")
                    else -> break
                }
            }

            if (!isBoardArticleListFooter(snap.lines().lastOrNull().orEmpty())) {
                throw IOException("未能進入 $board 看板文章列表（PTT 畫面：${summarizeScreenTail(snap)}）")
            }

            return PttDualChannelMerger.extractCurrentBoardFromHeader(snap) ?: board.trim()
        }

        suspend fun enterBoardAndSelectAid(board: String, aid: String) {
            ensureInBoardArticleList(board)
            val seqAid = updateSequence()
            send("$aid\r")
            waitForScreenSettled(afterSequence = seqAid, quietMs = 200L, maxWaitMs = 1300L)
        }

        /**
         * Enters [board], sends `Ctrl+P`, cleanly steps through any 1-page or multi-page board
         * `post_note` (發文注意事項 / 板規視窗), and returns the category/title prompt screen.
         * Only throws a posting-restriction error if PTT actually rejects and returns to the
         * board article list after dismissing the message.
         */
        suspend fun enterPostPromptScreen(board: String): String {
            ensureInBoardArticleList(board)

            var seq = updateSequence()
            send("\u0010") // Ctrl+P

            var lastNoticeScreen = ""
            for (step in 0 until 8) {
                waitForAny(
                    tokens = listOf(
                        "發表文章於【",
                        "種類：",
                        "或不選)",
                        "選擇文章類別",
                        "看板種類",
                        "標題：",
                        "標題:",
                        "請輸入標題",
                        "文章標題",
                        "無法發文",
                        "未達看板",
                        "使用者不可發言",
                        "請按任意鍵",
                        "按任意鍵",
                        "瀏覽 第",
                        "文章列表",
                        "文章選讀"
                    ),
                    afterSequence = seq,
                    timeoutMs = 3500L
                )
                val screen = waitForScreenSettled(afterSequence = seq, quietMs = 140L, maxWaitMs = 850L)
                val bottom = screen.lines().lastOrNull().orEmpty()

                if (isPostCategoryOrTitlePrompt(screen)) {
                    return screen
                }

                // Dismissing a real restriction vmsg returns PTT directly back to the board article list
                if (step > 0 && isBoardArticleListFooter(bottom)) {
                    throw IllegalStateException(extractConfirmedPostRejectionReason(lastNoticeScreen))
                }

                if (screen.contains("請按任意鍵") || bottom.contains("按任意鍵") || bottom.contains("瀏覽 第")) {
                    lastNoticeScreen = screen
                    seq = updateSequence()
                    if (bottom.contains("瀏覽 第") && !bottom.contains("(100%)")) {
                        send("q")
                    } else {
                        send(" ")
                    }
                    continue
                }

                if (isBoardArticleListFooter(bottom)) {
                    throw IllegalStateException("無法開啟發文畫面，請確認您在此看板具有發文權限")
                }

                lastNoticeScreen = screen
                seq = updateSequence()
                send(" ")
            }
            val reason = extractConfirmedPostRejectionReason(lastNoticeScreen)
            val tail = summarizeScreenTail(lastNoticeScreen)
            throw IllegalStateException("$reason（PTT 畫面：$tail）")
        }

        suspend fun waitForAny(
            tokens: List<String>,
            afterSequence: Long,
            timeoutMs: Long
        ): String {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                failure?.let { throw IOException(it.message ?: "WebSocket failure", it) }
                if (closed.get()) throw IOException("WebSocket closed")
                if (vt100.updateSequence > afterSequence) {
                    val current = snapshot()
                    if (tokens.any { current.contains(it) }) {
                        return current
                    }
                }
                delay(45)
            }
            return snapshot()
        }

        suspend fun waitForBottomAny(
            tokens: List<String>,
            afterSequence: Long,
            timeoutMs: Long
        ): String {
            return waitForBottomPredicate(afterSequence, timeoutMs) { bottom ->
                tokens.any { bottom.contains(it) }
            }
        }

        suspend fun waitForBottomPredicate(
            afterSequence: Long,
            timeoutMs: Long,
            predicate: (String) -> Boolean
        ): String {
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                failure?.let { throw IOException(it.message ?: "WebSocket failure", it) }
                if (closed.get()) throw IOException("WebSocket closed")
                if (vt100.updateSequence > afterSequence) {
                    val bottom = snapshotBottomLine()
                    if (predicate(bottom)) {
                        return bottom
                    }
                }
                delay(35)
            }
            return snapshotBottomLine()
        }

        suspend fun waitForScreenSettled(
            afterSequence: Long,
            quietMs: Long = 200L,
            maxWaitMs: Long = 2000L
        ): String {
            val start = System.currentTimeMillis()
            val deadline = start + maxWaitMs
            while (System.currentTimeMillis() < deadline) {
                failure?.let { throw IOException(it.message ?: "WebSocket failure", it) }
                if (closed.get()) throw IOException("WebSocket closed")
                val seq = vt100.updateSequence
                val lastTs = vt100.lastUpdatedMillis
                val now = System.currentTimeMillis()
                if (seq > afterSequence && lastTs > 0L && (now - lastTs) >= quietMs) {
                    return snapshot()
                }
                if (seq == afterSequence && (now - start) >= quietMs * 2) {
                    return snapshot()
                }
                delay(40)
            }
            return snapshot()
        }

        fun gracefulLogoutAndClose() {
            if (closed.compareAndSet(false, true)) {
                runCatching {
                    val ws = webSocket
                    if (ws != null && failure == null) {
                        val byeBytes = "\u0003\u001B[D\u001B[D\u001B[DG\ry\r".toByteArray(StandardCharsets.UTF_8)
                        ws.send(byeBytes.toByteString(0, byeBytes.size))
                    }
                    ws?.close(1000, "done")
                }
            }
        }

        fun close() {
            if (closed.compareAndSet(false, true)) {
                runCatching { webSocket?.close(1000, "done") }
            }
        }
    }
}
