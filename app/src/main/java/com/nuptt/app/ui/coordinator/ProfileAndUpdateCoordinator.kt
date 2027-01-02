package com.nuptt.app.ui.coordinator

import com.nuptt.app.data.LocalStore
import com.nuptt.app.data.NuPttProfileBackup
import com.nuptt.app.data.ProfileBackupManager
import com.nuptt.app.model.ArticleSummary
import com.nuptt.app.model.HotRankingMode
import com.nuptt.app.model.PttConnectionMode
import com.nuptt.app.model.UiFontScalePreset

/**
 * Coordinates password-free profile backup export/import and restore snapshots
 * for `MainViewModel` (Phase 2 modularization).
 */
class ProfileAndUpdateCoordinator(
    private val localStore: LocalStore
) {
    data class RestoredProfileSnapshot(
        val customHotBoards: List<String>,
        val articleFontSizeSp: Int,
        val uiFontScalePreset: UiFontScalePreset,
        val showCoverImages: Boolean,
        val showCoverSnippets: Boolean,
        val connectionMode: PttConnectionMode,
        val hotRankingMode: HotRankingMode,
        val cloudImageProxyEnabled: Boolean,
        val bookmarks: List<ArticleSummary>,
        val trackedArticles: List<ArticleSummary>,
        val rememberedAccountIds: List<String>
    )

    fun buildBackupJson(): String {
        return ProfileBackupManager.serialize(localStore.buildProfileBackup())
    }

    fun parseBackupJson(rawJson: String): Result<NuPttProfileBackup> {
        return ProfileBackupManager.parse(rawJson)
    }

    fun applyBackupAndReadSnapshot(backup: NuPttProfileBackup): RestoredProfileSnapshot {
        localStore.applyProfileBackup(backup)
        return RestoredProfileSnapshot(
            customHotBoards = localStore.getCustomHotBoards(),
            articleFontSizeSp = localStore.getArticleFontSizeSp(),
            uiFontScalePreset = localStore.getUiFontScalePreset(),
            showCoverImages = localStore.getShowCoverImages(),
            showCoverSnippets = localStore.getShowCoverSnippets(),
            connectionMode = localStore.getConnectionMode(),
            hotRankingMode = localStore.getHotRankingMode(),
            cloudImageProxyEnabled = localStore.getCloudImageProxyEnabled(),
            bookmarks = localStore.getBookmarks(),
            trackedArticles = localStore.getTrackedArticles(),
            rememberedAccountIds = localStore.getRememberedAccountIds()
        )
    }
}
