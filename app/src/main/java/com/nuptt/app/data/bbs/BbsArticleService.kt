package com.nuptt.app.data.bbs

import com.nuptt.app.data.PttDualChannelMerger
import com.nuptt.app.data.PttUrlAndImageHelper
import com.nuptt.app.model.ArticleSummary
import com.nuptt.app.model.BoardPostCategory
import kotlinx.coroutines.delay

/**
 * Article authoring, `vedit` surgical body editing (`E`), title editing (`T`),
 * and article deletion (`d`) parsers, guards, and full WebSocket flows.
 */
object BbsArticleService {

    private val POST_CATEGORY_ITEM_REGEX = Regex("""(?:^|[\s：:])([1-9])\.\s{0,3}([^\s()（）]{1,12})""")
    private val VEDIT_PUSH_LINE_REGEX = Regex("""^(推|噓|→)\s+\S+\s*:""")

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

    private fun isBottomNoticeOrPager(screenText: String): Boolean {
        val bottom = screenText.lines().lastOrNull().orEmpty()
        return bottom.contains("請按任意鍵") ||
            bottom.contains("按任意鍵") ||
            bottom.contains("瀏覽 第") ||
            BbsBoardService.isBoardArticleListFooter(bottom)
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
            .filter { it.isNotEmpty() && !BbsBoardService.isBoardArticleListFooter(it) }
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
            .filter { it.isNotEmpty() && !BbsBoardService.isBoardArticleListFooter(it) }
        val candidates = (nonBlank.take(3) + nonBlank.takeLast(4)).joinToString("\n")
        return above.contains("標題：") ||
            above.contains("標題:") ||
            above.contains("新標題") ||
            candidates.contains("新標題")
    }

