package com.nuptt.app.data.bbs

import com.nuptt.app.data.PttDualChannelMerger
import com.nuptt.app.model.PushSubmitResult
import com.nuptt.app.model.PushType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.util.TreeMap

/**
 * Live article `pmore` viewport supplement reader (`fetchLiveArticleSupplement`),
 * push-comment guards/prompts & multi-segment submission (`submitPush`),
 * and board reply submission (`submitReply`).
 */
object BbsPushAndReplyService {

    private val PUSH_COOLDOWN_SECONDS_REGEX = Regex(
        """(?:請再等|請等待|請等|再等|等待|需等|尚須等待|間隔|還有|剩餘|約)\s*(\d+)\s*秒"""
    )
    private val GENERIC_SECONDS_REGEX = Regex("""(\d+)\s*秒""")

    fun isPushChoicePrompt(bottomLine: String): Boolean {
        return bottomLine.contains("您覺得這篇文章") || bottomLine.contains("值得推薦")
    }

    /**
     * Maps user's desired [PushType] to the single-character `vkey()` keystroke in `mbbsd/bbs.c`.
     */
    fun resolvePushChoiceKey(bottomPrompt: String, pushType: PushType): String? {
        val allowsBoo = bottomPrompt.contains("給它噓聲") || bottomPrompt.contains("2.噓")
        return when (pushType) {
            PushType.PUSH -> "1"
            PushType.BOO -> if (allowsBoo) "2" else null
            PushType.ARROW -> if (!allowsBoo && bottomPrompt.contains("2.只")) "2" else "3"
        }
    }

    /**
     * Matches PTT's confirmation prompt in `mbbsd/bbs.c` (`確定[y/N]:`).
     */
    fun isPushConfirmPrompt(bottomLine: String): Boolean {
        return bottomLine.contains("確定") ||
            bottomLine.contains("[y/n]", ignoreCase = true)
    }

    fun isPushCooldownMessage(message: String): Boolean {
        return message.contains("連續推文") ||
            message.contains("推文間隔") ||
            message.contains("間隔時間") ||
            message.contains("間隔太短") ||
            message.contains("間隔過短") ||
            message.contains("禁止快速") ||
            message.contains("太頻繁") ||
            message.contains("推文太快") ||
            message.contains("時間太近") ||
            message.contains("時間太短") ||
            message.contains("稍後再推") ||
            message.contains("稍後再試") ||
            message.contains("請再等") ||
            message.contains("請等")
    }

