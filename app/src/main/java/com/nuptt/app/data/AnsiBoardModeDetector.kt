package com.nuptt.app.data

import com.nuptt.app.model.ArticleBlock

/**
 * Detects whether a PTT article should default to 80-column monospace board mode
 * (e.g. ANSI color art, box-drawing tables, NBA boxscores, standings)
 * while ignoring signature footers so normal posts don't false-trigger.
 */
object AnsiBoardModeDetector {

    private val BOX_DRAWING_CHARS = Regex(
        """[┌┬┐├┼┤└┴┘─│═║╔╦╗╠╬╣╚╩╝╭╮╯╰█▓▒░▄▀■▁▂▃▅▆▇▉▊▋▌▍▎▏◣◥◢◤╱╲]"""
    )
    private val ANSI_ESCAPE_REGEX = Regex("""\u001B\[[0-9;]*m""")
    private val WIDE_STAT_TOKENS = Regex("""(?:\s{2,}\S+){4,}""")

    /**
     * Strips signature footer (`※ 發信站:` / `※ 文章網址:` / standalone `--`) before inspecting body lines.
     */
    fun stripSignatureFooter(rawBody: String): String {
        val lines = rawBody.lines()
        val kept = mutableListOf<String>()
        for (line in lines) {
            val trimmed = line.trim()
            if (trimmed.startsWith("※ 發信站:") ||
                trimmed.startsWith("※ 文章網址:") ||
                trimmed == "--"
            ) {
                break
            }
            kept.add(line)
        }
        return kept.joinToString("\n")
    }

    /**
     * Returns true if the parsed [blocks] contain ANSI colored art spans, box-drawing tables,
     * triangle/block art, or wide multi-column tabular data.
     */
    fun shouldUseBoardMode(blocks: List<ArticleBlock>): Boolean {
        val textLines = blocks.filterIsInstance<ArticleBlock.TextLine>()
        if (textLines.isEmpty()) return false

        val ansiColoredLines = textLines.count { it.spans.size >= 2 }
        if (ansiColoredLines >= 5) {
            return true
        }

        val combined = textLines.joinToString("\n") { it.text }
        return shouldUseBoardMode(combined)
    }

    /**
     * Returns true if the article body (excluding signature footer) contains ANSI art,
     * box-drawing tables, or wide multi-column tabular data suitable for 80-col no-wrap mode.
     */
    fun shouldUseBoardMode(rawBody: String): Boolean {
        val body = stripSignatureFooter(rawBody)
        if (body.isBlank()) return false

        // Explicit ANSI escape codes in body
        if (ANSI_ESCAPE_REGEX.findAll(body).count() >= 3) {
            return true
        }

        val lines = body.lines()
        var boxDrawingLines = 0
        var wideColumnLines = 0

        for (line in lines) {
            if (BOX_DRAWING_CHARS.findAll(line).count() >= 3) {
                boxDrawingLines++
            }
            val displayCols = PttProtocolGuards.big5ByteLength(line)
            if (displayCols >= 58 && WIDE_STAT_TOKENS.containsMatchIn(line)) {
                wideColumnLines++
            }
        }

        return boxDrawingLines >= 3 || wideColumnLines >= 4
    }
}
