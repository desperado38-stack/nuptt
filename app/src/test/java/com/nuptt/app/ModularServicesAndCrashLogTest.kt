package com.nuptt.app

import com.nuptt.app.data.CrashLogStore
import com.nuptt.app.data.bbs.BbsArticleService
import com.nuptt.app.data.bbs.BbsAuthService
import com.nuptt.app.model.ArticleDetail
import com.nuptt.app.model.HotRankingMode
import com.nuptt.app.model.PushComment
import com.nuptt.app.ui.coordinator.ArticleSyncCoordinator
import com.nuptt.app.ui.coordinator.HotFeedCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModularServicesAndCrashLogTest {

    @Test
    fun bbsAuthService_classifiesLoginPromptsAndCooldownAccurately() {
        assertEquals(
            BbsAuthService.LoginScreenState.MainMenu,
            BbsAuthService.classifyPostPasswordScreen("【主功能表】 批踢踢實業坊")
        )
        assertEquals(
            BbsAuthService.LoginScreenState.DuplicateLoginPrompt,
            BbsAuthService.classifyPostPasswordScreen("您想刪除其他重複登入的連線嗎")
        )
        assertEquals(
            BbsAuthService.LoginScreenState.WrongPassword,
            BbsAuthService.classifyPostPasswordScreen("密碼不對或無此帳號")
        )
        assertEquals(
            BbsAuthService.LoginScreenState.FailedLoginAttemptsPrompt,
            BbsAuthService.classifyPostPasswordScreen("您要刪除以上錯誤嘗試的記錄嗎")
        )
        assertEquals(
            BbsAuthService.LoginScreenState.PressAnyKey,
            BbsAuthService.classifyPostPasswordScreen("◆ 請按任意鍵繼續")
        )

        assertTrue(BbsAuthService.isInCooldown(cooldownUntilMs = 10_000L, nowMs = 5_000L))
        assertFalse(BbsAuthService.isInCooldown(cooldownUntilMs = 10_000L, nowMs = 10_000L))
        assertEquals(5L, BbsAuthService.remainingCooldownSeconds(cooldownUntilMs = 10_000L, nowMs = 5_000L))
    }

    @Test
    fun bbsArticleService_parsesConfirmAndRestrictionErrorsSafely() {
        val deleteScreen = "標題：[問卦] 測試\n確定刪除(Y/N)?[n]\n文章列表  (^P)發表 (y)回應 (X)推文"
        assertTrue(BbsArticleService.isDeleteArticleConfirmPrompt(deleteScreen))

        val editTitleScreen = "請輸入新標題：\n文章列表  (^P)發表 (y)回應 (X)推文"
        assertTrue(BbsArticleService.isEditTitleInputPrompt(editTitleScreen))

        // Boxed post_note rules must NOT trigger restriction errors
        val boxedRule = "│ 禁止發表政治文，違者水桶 │"
        assertNull(
            BbsArticleService.extractPostRestrictionError(
                screenText = boxedRule,
                isCategoryOrTitlePrompt = false,
                isEditor = false
            )
        )

        val realError = "◆ 未達看板發文門檻 請按任意鍵繼續"
        val err = BbsArticleService.extractPostRestrictionError(
            screenText = realError,
            isCategoryOrTitlePrompt = false,
            isEditor = false
        )
        assertNotNull(err)
        assertTrue(err!!.contains("未達看板發文門檻"))
    }

    @Test
    fun hotFeedCoordinator_evaluatesCacheFreshness() {
        val now = 1_000_000L
        assertTrue(HotFeedCoordinator.isCacheStale(savedAtMillis = 0L, rankingMode = HotRankingMode.UNIFIED, nowMillis = now))
        assertFalse(
            HotFeedCoordinator.isCacheStale(
                savedAtMillis = now - 30_000L,
                rankingMode = HotRankingMode.UNIFIED,
                nowMillis = now
            )
        )
        assertTrue(
            HotFeedCoordinator.isCacheStale(
                savedAtMillis = now - 120_000L,
                rankingMode = HotRankingMode.UNIFIED,
                nowMillis = now
            )
        )
    }

    @Test
    fun articleSyncCoordinator_excludesGapMarkersFromDelta() {
        val prev = ArticleDetail(
            id = "M.1",
            aid = "#1",
            board = "Gossiping",
            boardLabel = "八卦",
            title = "Test",
            author = "a",
            authorId = "a",
            postTime = "",
            url = "https://www.ptt.cc/bbs/Gossiping/M.1.html",
            blocks = emptyList(),
            pushes = listOf(
                PushComment(1, "推", "u1", "hi", "1/01 10:00"),
                PushComment(0, "…", "", "中間略過未載入推文", "", isGapMarker = true)
            ),
            originLines = emptyList()
        )
        val next = prev.copy(
            pushes = prev.pushes + listOf(
                PushComment(0, "推", "u2", "new1", "1/01 10:01"),
                PushComment(0, "推", "u3", "new2", "1/01 10:02")
            )
        )
        assertEquals(2, ArticleSyncCoordinator.computeNewPushDelta(prev, next))
        assertEquals(3, ArticleSyncCoordinator.countRealPushes(next.pushes))
    }

    @Test
    fun crashLogStore_formatsAndCapsSize() {
        val entry = CrashLogStore.formatEntry(
            threadName = "main",
            throwable = IllegalStateException("boom"),
            timestampMs = 1_767_225_600_000L
        )
        assertTrue(entry.contains("thread=main"))
        assertTrue(entry.contains("IllegalStateException: boom"))

        val huge = (1..200).joinToString("\n") { "line-$it-" + "x".repeat(50) }
        val trimmed = CrashLogStore.trimToMaxBytes(huge, maxBytes = 1024)
        assertTrue(trimmed.toByteArray(Charsets.UTF_8).size <= 1024)
        assertTrue(trimmed.contains("line-200"))
    }
}
