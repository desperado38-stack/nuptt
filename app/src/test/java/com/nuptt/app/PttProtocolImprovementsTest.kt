package com.nuptt.app

import com.nuptt.app.data.AccountVaultCodec
import com.nuptt.app.data.AccountVaultPayload
import com.nuptt.app.data.AnsiBoardModeDetector
import com.nuptt.app.data.BbsOperationQueue
import com.nuptt.app.data.PttLoginBlockKind
import com.nuptt.app.data.PttProtocolGuards
import com.nuptt.app.data.SavePromptFlags
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PttProtocolImprovementsTest {

    @Test
    fun getBottomPromptText_ignoresArticleTitlesInRows3To21() {
        val lines = MutableList(24) { idx ->
            if (idx == 5) "12345 [公告] 水桶 確定 分類 禁止推薦" else ""
        }
        lines[22] = "文章列表 (^P)發表 (y)回應"
        lines[23] = "確定[y/N]:"

        val prompt = PttProtocolGuards.getBottomPromptText(lines)
        assertFalse(prompt.contains("水桶"))
        assertTrue(prompt.contains("確定[y/N]:"))
    }

    @Test
    fun detectPttLoginBlock_parsesDdosBotCooldownAndClamps() {
        val screen = """
            [PTT DDoS/BOT 偵測系統]
            疑似不當連續登入，暫停連線
            約 10 分鐘後恢復
        """.trimIndent()
        val info = PttProtocolGuards.detectPttLoginBlock(screen)
        assertNotNull(info)
        assertEquals(PttLoginBlockKind.DDOS_BOT, info!!.kind)
        assertEquals(10 * 60_000L, info.cooldownMs)

        // Never flags when already on main menu
        assertNull(PttProtocolGuards.detectPttLoginBlock("【主功能表】 (F)avorite"))
    }

    @Test
    fun detectPttLoginBlock_handlesRateLimitOverloadAndMaintenance() {
        assertEquals(
            PttLoginBlockKind.RATE_LIMIT,
            PttProtocolGuards.detectPttLoginBlock("登入太頻繁，請稍後")?.kind
        )
        assertEquals(
            PttLoginBlockKind.OVERLOAD,
            PttProtocolGuards.detectPttLoginBlock("系統過載，請稍候")?.kind
        )
        assertEquals(
            PttLoginBlockKind.MAINTENANCE,
            PttProtocolGuards.detectPttLoginBlock("系統維護中")?.kind
        )
    }

    @Test
    fun big5Limits_truncateAndSplitSafely() {
        assertEquals(4, PttProtocolGuards.big5ByteLength("測試"))
        assertEquals(6, PttProtocolGuards.big5ByteLength("測試ab"))
        assertEquals("測試", PttProtocolGuards.truncateToBig5Bytes("測試一二三", 4))

        val longPush = "這是一段超過三十四個位元組的測試推文內容用來驗證安全分段"
        val segments = PttProtocolGuards.splitPushByBig5Bytes(longPush, maxBytesPerLine = 34)
        assertTrue(segments.size >= 2)
        for (seg in segments) {
            assertTrue("Segment exceeded 34 Big5 bytes: $seg", PttProtocolGuards.big5ByteLength(seg) <= 34)
        }
    }

    @Test
    fun savePromptFlags_resetProperly() {
        val flags = SavePromptFlags()
        flags.sentSave = true
        flags.sentConfirm = true
        flags.reset()
        assertFalse(flags.sentSave)
        assertFalse(flags.sentAnon)
        assertFalse(flags.sentSign)
        assertFalse(flags.sentConfirm)
    }

    @Test
    fun bbsOperationQueue_serializesFifoAndCoalescesConcurrentReads() = runBlocking {
        val queue = BbsOperationQueue()
        val order = mutableListOf<Int>()

        val d1 = async {
            queue.enqueue {
                order.add(1)
                delay(30)
                order.add(2)
            }
        }
        val d2 = async {
            delay(5)
            queue.enqueue {
                order.add(3)
            }
        }
        d1.await()
        d2.await()
        assertEquals(listOf(1, 2, 3), order)

        var executions = 0
        val r1 = async {
            queue.enqueueCoalesced("favorites") {
                executions++
                delay(25)
                "ok"
            }
        }
        val r2 = async {
            queue.enqueueCoalesced("favorites") {
                executions++
                "ok"
            }
        }
        assertEquals("ok", r1.await())
        assertEquals("ok", r2.await())
        assertEquals(1, executions)
    }

    @Test
    fun accountVaultCodec_supportsMultiAccountUpsertDeactivateAndRemove() {
        var vault = AccountVaultPayload()
        vault = AccountVaultCodec.upsertAccount(vault, "alice", "pw1", nowMs = 100)
        vault = AccountVaultCodec.upsertAccount(vault, "bob", "pw2", nowMs = 200)
        assertEquals("bob", vault.activeUsername)
        assertEquals(2, vault.accounts.size)

        val roundTrip = AccountVaultCodec.decode(AccountVaultCodec.encode(vault))
        assertEquals(2, roundTrip.version)
        assertEquals("bob", roundTrip.activeUsername)
        assertEquals(2, roundTrip.accounts.size)

        val loggedOut = AccountVaultCodec.deactivateOnly(roundTrip)
        assertNull(loggedOut.activeUsername)
        assertEquals(2, loggedOut.accounts.size) // Saved list preserved!

        val removed = AccountVaultCodec.removeAccount(loggedOut, "alice")
        assertEquals(1, removed.accounts.size)
        assertEquals("bob", removed.accounts.first().username)
    }

    @Test
    fun ansiBoardModeDetector_detectsBoxDrawingAndIgnoresSignature() {
        val normalPost = """
            今天天氣真好
            去外面散步
            --
            ┌──────────┐
            │ 簽名檔框線 │
            │ 簽名檔框線 │
            └──────────┘
        """.trimIndent()
        assertFalse(AnsiBoardModeDetector.shouldUseBoardMode(normalPost))

        val tablePost = """
            ┌──────────────────────────┐
            │ 球隊       勝   敗   勝率 │
            ├──────────────────────────┤
            │ 湖人       40   20  .667 │
            └──────────────────────────┘
        """.trimIndent()
        assertTrue(AnsiBoardModeDetector.shouldUseBoardMode(tablePost))

        val nbaAnsiArt = """
            ◤╱◤╱ ◢███◣ ◢███◣ ◢███◣
            ◢███◣ ╱╱◢◤ █████ █████
            ◢◤◢◤◢◤ ████████████████████
        """.trimIndent()
        assertTrue(AnsiBoardModeDetector.shouldUseBoardMode(nbaAnsiArt))
    }
}
