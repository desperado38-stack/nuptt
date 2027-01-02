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

// Lazy login, multi-account, connection mode, push comment & reply flows.
// Extracted from MainViewModel; shares its internal state via extension functions.

// ---- Lazy Login, Dual-Channel Toggle & Push / Reply ----

fun MainViewModel.requestLoginOnly() {
    pendingAuthAction = PendingAuthAction.LoginOnly
    _uiState.update { it.copy(showLoginDialog = true, authError = null) }
}

fun MainViewModel.requestPushComment(detail: ArticleDetail, summary: ArticleSummary) {
    if (sessionCredentials != null) {
        _uiState.update { it.copy(showPushSheetFor = detail to summary) }
    } else {
        pendingAuthAction = PendingAuthAction.OpenPushDialog(detail, summary)
        _uiState.update { it.copy(showLoginDialog = true, authError = null) }
    }
}

fun MainViewModel.requestReplyArticle(detail: ArticleDetail) {
    if (sessionCredentials != null) {
        _uiState.update { it.copy(showReplySheetFor = detail) }
    } else {
        pendingAuthAction = PendingAuthAction.OpenReplyDialog(detail)
        _uiState.update { it.copy(showLoginDialog = true, authError = null) }
    }
}

fun MainViewModel.dismissLoginDialog() {
    pendingAuthAction = null
    _uiState.update { it.copy(showLoginDialog = false, authError = null, isAuthenticating = false) }
}

fun MainViewModel.setConnectionMode(mode: PttConnectionMode) {
    if (mode.requiresLogin && sessionCredentials == null) {
        pendingAuthAction = PendingAuthAction.SwitchConnectionMode(mode)
        _uiState.update { it.copy(showLoginDialog = true, authError = null) }
        return
    }
    if (_uiState.value.connectionMode == mode) return
    localStore.setConnectionMode(mode)
    if (mode == PttConnectionMode.WEB_ONLY) {
        bbsClient.closePersistentReaderSession()
    } else {
        scheduleBackgroundBbsPrewarm()
    }
    val msg = when (mode) {
        PttConnectionMode.WEB_ONLY -> "🌐 已切換為「Web」純網頁版模式"
        PttConnectionMode.DUAL_CHANNEL -> "⚡ 已切換為「混合」網頁＋PTT 雙通道互補"
        PttConnectionMode.PTT_ONLY -> "📡 已切換為「純 PTT」直連主機模式"
    }
    _uiState.update {
        it.copy(
            connectionMode = mode,
            toastMessage = msg
        )
    }
}


fun MainViewModel.performLogin(userId: String, password: String, rememberMe: Boolean) {
    val cleanUser = userId.trim().removeSuffix(",")
    if (cleanUser.isEmpty() || password.isEmpty()) {
        _uiState.update { it.copy(authError = "請輸入 PTT 帳號與密碼") }
        return
    }
    viewModelScope.launch {
        _uiState.update { it.copy(isAuthenticating = true, authError = null) }
        val result = bbsClient.verifyLogin(cleanUser, password)
        result.fold(
            onSuccess = {
                sessionCredentials = cleanUser to password
                val action = pendingAuthAction
                pendingAuthAction = null
                val targetMode = when {
                    action is PendingAuthAction.SwitchConnectionMode -> action.mode
                    _uiState.value.connectionMode == PttConnectionMode.PTT_ONLY -> PttConnectionMode.PTT_ONLY
                    else -> PttConnectionMode.DUAL_CHANNEL
                }
                localStore.setConnectionMode(targetMode)
                val savedOk = if (rememberMe) {
                    localStore.saveAccount(cleanUser, password)
                } else {
                    localStore.deactivateCurrentAccount()
                }
                val updatedAccounts = localStore.getSavedAccounts().map { it.username }
                val baseModeToast = when (targetMode) {
                    PttConnectionMode.PTT_ONLY -> "📡 已登入 PTT ($cleanUser)，已切換為「純 PTT」直連模式！"
                    PttConnectionMode.DUAL_CHANNEL -> "⚡ 已登入 PTT ($cleanUser)，已啟用「混合」雙通道即時互補！"
                    PttConnectionMode.WEB_ONLY -> "已登入 PTT ($cleanUser)"
                }
                val modeToast = when {
                    rememberMe && !savedOk ->
                        "已登入 PTT ($cleanUser)，但本機安全儲存失敗（重開 App 後需重新輸入）"
                    !rememberMe && !savedOk ->
                        "已登入 PTT ($cleanUser)，但更新本機登入狀態失敗（下次啟動可能仍會嘗試自動登入）"
                    else -> baseModeToast
                }
                _uiState.update { state ->
                    state.copy(
                        loggedInUser = cleanUser,
                        savedAccountUsernames = updatedAccounts,
                        connectionMode = targetMode,
                        showLoginDialog = false,
                        isAuthenticating = false,
                        authError = null,
                        showPushSheetFor = (action as? PendingAuthAction.OpenPushDialog)?.let { it.article to it.summary },
                        showReplySheetFor = (action as? PendingAuthAction.OpenReplyDialog)?.article,
                        toastMessage = modeToast
                    )
                }

                when (val topLayer = _uiState.value.layerStack.lastOrNull()) {
                    is ScreenLayer.Article -> pullRefreshArticleLayer(topLayer.layerId)
                    is ScreenLayer.Board -> pullRefreshBoardLayer(topLayer.layerId)
                    else -> {}
                }

                when (action) {
                    is PendingAuthAction.SyncFavorites -> performSyncPttFavorites(cleanUser, password)
                    is PendingAuthAction.AddBoardToPttFavorites -> performAddBoardToPttFavorites(cleanUser, password, action.boardName)
                    is PendingAuthAction.OpenComposePost -> pushComposePostLayer(action.boardName, action.boardLabel)
                    is PendingAuthAction.OpenMailInbox -> pushMailInboxLayer()
                    is PendingAuthAction.OpenComposeMail -> pushComposeMailLayer(
                        recipientId = action.recipientId,
                        initialTitle = action.initialTitle,
                        initialBody = action.initialBody
                    )
                    is PendingAuthAction.LoginOnly -> {
                        if (!_uiState.value.hasSyncedPttFavorites) {
                            performSyncPttFavorites(cleanUser, password)
                        }
                    }
                    else -> {}
                }
            },
            onFailure = { err ->
                _uiState.update {
                    it.copy(
                        isAuthenticating = false,
                        authError = err.localizedMessage ?: "PTT 登入驗證失敗"
                    )
                }
            }
        )
    }
}

