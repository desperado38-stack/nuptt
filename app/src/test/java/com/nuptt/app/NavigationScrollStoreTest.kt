package com.nuptt.app

import com.nuptt.app.ui.NavigationScrollStore
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
import org.junit.Test

class NavigationScrollStoreTest {

    @Test
    fun retainActiveLayers_preservesHomeHotFeedTabsWhenStackIsEmpty() {
        val store = NavigationScrollStore()
        val nuHotState = store.customHotListState(NavigationScrollStore.HOME_HOT_FEED_KEY, "NU_HOT")
        val customHotState = store.customHotListState(NavigationScrollStore.HOME_HOT_FEED_KEY, "ALL_CUSTOM")
        val boardTabState = store.customHotListState(NavigationScrollStore.HOME_HOT_FEED_KEY, "gossiping")
        val overlayState = store.customHotListState("customhot_layer_1", "ALL_CUSTOM")

        // Simulate popping an article back to Home (layerStack becomes empty)
        store.retainActiveLayers(emptySet())

        assertSame(nuHotState, store.customHotListState(NavigationScrollStore.HOME_HOT_FEED_KEY, "NU_HOT"))
        assertSame(customHotState, store.customHotListState(NavigationScrollStore.HOME_HOT_FEED_KEY, "ALL_CUSTOM"))
        assertSame(boardTabState, store.customHotListState(NavigationScrollStore.HOME_HOT_FEED_KEY, "gossiping"))
        assertNotSame(overlayState, store.customHotListState("customhot_layer_1", "ALL_CUSTOM"))
    }
}
