package com.nuptt.app.data.bbs

import com.nuptt.app.data.PttDualChannelMerger
import com.nuptt.app.model.ArticleSummary
import java.util.Locale

/**
 * Pure board-domain service extracted from `PttBbsSessionClient` (Phase 1 modularization).
 */
object BbsBoardService {

    fun normalizeBoardKey(boardName: String): String =
        boardName.trim().lowercase(Locale.ROOT)

    fun isBoardArticleListFooter(bottomLine: String): Boolean =
        BbsBoardHelpers.isBoardArticleListFooter(bottomLine)

    fun selectUnmatchedRowsForAidLookup(
        combinedRaw: List<PttDualChannelMerger.BbsRawBoardRow>,
        knownWeb: List<ArticleSummary>
    ): List<PttDualChannelMerger.BbsRawBoardRow> =
        BbsBoardHelpers.selectUnmatchedBbsRowsForAidLookup(combinedRaw, knownWeb)
}
