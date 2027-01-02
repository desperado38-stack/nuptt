package com.nuptt.app.data.bbs

import com.nuptt.app.data.PttDualChannelMerger
import com.nuptt.app.model.PttMailDetail
import com.nuptt.app.model.PttMailInboxPage
import com.nuptt.app.model.PttMailSummary
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.TreeMap

/**
 * Mail-domain parsing, validation, pagination, and full WebSocket flows
 * (`fetchMailInbox`, `fetchMailDetail`, `sendMail`, `deleteMail`) matching `mbbsd/mail.c`.
 */
object BbsMailService {

    private val MAIL_CAPACITY_REGEX = Regex("""容量\s*[:：]\s*(\d+)\s*/\s*(\d+)""")
    private val BBS_MAIL_ROW_REGEX = Regex(
        """^[●>\s]*(\d+)\s+([+rRmMdD~!=*])?\s*(\s?[1-9]/\d{2}|1[0-2]/\d{2})\s+(\S+)\s+(?:(□|R:|轉|◇|●)\s*)?(.*)$"""
    )
    private val HIGHLIGHTED_MAIL_INDEX_REGEX = Regex("""^[●>\s]*(\d+)\s+""")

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

    fun buildMailInboxPage(
        collected: List<PttMailSummary>,
        usedCount: Int?,
        maxCount: Int?
    ): PttMailInboxPage {
        val sorted = collected
            .distinctBy { it.index }
            .sortedByDescending { it.index }
        val oldest = sorted.minOfOrNull { it.index }
        return PttMailInboxPage(
            mails = sorted,
            usedCount = usedCount,
            maxCount = maxCount,
            oldestIndex = oldest,
            hasMoreOlder = oldest != null && oldest > 1
        )
    }

    fun extractHighlightedMailIndex(screenText: String): Int? {
        val highlightedLine = screenText.lines().firstOrNull { line ->
            val trimmed = line.trimStart()
            trimmed.startsWith("●") || trimmed.startsWith(">")
        }.orEmpty()
        return HIGHLIGHTED_MAIL_INDEX_REGEX.find(highlightedLine)?.groupValues?.get(1)?.toIntOrNull()
    }

    fun isMailPermissionDenied(screenText: String): Boolean {
        return screenText.contains("權限不足") ||
            screenText.contains("無法寄信") ||
            screenText.contains("尚未通過認證")
    }

    fun isMailProtectedFromDelete(promptText: String): Boolean {
        return promptText.contains("標記") ||
            promptText.contains("保留") ||
            promptText.contains("無法刪除")
    }

    suspend fun fetchMailInbox(
        session: BbsWsSession,
        beforeMailIndex: Int?,
        isCancelled: () -> Boolean
    ): PttMailInboxPage {
        if (isCancelled()) throw CancellationException("Layer popped")
        val hasMails = session.ensureInMailInbox()
        if (!hasMails) {
            return PttMailInboxPage(
                mails = emptyList(),
                hasMoreOlder = false
            )
        }

        val usedCount: Int?
        val maxCount: Int?

        val collected = if (beforeMailIndex == null) {
            val seqEnd = session.updateSequence()
            session.send("\u001B[4~")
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
                session.send("\u001B[5~")
                val prevScreen = session.waitForScreenSettled(afterSequence = seqPgUp, quietMs = 110L, maxWaitMs = 800L)
                val (prevRows, _, _) = parseMailInboxScreen(prevScreen)
                rows = (prevRows.filter { it.index < beforeMailIndex } + rows)
                    .distinctBy { it.index }
            }
            rows
        }

        return buildMailInboxPage(
            collected = collected,
            usedCount = usedCount,
            maxCount = maxCount
        )
    }

    suspend fun fetchMailDetail(
        session: BbsWsSession,
        mailSummary: PttMailSummary,
        isCancelled: () -> Boolean
    ): PttMailDetail {
        if (isCancelled()) throw CancellationException("Layer popped")
        val hasMails = session.ensureInMailInbox()
        if (!hasMails) {
            throw IllegalStateException("信箱目前沒有任何信件")
        }

        val seqJump = session.updateSequence()
        session.send("${mailSummary.index}\r")
        session.waitForScreenSettled(afterSequence = seqJump, quietMs = 120L, maxWaitMs = 850L)

        val seqEnter = session.updateSequence()
        session.send("\u001B[C")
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
                    session.send("\u001B[6~")
                    session.waitForScreenSettled(afterSequence = seqNext, quietMs = 95L, maxWaitMs = 700L)
                    val st = captureViewport()
                    if (st == null || st.percent >= 100) break
                }
            }
        } finally {
            val seqExit = session.updateSequence()
            session.send("\u001B[D")
            session.waitForBottomPredicate(afterSequence = seqExit, timeoutMs = 800L) {
                isMailInboxFooter(it)
            }
        }

        return PttDualChannelMerger.parseBbsMailLines(
            mailIndex = mailSummary.index,
            fallbackSender = mailSummary.senderId,
            fallbackTitle = mailSummary.title,
            orderedLines = lineMap.values.toList()
        )
    }

    suspend fun sendMail(
        session: BbsWsSession,
        markCommitted: () -> Unit,
        cleanRecipient: String,
        cleanTitle: String,
        cleanBody: String,
        saveCopy: Boolean,
        signFile: Int
    ) {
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
        if (isMailPermissionDenied(screen)) {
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
        session.send("\u0018")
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

            if (promptTail.contains("失敗") || promptTail.contains("拒收") ||
                promptTail.contains("爆滿") || promptTail.contains("信箱已滿")
            ) {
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
                return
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
                        return
                    }
                }
                latest.contains("順利寄出") -> return
                promptTail.contains("確定") || promptTail.contains("[y/n]", ignoreCase = true) -> {
                    session.send("y\r")
                }
                else -> {
                    session.send(" ")
                }
            }
        }
    }

    suspend fun deleteMail(
        session: BbsWsSession,
        markCommitted: () -> Unit,
        mailSummary: PttMailSummary
    ) {
        val hasMails = session.ensureInMailInbox()
        if (!hasMails) {
            throw IllegalStateException("信箱目前沒有任何信件")
        }

        val seqJump = session.updateSequence()
        session.send("${mailSummary.index}\r")
        val screen = session.waitForScreenSettled(afterSequence = seqJump, quietMs = 150L, maxWaitMs = 900L)

        val highlightedNum = extractHighlightedMailIndex(screen)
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
        if (isMailProtectedFromDelete(prompt)) {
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
    }
}