    fun isEditTitleConfirmPrompt(screenText: String): Boolean {
        val above = extractPromptLinesAboveFooter(screenText, maxLines = 4)
        return above.contains("確定(Y/N)", ignoreCase = true) ||
            above.contains("確定修改") ||
            above.contains("確定[", ignoreCase = true) ||
            (above.contains("稿費") && above.contains("確定")) ||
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
        if (BbsBoardService.isBoardArticleListFooter(bottom)) return false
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

    fun isVeditEofLine(line: String): Boolean = line.trim() == "~"

    /**
     * Plans how many body lines can be safely deleted with `Ctrl+Y` from [cursorRow] on the
     * current 24-row `vedit` screen without EVER touching `--`, `※ 發信站:`, `※ 文章網址:`,
     * `※ 編輯:`, existing push comments, OR `vedit`'s `~` EOF marker lines.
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
     * Detects genuine PTT posting restrictions/errors, ignoring `post_note` rule boxes (`│ ... │`).
     */
    fun extractPostRestrictionError(
        screenText: String,
        isCategoryOrTitlePrompt: Boolean = isPostCategoryOrTitlePrompt(screenText),
        isEditor: Boolean = isEditorScreen(screenText)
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
        isCategoryOrTitlePrompt: Boolean = isPostCategoryOrTitlePrompt(screenText),
        isEditor: Boolean = isEditorScreen(screenText)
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

    suspend fun submitNewPost(
        session: BbsWsSession,
        markCommitted: () -> Unit,
        authorUserId: String,
        board: String,
        categoryIndex: Int?,
        customCategory: String?,
        cleanTitle: String,
        cleanBody: String,
        signFile: Int,
        anonymous: Boolean
    ): ArticleSummary? {
        val initialScreen = session.enterPostPromptScreen(board)
        val cleanCustomCat = customCategory?.trim()?.trim('[', ']').orEmpty()

        val usedPresetCategory = selectPostCategoryIfPrompted(
            session = session,
            initialScreen = initialScreen,
            categoryIndex = categoryIndex,
            cleanCustomCat = cleanCustomCat
        )

        val titleToSend = if (!usedPresetCategory && cleanCustomCat.isNotEmpty() &&
            !cleanTitle.startsWith("[")
        ) {
            "[$cleanCustomCat] $cleanTitle"
        } else {
            cleanTitle
        }

        val editorScreen = enterPostTitleAndAdvanceToEditor(session, titleToSend)

        val editorBodyLines = editorScreen.lines().dropLast(1)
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

        return saveAndConfirmNewPost(
            session = session,
            markCommitted = markCommitted,
            saveScreen = saveScreen,
            board = board,
            authorUserId = authorUserId,
            anonymous = anonymous,
            signFile = signFile
        )
    }

    private suspend fun selectPostCategoryIfPrompted(
        session: BbsWsSession,
        initialScreen: String,
        categoryIndex: Int?,
        cleanCustomCat: String
    ): Boolean {
        if (!hasCategorySelectionPrompt(initialScreen)) return false

        val liveCategories = parsePostCategoriesFromScreen(initialScreen)
        val resolvedIdx = when {
            categoryIndex != null && categoryIndex in 1..9 -> categoryIndex
            cleanCustomCat.isNotEmpty() -> liveCategories.firstOrNull {
                it.label.equals(cleanCustomCat, ignoreCase = true)
            }?.index
            else -> null
        }

        val seqCat = session.updateSequence()
        val usedPresetCategory = resolvedIdx != null
        session.send(if (resolvedIdx != null) "$resolvedIdx\r" else "\r")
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
        var screen = session.waitForScreenSettled(afterSequence = seqCat, quietMs = 130L, maxWaitMs = 800L)

        if (screen.contains("保留給板主使用")) {
            session.send("\r\r")
            delay(200)
            throw IllegalStateException("此分類（例如 [公告]）保留給板主使用，請改選其他分類")
        }

        if (!hasTitleInputPrompt(screen) &&
            (screen.contains("請按任意鍵") || screen.lines().lastOrNull().orEmpty().contains("按任意鍵"))
        ) {
            val seqAck = session.updateSequence()
            session.send(" ")
            screen = session.waitForScreenSettled(afterSequence = seqAck, quietMs = 140L, maxWaitMs = 900L)
        }

        if (BbsBoardService.isBoardArticleListFooter(screen.lines().lastOrNull().orEmpty())) {
            throw IllegalStateException("看板拒絕了此分類選擇，請改選其他分類")
        }
        return usedPresetCategory
    }

    private suspend fun enterPostTitleAndAdvanceToEditor(
        session: BbsWsSession,
        titleToSend: String
    ): String {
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
        var screen = session.waitForScreenSettled(afterSequence = seqTitle, quietMs = 150L, maxWaitMs = 950L)

        var lastPreEditorNotice = ""
        for (step in 0 until 6) {
            if (isEditorScreen(screen)) break
            val bottom = screen.lines().lastOrNull().orEmpty()
            if (screen.contains("保留給板主使用")) {
                session.send("\r")
                delay(180)
                throw IllegalStateException("標題中的 [公告] 標籤保留給板主使用")
            }
            if (BbsBoardService.isBoardArticleListFooter(bottom)) {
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

        if (!isEditorScreen(screen)) {
            val tail = summarizeScreenTail(screen)
            runCatching {
                session.send("\u0003")
                delay(120)
                session.send("\u001B[D")
            }
            throw IllegalStateException("無法進入文章編輯器（PTT 畫面：$tail）")
        }
        return screen
    }

    private suspend fun saveAndConfirmNewPost(
        session: BbsWsSession,
        markCommitted: () -> Unit,
        saveScreen: String,
        board: String,
        authorUserId: String,
        anonymous: Boolean,
        signFile: Int
    ): ArticleSummary? {
        markCommitted()
        var seqConfirm = session.updateSequence()
        session.send("s\r")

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

            if (BbsBoardService.isBoardArticleListFooter(bottom)) {
                return captureNewlyPublishedSummary(
                    session = session,
                    board = board,
                    authorUserId = authorUserId,
                    anonymous = anonymous
                )
            }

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

        return if (BbsBoardService.isBoardArticleListFooter(session.snapshotBottomLine()) || sawPostSuccessBanner) {
            captureNewlyPublishedSummary(
                session = session,
                board = board,
                authorUserId = authorUserId,
                anonymous = anonymous
            )
        } else {
            throw IllegalStateException("無法確認發文結果（PTT 畫面：${summarizeScreenTail(lastConfirmScreen)}）")
        }
    }

    private suspend fun captureNewlyPublishedSummary(
        session: BbsWsSession,
        board: String,
        authorUserId: String,
        anonymous: Boolean
    ): ArticleSummary? = runCatching {
        if (!BbsBoardService.isBoardArticleListFooter(session.snapshotBottomLine())) {
            val seqAck = session.updateSequence()
            session.send(" ")
            session.waitForBottomPredicate(afterSequence = seqAck, timeoutMs = 800L) {
                BbsBoardService.isBoardArticleListFooter(it)
            }
        }
        val seqEnd = session.updateSequence()
        session.send("\u001B[4~")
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
            BbsBoardService.isBoardArticleListFooter(it)
        }

        val (aid, url) = aidAndUrl ?: return null
        ArticleSummary(
            id = PttUrlAndImageHelper.extractArticleId(url),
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
            timestampSeconds = PttUrlAndImageHelper.extractTimestampSeconds(url),
            pushText = targetRow.pushText,
            pushScore = targetRow.pushScore,
            url = url
        )
    }.getOrNull()
}
