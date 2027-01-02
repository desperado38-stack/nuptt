package com.nuptt.app.data.bbs

import com.nuptt.app.model.BoardPostCategory

/**
 * Pure article/posting/editing/deletion screen parser & guard service
 * extracted from `PttBbsSessionClient` (Phase 1 modularization).
 */
object BbsArticleService {

    private val POST_CATEGORY_ITEM_REGEX = Regex("""(?:^|[\s：:])([1-9])\.\s{0,3}([^\s()（）]{1,12})""")

    private val POST_ERROR_TOKENS = listOf(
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

    fun isBoxBorderLine(line: String): Boolean {
        val t = line.trim()
        if (t.isEmpty()) return false
        return t.startsWith("│") || t.startsWith("║") ||
            t.startsWith("┌") || t.startsWith("└") ||
            t.startsWith("├") || t.startsWith("┤") ||
            t.endsWith("│") || t.endsWith("║")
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

    fun extractPromptLinesAboveFooter(screenText: String, maxLines: Int = 4): String {
        return screenText.lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !BbsBoardHelpers.isBoardArticleListFooter(it) }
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
        val nonBlank = screenText.lines().map { it.trim() }
            .filter { it.isNotEmpty() && !BbsBoardHelpers.isBoardArticleListFooter(it) }
        val candidates = (nonBlank.take(3) + nonBlank.takeLast(4)).joinToString("\n")
        return above.contains("標題：") ||
            above.contains("標題:") ||
            above.contains("新標題") ||
            candidates.contains("新標題")
    }

    fun parsePostCategories(screenText: String): List<BoardPostCategory> {
        val byIndex = linkedMapOf<Int, String>()
        for (rawLine in screenText.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue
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

    fun extractPostRestrictionError(
        screenText: String,
        isCategoryOrTitlePrompt: Boolean,
        isEditor: Boolean
    ): String? {
        if (isCategoryOrTitlePrompt || isEditor) return null
        val lines = screenText.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val nonBoxedLines = lines.filterNot(::isBoxBorderLine)
        val matchedLine = nonBoxedLines.lastOrNull { line ->
            POST_ERROR_TOKENS.any { token -> line.contains(token) }
        } ?: return null

        return matchedLine
            .replace("請按任意鍵繼續", "")
            .replace("◆", "")
            .trim()
            .ifEmpty { "您的帳號目前無法在此看板發表文章" }
    }

    fun extractConfirmedPostRejectionReason(
        screenText: String,
        isCategoryOrTitlePrompt: Boolean,
        isEditor: Boolean
    ): String {
        extractPostRestrictionError(screenText, isCategoryOrTitlePrompt, isEditor)?.let { return it }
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
}
