package com.nuptt.app.data.bbs

import com.nuptt.app.data.PttDualChannelMerger
import com.nuptt.app.data.bbs.BbsArticleService.countVeditHeaderLines
import com.nuptt.app.data.bbs.BbsArticleService.extractEditableBodyFromArticleLines
import com.nuptt.app.data.bbs.BbsArticleService.extractNonBlankTail
import com.nuptt.app.data.bbs.BbsArticleService.extractPromptLinesAboveFooter
import com.nuptt.app.data.bbs.BbsArticleService.isArticleFooterOrPushLine
import com.nuptt.app.data.bbs.BbsArticleService.isDeleteArticleConfirmPrompt
import com.nuptt.app.data.bbs.BbsArticleService.isEditTitleConfirmPrompt
import com.nuptt.app.data.bbs.BbsArticleService.isEditTitleInputPrompt
import com.nuptt.app.data.bbs.BbsArticleService.isEditorScreen
import com.nuptt.app.data.bbs.BbsArticleService.planNextVeditBodyDeleteCount
import com.nuptt.app.data.bbs.BbsArticleService.summarizeScreenTail
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.TreeMap

/**
 * Live WebSocket flows that modify an EXISTING article: delete (`d`), edit title (`T`),
 * fetch editable body, and surgical `vedit` body edit (`E`). Screen parsers are shared
 * from [BbsArticleService] (single source of truth).
 */
object BbsArticleEditService {

    suspend fun deleteArticle(
        session: BbsWsSession,
        markCommitted: () -> Unit,
        board: String,
        cleanAid: String
    ) {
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
            val errLine = settledPrompt.lines().map { it.trim() }
                .filter { it.isNotEmpty() && !BbsBoardService.isBoardArticleListFooter(it) }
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

            if (BbsBoardService.isBoardArticleListFooter(afterBottom) && !afterBottom.contains("任意鍵")) {
                return
            }

            if (afterTail.contains("任意鍵") || afterScreen.contains("請按任意鍵") || sawDeletedBanner) {
                seqConfirm = session.updateSequence()
                session.send(" ")
            } else {
                break
            }
        }
        if (!sawDeletedBanner && !BbsBoardService.isBoardArticleListFooter(session.snapshotBottomLine())) {
            throw IllegalStateException("無法確認刪文結果（PTT 畫面：${summarizeScreenTail(lastAfterScreen)}）")
        }
    }

    suspend fun editArticleTitle(
        session: BbsWsSession,
        markCommitted: () -> Unit,
        board: String,
        cleanAid: String,
        cleanTitle: String
    ): String {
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
            val errLine = promptScreen.lines().map { it.trim() }
                .filter { it.isNotEmpty() && !BbsBoardService.isBoardArticleListFooter(it) }
                .lastOrNull()
                ?.replace("請按任意鍵繼續", "")
                ?.replace("◆", "")
                ?.trim()
            throw IllegalStateException(errLine?.ifEmpty { null } ?: "無法修改此文章標題（可能無權限或看板限制）")
        }
        if (!isEditTitleInputPrompt(promptScreen)) {
            throw IllegalStateException("無法進入修改標題模式（PTT 畫面：${summarizeScreenTail(promptScreen)}）")
        }

        val seqSend = session.updateSequence()
        session.send("\u0005\u0015$cleanTitle\r")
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
                    return cleanTitle
                }
                if (afterAbove.contains("任意鍵") || after.contains("請按任意鍵")) {
                    seqYes = session.updateSequence()
                    session.send(" ")
                } else {
                    break
                }
            }
        } else if (confirmAbove.contains("任意鍵")) {
            val errLine = confirmScreen.lines().map { it.trim() }
                .filter { it.isNotEmpty() && !BbsBoardService.isBoardArticleListFooter(it) }
                .lastOrNull()
                ?.replace("請按任意鍵繼續", "")
                ?.replace("◆", "")
                ?.trim()
            session.send(" ")
            delay(120)
            throw IllegalStateException(errLine?.ifEmpty { null } ?: "修改標題失敗")
        }
        return cleanTitle
    }

    suspend fun fetchEditableArticleBody(
        session: BbsWsSession,
        board: String,
        cleanAid: String,
        isCancelled: () -> Boolean
    ): String {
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
            val reachedEndOrFooter = firstStatus.percent >= 100 ||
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
                        break
                    }
                }
            }
        } finally {
            val seqExit = session.updateSequence()
            session.send("\u001B[D")
            session.waitForBottomPredicate(afterSequence = seqExit, timeoutMs = 800L) {
                BbsBoardService.isBoardArticleListFooter(it)
            }
        }

        return extractEditableBodyFromArticleLines(lineMap.values.toList())
    }

    suspend fun editArticleBody(
        session: BbsWsSession,
        markCommitted: () -> Unit,
        board: String,
        cleanAid: String,
        cleanBody: String
    ) {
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
                    val errMsg = screen.lines().map { it.trim() }
                        .filter { it.isNotEmpty() && !BbsBoardService.isBoardArticleListFooter(it) }
                        .lastOrNull()
                        ?.replace("請按任意鍵繼續", "")
                        ?.replace("◆", "")
                        ?.trim()
                    val seqAck = session.updateSequence()
                    session.send(" ")
                    screen = session.waitForScreenSettled(afterSequence = seqAck, quietMs = 140L, maxWaitMs = 900L)
                    if (BbsBoardService.isBoardArticleListFooter(screen.lines().lastOrNull().orEmpty())) {
                        throw IllegalStateException(errMsg?.ifEmpty { null } ?: "無法編輯此文章")
                    }
                }
                BbsBoardService.isBoardArticleListFooter(bottom) -> {
                    throw IllegalStateException("無法編輯此文章（可能非本人文章或看板禁止編修）")
                }
                else -> break
            }
        }

        if (!isEditorScreen(screen)) {
            val tail = summarizeScreenTail(screen)
            throw IllegalStateException("無法進入文章編輯器（PTT 畫面：$tail）")
        }

        val headerLines = countVeditHeaderLines(screen)
        if (headerLines > 0) {
            val seqDown = session.updateSequence()
            session.send("\u001B[B".repeat(headerLines))
            screen = session.waitForScreenSettled(afterSequence = seqDown, quietMs = 130L, maxWaitMs = 800L)
        }

        for (batch in 0 until 40) {
            val delCount = planNextVeditBodyDeleteCount(screen, cursorRow = headerLines)
            if (delCount <= 0) break
            val seqDel = session.updateSequence()
            session.send("\u0019".repeat(delCount))
            screen = session.waitForScreenSettled(afterSequence = seqDel, quietMs = 140L, maxWaitMs = 900L)
        }

        val normalizedBody = cleanBody.replace("\r\n", "\n").replace("\n", "\r")
        session.sendTextChunked("$normalizedBody\r")
        delay(280)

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
            if (BbsBoardService.isBoardArticleListFooter(bottom)) {
                return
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
                promptTail.contains("確定") || promptTail.contains("[y/n]", ignoreCase = true) ||
                    promptTail.contains("(Y/N)", ignoreCase = true) -> session.send("y\r")
                promptTail.contains("任意鍵") || latest.contains("請按任意鍵") -> session.send(" ")
                else -> break
            }
        }

        if (!BbsBoardService.isBoardArticleListFooter(session.snapshotBottomLine())) {
            throw IllegalStateException("無法確認編輯存檔結果（PTT 畫面：${summarizeScreenTail(lastConfirmScreen)}）")
        }
    }
}
