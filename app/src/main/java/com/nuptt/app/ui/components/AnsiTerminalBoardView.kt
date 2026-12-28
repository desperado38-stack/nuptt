package com.nuptt.app.ui.components

import android.content.Intent
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.nuptt.app.model.AnsiSpan
import com.nuptt.app.model.ArticleBlock
import com.nuptt.app.ui.theme.NuPttLinkBlue
import com.nuptt.app.ui.theme.NuPttQuoteGreen
import com.nuptt.app.ui.theme.NuPttTextPrimary
import kotlinx.coroutines.launch
import kotlin.math.ceil
import kotlin.math.max

/**
 * Pixel-exact 80-column PTT BBS ANSI renderer with:
 * - Seamless edge-to-edge vector drawing for block/triangle/box-drawing glyphs (zero seams!)
 * - Exact 1:2 half-width/full-width cell grid so columns always align cleanly
 * - Two-finger pinch-to-zoom (1.0x fit-width .. 3.2x) + double-tap toggle + horizontal pan
 *   without breaking vertical scrolling in the parent LazyColumn.
 */
@Composable
fun AnsiTerminalBoardView(
    blocks: List<ArticleBlock>,
    onOpenFullscreenImage: (originalUrl: String, previewThumbnailUrl: String?) -> Unit,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val hScroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var zoomScale by remember { mutableFloatStateOf(1f) }

    val maxCols = remember(blocks) {
        var cols = 80
        for (block in blocks) {
            if (block is ArticleBlock.TextLine) {
                val lineText = if (block.spans.isNotEmpty()) {
                    block.spans.joinToString("") { it.text }
                } else {
                    block.text
                }
                cols = max(cols, measureLineCols(lineText))
            }
        }
        cols
    }

    // Group contiguous text lines into Canvas batches so InlineImage/YoutubePreview render normally in between
    val segments = remember(blocks) { groupAnsiSegments(blocks) }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xFF0A0C10))
            .pointerInput(Unit) {
                detectTapGestures(
                    onDoubleTap = {
                        zoomScale = if (zoomScale > 1.25f) 1f else 1.8f
                        if (zoomScale == 1f) {
                            scope.launch { hScroll.scrollTo(0) }
                        }
                    }
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val pointerCount = event.changes.count { it.pressed }
                        if (pointerCount >= 2) {
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            if (zoomChange != 1f) {
                                zoomScale = (zoomScale * zoomChange).coerceIn(1f, 3.2f)
                            }
                            if (panChange.x != 0f && zoomScale > 1.01f) {
                                scope.launch {
                                    hScroll.dispatchRawDelta(-panChange.x)
                                }
                            }
                            event.changes.forEach { it.consume() }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
    ) {
        val horizontalPadDp = 6.dp
        val viewportWidthPx = with(density) { (maxWidth - horizontalPadDp * 2).toPx() }.coerceAtLeast(100f)
        val cellW = (viewportWidthPx / maxCols.toFloat()) * zoomScale
        val cellH = cellW * 2.0f
        val contentWidthDp = with(density) { (cellW * maxCols).toDp() }

        Box(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(hScroll)
                    .padding(horizontal = horizontalPadDp, vertical = 8.dp)
            ) {
                for (segment in segments) {
                    when (segment) {
                        is AnsiSegment.TextLines -> {
                            AnsiLinesCanvas(
                                lines = segment.lines,
                                cellW = cellW,
                                cellH = cellH,
                                totalCols = maxCols
                            )
                        }

                        is AnsiSegment.Link -> {
                            Text(
                                text = segment.url,
                                color = NuPttLinkBlue,
                                fontFamily = FontFamily.Monospace,
                                fontSize = with(density) { (cellW * 1.65f).toSp() },
                                softWrap = false,
                                maxLines = 1,
                                textDecoration = TextDecoration.Underline,
                                modifier = Modifier
                                    .clickable {
                                        runCatching {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(segment.url)))
                                        }
                                    }
                                    .padding(vertical = 2.dp)
                            )
                        }

                        is AnsiSegment.Image -> {
                            InlineCompressedImage(
                                thumbnailUrl = segment.thumbnailUrl,
                                originalUrl = segment.originalUrl,
                                onOpenOriginal = onOpenFullscreenImage,
                                modifier = Modifier
                                    .width(contentWidthDp.coerceAtMost(420.dp))
                                    .padding(vertical = 6.dp)
                            )
                        }

                        is AnsiSegment.Youtube -> {
                            YoutubeStaticPreviewCard(
                                thumbnailUrl = segment.thumbnailUrl,
                                onOpenVideo = {
                                    runCatching {
                                        context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(segment.watchUrl)))
                                    }
                                },
                                modifier = Modifier
                                    .width(contentWidthDp.coerceAtMost(420.dp))
                                    .padding(vertical = 6.dp)
                            )
                        }
                    }
                }
            }

            // Subtle zoom pill when zoomed in so user can tap once to reset to fit-80-cols
            if (zoomScale > 1.05f) {
                val pct = (zoomScale * 100).toInt()
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(8.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color.Black.copy(alpha = 0.72f))
                        .clickable {
                            zoomScale = 1f
                            scope.launch { hScroll.scrollTo(0) }
                        }
                        .padding(horizontal = 9.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "$pct% · 重設",
                        color = Color.White,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium
                    )
                }
            }
        }
    }
}

