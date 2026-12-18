package com.stonefive.chalkak.feature.upload

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stonefive.chalkak.core.share.PendingSharedPhotoStore
import com.stonefive.chalkak.core.ui.UiMessage
import com.stonefive.chalkak.domain.model.TodayPostStatusFailure
import com.stonefive.chalkak.domain.model.TodayPostStatusResult
import com.stonefive.chalkak.domain.model.UserSessionState
import com.stonefive.chalkak.domain.repository.AuthRepository
import com.stonefive.chalkak.domain.repository.PhotoUploadEntryRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class PhotoUploadEntryGateViewModel(
    private val repository: PhotoUploadEntryRepository,
    private val sessionState: StateFlow<UserSessionState>,
    private val pendingSharedPhoto: PendingSharedPhotoStore = PendingSharedPhotoStore(),
    private val launchContext: CoroutineContext = EmptyCoroutineContext,
) : ViewModel() {
    @Inject
    constructor(
        repository: PhotoUploadEntryRepository,
        authRepository: AuthRepository,
        pendingSharedPhoto: PendingSharedPhotoStore,
    ) : this(
        repository = repository,
        sessionState = authRepository.sessionState,
        pendingSharedPhoto = pendingSharedPhoto,
    )

    private val _uiState = MutableStateFlow(PhotoUploadEntryGateUiState())
    val uiState: StateFlow<PhotoUploadEntryGateUiState> = _uiState.asStateFlow()

    private val _uiEvent = Channel<PhotoUploadEntryGateUiEvent>(Channel.BUFFERED)
    val uiEvent = _uiEvent.receiveAsFlow()

    private var nextMessageId = 0L

    fun openPhotoUpload() {
        if (_uiState.value.isChecking) return

        if (sessionState.value !is UserSessionState.Authenticated) {
            _uiState.update { it.copy(pendingMessage = nextToast(PHOTO_UPLOAD_LOGIN_REQUIRED_MESSAGE)) }
            return
        }

        _uiState.update { it.copy(isChecking = true) }
        viewModelScope.launch(launchContext) {
            when (val result = repository.getTodayPostStatus()) {
                is TodayPostStatusResult.Success -> {
                    if (result.value.isPosted) {
                        _uiState.update {
                            it.copy(
                                isChecking = false,
                                pendingMessage = nextToast(ALREADY_POSTED_MESSAGE),
                            )
                        }
                    } else {
                        _uiState.update { it.copy(isChecking = false) }
                        _uiEvent.send(PhotoUploadEntryGateUiEvent.OpenPhotoUpload(result.value.topicDate))
                    }
                }

                is TodayPostStatusResult.Failure -> handleFailure(result.reason)
            }
        }
    }

    /**
     * 다른 앱에서 공유받은 사진으로 업로드를 연다. 결과는 [PhotoUploadEntryGateUiState.sharedPhotoEntry]에 남긴다.
     * 로그인이 필요하면 공유 사진을 남겨 두어 로그인한 뒤 이어서 연다. 그 밖에는 결과가 정해질 때 공유 사진을 비운다.
     */
    fun openSharedPhotoUpload(image: String) {
        val state = _uiState.value
        if (state.isChecking || state.sharedPhotoEntry != null) return

        if (sessionState.value !is UserSessionState.Authenticated) {
            _uiState.update {
                it.copy(
                    pendingMessage = nextToast(PHOTO_UPLOAD_LOGIN_REQUIRED_MESSAGE),
                    sharedPhotoEntry = SharedPhotoEntry.LoginRequired,
                )
            }
            return
        }

        _uiState.update { it.copy(isChecking = true) }
        viewModelScope.launch(launchContext) {
            val result = repository.getTodayPostStatus()
            val entry = when (result) {
                is TodayPostStatusResult.Success ->
                    if (result.value.isPosted) {
                        showToast(ALREADY_POSTED_MESSAGE)
                        SharedPhotoEntry.Unavailable
                    } else {
                        SharedPhotoEntry.Open(topicDate = result.value.topicDate, image = image)
                    }

                is TodayPostStatusResult.Failure -> sharedEntryOf(result.reason)
            }
            if (entry != SharedPhotoEntry.LoginRequired) pendingSharedPhoto.consume(image)
            _uiState.update { it.copy(isChecking = false, sharedPhotoEntry = entry) }
        }
    }

    fun onSharedPhotoEntryHandled() {
        _uiState.update { it.copy(sharedPhotoEntry = null) }
    }

    private fun sharedEntryOf(reason: TodayPostStatusFailure): SharedPhotoEntry {
        toastTextOf(reason)?.let(::showToast)
        return if (reason == TodayPostStatusFailure.ReauthenticationRequired) {
            SharedPhotoEntry.LoginRequired
        } else {
            SharedPhotoEntry.Unavailable
        }
    }

    fun onMessageShown(messageId: Long) {
        _uiState.update { state ->
            if (state.pendingMessage?.id == messageId) {
                state.copy(pendingMessage = null)
            } else {
                state
            }
        }
    }

    private suspend fun handleFailure(reason: TodayPostStatusFailure) {
        _uiState.update { it.copy(isChecking = false) }
        val toastText = toastTextOf(reason)
        if (toastText == null) {
            _uiEvent.send(PhotoUploadEntryGateUiEvent.NavigateToLogin)
        } else {
            showToast(toastText)
        }
    }

    // 다시 로그인해야 하면 토스트 없이 로그인 화면으로 보낸다(null).
    private fun toastTextOf(reason: TodayPostStatusFailure): String? = when (reason) {
        TodayPostStatusFailure.ReauthenticationRequired -> null

        TodayPostStatusFailure.NoOpenTopic -> NO_OPEN_TOPIC_MESSAGE

        TodayPostStatusFailure.Suspended -> SUSPENDED_MEMBER_MESSAGE

        TodayPostStatusFailure.Network,
        TodayPostStatusFailure.InvalidResponse,
        is TodayPostStatusFailure.Http,
        -> TODAY_POST_STATUS_ERROR_MESSAGE
    }

    private fun showToast(text: String) {
        _uiState.update { it.copy(pendingMessage = nextToast(text)) }
    }

    private fun nextToast(text: String): UiMessage.Toast = UiMessage.Toast(
        id = nextMessageId++,
        text = text,
    )
}

data class PhotoUploadEntryGateUiState(
    val isChecking: Boolean = false,
    val pendingMessage: UiMessage? = null,
    val sharedPhotoEntry: SharedPhotoEntry? = null,
)

sealed interface SharedPhotoEntry {
    data class Open(
        val topicDate: LocalDate,
        val image: String,
    ) : SharedPhotoEntry

    data object Unavailable : SharedPhotoEntry

    data object LoginRequired : SharedPhotoEntry
}

sealed interface PhotoUploadEntryGateUiEvent {
    data class OpenPhotoUpload(val topicDate: LocalDate) : PhotoUploadEntryGateUiEvent

    data object NavigateToLogin : PhotoUploadEntryGateUiEvent
}

const val ALREADY_POSTED_MESSAGE = "이미 이 주제에 게시물을 작성했어요."
const val NO_OPEN_TOPIC_MESSAGE = "지금 참여할 수 있는 주제가 없어요."
const val SUSPENDED_MEMBER_MESSAGE = "이용이 정지되어 게시물을 작성할 수 없어요."
const val TODAY_POST_STATUS_ERROR_MESSAGE = "게시물 작성 여부를 확인하지 못했어요. 다시 시도해 주세요."
const val PHOTO_UPLOAD_LOGIN_REQUIRED_MESSAGE = "게시물을 추가하려면 로그인이 필요해요"
