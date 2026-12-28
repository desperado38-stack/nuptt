package com.nuptt.app.data.bbs

import com.nuptt.app.data.PttDualChannelMerger
import com.nuptt.app.model.ArticleSummary

/**
 * Board-domain helpers extracted from `PttBbsSessionClient`.
 */
object BbsBoardHelpers {

    /**
     * Matches PTT's board article-list footer row across both classic (`文章選讀`) and
     * modern `pttbbs` (`文章列表  (^P)發表 (y)回應 (X)推文 (d)刪除 (→)閱讀 ...`).
     */
    fun isBoardArticleListFooter(bottomLine: String): Boolean {
        return bottomLine.contains("文章列表") ||
            bottomLine.contains("文章選讀") ||
            (bottomLine.contains("(X)推文") && bottomLine.contains("(y)回應"))
    }

    /**
     * Selects only live BBS rows strictly newer than the highest Web-matched article number
     * so boards that are already in sync perform zero redundant `Q` AID lookups.
     */
    fun selectUnmatchedBbsRowsForAidLookup(
        combinedRaw: List<PttDualChannelMerger.BbsRawBoardRow>,
        knownWeb: List<ArticleSummary>
    ): List<PttDualChannelMerger.BbsRawBoardRow> {
        val numbered = combinedRaw.filter { !it.isPinned && it.articleNumber != null }
        if (knownWeb.isEmpty()) {
            return numbered
                .sortedByDescending { it.articleNumber ?: 0 }
                .take(20)
        }

        val maxMatchedNum = numbered
            .filter { row ->
                knownWeb.any { w ->
                    w.author.equals(row.author, ignoreCase = true) &&
                        PttDualChannelMerger.titlesMatch(w.title, row.fullTitle)
                }
            }
            .maxOfOrNull { it.articleNumber ?: 0 }

        return numbered
            .filter { row ->
                val num = row.articleNumber ?: 0
                val strictlyNewer = if (maxMatchedNum != null) num > maxMatchedNum else true
                strictlyNewer && knownWeb.none { w ->
                    w.author.equals(row.author, ignoreCase = true) &&
                        PttDualChannelMerger.titlesMatch(w.title, row.fullTitle)
                }
            }
            .sortedByDescending { it.articleNumber ?: 0 }
            .take(5)
    }
}
