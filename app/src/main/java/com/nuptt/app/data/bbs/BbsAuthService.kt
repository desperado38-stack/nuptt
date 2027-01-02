package com.nuptt.app.data.bbs

import com.nuptt.app.data.PttProtocolGuards
import kotlinx.coroutines.delay
import java.io.IOException

/**
 * PTT authentication prompt state machine and live WebSocket login driver
 * (`wss://ws.ptt.cc/bbs` -> `【主功能表】`).
 */
object BbsAuthService {

    sealed interface LoginScreenState {
        data object MainMenu : LoginScreenState
        data object DuplicateLoginPrompt : LoginScreenState
        data object WrongPassword : LoginScreenState
        data object FailedLoginAttemptsPrompt : LoginScreenState
        data object PressAnyKey : LoginScreenState
        data class Blocked(val message: String, val cooldownMs: Long) : LoginScreenState
        data object Other : LoginScreenState
    }

    sealed interface LoginStepDecision {
        data object ReachedMainMenu : LoginStepDecision
        data object WaitMore : LoginStepDecision
        data class Send(val keys: String) : LoginStepDecision
        data class Fail(val error: Exception) : LoginStepDecision
    }

    fun classifyPostPasswordScreen(screenText: String): LoginScreenState {
        PttProtocolGuards.detectPttLoginBlock(screenText)?.let { info ->
            return LoginScreenState.Blocked(message = info.message, cooldownMs = info.cooldownMs)
        }
        return when {
            screenText.contains("密碼不對") || screenText.contains("密碼錯誤") ||
                screenText.contains("無此代號") || screenText.contains("請重新輸入") ->
                LoginScreenState.WrongPassword
            screenText.contains("【主功能表】") || screenText.contains("主功能表") ||
                screenText.contains("(F)avorite") || screenText.contains("人, 我是") ->
                LoginScreenState.MainMenu
            screenText.contains("您想刪除其他重複登入") || screenText.contains("刪除其他重複登入的連線") ->
                LoginScreenState.DuplicateLoginPrompt
            screenText.contains("您要刪除以上錯誤嘗試的記錄嗎") || screenText.contains("錯誤嘗試") ->
                LoginScreenState.FailedLoginAttemptsPrompt
            screenText.contains("請按任意鍵") || screenText.contains("按任意鍵") ->
                LoginScreenState.PressAnyKey
            else -> LoginScreenState.Other
        }
    }

    /**
     * Complete PTT login prompt state machine matching `PyPtt/_api_loginout.py` and `ptt/pttbbs/mbbsd/mbbsd.c`.
     * Handles crash-recovery draft (`有一篇文章尚未完成` -> `Q\r`), temp buffer (`請選擇暫存檔`),
     * bad-login logs, duplicate logins, full-mailbox redirects, 2FA, and welcome notices.
     */
    fun resolveLoginStepDecision(
        screenText: String,
        allowKickDuplicate: Boolean
    ): LoginStepDecision {
        return when {
            screenText.contains("密碼不對") || screenText.contains("無此代號") || screenText.contains("請重新輸入") -> {
                LoginStepDecision.Fail(IllegalArgumentException("PTT 帳號或密碼錯誤"))
            }
            screenText.contains("兩階段") || screenText.contains("2FA") -> {
                LoginStepDecision.Fail(IllegalStateException("此帳號開啟了新 IP 兩階段驗證 (2FA)，請先登入一次認證該網路"))
            }
            screenText.contains("請重新設定您的聯絡信箱") -> {
                LoginStepDecision.Fail(IllegalStateException("PTT 要求您先重新設定聯絡信箱，請先至網頁終端完成設定"))
            }
            screenText.contains("只能使用安全連線") -> {
                LoginStepDecision.Fail(IllegalStateException("此帳號限制安全連線，請確認 PTT 安全設定"))
            }
            screenText.contains("請勿頻繁登入") || screenText.contains("系統過載") -> {
                LoginStepDecision.Fail(IOException("PTT 提示系統忙碌或頻繁登入，請稍候幾秒再試"))
            }
            // Crash-recovery draft prompt MUST be checked BEFORE generic catch-all & main menu!
            screenText.contains("有一篇文章尚未完成") -> {
                LoginStepDecision.Send("Q\r")
            }
            screenText.contains("請選擇暫存檔") -> {
                LoginStepDecision.Send("\r")
            }
            screenText.contains("主功能表") || screenText.contains("人, 我是") -> {
                LoginStepDecision.ReachedMainMenu
            }
            screenText.contains("您想刪除其他重複登入的連線嗎") ||
                screenText.contains("重複登入") ||
                screenText.contains("過多") -> {
                LoginStepDecision.Send(if (allowKickDuplicate) "y\r" else "n\r")
            }
            screenText.contains("您要刪除以上錯誤嘗試的記錄嗎") || screenText.contains("錯誤嘗試") -> {
                LoginStepDecision.Send("y\r")
            }
            screenText.contains("登入太頻繁") -> {
                LoginStepDecision.Send(" ")
            }
            screenText.contains("您確定要填寫註冊單嗎") -> {
                LoginStepDecision.Send("\r\r\r")
            }
            screenText.contains("以上資料是否正確") -> {
                LoginStepDecision.Send("y\r")
            }
            screenText.contains("註冊申請單尚在處理中") -> {
                LoginStepDecision.Send("\r")
            }
            screenText.contains("【郵件選單】") ||
                screenText.contains("【看板列表】") ||
                screenText.contains("【分類看板】") ||
                screenText.contains("信 件 標 題") ||
                screenText.contains("信  件  標  題") ||
                screenText.contains("熱門話題") -> {
                LoginStepDecision.Send("\u001B[D\u001B[D")
            }
            screenText.contains("正在更新與同步線上使用者") -> {
                LoginStepDecision.WaitMore
            }
            screenText.contains("任意鍵") -> {
                LoginStepDecision.Send(" ")
            }
            else -> {
                LoginStepDecision.Send(" ")
            }
        }
    }

