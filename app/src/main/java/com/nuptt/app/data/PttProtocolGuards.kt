package com.nuptt.app.data

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.nio.charset.Charset
import java.util.concurrent.ConcurrentHashMap

/**
 * 4-state account connectivity model so users with saved credentials stay
 * [OFFLINE_READY] or [RECONNECTING] rather than flashing logged-out chrome.
 */
enum class AccountConnectionState {
    CONNECTED,
    RECONNECTING,
    OFFLINE_READY,
    LOGGED_OUT
}

enum class PttLoginBlockKind {
    DDOS_BOT,
    RATE_LIMIT,
    OVERLOAD,
    MAINTENANCE
}

data class PttLoginBlockInfo(
    val kind: PttLoginBlockKind,
    val message: String,
    val cooldownMs: Long
)

/**
 * One-shot flags for PTT's `檔案處理` save flow so echoed answers already visible
 * on screen do not trigger duplicate keystrokes.
 */
class SavePromptFlags {
    var sentSave: Boolean = false
    var sentAnon: Boolean = false
    var sentSign: Boolean = false
    var sentConfirm: Boolean = false

    fun reset() {
        sentSave = false
        sentAnon = false
        sentSign = false
        sentConfirm = false
    }
}

/**
 * Serialized FIFO queue for interactive PTT BBS operations.
 * Guarantees operations execute strictly one-at-a-time in submission order,
 * and allows coalescing concurrent read-only sync requests by key (e.g. "mail_list", "favorites").
 */
class BbsOperationQueue {
    private val fifoMutex = Mutex()
    private val inFlight = ConcurrentHashMap<String, CompletableDeferred<Any?>>()

    suspend fun <T> enqueue(block: suspend () -> T): T {
        return fifoMutex.withLock { block() }
    }

    @Suppress("UNCHECKED_CAST")
    suspend fun <T> enqueueCoalesced(key: String, block: suspend () -> T): T {
        while (true) {
            val existing = inFlight[key]
            if (existing != null) {
                return existing.await() as T
            }
            val deferred = CompletableDeferred<Any?>()
            if (inFlight.putIfAbsent(key, deferred) == null) {
                return try {
                    val result = fifoMutex.withLock { block() }
                    deferred.complete(result)
                    result
                } catch (t: Throwable) {
                    deferred.completeExceptionally(t)
                    throw t
                } finally {
                    inFlight.remove(key, deferred)
                }
            }
        }
    }
}

/**
 * PTT 24x80 BBS terminal protocol invariants & safety guards.
 *
 * Key invariant: lines 3..21 of a board list contain user-authored article titles
 * (which often contain words like "水桶", "確定", "分類", "禁止推薦").
 * Prompt and error checks MUST inspect only bottom prompt lines (22..23)
 * or official full-screen PTT markers.
 */
object PttProtocolGuards {

    const val MAX_POST_TITLE_BYTES = 44
    const val MAX_EDIT_TITLE_BYTES = 64
    const val MAX_CLASSIC_PUSH_BYTES = 34
    const val MAX_MULTILINE_PUSH_BYTES = 62
    const val MAX_MULTILINE_PUSH_LINES = 15

    private const val MIN_DDOS_COOLDOWN_MS = 5 * 60_000L
    private const val DEFAULT_DDOS_COOLDOWN_MS = 15 * 60_000L
    private const val MAX_DDOS_COOLDOWN_MS = 60 * 60_000L

    private val BIG5_CHARSET: Charset = runCatching {
        Charset.forName("Big5-HKSCS")
    }.getOrElse {
        runCatching { Charset.forName("Big5") }.getOrDefault(Charsets.UTF_8)
    }

    private val RECOVERY_TIME_REGEX = Regex(
        """約\s*(\d+(?:\.\d+)?)\s*(秒鐘?|分鐘?|小時|天)\s*後恢復"""
    )

    fun getBottomPromptText(lines: List<String>): String {
        val l22 = lines.getOrElse(22) { "" }
        val l23 = lines.getOrElse(23) { "" }
        return "$l22\n$l23"
    }

