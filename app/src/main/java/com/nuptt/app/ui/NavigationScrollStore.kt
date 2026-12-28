package com.nuptt.app.ui

import androidx.compose.foundation.lazy.LazyListState

/**
 * Preserves exact scroll positions for every root tab, layered screen (`layerId`),
 * and sub-tab inside `自選熱門` across push/pop transitions.
 */
class NavigationScrollStore {
    private val homeTabListStates = mutableMapOf<MainTab, LazyListState>()
    private val layerListStates = mutableMapOf<String, LazyListState>()
    private val customHotTabListStates = mutableMapOf<String, LazyListState>()

    companion object {
        const val HOME_HOT_FEED_KEY = "home_hot_feed"
    }

    fun homeListState(tab: MainTab): LazyListState =
        homeTabListStates.getOrPut(tab) { LazyListState() }

    fun layerListState(layerId: String): LazyListState =
        layerListStates.getOrPut(layerId) { LazyListState() }

    fun customHotListState(layerId: String, tabKey: String): LazyListState =
        customHotTabListStates.getOrPut("${layerId}_$tabKey") { LazyListState() }

    fun retainActiveLayers(activeLayerIds: Set<String>) {
        layerListStates.keys.retainAll(activeLayerIds)
        customHotTabListStates.keys.retainAll { compositeKey ->
            compositeKey.startsWith("${HOME_HOT_FEED_KEY}_") ||
                activeLayerIds.any { id -> compositeKey.startsWith("${id}_") }
        }
    }
}
