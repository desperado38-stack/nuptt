package com.nuptt.app.data.bbs

/**
 * Pure authentication prompt state classifier extracted from `PttBbsSessionClient`
 * (Phase 1 modularization). Makes the PTT login state machine directly testable.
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

    fun classifyPostPasswordScreen(screenText: String): LoginScreenState {
        BbsAuthHelpers.detectLoginBlock(screenText)?.let { info ->
            return LoginScreenState.Blocked(message = info.message, cooldownMs = info.cooldownMs)
        }
        return when {
            BbsAuthHelpers.isWrongPasswordScreen(screenText) || screenText.contains("無此代號") || screenText.contains("請重新輸入") ->
                LoginScreenState.WrongPassword
            BbsAuthHelpers.isMainMenuScreen(screenText) || screenText.contains("人, 我是") ->
                LoginScreenState.MainMenu
            BbsAuthHelpers.isDuplicateLoginPrompt(screenText) ->
                LoginScreenState.DuplicateLoginPrompt
            screenText.contains("您要刪除以上錯誤嘗試的記錄嗎") || screenText.contains("錯誤嘗試") ->
                LoginScreenState.FailedLoginAttemptsPrompt
            screenText.contains("請按任意鍵") || screenText.contains("按任意鍵") ->
                LoginScreenState.PressAnyKey
            else -> LoginScreenState.Other
        }
    }

    fun isInCooldown(cooldownUntilMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean =
        nowMs < cooldownUntilMs

    fun remainingCooldownSeconds(cooldownUntilMs: Long, nowMs: Long = System.currentTimeMillis()): Long =
        ((cooldownUntilMs - nowMs) / 1000L).coerceAtLeast(1L)
}
