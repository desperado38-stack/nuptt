package com.nuptt.app.data

import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets

/**
 * Stateful 24x160 VT100/ANSI virtual terminal screen buffer for PTT WebSocket (wss://ws.ptt.cc/bbs).
 *
 * Why this is essential for reading all boards in PTT 【我的最愛】:
 * 1. PTT's screen optimizer positions rows with CSI cursor codes (`\x1B[row;colH`, `\x1B[nC`)
 *    instead of `\r\n` and spaces. Simply regex-stripping ANSI codes glues multiple board rows
 *    onto a single line without newlines or spaces, causing line-based parsers to miss most boards.
 * 2. WebSocket binary frames frequently split 3-byte UTF-8 characters (`◎`, `ˇ`, Chinese titles)
 *    across packet boundaries. Stateful `CharsetDecoder` preserves incomplete trailing bytes.
 */
class Vt100TerminalBuffer(
    private val rows: Int = 24,
    private val cols: Int = 160
) {
    private enum class ParseState { NORMAL, ESC, CSI }

    private val lock = Any()
    private val grid = Array(rows) { CharArray(cols) { ' ' } }
    private var cursorRow = 0
    private var cursorCol = 0

    private var state = ParseState.NORMAL
    private val csiParams = StringBuilder()

    // Stateful UTF-8 byte decoder so split multi-byte characters across WS frames never corrupt
    private val utf8Decoder = StandardCharsets.UTF_8.newDecoder()
        .onMalformedInput(CodingErrorAction.REPLACE)
        .onUnmappableCharacter(CodingErrorAction.REPLACE)
    private val pendingBytes = ByteBuffer.allocate(32768)
    private val decodedChars = CharBuffer.allocate(32768)

    @Volatile
    var lastUpdatedMillis: Long = 0L
        private set

    @Volatile
    var updateSequence: Long = 0L
        private set

    fun feedBytes(bytes: ByteArray) {
        synchronized(lock) {
            var offset = 0
            while (offset < bytes.size) {
                val chunk = minOf(bytes.size - offset, pendingBytes.remaining())
                if (chunk <= 0) {
                    pendingBytes.clear()
                    continue
                }
                pendingBytes.put(bytes, offset, chunk)
                offset += chunk

                pendingBytes.flip()
                decodedChars.clear()
                utf8Decoder.decode(pendingBytes, decodedChars, false)
                pendingBytes.compact()

                decodedChars.flip()
                while (decodedChars.hasRemaining()) {
                    processChar(decodedChars.get())
                }
            }
            lastUpdatedMillis = System.currentTimeMillis()
            updateSequence++
        }
    }

    fun feedText(text: String) {
        synchronized(lock) {
            for (ch in text) {
                processChar(ch)
            }
            lastUpdatedMillis = System.currentTimeMillis()
            updateSequence++
        }
    }

    fun renderScreen(): String {
        synchronized(lock) {
            val sb = StringBuilder(rows * 82)
            for (r in 0 until rows) {
                val rowArr = grid[r]
                val lineBuilder = StringBuilder(cols)
                for (c in 0 until cols) {
                    val ch = rowArr[c]
                    if (ch != '\u0000') {
                        lineBuilder.append(ch)
                    }
                }
                sb.append(lineBuilder.toString().trimEnd())
                if (r < rows - 1) sb.append('\n')
            }
            return sb.toString()
        }
    }

    private fun processChar(ch: Char) {
        when (state) {
            ParseState.NORMAL -> {
                when (ch) {
                    '\u001B' -> {
                        state = ParseState.ESC
                    }
                    '\r' -> {
                        cursorCol = 0
                    }
                    '\n' -> {
                        if (cursorRow < rows - 1) {
                            cursorRow++
                        } else {
                            scrollUpOneLine()
                        }
                    }
                    '\b' -> {
                        if (cursorCol > 0) cursorCol--
                    }
                    '\t' -> {
                        val nextStop = ((cursorCol / 8) + 1) * 8
                        cursorCol = nextStop.coerceAtMost(cols - 1)
                    }
                    else -> {
                        if (ch >= ' ') {
                            putPrintableChar(ch)
                        }
                    }
                }
            }

            ParseState.ESC -> {
                when (ch) {
                    '[' -> {
                        csiParams.clear()
                        state = ParseState.CSI
                    }
                    'M' -> {
                        // Reverse index (scroll down)
                        if (cursorRow > 0) cursorRow--
                        state = ParseState.NORMAL
                    }
                    else -> {
                        state = ParseState.NORMAL
                    }
                }
            }

            ParseState.CSI -> {
                when {
                    // Control characters may still be emitted mid-CSI by some telnet bridges
                    ch == '\r' -> cursorCol = 0
                    ch == '\n' -> {
                        if (cursorRow < rows - 1) cursorRow++ else scrollUpOneLine()
                    }
                    ch == '\b' -> if (cursorCol > 0) cursorCol--
                    ch.code in 0x40..0x7E -> {
                        handleCsiCommand(ch, csiParams.toString())
                        state = ParseState.NORMAL
                    }
                    else -> {
                        if (csiParams.length < 48) {
                            csiParams.append(ch)
                        } else {
                            state = ParseState.NORMAL
                        }
                    }
                }
            }
        }
    }

    private fun handleCsiCommand(command: Char, rawParams: String) {
        val cleaned = rawParams.trimStart('?', '>', '=')
        val parts = if (cleaned.isEmpty()) emptyList() else cleaned.split(';')
        val p0 = parts.getOrNull(0)?.toIntOrNull()
        val p1 = parts.getOrNull(1)?.toIntOrNull()

        when (command) {
            'H', 'f' -> {
                cursorRow = ((p0 ?: 1).coerceAtLeast(1) - 1).coerceIn(0, rows - 1)
                cursorCol = ((p1 ?: 1).coerceAtLeast(1) - 1).coerceIn(0, cols - 1)
            }
            'A' -> {
                val n = (p0 ?: 1).coerceAtLeast(1)
                cursorRow = (cursorRow - n).coerceIn(0, rows - 1)
            }
            'B' -> {
                val n = (p0 ?: 1).coerceAtLeast(1)
                cursorRow = (cursorRow + n).coerceIn(0, rows - 1)
            }
            'C' -> {
                val n = (p0 ?: 1).coerceAtLeast(1)
                cursorCol = (cursorCol + n).coerceIn(0, cols - 1)
            }
            'D' -> {
                val n = (p0 ?: 1).coerceAtLeast(1)
                cursorCol = (cursorCol - n).coerceIn(0, cols - 1)
            }
            'G' -> {
                cursorCol = ((p0 ?: 1).coerceAtLeast(1) - 1).coerceIn(0, cols - 1)
            }
            'd' -> {
                cursorRow = ((p0 ?: 1).coerceAtLeast(1) - 1).coerceIn(0, rows - 1)
            }
            'J' -> {
                when (p0 ?: 0) {
                    2 -> {
                        for (r in 0 until rows) {
                            grid[r].fill(' ')
                        }
                    }
                    0 -> {
                        clearRangeInRow(cursorRow, cursorCol, cols - 1)
                        for (r in (cursorRow + 1) until rows) {
                            grid[r].fill(' ')
                        }
                    }
                    1 -> {
                        for (r in 0 until cursorRow) {
                            grid[r].fill(' ')
                        }
                        clearRangeInRow(cursorRow, 0, cursorCol)
                    }
                }
            }
            'K' -> {
                when (p0 ?: 0) {
                    0 -> clearRangeInRow(cursorRow, cursorCol, cols - 1)
                    1 -> clearRangeInRow(cursorRow, 0, cursorCol)
                    2 -> grid[cursorRow].fill(' ')
                }
            }
        }
    }

    private fun clearRangeInRow(row: Int, startCol: Int, endColInclusive: Int) {
        val rowArr = grid[row]
        val s = startCol.coerceIn(0, cols - 1)
        val e = endColInclusive.coerceIn(0, cols - 1)
        if (s > e) return
        // Clean orphaned wide-char halves on boundaries
        if (rowArr[s] == '\u0000' && s > 0) {
            rowArr[s - 1] = ' '
        }
        if (e + 1 < cols && rowArr[e + 1] == '\u0000') {
            rowArr[e + 1] = ' '
        }
        for (c in s..e) {
            rowArr[c] = ' '
        }
    }

    private fun putPrintableChar(ch: Char) {
        if (cursorRow !in 0 until rows || cursorCol !in 0 until cols) return
        val rowArr = grid[cursorRow]
        val width = if (isBbsDoubleWidth(ch)) 2 else 1

        if (rowArr[cursorCol] == '\u0000' && cursorCol > 0) {
            rowArr[cursorCol - 1] = ' '
        }
        if (width == 1 && cursorCol + 1 < cols && rowArr[cursorCol + 1] == '\u0000') {
            rowArr[cursorCol + 1] = ' '
        }
        if (width == 2 && cursorCol + 2 < cols && rowArr[cursorCol + 2] == '\u0000') {
            rowArr[cursorCol + 2] = ' '
        }

        rowArr[cursorCol] = ch
        if (width == 2 && cursorCol + 1 < cols) {
            rowArr[cursorCol + 1] = '\u0000'
        }
        cursorCol = (cursorCol + width).coerceAtMost(cols - 1)
    }

    private fun scrollUpOneLine() {
        for (r in 0 until rows - 1) {
            System.arraycopy(grid[r + 1], 0, grid[r], 0, cols)
        }
        grid[rows - 1].fill(' ')
    }

    /**
     * In PTT BBS (Big5-UAO mapped to UTF-8), CJK ideographs, fullwidth forms, and BBS symbols
     * (`◎`, `●`, `◯`, `◆`, `ˇ`, `↑`, `↓`, `←`, `→`) occupy 2 terminal columns.
     */
    private fun isBbsDoubleWidth(ch: Char): Boolean {
        val code = ch.code
        if (code < 0x0080) return false
        return code in 0x1100..0x115F ||
            code in 0x2010..0x26FF || // Box drawing, geometric shapes (◎ ● ◆), arrows
            code == 0x02C7 || // ˇ (caron unread mark in PTT!)
            code in 0x2E80..0xA4CF ||
            code in 0xAC00..0xD7A3 ||
            code in 0xF900..0xFAFF ||
            code in 0xFE10..0xFE6F ||
            code in 0xFF00..0xFF60 ||
            code in 0xFFE0..0xFFE6
    }
}
