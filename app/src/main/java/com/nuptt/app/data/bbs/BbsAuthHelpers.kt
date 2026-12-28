package com.nuptt.app.data.bbs

import com.nuptt.app.data.PttLoginBlockInfo
import com.nuptt.app.data.PttProtocolGuards

/**
 * Auth-domain helpers extracted from `PttBbsSessionClient` so login prompt checks,
 * duplicate-login prompts, and DDoS/BOT cooldown detection live in one focused module.
 */
object BbsAuthHelpers {

    fun isMainMenuScreen(screenText: String): Boolean {
        return screenText.contains("【主功能表】") ||
            screenText.contains("主功能表") ||
            screenText.contains("(F)avorite")
    }

    fun isDuplicateLoginPrompt(screenText: String): Boolean {
        return screenText.contains("您想刪除其他重複登入") ||
            screenText.contains("刪除其他重複登入的連線")
    }

    fun isWrongPasswordScreen(screenText: String): Boolean {
        return screenText.contains("密碼不對") || screenText.contains("密碼錯誤")
    }

    fun detectLoginBlock(screenText: String): PttLoginBlockInfo? {
        return PttProtocolGuards.detectPttLoginBlock(screenText)
    }
}
