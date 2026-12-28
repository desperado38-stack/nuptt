package com.nuptt.app.data.bbs

import com.nuptt.app.model.PushType

/**
 * Article & Push-domain helpers extracted from `PttBbsSessionClient`.
 */
object BbsArticleHelpers {

    private val PUSH_COOLDOWN_SECONDS_REGEX = Regex(
        """(?:請再等|請等待|請等|再等|等待|需等|尚須等待|間隔|還有|剩餘|約)\s*(\d+)\s*秒"""
    )
    private val GENERIC_SECONDS_REGEX = Regex("""(\d+)\s*秒""")

    fun isPushChoicePrompt(bottomLine: String): Boolean {
        return bottomLine.contains("您覺得這篇文章") || bottomLine.contains("值得推薦")
    }

    fun resolvePushChoiceKey(bottomPrompt: String, pushType: PushType): String? {
        val allowsBoo = bottomPrompt.contains("給它噓聲") || bottomPrompt.contains("2.噓")
        return when (pushType) {
            PushType.PUSH -> "1"
            PushType.BOO -> if (allowsBoo) "2" else null
            PushType.ARROW -> if (!allowsBoo && bottomPrompt.contains("2.只")) "2" else "3"
        }
    }

    fun isPushConfirmPrompt(bottomLine: String): Boolean {
        return bottomLine.contains("確定") ||
            bottomLine.contains("[y/n]", ignoreCase = true)
    }

    fun isPushCooldownMessage(message: String): Boolean {
        return message.contains("連續推文") ||
            message.contains("推文間隔") ||
            message.contains("間隔時間") ||
            message.contains("間隔太短") ||
            message.contains("間隔過短") ||
            message.contains("禁止快速") ||
            message.contains("太頻繁") ||
            message.contains("推文太快") ||
            message.contains("時間太近") ||
            message.contains("時間太短") ||
            message.contains("稍後再推") ||
            message.contains("稍後再試") ||
            message.contains("請再等") ||
            message.contains("請等")
    }

    fun parsePushCooldownSeconds(message: String): Long? {
        PUSH_COOLDOWN_SECONDS_REGEX.find(message)?.groupValues?.get(1)?.toLongOrNull()?.let { return it }
        if (isPushCooldownMessage(message)) {
            return GENERIC_SECONDS_REGEX.find(message)?.groupValues?.get(1)?.toLongOrNull()
        }
        return null
    }
}