    /**
     * Detects PTT server-side blocks (`[PTT DDoS/BOT 偵測系統]`, rate limits, overload, maintenance)
     * across 80-column wrapped BBS rows so the client fails fast and pauses auto-reconnects.
     */
    fun detectPttLoginBlock(screenText: String): PttLoginBlockInfo? {
        if (screenText.isBlank()) return null
        val unwrapped = screenText.replace("\r", "").replace("\n", "")
        if (unwrapped.contains("【主功能表】") || unwrapped.contains("(F)avorite")) {
            return null
        }

        val isDdosBot = unwrapped.contains("DDoS/BOT") ||
            unwrapped.contains("疑似不當連續登入") ||
            (unwrapped.contains("暫停連線") && (
                unwrapped.contains("連續登入") ||
                    unwrapped.contains("過度頻繁") ||
                    unwrapped.contains("機器人") ||
                    unwrapped.contains("自動登入")
                ))

        if (isDdosBot) {
            val match = RECOVERY_TIME_REGEX.find(unwrapped)
            if (match != null) {
                val value = match.groupValues[1].toDoubleOrNull() ?: 15.0
                val rawUnit = match.groupValues[2]
                val unitLabel = when {
                    rawUnit == "分" -> "分鐘"
                    rawUnit == "秒鐘" -> "秒"
                    else -> rawUnit
                }
                val parsedMs = when {
                    rawUnit.startsWith("秒") -> (value * 1_000).toLong()
                    rawUnit.startsWith("分") -> (value * 60_000).toLong()
                    rawUnit == "小時" -> (value * 3_600_000).toLong()
                    rawUnit == "天" -> (value * 86_400_000).toLong()
                    else -> DEFAULT_DDOS_COOLDOWN_MS
                }
                val cooldownMs = parsedMs.coerceIn(MIN_DDOS_COOLDOWN_MS, MAX_DDOS_COOLDOWN_MS)
                return PttLoginBlockInfo(
                    kind = PttLoginBlockKind.DDOS_BOT,
                    message = "PTT 防護系統暫停連線（約 ${match.groupValues[1]} ${unitLabel}後恢復），已暫停自動重連以避免延長限制，請稍後再試",
                    cooldownMs = cooldownMs
                )
            }
            return PttLoginBlockInfo(
                kind = PttLoginBlockKind.DDOS_BOT,
                message = "PTT 防護系統偵測到頻繁連線而暫停登入，已暫停自動重連以避免延長限制，請稍後再試",
                cooldownMs = DEFAULT_DDOS_COOLDOWN_MS
            )
        }

        if (unwrapped.contains("登入太頻繁") || unwrapped.contains("請勿頻繁登入")) {
            return PttLoginBlockInfo(
                kind = PttLoginBlockKind.RATE_LIMIT,
                message = "PTT 登入過於頻繁，已暫停自動重連，請稍候再試",
                cooldownMs = MIN_DDOS_COOLDOWN_MS
            )
        }

        if (unwrapped.contains("系統過載") || unwrapped.contains("人數已達上限")) {
            return PttLoginBlockInfo(
                kind = PttLoginBlockKind.OVERLOAD,
                message = "PTT 主機目前過載或人數已滿，請稍後再試",
                cooldownMs = 2 * 60_000L
            )
        }

        if (unwrapped.contains("系統維護中") || unwrapped.contains("停機維護")) {
            return PttLoginBlockInfo(
                kind = PttLoginBlockKind.MAINTENANCE,
                message = "PTT 目前正在系統維護中，請稍後再試",
                cooldownMs = 5 * 60_000L
            )
        }

        return null
    }

    /**
     * Exact Big5 display byte length (ASCII = 1 byte, CJK / fullwidth = 2 bytes).
     */
    fun big5ByteLength(text: String): Int {
        var bytes = 0
        for (ch in text) {
            bytes += if (ch.code < 0x80) 1 else ch.toString().toByteArray(BIG5_CHARSET).size.coerceAtLeast(2)
        }
        return bytes
    }

    fun truncateToBig5Bytes(text: String, maxBytes: Int): String {
        if (maxBytes <= 0 || text.isEmpty()) return ""
        val sb = StringBuilder()
        var used = 0
        for (ch in text) {
            val w = if (ch.code < 0x80) 1 else 2
            if (used + w > maxBytes) break
            sb.append(ch)
            used += w
        }
        return sb.toString()
    }

    /**
     * Splits a push message strictly within [maxBytesPerLine] Big5 bytes (default 34 bytes
     * so classic aligned boards that record IP/timestamp never clip the end of a line).
     */
    fun splitPushByBig5Bytes(
        rawText: String,
        maxBytesPerLine: Int = MAX_CLASSIC_PUSH_BYTES
    ): List<String> {
        val clean = rawText.trim().replace(Regex("""\s+"""), " ")
        if (clean.isEmpty()) return emptyList()
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var used = 0

        for (ch in clean) {
            val w = if (ch.code < 0x80) 1 else 2
            if (used + w > maxBytesPerLine && current.isNotEmpty()) {
                val seg = current.toString().trim()
                if (seg.isNotEmpty()) result.add(seg)
                current.clear()
                used = 0
                if (ch == ' ') continue
            }
            current.append(ch)
            used += w
        }
        val tail = current.toString().trim()
        if (tail.isNotEmpty()) result.add(tail)
        return result
    }
}
