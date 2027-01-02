package com.nuptt.app.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import coil.imageLoader
import com.nuptt.app.BuildConfig
import com.nuptt.app.NuPttApplication
import com.nuptt.app.data.AppUpdateManager
import com.nuptt.app.data.ImageGallerySaver
import com.nuptt.app.data.LocalStore
import com.nuptt.app.data.ProfileBackupManager
import com.nuptt.app.data.PttBbsSessionClient
import com.nuptt.app.data.PttDualChannelMerger
import com.nuptt.app.data.PttRepository
import com.nuptt.app.data.PttUrlAndImageHelper
import com.nuptt.app.model.ArticleBlock
import com.nuptt.app.model.ArticleDetail
import com.nuptt.app.model.ArticleSummary
import com.nuptt.app.model.BoardItem
import com.nuptt.app.model.BoardPage
import com.nuptt.app.model.BoardSearchMode
import com.nuptt.app.model.HotRankingMode
import com.nuptt.app.model.PttConnectionMode
import com.nuptt.app.model.PttMailSummary
import com.nuptt.app.model.PushType
import com.nuptt.app.model.SearchRecord
import com.nuptt.app.model.UiFontScalePreset
import com.nuptt.app.ui.components.prefetchCoverImage
import com.nuptt.app.ui.coordinator.ArticleSyncCoordinator
import com.nuptt.app.ui.coordinator.HotFeedCoordinator
import com.nuptt.app.ui.coordinator.ProfileAndUpdateCoordinator
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

// Profile backup export/import and GitHub Release in-app update flows.
// Extracted from MainViewModel; shares its internal state via extension functions.

// ---- Profile Backup & Restore (account IDs only; passwords never exported) ----

fun MainViewModel.buildProfileBackupJson(): String = profileCoordinator.buildBackupJson()

fun MainViewModel.prepareImportProfileBackup(rawJson: String) {
    profileCoordinator.parseBackupJson(rawJson).fold(
        onSuccess = { backup ->
            _uiState.update { it.copy(pendingImportBackup = backup) }
        },
        onFailure = { err ->
            _uiState.update {
                it.copy(toastMessage = err.localizedMessage ?: "匯入失敗：設定檔格式錯誤")
            }
        }
    )
}

fun MainViewModel.cancelImportProfileBackup() {
    _uiState.update { it.copy(pendingImportBackup = null) }
}

fun MainViewModel.confirmImportProfileBackup() {
    val backup = _uiState.value.pendingImportBackup ?: return
    val prevBoards = _uiState.value.customHotBoards
    val snapshot = profileCoordinator.applyBackupAndReadSnapshot(backup)

    _uiState.update { state ->
        state.copy(
            pendingImportBackup = null,
            customHotBoards = snapshot.customHotBoards,
            articleFontSizeSp = snapshot.articleFontSizeSp,
            uiFontScalePreset = snapshot.uiFontScalePreset,
            showCoverImages = snapshot.showCoverImages,
            showCoverSnippets = snapshot.showCoverSnippets,
            connectionMode = snapshot.connectionMode,
            hotRankingMode = snapshot.hotRankingMode,
            cloudImageProxyEnabled = snapshot.cloudImageProxyEnabled,
            bookmarkedArticles = snapshot.bookmarks,
            trackedArticles = snapshot.trackedArticles,
            savedAccountUsernames = snapshot.rememberedAccountIds,
            toastMessage = "已匯入設定檔（${snapshot.customHotBoards.size} 個自選板、介面 ${snapshot.uiFontScalePreset.label}、內文 ${snapshot.articleFontSizeSp}sp）"
        )
    }
    if (snapshot.customHotBoards != prevBoards) {
        refreshCustomHotCombined(forceNetwork = false, silent = false)
    }
}

// ---- In-App Update (manual check against GitHub Releases v* tags) ----

fun MainViewModel.checkForAppUpdate() {
    if (_uiState.value.isCheckingUpdate || _uiState.value.isDownloadingUpdate) return
    _uiState.update { it.copy(isCheckingUpdate = true) }
    viewModelScope.launch {
        val res = AppUpdateManager.fetchLatestUpdate(
            httpClient = app.sharedHttpClient,
            currentVersion = BuildConfig.VERSION_NAME
        )
        res.fold(
            onSuccess = { release ->
                if (release != null) {
                    _uiState.update {
                        it.copy(
                            isCheckingUpdate = false,
                            availableUpdate = release,
                            isDownloadingUpdate = false,
                            updateDownloadProgress = 0
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            isCheckingUpdate = false,
                            toastMessage = "目前已是最新版本（v${BuildConfig.VERSION_NAME}）"
                        )
                    }
                }
            },
            onFailure = { err ->
                _uiState.update {
                    it.copy(
                        isCheckingUpdate = false,
                        toastMessage = err.localizedMessage ?: "檢查更新失敗，請稍後再試"
                    )
                }
            }
        )
    }
}

fun MainViewModel.dismissUpdateDialog() {
    if (_uiState.value.isDownloadingUpdate) return
    _uiState.update {
        it.copy(
            availableUpdate = null,
            isDownloadingUpdate = false,
            updateDownloadProgress = 0
        )
    }
}

fun MainViewModel.startDownloadAndInstallUpdate() {
    val release = _uiState.value.availableUpdate ?: return
    if (_uiState.value.isDownloadingUpdate) return
    _uiState.update { it.copy(isDownloadingUpdate = true, updateDownloadProgress = 0) }
    viewModelScope.launch {
        val res = AppUpdateManager.downloadApk(
            context = app,
            httpClient = app.sharedHttpClient,
            release = release,
            onProgress = { pct ->
                _uiState.update { it.copy(updateDownloadProgress = pct) }
            }
        )
        res.fold(
            onSuccess = { apkFile ->
                _uiState.update {
                    it.copy(
                        isDownloadingUpdate = false,
                        availableUpdate = null,
                        updateDownloadProgress = 0
                    )
                }
                runCatching {
                    val started = AppUpdateManager.installApk(app, apkFile)
                    if (!started) {
                        _uiState.update {
                            it.copy(toastMessage = "請允許安裝不明應用程式後，再點一次「檢查更新」")
                        }
                    }
                }.onFailure { err ->
                    _uiState.update {
                        it.copy(toastMessage = "啟動安裝失敗：${err.localizedMessage ?: "未知錯誤"}")
                    }
                }
            },
            onFailure = { err ->
                _uiState.update {
                    it.copy(
                        isDownloadingUpdate = false,
                        updateDownloadProgress = 0,
                        toastMessage = err.localizedMessage ?: "下載更新檔失敗"
                    )
                }
            }
        )
    }
}