private sealed interface AnsiSegment {
    data class TextLines(val lines: List<ArticleBlock.TextLine>) : AnsiSegment
    data class Link(val url: String) : AnsiSegment
    data class Image(val originalUrl: String, val thumbnailUrl: String) : AnsiSegment
    data class Youtube(val watchUrl: String, val thumbnailUrl: String) : AnsiSegment
}

private fun groupAnsiSegments(blocks: List<ArticleBlock>): List<AnsiSegment> {
    val result = mutableListOf<AnsiSegment>()
    val pendingLines = mutableListOf<ArticleBlock.TextLine>()

    fun flush() {
        if (pendingLines.isNotEmpty()) {
            result.add(AnsiSegment.TextLines(pendingLines.toList()))
            pendingLines.clear()
        }
    }

    for (block in blocks) {
        when (block) {
            is ArticleBlock.TextLine -> pendingLines.add(block)
            is ArticleBlock.ExternalLink -> {
                flush()
                result.add(AnsiSegment.Link(block.url))
            }
            is ArticleBlock.InlineImage -> {
                flush()
                result.add(AnsiSegment.Image(block.originalUrl, block.thumbnailUrl))
            }
            is ArticleBlock.YoutubePreview -> {
                flush()
                result.add(AnsiSegment.Youtube(block.watchUrl, block.thumbnailUrl))
            }
        }
    }
    flush()
    return result
}

@Composable
private fun AnsiLinesCanvas(
    lines: List<ArticleBlock.TextLine>,
    cellW: Float,
    cellH: Float,
    totalCols: Int
) {
    val density = LocalDensity.current
    val textMeasurer = rememberTextMeasurer()

    val canvasWidthDp = with(density) { (cellW * totalCols).toDp() }
    val canvasHeightDp = with(density) { (cellH * lines.size).toDp() }
    val fontSizeSp = with(density) { (cellH * 0.78f).toSp() }

    if (lines.isEmpty()) {
        Spacer(Modifier.height(4.dp))
        return
    }

    Canvas(
        modifier = Modifier
            .width(canvasWidthDp)
            .height(canvasHeightDp)
    ) {
        // Tiny overlap (0.5px) removes anti-aliasing hairline seams between adjacent block glyphs
        val seam = 0.55f

        for ((rowIdx, line) in lines.withIndex()) {
            val top = rowIdx * cellH
            var col = 0

            val spans = if (line.spans.isNotEmpty()) {
                line.spans
            } else {
                listOf(
                    AnsiSpan(
                        text = line.text,
                        fgCode = if (line.isQuote) 32 else null,
                        isBright = false
                    )
                )
            }

            for (span in spans) {
                val color = resolveAnsiColor(span)
                val fontWeight = if (span.isBright) FontWeight.SemiBold else FontWeight.Normal

                var i = 0
                val text = span.text
                while (i < text.length) {
                    val cp = text.codePointAt(i)
                    val charCount = Character.charCount(cp)
                    val ch = text[i]
                    val widthCols = if (charCount == 1) charDisplayWidth(ch) else 2

                    val x = col * cellW
                    val w = widthCols * cellW

                    if (charCount == 1 && drawVectorAnsiGlyph(ch, x, top, w, cellH, seam, color)) {
                        col += widthCols
                        i += charCount
                        continue
                    }

                    // Batch consecutive plain ASCII/CJK characters inside the same span for fast text drawing
                    if (ch != ' ') {
                        val glyphStr = text.substring(i, i + charCount)
                        val measured = textMeasurer.measure(
                            text = glyphStr,
                            style = TextStyle(
                                color = color,
                                fontFamily = FontFamily.Monospace,
                                fontSize = fontSizeSp,
                                fontWeight = fontWeight
                            ),
                            maxLines = 1,
                            softWrap = false
                        )
                        val yOffset = top + (cellH - measured.size.height) / 2f
                        drawText(
                            textLayoutResult = measured,
                            topLeft = Offset(x, yOffset)
                        )
                    }

                    col += widthCols
                    i += charCount
                }
            }
        }
    }
}