    suspend fun loginSessionToMenu(
        session: BbsWsSession,
        userId: String,
        password: String,
        allowKickDuplicate: Boolean = false
    ) {
        session.connect()
        val banner = session.waitForAny(
            tokens = listOf("請輸入代號", "guest", "系統過載", "人數過多"),
            afterSequence = 0L,
            timeoutMs = 9000L
        )
        if (banner.contains("系統過載") || banner.contains("人數過多")) {
            throw IOException("PTT 目前系統忙碌或人數過多，請稍候再試")
        }
        if (!banner.contains("請輸入代號") && !banner.contains("guest")) {
            throw IOException("無法連線至 PTT WebSocket 伺服器")
        }

        val seqUser = session.updateSequence()
        session.send("${userId.trim().removeSuffix(",")},\r")
        session.waitForAny(
            tokens = listOf("請輸入您的密碼", "密碼"),
            afterSequence = seqUser,
            timeoutMs = 6500L
        )

        var seqStep = session.updateSequence()
        session.send("$password\r")

        var reachedMenu = false
        for (step in 0 until 16) {
            session.waitForAny(
                tokens = listOf(
                    "密碼不對",
                    "無此代號",
                    "請重新輸入",
                    "請勿頻繁登入",
                    "登入太頻繁",
                    "系統過載",
                    "有一篇文章尚未完成",
                    "請選擇暫存檔",
                    "重複登入",
                    "過多",
                    "兩階段",
                    "2FA",
                    "聯絡信箱",
                    "錯誤嘗試",
                    "註冊申請單",
                    "填寫註冊單",
                    "以上資料是否正確",
                    "請按任意鍵繼續",
                    "任意鍵",
                    "主功能表",
                    "人, 我是",
                    "【郵件選單】",
                    "【看板列表】",
                    "【分類看板】",
                    "信 件 標 題",
                    "信  件  標  題",
                    "熱門話題"
                ),
                afterSequence = seqStep,
                timeoutMs = 5000L
            )
            session.waitForScreenSettled(afterSequence = seqStep, quietMs = 140L, maxWaitMs = 800L)
            val latest = session.snapshot()
            val decision = resolveLoginStepDecision(latest, allowKickDuplicate)

            when (decision) {
                is LoginStepDecision.Fail -> throw decision.error
                LoginStepDecision.ReachedMainMenu -> {
                    reachedMenu = true
                    break
                }
                LoginStepDecision.WaitMore -> {
                    seqStep = session.updateSequence()
                    delay(250)
                }
                is LoginStepDecision.Send -> {
                    seqStep = session.updateSequence()
                    session.send(decision.keys)
                }
            }
        }

        if (!reachedMenu) {
            throw IOException("登入逾時，未進入 PTT 主功能表")
        }
    }

    fun isInCooldown(cooldownUntilMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean =
        nowMs < cooldownUntilMs

    fun remainingCooldownSeconds(cooldownUntilMs: Long, nowMs: Long = System.currentTimeMillis()): Long =
        ((cooldownUntilMs - nowMs) / 1000L).coerceAtLeast(1L)
}
