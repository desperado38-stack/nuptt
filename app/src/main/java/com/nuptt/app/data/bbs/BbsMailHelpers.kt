package com.nuptt.app.data.bbs

/**
 * Mail-domain helpers extracted from `PttBbsSessionClient`.
 */
object BbsMailHelpers {

    fun isMailMenuScreen(screenText: String): Boolean {
        return screenText.contains("郵件選單") || screenText.contains("私人信件區")
    }

    fun isUnreadFlag(rawFlag: String): Boolean {
        val f = rawFlag.trim()
        return f.contains("+") || f.contains("N")
    }
}
