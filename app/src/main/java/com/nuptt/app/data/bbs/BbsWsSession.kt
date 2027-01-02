package com.nuptt.app.data.bbs

import com.nuptt.app.data.PttDualChannelMerger
import com.nuptt.app.data.Vt100TerminalBuffer
import kotlinx.coroutines.delay
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import okio.ByteString.Companion.toByteString
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Stateful VT100 WebSocket terminal session against `wss://ws.ptt.cc/bbs`.
 * Owns raw frame I/O, chunked UTF-8 writing, settled-screen polling, and common
 * navigation primitives (`returnToMainMenu`, `ensureInMailInbox`, `ensureInBoardArticleList`).
 */
class BbsWsSession(
    private val client: OkHttpClient,
    private val wsUrl: String = PTT_WS_URL,
    private val origin: String = PTT_ORIGIN
) {
    companion object {
        const val PTT_WS_URL = "wss://ws.ptt.cc/bbs"
        const val PTT_ORIGIN = "https://term.ptt.cc"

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
    }

    private val vt100 = Vt100TerminalBuffer(rows = 24, cols = 160)
    private val closed = AtomicBoolean(false)

    @Volatile
    private var failure: Throwable? = null
    private var webSocket: WebSocket? = null

    fun isClosed(): Boolean = closed.get() || failure != null

    fun connect() {
        val req = Request.Builder()
            .url(wsUrl)
            .header("Origin", origin)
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
            val tail = BbsArticleService.extractNonBlankTail(snap, maxLines = 3)
            when {
                BbsArticleService.isEditorScreen(snap) -> {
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
            BbsMailService.isMailInboxFooter(currentBottom)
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
        if (BbsArticleService.isEditorScreen(snap)) {
            val seqAbort = updateSequence()
            send("\u0018")
            waitForScreenSettled(afterSequence = seqAbort, quietMs = 130L, maxWaitMs = 700L)
            val seqDiscard = updateSequence()
            send("a\r")
            snap = waitForScreenSettled(afterSequence = seqDiscard, quietMs = 150L, maxWaitMs = 900L)
        } else if (BbsArticleService.isPostCategoryOrTitlePrompt(snap) || BbsArticleService.isPostTemplatePrompt(snap)) {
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
            BbsBoardService.isBoardArticleListFooter(currentBottom) &&
            !BbsArticleService.isEditTitleInputPrompt(snap) &&
            !BbsArticleService.isEditTitleConfirmPrompt(snap)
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
            throw IOException("無法開啟看板跳轉提示（PTT 畫面：${BbsArticleService.summarizeScreenTail(sScreen)}）")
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
            if (BbsBoardService.isBoardArticleListFooter(bottom)) break

            seqBoard = updateSequence()
            when {
                snap.contains("十八歲") || snap.contains("未滿18歲") || snap.contains("已滿18歲") -> send("y\r")
                bottom.contains("瀏覽 第") && !bottom.contains("(100%)") -> send("q")
                snap.contains("請按任意鍵") || bottom.contains("按任意鍵") || snap.contains("動畫播放中") || bottom.contains("瀏覽 第") -> send(" ")
                else -> break
            }
        }

        if (!BbsBoardService.isBoardArticleListFooter(snap.lines().lastOrNull().orEmpty())) {
            throw IOException("未能進入 $board 看板文章列表（PTT 畫面：${BbsArticleService.summarizeScreenTail(snap)}）")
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

            if (BbsArticleService.isPostCategoryOrTitlePrompt(screen)) {
                return screen
            }

            if (step > 0 && BbsBoardService.isBoardArticleListFooter(bottom)) {
                throw IllegalStateException(BbsArticleService.extractConfirmedPostRejectionReason(lastNoticeScreen))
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

            if (BbsBoardService.isBoardArticleListFooter(bottom)) {
                throw IllegalStateException("無法開啟發文畫面，請確認您在此看板具有發文權限")
            }

            lastNoticeScreen = screen
            seq = updateSequence()
            send(" ")
        }
        val reason = BbsArticleService.extractConfirmedPostRejectionReason(lastNoticeScreen)
        val tail = BbsArticleService.summarizeScreenTail(lastNoticeScreen)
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
