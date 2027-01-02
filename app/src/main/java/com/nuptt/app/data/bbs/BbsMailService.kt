package com.nuptt.app.data.bbs

import com.nuptt.app.model.PttMailInboxPage
import com.nuptt.app.model.PttMailSummary

/**
 * Pure mail-domain parsing, validation, and pagination service extracted from
 * `PttBbsSessionClient` (Phase 1 modularization). Keeps all PTT `mbbsd/mail.c`
 * screen rules testable without opening a live WebSocket.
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

    /**
     * Builds a newest-first [PttMailInboxPage] from collected mail rows.
     */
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

    /**
     * Extracts the cursor-highlighted mail index from the current mailbox screen
     * so `deleteMail` can guard against deleting the wrong row when the list shifts.
     */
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
}
