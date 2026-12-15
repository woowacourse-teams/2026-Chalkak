package com.stonefive.chalkak.feature.feedback

import androidx.compose.foundation.text.input.TextFieldState
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stonefive.chalkak.core.ui.TextInput
import com.stonefive.chalkak.core.ui.UiMessage
import com.stonefive.chalkak.domain.model.FeedbackSubmissionException
import com.stonefive.chalkak.domain.model.FeedbackSubmissionFailure
import com.stonefive.chalkak.domain.repository.FeedbackRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class FeedbackViewModel @Inject constructor(
    private val feedbackRepository: FeedbackRepository,
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
) : ViewModel() {
    private val content = TextInput(savedStateHandle[KEY_CONTENT] ?: "")

    /** 피드백 내용 칸의 글. 화면의 입력 칸이 직접 고친다. */
    val contentState: TextFieldState = content.state

    private val _uiState = MutableStateFlow(
        FeedbackUiState(hasValidContent = content.text.isValidFeedbackContent()),
    )
    val uiState: StateFlow<FeedbackUiState> = _uiState.asStateFlow()

    private val _uiEvent = Channel<FeedbackUiEvent>(Channel.BUFFERED)
    val uiEvent = _uiEvent.receiveAsFlow()

    private var nextMessageId = 0L

    init {
        viewModelScope.launch {
            content.collectUserEdits { text ->
                savedStateHandle[KEY_CONTENT] = text
                _uiState.update { it.copy(hasValidContent = text.isValidFeedbackContent()) }
            }
        }
    }

    fun submit() {
        // 입력 직후(변경 알림 전)에 눌러도 지금 칸의 글로 판단한다.
        val text = content.text
        if (_uiState.value.isSubmitting || !text.isValidFeedbackContent()) return

        _uiState.update { it.copy(isSubmitting = true) }

        viewModelScope.launch {
            try {
                feedbackRepository.submitFeedback(text.trim())
                _uiState.update { it.copy(isSubmitting = false) }
                _uiEvent.trySend(FeedbackUiEvent.Submitted)
            } catch (error: CancellationException) {
                throw error
            } catch (error: FeedbackSubmissionException) {
                _uiState.update { it.copy(isSubmitting = false) }
                handleFailure(error)
            } catch (error: Exception) {
                _uiState.update {
                    it.copy(
                        isSubmitting = false,
                        pendingMessage = nextToast(SUBMISSION_ERROR_MESSAGE),
                    )
                }
            }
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

    private fun handleFailure(error: FeedbackSubmissionException) {
        when (error.reason) {
            FeedbackSubmissionFailure.UNAUTHORIZED ->
                _uiEvent.trySend(FeedbackUiEvent.ReauthenticationRequired)

            // 400은 내용 오류와 접수 제한이 같은 코드라 서버 message로 안내한다.
            FeedbackSubmissionFailure.INVALID_CONTENT -> _uiState.update {
                it.copy(pendingMessage = nextToast(error.serverMessage ?: INVALID_CONTENT_MESSAGE))
            }

            // 타임아웃처럼 저장 여부를 알 수 없어 자동으로 다시 보내지 않고 목록 확인을 안내한다.
            FeedbackSubmissionFailure.NETWORK ->
                _uiState.update { it.copy(pendingMessage = nextToast(UNCERTAIN_SUBMISSION_MESSAGE)) }

            FeedbackSubmissionFailure.UNKNOWN ->
                _uiState.update { it.copy(pendingMessage = nextToast(SUBMISSION_ERROR_MESSAGE)) }
        }
    }

    private fun nextToast(text: String): UiMessage.Toast = UiMessage.Toast(
        id = nextMessageId++,
        text = text,
    )

    companion object {
        private const val KEY_CONTENT = "feedback_content"
    }
}

private const val INVALID_CONTENT_MESSAGE = "피드백은 1자 이상 1000자 이하로 입력해 주세요."
private const val UNCERTAIN_SUBMISSION_MESSAGE = "보내지 못했을 수 있어요. 내 문의에서 확인한 뒤 다시 보내 주세요."
private const val SUBMISSION_ERROR_MESSAGE = "피드백을 보내지 못했어요. 다시 시도해 주세요."
