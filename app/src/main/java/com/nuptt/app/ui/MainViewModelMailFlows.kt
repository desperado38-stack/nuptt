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

// Mail inbox, mail detail, delete mail, compose & send mail flows.
// Extracted from MainViewModel; shares its internal state via extension functions.

// ---- Private Mail / Station Messages (站內信 / 私訊) ----

internal inline fun MainViewModel.updateMailInboxLayer(
    layerId: String,
    crossinline transform: (MailInboxScreenState) -> MailInboxScreenState
) {
    _uiState.update { state ->
        state.copy(
            layerStack = state.layerStack.map { layer ->
                if (layer is ScreenLayer.MailInbox && layer.layerId == layerId) {
                    layer.copy(state = transform(layer.state))
                } else layer
            }
        )
    }
}

internal inline fun MainViewModel.updateMailDetailLayer(
    layerId: String,
    crossinline transform: (MailDetailScreenState) -> MailDetailScreenState
) {
    _uiState.update { state ->
        state.copy(
            layerStack = state.layerStack.map { layer ->
                if (layer is ScreenLayer.MailDetail && layer.layerId == layerId) {
                    layer.copy(state = transform(layer.state))
                } else layer
            }
        )
    }
}

internal inline fun MainViewModel.updateComposeMailLayer(
    layerId: String,
    crossinline transform: (ComposeMailScreenState) -> ComposeMailScreenState
) {
    _uiState.update { state ->
        state.copy(
            layerStack = state.layerStack.map { layer ->
                if (layer is ScreenLayer.ComposeMail && layer.layerId == layerId) {
                    layer.copy(state = transform(layer.state))
                } else layer
            }
        )
    }
}

fun MainViewModel.requestOpenMailInbox() {
    if (sessionCredentials != null) {
        pushMailInboxLayer()
    } else {
        pendingAuthAction = PendingAuthAction.OpenMailInbox
        _uiState.update { it.copy(showLoginDialog = true, authError = null) }
    }
}

internal fun MainViewModel.pushMailInboxLayer() {
    val existingTop = _uiState.value.layerStack.lastOrNull() as? ScreenLayer.MailInbox
    if (existingTop != null) {
        refreshMailInbox(existingTop.layerId)
        return
    }
    val layerId = nextLayerId("mailinbox")
    _uiState.update {
        it.copy(
            layerStack = it.layerStack + ScreenLayer.MailInbox(
                layerId = layerId,
                state = MailInboxScreenState(isLoading = true)
            )
        )
    }
    loadMailInboxPage(layerId, beforeMailIndex = null, isRefresh = false)
}

fun MainViewModel.refreshMailInbox(layerId: String) {
    val current = (_uiState.value.layerStack
        .firstOrNull { it.layerId == layerId } as? ScreenLayer.MailInbox)?.state ?: return
    if (current.isLoading || current.isRefreshing) return
    updateMailInboxLayer(layerId) { it.copy(isRefreshing = true, error = null) }
    loadMailInboxPage(layerId, beforeMailIndex = null, isRefresh = true)
}

fun MainViewModel.retryMailInbox(layerId: String) {
    updateMailInboxLayer(layerId) { it.copy(isLoading = true, error = null) }
    loadMailInboxPage(layerId, beforeMailIndex = null, isRefresh = false)
}

fun MainViewModel.loadMoreMails(layerId: String) {
    val current = (_uiState.value.layerStack
        .firstOrNull { it.layerId == layerId } as? ScreenLayer.MailInbox)?.state ?: return
    val oldest = current.oldestIndex ?: return
    if (!current.hasMoreOlder || current.isLoading || current.isRefreshing || current.isLoadingMore) return
    updateMailInboxLayer(layerId) { it.copy(isLoadingMore = true) }
    loadMailInboxPage(layerId, beforeMailIndex = oldest, isRefresh = false)
}