fun MainViewModel.switchSavedAccount(userId: String) {
    val creds = localStore.switchSavedAccount(userId)
    if (creds == null) {
        _uiState.update { it.copy(toastMessage = "無法讀取或切換此已儲存帳號：$userId") }
        return
    }
    bbsClient.closePersistentReaderSession()
    performLogin(creds.first, creds.second, rememberMe = true)
}

fun MainViewModel.removeSavedAccount(userId: String) {
    val removed = localStore.removeSavedAccount(userId)
    val remaining = localStore.getSavedAccounts().map { it.username }
    _uiState.update { state ->
        state.copy(
            savedAccountUsernames = remaining,
            toastMessage = if (removed) "已移除已儲存帳號：$userId" else "移除帳號失敗（安全儲存區暫時無法存取）"
        )
    }
}

fun MainViewModel.logout() {
    sessionCredentials = null
    bbsClient.closePersistentReaderSession()
    val deactivated = localStore.deactivateCurrentAccount()
    val savedUsers = localStore.getSavedAccounts().map { it.username }
    _uiState.update {
        it.copy(
            loggedInUser = null,
            savedAccountUsernames = savedUsers,
            unreadMailCount = 0,
            toastMessage = if (deactivated) {
                "已登出 PTT 帳號"
            } else {
                "已登出 PTT 帳號，但本機安全儲存區更新失敗（重開 App 後可能仍會自動登入）"
            }
        )
    }
}

fun MainViewModel.dismissInteractionSheets() {
    _uiState.update { it.copy(showPushSheetFor = null, showReplySheetFor = null) }
}

fun MainViewModel.submitPushComment(
    detail: ArticleDetail,
    summary: ArticleSummary,
    pushType: PushType,
    text: String,
    trackArticle: Boolean
) {
    val creds = sessionCredentials ?: run {
        requestPushComment(detail, summary)
        return
    }
    val aid = detail.aid
    if (aid == null) {
        _uiState.update { it.copy(toastMessage = "此文章無法解析 AID，請點擊「網頁版」查看") }
        return
    }
    viewModelScope.launch {
        _uiState.update { it.copy(isSubmittingInteraction = true) }
        val res = bbsClient.submitPush(
            userId = creds.first,
            password = creds.second,
            board = detail.board,
            aid = aid,
            pushType = pushType,
            comment = text
        )
        res.fold(
            onSuccess = { pushResult ->
                val newTracked = if (trackArticle) {
                    localStore.addTrackedArticle(summary)
                } else {
                    _uiState.value.trackedArticles
                }
                val toastMsg = pushResult.partialWarning ?: run {
                    val suffix = if (pushResult.sentSegments > 1) {
                        "（共分段送出 ${pushResult.sentSegments} 則）"
                    } else {
                        "！"
                    }
                    "已送出${pushType.label}$suffix"
                }
                _uiState.update {
                    it.copy(
                        isSubmittingInteraction = false,
                        showPushSheetFor = null,
                        trackedArticles = newTracked,
                        toastMessage = toastMsg
                    )
                }
                val topArticleLayer = _uiState.value.layerStack.lastOrNull() as? ScreenLayer.Article
                if (topArticleLayer != null) {
                    updateArticleLayer(topArticleLayer.layerId) { it.copy(isRefreshing = true, error = null) }
                    fetchArticleDetail(
                        layerId = topArticleLayer.layerId,
                        article = topArticleLayer.state.summary,
                        forceNetwork = true,
                        isManualSync = false,
                        scrollToNewestOnComplete = true,
                        previousPushCount = topArticleLayer.state.detail?.pushes?.size ?: 0,
                        forceLiveBbs = true
                    )
                }
            },
            onFailure = { err ->
                _uiState.update {
                    it.copy(
                        isSubmittingInteraction = false,
                        toastMessage = err.localizedMessage ?: "送出推文失敗"
                    )
                }
            }
        )
    }
}

fun MainViewModel.submitReply(detail: ArticleDetail, replyBody: String) {
    val creds = sessionCredentials ?: run {
        requestReplyArticle(detail)
        return
    }
    val aid = detail.aid
    if (aid == null) {
        _uiState.update { it.copy(toastMessage = "此文章無法解析 AID") }
        return
    }
    viewModelScope.launch {
        _uiState.update { it.copy(isSubmittingInteraction = true) }
        val res = bbsClient.submitReply(
            userId = creds.first,
            password = creds.second,
            board = detail.board,
            aid = aid,
            replyContent = replyBody
        )
        res.fold(
            onSuccess = {
                _uiState.update {
                    it.copy(
                        isSubmittingInteraction = false,
                        showReplySheetFor = null,
                        toastMessage = "回文已送出至 ${detail.board} 板！"
                    )
                }
            },
            onFailure = { err ->
                _uiState.update {
                    it.copy(
                        isSubmittingInteraction = false,
                        toastMessage = err.localizedMessage ?: "送出回文失敗"
                    )
                }
            }
        )
    }
}
