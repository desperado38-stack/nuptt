package com.nuptt.app

import com.nuptt.app.data.PttDualChannelMerger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.TreeMap

class PttDualChannelMergerLongArticleTest {

    @Test
    fun parseReaderStatus_handlesFourDigitLineNumbersAndFullwidthTilde() {
        val status = PttDualChannelMerger.parseReaderStatus(
            " 瀏覽 第 68/72 頁 (95%)  目前顯示: 第 1400~1422 行"
        )
        assertNotNull(status)
        assertEquals(68, status!!.currentPage)
        assertEquals(72, status.totalPages)
        assertEquals(95, status.percent)
        assertEquals(1400, status.startLine)
        assertEquals(1422, status.endLine)
        assertFalse(status.isFallbackPct)

        val fullwidth = PttDualChannelMerger.parseReaderStatus(
            " 瀏覽 第 100/100 頁 (100%) 目前顯示: 第 1,420～1,442 行"
        )
        assertNotNull(fullwidth)
        assertEquals(1420, fullwidth!!.startLine)
        assertEquals(1442, fullwidth.endLine)
        assertFalse(fullwidth.isFallbackPct)
    }

    @Test
    fun parseReaderStatus_fallsBackToLineRangeWhenPageInfoTruncated() {
        val status = PttDualChannelMerger.parseReaderStatus(
            " (100%) 目前顯示: 第 1410~1432 行"
        )
        assertNotNull(status)
        assertEquals(100, status!!.percent)
        assertEquals(1410, status.startLine)
        assertEquals(1432, status.endLine)
        assertFalse(status.isFallbackPct)

        // Exact pmore.c line 2419 output when allpages == -1 on huge Live threads:
        val pmoreNoTotal = PttDualChannelMerger.parseReaderStatus(
            "  瀏覽 第 1 頁 (  1%)  目前顯示: 第 01~23 行"
        )
        assertNotNull(pmoreNoTotal)
        assertEquals(1, pmoreNoTotal!!.currentPage)
        assertEquals(1, pmoreNoTotal.percent)
        assertTrue("Expected estimated totalPages > 40, got ${pmoreNoTotal.totalPages}", pmoreNoTotal.totalPages > 40)
        assertFalse(pmoreNoTotal.isFallbackPct)
    }

    @Test
    fun captureReaderViewport_percentageOnlyFallbackDoesNotOverwriteExistingHeadLines() {
        val lineMap = TreeMap<Int, String>()
        val headScreen = buildString {
            appendLine(" 作者  kira1211  看板  j-popstation")
            appendLine(" 標題  [Live] 紅白歌合戰")
            appendLine(" 時間  Thu Dec 31 21:38:00 2026")
            appendLine("────────────────────────────────────")
            appendLine("推 user1: first push 12/31 21:38")
            append(" 瀏覽 第 1/70 頁 (1%) 目前顯示: 第 1~5 行")
        }
        val firstStatus = PttDualChannelMerger.captureReaderViewport(headScreen, lineMap)
        assertNotNull(firstStatus)
        assertTrue(lineMap.values.any { it.contains("first push") })

        val tailFallbackScreen = buildString {
            appendLine("推 user999: newest tail push 12/31 23:14")
            append(" (100%)")
        }
        val tailStatus = PttDualChannelMerger.captureReaderViewport(tailFallbackScreen, lineMap)
        assertNotNull(tailStatus)
        assertTrue(tailStatus!!.isFallbackPct)
        assertTrue(lineMap.values.any { it.contains("first push") })
        assertTrue(lineMap.values.any { it.contains("newest tail push") })
    }
}
