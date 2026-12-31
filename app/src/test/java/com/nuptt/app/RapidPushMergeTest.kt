package com.nuptt.app

import com.nuptt.app.data.PttDualChannelMerger
import com.nuptt.app.model.PushComment
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RapidPushMergeTest {

    private fun push(
        floor: Int,
        tag: String = "推",
        userId: String,
        content: String,
        time: String
    ) = PushComment(
        floor = floor,
        tag = tag,
        userId = userId,
        content = content,
        dateTimeText = time
    )

    @Test
    fun repeatedShortPushes_matchByConsecutiveTwoPushStrongAnchor() {
        val existing = listOf(
            push(1, userId = "alice", content = "推", time = "12/31 23:00"),
            push(2, userId = "bob", content = "推", time = "12/31 23:00"),
            push(3, userId = "alice", content = "推", time = "12/31 23:00")
        )
        val bbsTail = listOf(
            push(0, userId = "alice", content = "推", time = "12/31 23:00"),
            push(0, userId = "bob", content = "推", time = "12/31 23:00"),
            push(0, userId = "alice", content = "推", time = "12/31 23:00"),
            push(0, userId = "carol", content = "笑死", time = "12/31 23:01"),
            push(0, userId = "alice", content = "推", time = "12/31 23:01")
        )

        val (merged, added) = PttDualChannelMerger.mergePushLists(
            webPushes = existing,
            bbsPushes = bbsTail,
            bbsIsCompleteAllPushes = false
        )

        assertEquals(2, added)
        assertEquals(5, merged.size)
        assertEquals(4, merged[3].floor)
        assertEquals("carol", merged[3].userId)
        assertEquals(5, merged[4].floor)
        assertEquals("alice", merged[4].userId)
        assertFalse(merged.any { it.isGapMarker })
    }

    @Test
    fun screenContainsAnchorSequence_detectsConsecutiveAnchorMatch() {
        val existing = listOf(
            push(10, userId = "userA", content = "笑死", time = "12/31 23:10"),
            push(11, userId = "userB", content = "888", time = "12/31 23:10")
        )
        val anchors = PttDualChannelMerger.extractTailAnchorSigs(existing, count = 2)

        val matchingScreen = """
            推 userA       : 笑死                                            12/31 23:10
            推 userB       : 888                                             12/31 23:10
            推 userC       : 新推文                                          12/31 23:11
        """.trimIndent()
        val nonMatchingScreen = """
            推 userB       : 888                                             12/31 23:10
            推 userC       : 新推文                                          12/31 23:11
        """.trimIndent()

        assertTrue(PttDualChannelMerger.screenContainsAnchorSequence(matchingScreen, anchors))
        assertFalse(PttDualChannelMerger.screenContainsAnchorSequence(nonMatchingScreen, anchors))
    }

    @Test
    fun burstExceedingTailWindow_insertsGapMarkerAndZeroFloors() {
        val existing = listOf(
            push(1, userId = "u1", content = "開場", time = "12/31 22:00"),
            push(2, userId = "u2", content = "期待", time = "12/31 22:01")
        )
        val bbsTail = listOf(
            push(0, userId = "u90", content = "爆文第90則", time = "12/31 22:30"),
            push(0, userId = "u91", content = "爆文第91則", time = "12/31 22:31")
        )

        val (merged, added) = PttDualChannelMerger.mergePushLists(
            webPushes = existing,
            bbsPushes = bbsTail,
            bbsIsCompleteAllPushes = false
        )

        assertEquals(2, added)
        assertEquals(5, merged.size)
        assertTrue(merged[2].isGapMarker)
        assertEquals("中間略過未載入推文", merged[2].content)
        assertEquals(0, merged[3].floor)
        assertEquals("u90", merged[3].userId)
        assertEquals(0, merged[4].floor)
        assertEquals("u91", merged[4].userId)
    }
}
