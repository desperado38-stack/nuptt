package com.nuptt.app.data.bbs

import com.nuptt.app.model.PttWaterballItem
import com.nuptt.app.model.WaterballType
import java.nio.charset.Charset

/**
 * Waterball (`水球` / `熱訊`) protocol parsing and screen-detection helpers.
 *
 * Key sequences and screen markers follow battle-tested open-source PTT clients:
 * - History fetch (`T -> D`, pagination `Ctrl+F`, post-action `C/M/R`): PyPtt `_api_get_waterball.py`
 * - Batch fingerprint deduplication: uPtt `worker.py`
 * - Throw waterball (`T -> U -> s<id> -> w`): PTTLibrary `throwWaterBall`
 */
object BbsWaterballHelpers {

    const val MAX_WATERBALL_BYTES = 50

    private val DATE_REGEX = Regex("""\[(\d+/\d+/\d+\s+\d+:\d+:\d+)\]""")
    private val TO_TARGET_REGEX = Regex("""^To\s+(\S+):""")
    private val FROM_TARGET_REGEX = Regex("""^★(\S+)\s+""")

    private val BIG5_CHARSET: Charset = runCatching {
        Charset.forName("Big5-HKSCS")
    }.getOrElse {
        runCatching { Charset.forName("Big5") }.getOrDefault(Charsets.UTF_8)
    }

    fun isNoWaterballRecordScreen(screenText: String): Boolean {
        return screenText.contains("暫無訊息記錄") || screenText.contains("無訊息記錄")
    }

    fun isWaterballListEnd(screenText: String): Boolean {
        val tail = screenText.lines().takeLast(3).joinToString("\n")
        return tail.contains("瀏覽") && tail.contains("頁") && tail.contains("100%")
    }

    fun isInWaterballList(screenText: String): Boolean {
        val tail = screenText.lines().takeLast(3).joinToString("\n")
        return tail.contains("瀏覽") && tail.contains("頁")
    }

    fun isWaterballPostActionPrompt(screenText: String): Boolean {
        val tail = screenText.lines().takeLast(3).joinToString("\n")
        return tail.contains("清除(C)") || tail.contains("存入信箱(M)") || tail.contains("保留(R)")
    }

    fun isWaterballCleanupPrompt(screenText: String): Boolean {
        val tail = screenText.lines().takeLast(3).joinToString("\n")
        return tail.contains("確定清除")
    }

    fun isPagerClosedPrompt(screenText: String): Boolean {
        return screenText.contains("呼叫器目前設定為關閉") || screenText.contains("要打開呼叫器嗎")
    }

    fun isThrowWaterballPrompt(screenText: String, targetId: String): Boolean {
        val lower = screenText.lowercase()
        val targetLower = targetId.trim().lowercase()
        return screenText.contains("丟") && screenText.contains("水球") &&
            (targetLower.isEmpty() || lower.contains(targetLower))
    }

    fun isTargetUnavailableText(screenText: String): Boolean {
        val tail = screenText.lines().takeLast(4).joinToString("\n")
        return tail.contains("不在站上") ||
            tail.contains("不在線上") ||
            tail.contains("找不到") ||
            tail.contains("無法丟水球") ||
            tail.contains("暫不接受") ||
            tail.contains("對方已離線") ||
            tail.contains("沒有這個使用者")
    }

    /**
     * Merges wrapped 80-column waterball lines starting with `To ` or `★`
     * until the trailing `[MM/dd/yyyy HH:mm:ss]` timestamp appears.
     */
    fun mergeContinuationLines(rawLines: List<String>): List<String> {
        val merged = mutableListOf<String>()
        var i = 0
        while (i < rawLines.size) {
            var line = rawLines[i].trim()
            if (line.isEmpty()) {
                i++
                continue
            }
            if ((line.startsWith("To ") || line.startsWith("★")) && !DATE_REGEX.containsMatchIn(line)) {
                while (i + 1 < rawLines.size && !DATE_REGEX.containsMatchIn(line)) {
                    val next = rawLines[i + 1].trim()
                    // Stop if the next line is clearly a brand new record
                    if (next.startsWith("To ") || next.startsWith("★") || next.startsWith("瀏覽 ")) {
                        break
                    }
                    i++
                    line += next
                }
            }
            merged.add(line)
            i++
        }
        return merged
    }

    fun parseWaterballLine(line: String): PttWaterballItem? {
        val trimmed = line.trim()
        val dateMatch = DATE_REGEX.find(trimmed) ?: return null
        val dateText = dateMatch.groupValues[1].trim()
        val dateToken = dateMatch.value
        val datePos = trimmed.lastIndexOf(dateToken)
        if (datePos <= 0) return null

        val toMatch = TO_TARGET_REGEX.find(trimmed)
        if (toMatch != null) {
            val targetId = toMatch.groupValues[1].trim()
            val contentStart = toMatch.range.last + 1
            if (contentStart >= datePos) return null
            val content = trimmed.substring(contentStart, datePos).trim()
            if (targetId.isEmpty() || content.isEmpty()) return null
            return PttWaterballItem(
                type = WaterballType.SEND,
                targetId = targetId,
                content = content,
                dateText = dateText
            )
        }

        val fromMatch = FROM_TARGET_REGEX.find(trimmed)
        if (fromMatch != null) {
            val targetId = fromMatch.groupValues[1].trim()
            val contentStart = fromMatch.range.last + 1
            if (contentStart >= datePos) return null
            val content = trimmed.substring(contentStart, datePos).trim()
            if (targetId.isEmpty() || content.isEmpty()) return null
            return PttWaterballItem(
                type = WaterballType.CATCH,
                targetId = targetId,
                content = content,
                dateText = dateText
            )
        }

        return null
    }

    fun parseWaterballScreens(screens: List<String>): List<PttWaterballItem> {
        val seenLines = LinkedHashSet<String>()
        for (screen in screens) {
            for (rawLine in screen.lines()) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("瀏覽 ")) continue
                seenLines.add(line)
            }
        }
        return mergeContinuationLines(seenLines.toList())
            .mapNotNull(::parseWaterballLine)
    }

    /**
     * Deterministic batch fingerprint to deduplicate repeated fetches (e.g. when KEEP is used
     * or CLEAR does not take effect immediately), matching uPtt's approach.
     */
    fun computeBatchFingerprint(items: List<PttWaterballItem>): String {
        if (items.isEmpty()) return ""
        return items
            .map { "${it.type.name}|${it.targetId.lowercase()}|${it.dateText}|${it.content}" }
            .sorted()
            .joinToString("\n")
    }

    /**
     * Keeps waterball content on a single line and trimmed cleanly to PTT's Big5 byte budget.
     */
    fun sanitizeWaterballContent(raw: String, maxBytes: Int = MAX_WATERBALL_BYTES): String {
        val singleLine = raw
            .replace("\r", " ")
            .replace("\n", " ")
            .replace("\t", " ")
            .trim()
        if (singleLine.isEmpty()) return ""
        val sb = StringBuilder()
        var usedBytes = 0
        for (ch in singleLine) {
            val charBytes = ch.toString().toByteArray(BIG5_CHARSET).size
            if (usedBytes + charBytes > maxBytes) break
            sb.append(ch)
            usedBytes += charBytes
        }
        return sb.toString().trim()
    }

    fun big5ByteLength(text: String): Int {
        if (text.isEmpty()) return 0
        return text.toByteArray(BIG5_CHARSET).size
    }
}