internal fun MainViewModel.loadMailInboxPage(
    layerId: String,
    beforeMailIndex: Int?,
    isRefresh: Boolean
) {
    val creds = sessionCredentials ?: run {
        updateMailInboxLayer(layerId) {
            it.copy(isLoading = false, isRefreshing = false, isLoadingMore = false, error = "請先登入 PTT 帳號")
        }
        return
    }
    viewModelScope.launch {
        val res = bbsClient.fetchMailInbox(
            userId = creds.first,
            password = creds.second,
            beforeMailIndex = beforeMailIndex,
            isCancelled = { !isLayerActive(layerId) }
        )
        res.fold(
            onSuccess = { page ->
                var unreadCount = 0
                updateMailInboxLayer(layerId) { prev ->
                    val merged = if (beforeMailIndex == null) {
                        page.mails
                    } else {
                        (prev.mails + page.mails).distinctBy { it.index }.sortedByDescending { it.index }
                    }
                    unreadCount = merged.count { it.isUnread }
                    val oldest = merged.minOfOrNull { it.index }
                    prev.copy(
                        mails = merged,
                        usedCount = page.usedCount ?: prev.usedCount,
                        maxCount = page.maxCount ?: prev.maxCount,
                        oldestIndex = oldest,
                        hasMoreOlder = page.hasMoreOlder && oldest != null && oldest > 1,
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        error = null
                    )
                }
                _uiState.update { it.copy(unreadMailCount = unreadCount) }
            },
            onFailure = { err ->
                updateMailInboxLayer(layerId) { prev ->
                    prev.copy(
                        isLoading = false,
                        isRefreshing = false,
                        isLoadingMore = false,
                        error = if (prev.mails.isEmpty()) (err.localizedMessage ?: "讀取站內信箱失敗") else null
                    )
                }
                if (isRefresh) {
                    _uiState.update { it.copy(toastMessage = err.localizedMessage ?: "重新整理信箱失敗") }
                }
            }
        )
    }
}

fun MainViewModel.openMailDetail(mail: PttMailSummary) {
    val layerId = nextLayerId("maildetail")
    _uiState.update { state ->
        var remainingUnread: Int? = null
        val markedStack = state.layerStack.map { layer ->
            if (layer is ScreenLayer.MailInbox) {
                val updatedMails = layer.state.mails.map { m ->
                    if (m.index == mail.index && m.isUnread) {
                        m.copy(isUnread = false, statusFlag = if (m.isMarked) "m" else "")
                    } else m
                }
                remainingUnread = updatedMails.count { it.isUnread }
                layer.copy(state = layer.state.copy(mails = updatedMails))
            } else layer
        }
        state.copy(
            unreadMailCount = remainingUnread ?: state.unreadMailCount,
            layerStack = markedStack + ScreenLayer.MailDetail(
                layerId = layerId,
                state = MailDetailScreenState(summary = mail, isLoading = true)
            )
        )
    }
    loadMailDetail(layerId, mail)
}

fun MainViewModel.reloadMailDetail(layerId: String) {
    val current = (_uiState.value.layerStack
        .firstOrNull { it.layerId == layerId } as? ScreenLayer.MailDetail)?.state?.summary ?: return
    updateMailDetailLayer(layerId) { it.copy(isLoading = true, error = null) }
    loadMailDetail(layerId, current)
}

internal fun MainViewModel.loadMailDetail(layerId: String, mail: PttMailSummary) {
    val creds = sessionCredentials ?: run {
        updateMailDetailLayer(layerId) { it.copy(isLoading = false, error = "請先登入 PTT 帳號") }
        return
    }
    viewModelScope.launch {
        val res = bbsClient.fetchMailDetail(
            userId = creds.first,
            password = creds.second,
            mailSummary = mail,
            isCancelled = { !isLayerActive(layerId) }
        )
        res.fold(
            onSuccess = { detail ->
                updateMailDetailLayer(layerId) {
                    it.copy(detail = detail, isLoading = false, error = null)
                }
            },
            onFailure = { err ->
                updateMailDetailLayer(layerId) {
                    it.copy(isLoading = false, error = err.localizedMessage ?: "讀取信件失敗")
                }
            }
        )
    }
}