private fun resolveAnsiColor(span: AnsiSpan): Color {
    return when (span.fgCode) {
        31 -> if (span.isBright) Color(0xFFFF5252) else Color(0xFFD32F2F)
        32 -> if (span.isBright) Color(0xFF69F0AE) else Color(0xFF4CAF50)
        33 -> if (span.isBright) Color(0xFFFFEB3B) else Color(0xFFFBC02D)
        34 -> if (span.isBright) Color(0xFF64B5F6) else Color(0xFF42A5F5)
        35 -> if (span.isBright) Color(0xFFEA80FC) else Color(0xFFBA68C8)
        36 -> if (span.isBright) Color(0xFF4DD0E1) else Color(0xFF26C6DA)
        30 -> Color(0xFF9E9E9E)
        else -> if (span.isBright) Color.White else NuPttTextPrimary
    }
}

/**
 * Draws PTT block, triangle, diagonal, and box-drawing glyphs as exact edge-to-edge vectors
 * so ANSI banners like `HAWKS VS SPURS` render seamlessly with zero gaps.
 */
private fun DrawScope.drawVectorAnsiGlyph(
    ch: Char,
    x: Float,
    y: Float,
    w: Float,
    h: Float,
    seam: Float,
    color: Color
): Boolean {
    val l = x - seam * 0.5f
    val t = y - seam * 0.5f
    val fw = w + seam
    val fh = h + seam
    val strokeW = (minOf(w, h) * 0.12f).coerceAtLeast(1f)
    val midX = x + w / 2f
    val midY = y + h / 2f

    when (ch) {
        '█' -> drawRect(color, Offset(l, t), Size(fw, fh))
        '▀' -> drawRect(color, Offset(l, t), Size(fw, h * 0.5f + seam))
        '▄' -> drawRect(color, Offset(l, y + h * 0.5f - seam * 0.5f), Size(fw, h * 0.5f + seam))
        '▁' -> drawRect(color, Offset(l, y + h * 7f / 8f - seam * 0.5f), Size(fw, h / 8f + seam))
        '▂' -> drawRect(color, Offset(l, y + h * 6f / 8f - seam * 0.5f), Size(fw, h * 2f / 8f + seam))
        '▃' -> drawRect(color, Offset(l, y + h * 5f / 8f - seam * 0.5f), Size(fw, h * 3f / 8f + seam))
        '▅' -> drawRect(color, Offset(l, y + h * 3f / 8f - seam * 0.5f), Size(fw, h * 5f / 8f + seam))
        '▆' -> drawRect(color, Offset(l, y + h * 2f / 8f - seam * 0.5f), Size(fw, h * 6f / 8f + seam))
        '▇' -> drawRect(color, Offset(l, y + h * 1f / 8f - seam * 0.5f), Size(fw, h * 7f / 8f + seam))
        '▉' -> drawRect(color, Offset(l, t), Size(w * 7f / 8f + seam, fh))
        '▊' -> drawRect(color, Offset(l, t), Size(w * 6f / 8f + seam, fh))
        '▋' -> drawRect(color, Offset(l, t), Size(w * 5f / 8f + seam, fh))
        '▌' -> drawRect(color, Offset(l, t), Size(w * 4f / 8f + seam, fh))
        '▍' -> drawRect(color, Offset(l, t), Size(w * 3f / 8f + seam, fh))
        '▎' -> drawRect(color, Offset(l, t), Size(w * 2f / 8f + seam, fh))
        '▏' -> drawRect(color, Offset(l, t), Size(w * 1f / 8f + seam, fh))
        '▓' -> drawRect(color.copy(alpha = 0.78f), Offset(l, t), Size(fw, fh))
        '▒' -> drawRect(color.copy(alpha = 0.50f), Offset(l, t), Size(fw, fh))
        '░' -> drawRect(color.copy(alpha = 0.25f), Offset(l, t), Size(fw, fh))

        // Triangles used heavily in PTT NBA/C_Chat ANSI art
        '◢' -> drawPath(
            Path().apply {
                moveTo(x + w + seam * 0.5f, y - seam * 0.5f)
                lineTo(x + w + seam * 0.5f, y + h + seam * 0.5f)
                lineTo(x - seam * 0.5f, y + h + seam * 0.5f)
                close()
            },
            color = color
        )
        '◣' -> drawPath(
            Path().apply {
                moveTo(x - seam * 0.5f, y - seam * 0.5f)
                lineTo(x + w + seam * 0.5f, y + h + seam * 0.5f)
                lineTo(x - seam * 0.5f, y + h + seam * 0.5f)
                close()
            },
            color = color
        )
        '◤' -> drawPath(
            Path().apply {
                moveTo(x - seam * 0.5f, y - seam * 0.5f)
                lineTo(x + w + seam * 0.5f, y - seam * 0.5f)
                lineTo(x - seam * 0.5f, y + h + seam * 0.5f)
                close()
            },
            color = color
        )
        '◥' -> drawPath(
            Path().apply {
                moveTo(x - seam * 0.5f, y - seam * 0.5f)
                lineTo(x + w + seam * 0.5f, y - seam * 0.5f)
                lineTo(x + w + seam * 0.5f, y + h + seam * 0.5f)
                close()
            },
            color = color
        )

        // Diagonals
        '╱' -> drawLine(color, Offset(x, y + h), Offset(x + w, y), strokeWidth = strokeW)
        '╲' -> drawLine(color, Offset(x, y), Offset(x + w, y + h), strokeWidth = strokeW)
        '╳' -> {
            drawLine(color, Offset(x, y), Offset(x + w, y + h), strokeWidth = strokeW)
            drawLine(color, Offset(x, y + h), Offset(x + w, y), strokeWidth = strokeW)
        }

        // Box-drawing lines
        '─' -> drawLine(color, Offset(l, midY), Offset(l + fw, midY), strokeWidth = strokeW)
        '│' -> drawLine(color, Offset(midX, t), Offset(midX, t + fh), strokeWidth = strokeW)
        '┌', '╭' -> {
            drawLine(color, Offset(midX, midY), Offset(l + fw, midY), strokeWidth = strokeW)
            drawLine(color, Offset(midX, midY), Offset(midX, t + fh), strokeWidth = strokeW)
        }
        '┐', '╮' -> {
            drawLine(color, Offset(l, midY), Offset(midX, midY), strokeWidth = strokeW)
            drawLine(color, Offset(midX, midY), Offset(midX, t + fh), strokeWidth = strokeW)
        }
        '└', '╰' -> {
            drawLine(color, Offset(midX, t), Offset(midX, midY), strokeWidth = strokeW)
            drawLine(color, Offset(midX, midY), Offset(l + fw, midY), strokeWidth = strokeW)
        }
        '┘', '╯' -> {
            drawLine(color, Offset(midX, t), Offset(midX, midY), strokeWidth = strokeW)
            drawLine(color, Offset(l, midY), Offset(midX, midY), strokeWidth = strokeW)
        }
        '├' -> {
            drawLine(color, Offset(midX, t), Offset(midX, t + fh), strokeWidth = strokeW)
            drawLine(color, Offset(midX, midY), Offset(l + fw, midY), strokeWidth = strokeW)
        }
        '┤' -> {
            drawLine(color, Offset(midX, t), Offset(midX, t + fh), strokeWidth = strokeW)
            drawLine(color, Offset(l, midY), Offset(midX, midY), strokeWidth = strokeW)
        }
        '┬' -> {
            drawLine(color, Offset(l, midY), Offset(l + fw, midY), strokeWidth = strokeW)
            drawLine(color, Offset(midX, midY), Offset(midX, t + fh), strokeWidth = strokeW)
        }
        '┴' -> {
            drawLine(color, Offset(l, midY), Offset(l + fw, midY), strokeWidth = strokeW)
            drawLine(color, Offset(midX, t), Offset(midX, midY), strokeWidth = strokeW)
        }
        '┼' -> {
            drawLine(color, Offset(l, midY), Offset(l + fw, midY), strokeWidth = strokeW)
            drawLine(color, Offset(midX, t), Offset(midX, t + fh), strokeWidth = strokeW)
        }
        '═' -> {
            val gap = strokeW * 1.4f
            drawLine(color, Offset(l, midY - gap), Offset(l + fw, midY - gap), strokeWidth = strokeW * 0.8f)
            drawLine(color, Offset(l, midY + gap), Offset(l + fw, midY + gap), strokeWidth = strokeW * 0.8f)
        }
        '║' -> {
            val gap = strokeW * 1.4f
            drawLine(color, Offset(midX - gap, t), Offset(midX - gap, t + fh), strokeWidth = strokeW * 0.8f)
            drawLine(color, Offset(midX + gap, t), Offset(midX + gap, t + fh), strokeWidth = strokeW * 0.8f)
        }
        else -> return false
    }
    return true
}

internal fun charDisplayWidth(ch: Char): Int {
    val code = ch.code
    if (code < 0x80) return 1
    // Box-drawing / block / triangle / diagonal chars in PTT Big5 are 2 columns wide
    if (code in 0x2500..0x259F || code in 0x25E2..0x25E5 || ch == '╱' || ch == '╲' || ch == '╳') {
        return 2
    }
    return 2
}

internal fun measureLineCols(text: String): Int {
    var cols = 0
    var i = 0
    while (i < text.length) {
        val cp = text.codePointAt(i)
        val count = Character.charCount(cp)
        cols += if (count == 1) charDisplayWidth(text[i]) else 2
        i += count
    }
    return cols
}