    fun parsePushCooldownSeconds(message: String): Long? {
        PUSH_COOLDOWN_SECONDS_REGEX.find(message)?.groupValues?.get(1)?.toLongOrNull()?.let { return it }
        if (isPushCooldownMessage(message)) {
            return GENERIC_SECONDS_REGEX.find(message)?.groupValues?.get(1)?.toLongOrNull()
        }
        return null
    }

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
        if (BbsBoardService.isBoardArticleListFooter(bottomLine) ||
            isPushChoicePrompt(bottomLine) ||
            isPushRejectionOrNotice(bottomLine)
        ) {
            return false
        }
        return bottomLine.contains("推 ") ||
            bottomLine.contains("噓 ") ||
            bottomLine.contains("→ ") ||
            bottomLine.contains(": ") ||
            bottomLine.contains("請輸入留言")
    }

    suspend fun fetchLiveArticleSupplement(
        session: BbsWsSession,
        board: String,
        aid: String,
        url: String,
        isCancelled: () -> Boolean,
        fullBbsOnly: Boolean,
        tailOnly: Boolean,
        knownTailAnchors: List<String>,
        hasWebBodyProvider: () -> Boolean
    ): PttDualChannelMerger.BbsArticleResult? {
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
            return null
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
            if (!BbsBoardService.isBoardArticleListFooter(firstReaderScreen.lines().lastOrNull().orEmpty())) {
                session.send("\u001B[D")
                delay(100)
            }
            return null
        }

        var isComplete = firstStatus.percent >= 100

        try {
            if (!isComplete) {
                val maxSequentialPages = when {
                    tailOnly && fullBbsOnly -> 80
                    fullBbsOnly -> 40
                    else -> 6
                }
                if (firstStatus.totalPages <= maxSequentialPages) {
                    var missedFrames = 0
                    for (step in 0 until maxSequentialPages) {
                        if (isCancelled()) break
                        val seqNext = session.updateSequence()
                        session.send("\u001B[6~")
                        session.waitForScreenSettled(afterSequence = seqNext, quietMs = 95L, maxWaitMs = 750L)
                        val st = captureCurrentViewport()
                        if (st == null) {
                            missedFrames++
                            if (missedFrames >= 2) break
                            continue
                        }
                        missedFrames = 0
                        if (st.percent >= 100 && !st.isFallbackPct) {
                            isComplete = true
                            break
                        }
                    }
                } else {
                    if (!tailOnly && (!hasWebBodyProvider() || fullBbsOnly)) {
                        val headPages = if (fullBbsOnly) 12 else 3
                        var missedFrames = 0
                        for (step in 0 until headPages) {
                            if (isCancelled()) break
                            val seqNext = session.updateSequence()
                            session.send("\u001B[6~")
                            session.waitForScreenSettled(afterSequence = seqNext, quietMs = 95L, maxWaitMs = 720L)
                            val st = captureCurrentViewport()
                            if (st == null) {
                                missedFrames++
                                if (missedFrames >= 2) break
                                continue
                            }
                            missedFrames = 0
                            if (st.percent >= 100 && !st.isFallbackPct) {
                                isComplete = true
                                break
                            }
                        }
                    }
                    if (!isComplete) {
                        val seqEnd = session.updateSequence()
                        session.send("\u001B[4~")
                        session.waitForScreenSettled(afterSequence = seqEnd, quietMs = 140L, maxWaitMs = 1600L)
                        val endStatus = captureCurrentViewport()
                        if (endStatus == null || endStatus.percent < 100) {
                            val seqEndRetry = session.updateSequence()
                            session.send("G")
                            session.waitForScreenSettled(afterSequence = seqEndRetry, quietMs = 150L, maxWaitMs = 1500L)
                            captureCurrentViewport()
                        }

                        var hitKnownAnchor = tailOnly &&
                            knownTailAnchors.isNotEmpty() &&
                            PttDualChannelMerger.screenContainsAnchorSequence(session.snapshot(), knownTailAnchors)

                        val tailPages = when {
                            tailOnly && fullBbsOnly -> 28
                            tailOnly -> 18
                            fullBbsOnly -> 12
                            else -> 4
                        }
                        var missedTailFrames = 0
                        if (!hitKnownAnchor) {
                            for (upStep in 0 until tailPages) {
                                if (isCancelled()) break
                                val seqUp = session.updateSequence()
                                session.send("\u001B[5~")
                                session.waitForScreenSettled(afterSequence = seqUp, quietMs = 95L, maxWaitMs = 720L)
                                val snap = session.snapshot()
                                val st = PttDualChannelMerger.captureReaderViewport(snap, lineMap)
                                if (st == null) {
                                    missedTailFrames++
                                    if (missedTailFrames >= 2) break
                                    continue
                                }
                                missedTailFrames = 0
                                if (!st.isFallbackPct && st.startLine <= 1) {
                                    isComplete = true
                                    break
                                }
                                if (tailOnly && knownTailAnchors.isNotEmpty() &&
                                    PttDualChannelMerger.screenContainsAnchorSequence(snap, knownTailAnchors)
                                ) {
                                    hitKnownAnchor = true
                                    break
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            val seqExit = session.updateSequence()
            session.send("\u001B[D")
            session.waitForBottomPredicate(afterSequence = seqExit, timeoutMs = 700L) {
                BbsBoardService.isBoardArticleListFooter(it)
            }
        }

        val parsedDetail = PttDualChannelMerger.parseBbsArticleLines(
            url = url,
            boardFallback = resolvedBoard,
            aidFallback = aid,
            orderedLines = lineMap.values.toList()
        )
        return PttDualChannelMerger.BbsArticleResult(
            detail = parsedDetail,
            isCompleteAllPushes = isComplete
        )
    }

    suspend fun submitPush(
        session: BbsWsSession,
        markCommitted: () -> Unit,
        board: String,
        aid: String,
        pushType: PushType,
        segments: List<String>
    ): PushSubmitResult {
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
                if (attempt > 0 || (idx > 0 && !BbsBoardService.isBoardArticleListFooter(session.snapshotBottomLine()))) {
                    if (!BbsBoardService.isBoardArticleListFooter(session.snapshotBottomLine())) {
                        val seqRecover = session.updateSequence()
                        session.send(" ")
                        session.waitForScreenSettled(afterSequence = seqRecover, quietMs = 110L, maxWaitMs = 500L)
                    }
                    if (!BbsBoardService.isBoardArticleListFooter(session.snapshotBottomLine())) {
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

                if (isPushRejectionOrNotice(bottomPrompt)) {
                    session.waitForScreenSettled(afterSequence = seqX, quietMs = 120L, maxWaitMs = 500L)
                    bottomPrompt = session.snapshotBottomLine()
                    val reason = bottomPrompt
                        .replace("請按任意鍵繼續", "")
                        .replace("按任意鍵繼續", "")
                        .replace("◆", "")
                        .trim()
                    if (bottomPrompt.contains("任意鍵") || !BbsBoardService.isBoardArticleListFooter(bottomPrompt)) {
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
                        if (!BbsBoardService.isBoardArticleListFooter(session.snapshotBottomLine())) {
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

                if (!isPushInputPrompt(bottomPrompt)) {
                    if (!BbsBoardService.isBoardArticleListFooter(bottomPrompt)) {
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
                        BbsBoardService.isBoardArticleListFooter(line) ||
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
                        BbsBoardService.isBoardArticleListFooter(line) ||
                            line.contains("請按任意鍵") ||
                            line.contains("按任意鍵")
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

                if (!BbsBoardService.isBoardArticleListFooter(confirmBottom)) {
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
                    return PushSubmitResult(
                        sentSegments = sentCount,
                        totalSegments = segments.size,
                        partialWarning = "已送出 $sentCount/${segments.size} 段，第 ${idx + 1} 段未送出$reasonSuffix"
                    )
                }
                throw IllegalStateException(partialStopReason ?: "第 ${idx + 1} 段推文送出失敗")
            }
        }
        return PushSubmitResult(sentSegments = sentCount, totalSegments = segments.size)
    }

    suspend fun submitReply(
        session: BbsWsSession,
        markCommitted: () -> Unit,
        board: String,
        aid: String,
        cleanBody: String
    ) {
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
        session.sendTextChunked("\r$normalizedLines\r")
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
    }
}