fun MainViewModel.deleteMail(detailLayerId: String, mail: PttMailSummary) {
    val creds = sessionCredentials ?: return
    updateMailDetailLayer(detailLayerId) { it.copy(isDeleting = true) }
    viewModelScope.launch {
        val res = bbsClient.deleteMail(creds.first, creds.second, mail)
        res.fold(
            onSuccess = {
                _uiState.update { state ->
                    val updatedStack = state.layerStack.filterNot { it.layerId == detailLayerId }
                    state.copy(
                        layerStack = updatedStack,
                        toastMessage = "已刪除信件 #${mail.index}"
                    )
                }
                scrollStore.retainActiveLayers(_uiState.value.layerStack.map { it.layerId }.toSet())
                val inboxLayer = _uiState.value.layerStack.filterIsInstance<ScreenLayer.MailInbox>().lastOrNull()
                if (inboxLayer != null) {
                    refreshMailInbox(inboxLayer.layerId)
                }
            },
            onFailure = { err ->
                updateMailDetailLayer(detailLayerId) { it.copy(isDeleting = false) }
                _uiState.update { it.copy(toastMessage = err.localizedMessage ?: "刪除信件失敗") }
            }
        )
    }
}

fun MainViewModel.requestOpenComposeMail(
    recipientId: String = "",
    initialTitle: String = "",
    initialBody: String = ""
) {
    val cleanRecipient = PttUrlAndImageHelper.extractAuthorId(recipientId)
        .takeUnless { it == "未知作者" || it == "-" }.orEmpty()
    if (sessionCredentials != null) {
        pushComposeMailLayer(cleanRecipient, initialTitle, initialBody)
    } else {
        pendingAuthAction = PendingAuthAction.OpenComposeMail(cleanRecipient, initialTitle, initialBody)
        _uiState.update { it.copy(showLoginDialog = true, authError = null) }
    }
}

internal fun MainViewModel.pushComposeMailLayer(
    recipientId: String,
    initialTitle: String,
    initialBody: String
) {
    val layerId = nextLayerId("composemail")
    _uiState.update {
        it.copy(
            layerStack = it.layerStack + ScreenLayer.ComposeMail(
                layerId = layerId,
                state = ComposeMailScreenState(
                    initialRecipient = recipientId,
                    initialTitle = initialTitle,
                    initialBody = initialBody
                )
            )
        )
    }
}

fun MainViewModel.submitSendMail(
    layerId: String,
    recipientId: String,
    title: String,
    body: String,
    saveCopy: Boolean
) {
    val creds = sessionCredentials ?: run {
        requestOpenComposeMail(recipientId, title, body)
        return
    }
    updateComposeMailLayer(layerId) { it.copy(isSubmitting = true) }
    viewModelScope.launch {
        val res = bbsClient.sendMail(
            userId = creds.first,
            password = creds.second,
            recipientId = recipientId,
            title = title,
            body = body,
            saveCopy = saveCopy
        )
        res.fold(
            onSuccess = {
                _uiState.update { state ->
                    val updatedStack = state.layerStack.filterNot { it.layerId == layerId }
                    state.copy(
                        layerStack = updatedStack,
                        toastMessage = "站內信已寄出給 ${recipientId.trim()}！"
                    )
                }
                scrollStore.retainActiveLayers(_uiState.value.layerStack.map { it.layerId }.toSet())
                if (saveCopy) {
                    val inboxLayer = _uiState.value.layerStack
                        .filterIsInstance<ScreenLayer.MailInbox>()
                        .lastOrNull()
                    if (inboxLayer != null) {
                        refreshMailInbox(inboxLayer.layerId)
                    }
                }
            },
            onFailure = { err ->
                updateComposeMailLayer(layerId) { it.copy(isSubmitting = false) }
                _uiState.update { it.copy(toastMessage = err.localizedMessage ?: "寄送站內信失敗") }
            }
        )
    }
}
