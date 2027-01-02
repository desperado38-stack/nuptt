package com.nuptt.app.ui.coordinator

import com.nuptt.app.model.HotRankingMode

/**
 * Coordinates hot-feed cache freshness and refresh decisions for `MainViewModel`
 * (Phase 2 modularization).
 */
object HotFeedCoordinator {

    fun isCacheStale(
        savedAtMillis: Long,
        rankingMode: HotRankingMode,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (savedAtMillis <= 0L) return true
        return (nowMillis - savedAtMillis) > rankingMode.cacheFreshMs
    }

    fun shouldRefreshOnTabSwitch(
        lastLoadedAtMillis: Long,
        hasCachedItems: Boolean,
        rankingMode: HotRankingMode,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (!hasCachedItems) return true
        return isCacheStale(lastLoadedAtMillis, rankingMode, nowMillis)
    }
}
