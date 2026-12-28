package com.nuptt.app

import com.nuptt.app.data.bbs.BbsWaterballHelpers
import com.nuptt.app.model.WaterballType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BbsWaterballHelpersTest {

    @Test
    fun parseWaterballScreens_parsesSentAndReceivedAndMergedLines() {
        val page1 = """
            ★catmayor 在嗎？晚點一起看直播 [12/28/2026 19:20:01]
            To catmayor: 好啊！我先去買個宵夜，
            等等七點半上線跟你會合 [12/28/2026 19:21:15]
             瀏覽 第 1/2 頁 (50%)
        """.trimIndent()
        val page2 = """
            ★diner_kai 幫我也帶一份拉麵謝謝 [12/28/2026 19:22:00]
             瀏覽 第 2/2 頁 (100%)
        """.trimIndent()

        val items = BbsWaterballHelpers.parseWaterballScreens(listOf(page1, page2))
        assertEquals(3, items.size)

        assertEquals(WaterballType.CATCH, items[0].type)
        assertEquals("catmayor", items[0].targetId)
        assertEquals("在嗎？晚點一起看直播", items[0].content)
        assertEquals("12/28/2026 19:20:01", items[0].dateText)

        assertEquals(WaterballType.SEND, items[1].type)
        assertEquals("catmayor", items[1].targetId)
        assertEquals("好啊！我先去買個宵夜，等等七點半上線跟你會合", items[1].content)
        assertEquals("12/28/2026 19:21:15", items[1].dateText)

        assertEquals(WaterballType.CATCH, items[2].type)
        assertEquals("diner_kai", items[2].targetId)
        assertEquals("幫我也帶一份拉麵謝謝", items[2].content)
    }

    @Test
    fun computeBatchFingerprint_isOrderIndependent() {
        val a = BbsWaterballHelpers.parseWaterballScreens(
            listOf(
                "★alice hello [12/28/2026 10:00:00]\nTo bob: hi [12/28/2026 10:01:00]"
            )
        )
        val b = BbsWaterballHelpers.parseWaterballScreens(
            listOf(
                "To bob: hi [12/28/2026 10:01:00]\n★alice hello [12/28/2026 10:00:00]"
            )
        )
        val c = BbsWaterballHelpers.parseWaterballScreens(
            listOf(
                "★alice hello2 [12/28/2026 10:00:00]\nTo bob: hi [12/28/2026 10:01:00]"
            )
        )
        assertEquals(
            BbsWaterballHelpers.computeBatchFingerprint(a),
            BbsWaterballHelpers.computeBatchFingerprint(b)
        )
        assertNotEquals(
            BbsWaterballHelpers.computeBatchFingerprint(a),
            BbsWaterballHelpers.computeBatchFingerprint(c)
        )
    }

    @Test
    fun screenDetectionHelpers_matchPttMarkers() {
        assertTrue(BbsWaterballHelpers.isNoWaterballRecordScreen("◆ 暫無訊息記錄"))
        assertTrue(BbsWaterballHelpers.isInWaterballList("...\n 瀏覽 第 1/3 頁 (33%)"))
        assertFalse(BbsWaterballHelpers.isWaterballListEnd("...\n 瀏覽 第 1/3 頁 (33%)"))
        assertTrue(BbsWaterballHelpers.isWaterballListEnd("...\n 瀏覽 第 3/3 頁 (100%)"))
        assertTrue(BbsWaterballHelpers.isWaterballPostActionPrompt("清除(C) 存入信箱(M) 保留(R)"))
        assertTrue(BbsWaterballHelpers.isWaterballCleanupPrompt("確定清除？ (y/N)"))
        assertTrue(BbsWaterballHelpers.isPagerClosedPrompt("您的呼叫器目前設定為關閉，要打開嗎？"))
        assertTrue(BbsWaterballHelpers.isPagerClosedPrompt("您的呼叫器目前設定為關閉。要打開它嗎?[Y/n]:"))
        assertTrue(BbsWaterballHelpers.isFriendOnlyUserList("線上使用者列表 - 好友名單"))
        assertTrue(BbsWaterballHelpers.isThrowWaterballPrompt("丟 SYSOP 水球：", "sysop"))
        assertTrue(BbsWaterballHelpers.isThrowWaterballPrompt("傳給SYSOP: ", "sysop"))
        assertFalse(BbsWaterballHelpers.isThrowWaterballPrompt("傳給OTHER: ", "sysop"))
        assertTrue(BbsWaterballHelpers.isVerifySendPrompt("傳給SYSOP: hi [Y/n]: "))
        assertTrue(BbsWaterballHelpers.isTargetUnavailableText("對方不在線上"))
        assertTrue(BbsWaterballHelpers.isTargetUnavailableText("對方關掉呼叫器了"))
        assertTrue(BbsWaterballHelpers.isTargetUnavailableText("對方只接受好友的呼叫"))
        assertTrue(BbsWaterballHelpers.isTargetUnavailableText("人家在忙啦"))
        assertFalse(BbsWaterballHelpers.isOnlineUserListScreen("線上使用者列表\n找人聊聊\n多人聊天室"))
        assertTrue(BbsWaterballHelpers.isOnlineUserListScreen("編號  使用者代號  目前動態  發呆"))
        assertEquals(
            "第一行 | 最後一行",
            BbsWaterballHelpers.summarizeScreenForError("  第一行  \n\n  中間  \n  最後一行  ")
        )
    }

    @Test
    fun sanitizeWaterballContent_stripsNewlinesAndClampsBig5Bytes() {
        val cleaned = BbsWaterballHelpers.sanitizeWaterballContent("哈囉\n世界\t！", maxBytes = 50)
        assertEquals("哈囉 世界 ！", cleaned)

        val longText = "測試".repeat(30) // 120 Big5 bytes
        val clamped = BbsWaterballHelpers.sanitizeWaterballContent(longText, maxBytes = 50)
        assertTrue(BbsWaterballHelpers.big5ByteLength(clamped) <= 50)
        assertTrue(clamped.isNotEmpty())
    }
}
