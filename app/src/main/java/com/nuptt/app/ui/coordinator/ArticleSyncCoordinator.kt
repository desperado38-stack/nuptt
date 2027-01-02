package com.nuptt.app.ui.coordinator

import com.nuptt.app.data.PttDualChannelMerger
import com.nuptt.app.model.ArticleDetail
import com.nuptt.app.model.PushComment

/**
 * Coordinates article push delta calculations, gap-marker-aware counting, and
 * tail-anchor extraction for `MainViewModel` (Phase 2 modularization).
 */
object ArticleSyncCoordinator {

    fun countRealPushes(pushes: List<PushComment>): Int =
        pushes.count { !it.isGapMarker }

    fun extractTailAnchors(detail: ArticleDetail?): List<String> {
        val pushes = detail?.pushes ?: return emptyList()
        return PttDualChannelMerger.extractTailAnchorSigs(pushes)
    }

    fun computeNewPushDelta(
        previous: ArticleDetail?,
        next: ArticleDetail
    ): Int {
        if (previous == null) return 0
        return (countRealPushes(next.pushes) - countRealPushes(previous.pushes))
            .coerceAtLeast(0)
    }
}
