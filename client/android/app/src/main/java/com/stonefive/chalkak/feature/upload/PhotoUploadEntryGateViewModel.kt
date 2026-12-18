package com.stonefive.chalkak.feature.upload

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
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
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class PhotoUploadEntryGateViewModel(
    private val repository: PhotoUploadEntryRepository,
    private val sessionState: StateFlow<UserSessionState>,
    private val launchContext: CoroutineContext = EmptyCoroutineContext,
) : ViewModel() {
    @Inject
    constructor(
        repository: PhotoUploadEntryRepository,
        authRepository: AuthRepository,
    ) : this(
        repository = repository,
        sessionState = authRepository.sessionState,
    )

    private val _uiState = MutableStateFlow(PhotoUploadEntryGateUiState())
    val uiState: StateFlow<PhotoUploadEntryGateUiState> = _uiState.asStateFlow()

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
                        _uiState.update {
                            it.copy(isChecking = false, uploadableTopicDate = result.value.topicDate)
                        }
                    }
                }

                is TodayPostStatusResult.Failure -> handleFailure(result.reason)
            }
        }
    }

    /** 올릴 수 있는 주제 날짜로 업로드를 연 뒤 부른다. 다시 관찰돼도 같은 이동을 반복하지 않게 그 결과만 비운다. */
    fun uploadTopicHandled() {
        _uiState.update { it.copy(uploadableTopicDate = null) }
    }

    /** 재인증 필요를 처리한 뒤 부른다. 그 결과만 비운다. */
    fun reauthenticationHandled() {
        _uiState.update { it.copy(isReauthenticationRequired = false) }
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

    private fun handleFailure(reason: TodayPostStatusFailure) {
        _uiState.update { it.copy(isChecking = false) }
        when (reason) {
            TodayPostStatusFailure.ReauthenticationRequired ->
                _uiState.update { it.copy(isReauthenticationRequired = true) }

            TodayPostStatusFailure.NoOpenTopic ->
                showToast(NO_OPEN_TOPIC_MESSAGE)

            TodayPostStatusFailure.Suspended ->
                showToast(SUSPENDED_MEMBER_MESSAGE)

            TodayPostStatusFailure.Network,
            TodayPostStatusFailure.InvalidResponse,
            is TodayPostStatusFailure.Http,
            -> showToast(TODAY_POST_STATUS_ERROR_MESSAGE)
        }
    }

    private fun showToast(text: String) {
        _uiState.update { it.copy(pendingMessage = nextToast(text)) }
    }

    private fun nextToast(text: String): UiMessage.Toast = UiMessage.Toast(
        id = nextMessageId++,
        text = text,
    )
}

/**
 * 업로드 진입 확인 상태.
 *
 * @property uploadableTopicDate 오늘 게시물을 아직 쓰지 않아 올릴 수 있는 주제 날짜.
 * @property isReauthenticationRequired 게시 여부 조회가 401이라 다시 로그인해야 한다.
 */
data class PhotoUploadEntryGateUiState(
    val isChecking: Boolean = false,
    val pendingMessage: UiMessage? = null,
    val uploadableTopicDate: LocalDate? = null,
    val isReauthenticationRequired: Boolean = false,
)

const val ALREADY_POSTED_MESSAGE = "이미 이 주제에 게시물을 작성했어요."
const val NO_OPEN_TOPIC_MESSAGE = "지금 참여할 수 있는 주제가 없어요."
const val SUSPENDED_MEMBER_MESSAGE = "이용이 정지되어 게시물을 작성할 수 없어요."
const val TODAY_POST_STATUS_ERROR_MESSAGE = "게시물 작성 여부를 확인하지 못했어요. 다시 시도해 주세요."
const val PHOTO_UPLOAD_LOGIN_REQUIRED_MESSAGE = "게시물을 추가하려면 로그인이 필요해요"
