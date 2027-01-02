package com.nuptt.app.data

import com.nuptt.app.data.bbs.BbsArticleEditService
import com.nuptt.app.data.bbs.BbsArticleService
import com.nuptt.app.data.bbs.BbsAuthService
import com.nuptt.app.data.bbs.BbsBoardService
import com.nuptt.app.data.bbs.BbsMailService
import com.nuptt.app.data.bbs.BbsPushAndReplyService
import com.nuptt.app.data.bbs.BbsWsSession
import com.nuptt.app.model.ArticleSummary
import com.nuptt.app.model.BoardItem
import com.nuptt.app.model.BoardPage
import com.nuptt.app.model.PttMailDetail
import com.nuptt.app.model.PttMailInboxPage
import com.nuptt.app.model.PttMailSummary
import com.nuptt.app.model.PushSubmitResult
import com.nuptt.app.model.PushType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Thin session-lifecycle facade over the PTT BBS WebSocket.
 *
 * Owns ONLY: the persistent warm session pool, login-block cooldown, account state,
 * and the serialized retry policy ([withPersistentReader]). Every screen parser and
 * terminal flow lives in a focused `data/bbs/` service:
 * - [BbsWsSession]: raw VT100 WebSocket I/O + navigation primitives
 * - [BbsAuthService]: login state machine
 * - [BbsBoardService]: board list / favorites / pure-PTT pagination
 * - [BbsPushAndReplyService]: live article reader, push, reply
 * - [BbsArticleService]: compose, edit title/body, delete
 * - [BbsMailService]: mailbox flows
 */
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

    private companion object {
        const val PERSISTENT_IDLE_MAX_MS = 600_000L // 10 min with 20s WS ping keepalive
    }

    private val readerMutex = Mutex()
    private var persistentReaderSession: BbsWsSession? = null
    private var persistentUser: String? = null
    private var lastReaderUsedAtMs: Long = 0L

    @Volatile
    private var loginBlockCooldownUntilMs: Long = 0L

    @Volatile
    var accountState: AccountConnectionState = AccountConnectionState.LOGGED_OUT
        private set

    fun isInLoginBlockCooldown(nowMs: Long = System.currentTimeMillis()): Boolean =
        BbsAuthService.isInCooldown(loginBlockCooldownUntilMs, nowMs)

    fun remainingLoginBlockCooldownMs(nowMs: Long = System.currentTimeMillis()): Long =
        (loginBlockCooldownUntilMs - nowMs).coerceAtLeast(0L)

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
        if (graceful) old?.gracefulLogoutAndClose() else old?.close()
    }

    suspend fun prewarmIfNeeded(userId: String, password: String) {
        if (hasWarmSession(userId) || isInLoginBlockCooldown()) return
        withPersistentReader(userId, password) { _, _ -> }
    }

    private suspend fun <T> withPersistentReader(
        userId: String,
        password: String,
        isCancelled: () -> Boolean = { false },
        block: suspend (BbsWsSession, () -> Unit) -> T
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
            val existing = persistentReaderSession
            if (existing != null && hasWarmSession(cleanUser)) {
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
                        return@withLock Result.failure(BbsWsSession.formatBbsException(e))
                    }
                    delay(180)
                }
            } else if (existing != null) {
                closePersistentReaderSession()
            }

            if (isCancelled()) return@withContext Result.failure(CancellationException("Navigation cancelled"))

            // Phase 1: Up to 2 fresh logins (polite `n\r` first, zombie-slot recovery `y\r` second)
            var lastError: Throwable? = null
            for (freshAttempt in 0..1) {
                if (isCancelled()) return@withContext Result.failure(CancellationException("Navigation cancelled"))
                val fresh = BbsWsSession(wsOkHttpClient)
                try {
                    BbsAuthService.loginSessionToMenu(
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
                        return@withLock Result.failure(BbsWsSession.formatBbsException(e))
                    }
                    if (freshAttempt == 0) delay(300)
                }
            }
            Result.failure(BbsWsSession.formatBbsException(lastError ?: IOException("PTT 即時連線失敗")))
        }
    }

    // ---- Auth ----

    suspend fun verifyLogin(userId: String, password: String): Result<Unit> =
        withPersistentReader(userId, password) { _, _ -> }

    // ---- Boards & favorites ----

    suspend fun fetchLiveBoardSupplement(
        userId: String,
        password: String,
        board: String,
        isCancelled: () -> Boolean = { false },
        awaitWebArticles: suspend () -> List<ArticleSummary>
    ): Result<BbsBoardService.LiveBoardSupplement> =
        withPersistentReader(userId, password, isCancelled) { session, _ ->
            BbsBoardService.fetchLiveBoardSupplement(session, board, isCancelled, awaitWebArticles)
        }

    /**
     * Pure PTT BBS board loader for [com.nuptt.app.model.PttConnectionMode.PTT_ONLY] with a
     * virtual `bbs://<board>/before/<num>` pagination cursor.
     */
    suspend fun fetchBbsBoardPage(
        userId: String,
        password: String,
        board: String,
        beforeArticleNum: Int? = null,
        isCancelled: () -> Boolean = { false }
    ): Result<BoardPage> =
        withPersistentReader(userId, password, isCancelled) { session, _ ->
            BbsBoardService.fetchBbsBoardPage(session, board, beforeArticleNum, isCancelled)
        }

    suspend fun fetchUserFavorites(userId: String, password: String): Result<List<BoardItem>> =
        withPersistentReader(userId, password) { session, _ ->
            BbsBoardService.fetchUserFavorites(session)
        }

    suspend fun addBoardToPttFavorites(
        userId: String,
        password: String,
        boardName: String
    ): Result<List<BoardItem>> {
        val cleanBoard = boardName.trim()
        if (cleanBoard.isEmpty()) return Result.failure(IllegalArgumentException("請輸入看板名稱"))
        return withPersistentReader(userId, password) { session, markCommitted ->
            BbsBoardService.addBoardToPttFavorites(session, markCommitted, cleanBoard)
        }
    }

    // ---- Article reading, push & reply ----

    suspend fun fetchLiveArticleSupplement(
        userId: String,
        password: String,
        board: String,
        aid: String,
        url: String,
        isCancelled: () -> Boolean = { false },
        fullBbsOnly: Boolean = false,
        tailOnly: Boolean = false,
        knownTailAnchors: List<String> = emptyList(),
        hasWebBodyProvider: () -> Boolean
    ): Result<PttDualChannelMerger.BbsArticleResult?> {
        if (!aid.startsWith("#")) return Result.success(null)
        return withPersistentReader(userId, password, isCancelled) { session, _ ->
            BbsPushAndReplyService.fetchLiveArticleSupplement(
                session = session,
                board = board,
                aid = aid,
                url = url,
                isCancelled = isCancelled,
                fullBbsOnly = fullBbsOnly,
                tailOnly = tailOnly,
                knownTailAnchors = knownTailAnchors,
                hasWebBodyProvider = hasWebBodyProvider
            )
        }
    }

    suspend fun submitPush(
        userId: String,
        password: String,
        board: String,
        aid: String,
        pushType: PushType,
        comment: String
    ): Result<PushSubmitResult> {
        val segments = PttUrlAndImageHelper.splitPushCommentSegments(comment)
        if (segments.isEmpty()) return Result.failure(IllegalArgumentException("推文內容不可為空"))
        if (!aid.startsWith("#")) return Result.failure(IllegalArgumentException("無法解析文章代碼 (AID)"))
        return withPersistentReader(userId, password) { session, markCommitted ->
            BbsPushAndReplyService.submitPush(session, markCommitted, board, aid, pushType, segments)
        }
    }

    suspend fun submitReply(
        userId: String,
        password: String,
        board: String,
        aid: String,
        replyContent: String
    ): Result<Unit> {
        val cleanBody = replyContent.trim()
        if (cleanBody.isEmpty()) return Result.failure(IllegalArgumentException("回文內容不可為空"))
        if (!aid.startsWith("#")) return Result.failure(IllegalArgumentException("無法解析文章代碼 (AID)"))
        return withPersistentReader(userId, password) { session, markCommitted ->
            BbsPushAndReplyService.submitReply(session, markCommitted, board, aid, cleanBody)
        }
    }

    // ---- Compose, edit & delete ----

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
    ): Result<ArticleSummary?> {
        val cleanTitle = title.trim()
        val cleanBody = body.trimEnd()
        if (cleanTitle.isEmpty()) return Result.failure(IllegalArgumentException("文章標題不可為空"))
        if (cleanBody.isBlank()) return Result.failure(IllegalArgumentException("文章內文不可為空"))
        return withPersistentReader(userId, password) { session, markCommitted ->
            BbsArticleService.submitNewPost(
                session = session,
                markCommitted = markCommitted,
                authorUserId = userId.trim().removeSuffix(","),
                board = board,
                categoryIndex = categoryIndex,
                customCategory = customCategory,
                cleanTitle = cleanTitle,
                cleanBody = cleanBody,
                signFile = signFile,
                anonymous = anonymous
            )
        }
    }

    suspend fun deleteArticle(
        userId: String,
        password: String,
        board: String,
        aid: String
    ): Result<Unit> {
        val cleanAid = aid.trim()
        if (cleanAid.isEmpty()) return Result.failure(IllegalArgumentException("無法取得文章代碼 (AID)"))
        return withPersistentReader(userId, password) { session, markCommitted ->
            BbsArticleEditService.deleteArticle(session, markCommitted, board, cleanAid)
        }
    }

    suspend fun editArticleTitle(
        userId: String,
        password: String,
        board: String,
        aid: String,
        newTitle: String
    ): Result<String> {
        val cleanAid = aid.trim()
        val cleanTitle = newTitle.trim()
        if (cleanAid.isEmpty()) return Result.failure(IllegalArgumentException("無法取得文章代碼 (AID)"))
        if (cleanTitle.isEmpty()) return Result.failure(IllegalArgumentException("新標題不可為空"))
        return withPersistentReader(userId, password) { session, markCommitted ->
            BbsArticleEditService.editArticleTitle(session, markCommitted, board, cleanAid, cleanTitle)
        }
    }

    suspend fun fetchEditableArticleBody(
        userId: String,
        password: String,
        board: String,
        aid: String,
        isCancelled: () -> Boolean = { false }
    ): Result<String> {
        val cleanAid = aid.trim()
        if (cleanAid.isEmpty()) return Result.failure(IllegalArgumentException("無法取得文章代碼 (AID)"))
        return withPersistentReader(userId, password, isCancelled) { session, _ ->
            BbsArticleEditService.fetchEditableArticleBody(session, board, cleanAid, isCancelled)
        }
    }

    suspend fun editArticleBody(
        userId: String,
        password: String,
        board: String,
        aid: String,
        newBody: String
    ): Result<Unit> {
        val cleanAid = aid.trim()
        val cleanBody = newBody.trimEnd()
        if (cleanAid.isEmpty()) return Result.failure(IllegalArgumentException("無法取得文章代碼 (AID)"))
        if (cleanBody.isBlank()) return Result.failure(IllegalArgumentException("文章內文不可為空"))
        return withPersistentReader(userId, password) { session, markCommitted ->
            BbsArticleEditService.editArticleBody(session, markCommitted, board, cleanAid, cleanBody)
        }
    }

    // ---- Mail ----

    suspend fun fetchMailInbox(
        userId: String,
        password: String,
        beforeMailIndex: Int? = null,
        isCancelled: () -> Boolean = { false }
    ): Result<PttMailInboxPage> =
        withPersistentReader(userId, password, isCancelled) { session, _ ->
            BbsMailService.fetchMailInbox(session, beforeMailIndex, isCancelled)
        }

    suspend fun fetchMailDetail(
        userId: String,
        password: String,
        mailSummary: PttMailSummary,
        isCancelled: () -> Boolean = { false }
    ): Result<PttMailDetail> =
        withPersistentReader(userId, password, isCancelled) { session, _ ->
            BbsMailService.fetchMailDetail(session, mailSummary, isCancelled)
        }

    suspend fun sendMail(
        userId: String,
        password: String,
        recipientId: String,
        title: String,
        body: String,
        saveCopy: Boolean = true,
        signFile: Int = 0
    ): Result<Unit> {
        val cleanRecipient = recipientId.trim()
        val cleanTitle = title.trim()
        val cleanBody = body.trimEnd()
        if (cleanRecipient.isEmpty()) return Result.failure(IllegalArgumentException("請輸入收件人 PTT 帳號"))
        if (cleanTitle.isEmpty()) return Result.failure(IllegalArgumentException("請輸入信件主旨"))
        if (cleanBody.isBlank()) return Result.failure(IllegalArgumentException("信件內容不可為空"))
        return withPersistentReader(userId, password) { session, markCommitted ->
            BbsMailService.sendMail(session, markCommitted, cleanRecipient, cleanTitle, cleanBody, saveCopy, signFile)
        }
    }

    suspend fun deleteMail(
        userId: String,
        password: String,
        mailSummary: PttMailSummary
    ): Result<Unit> =
        withPersistentReader(userId, password) { session, markCommitted ->
            BbsMailService.deleteMail(session, markCommitted, mailSummary)
        }
}
