package com.nuptt.app

import com.nuptt.app.data.bbs.BbsMailService
import com.nuptt.app.model.PttMailSummary
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BbsMailServiceTest {

    @Test
    fun buildMailInboxPage_dedupesAndSortsNewestFirst() {
        val page = BbsMailService.buildMailInboxPage(
            collected = listOf(
                PttMailSummary(index = 12, statusFlag = "+", isUnread = true, isReplied = false, isMarked = false, dateText = "1/01", senderId = "alice", title = "A"),
                PttMailSummary(index = 15, statusFlag = "", isUnread = false, isReplied = false, isMarked = false, dateText = "1/02", senderId = "bob", title = "B"),
                PttMailSummary(index = 12, statusFlag = "+", isUnread = true, isReplied = false, isMarked = false, dateText = "1/01", senderId = "alice", title = "A")
            ),
            usedCount = 15,
            maxCount = 200
        )

        assertEquals(listOf(15, 12), page.mails.map { it.index })
        assertEquals(12, page.oldestIndex)
        assertTrue(page.hasMoreOlder)
        assertEquals(15, page.usedCount)
        assertEquals(200, page.maxCount)
    }

    @Test
    fun extractHighlightedMailIndex_readsCursorRowSafely() {
        val screen = """
              10 +  1/01 alice   □ 舊信
            ● 11    1/02 bob     □ 目標信件
        """.trimIndent()
        assertEquals(11, BbsMailService.extractHighlightedMailIndex(screen))
        assertNull(BbsMailService.extractHighlightedMailIndex("  10 +  1/01 alice □ 無游標"))
    }

    @Test
    fun mailGuards_detectPermissionAndProtectionPrompts() {
        assertTrue(BbsMailService.isMailPermissionDenied("◆ 您的帳號權限不足，請先完成認證"))
        assertFalse(BbsMailService.isMailPermissionDenied("收信人：alice"))
        assertTrue(BbsMailService.isMailProtectedFromDelete("此信件已標記，無法刪除！請按任意鍵"))
        assertFalse(BbsMailService.isMailProtectedFromDelete("確定刪除？[y/N]"))
    }
}
