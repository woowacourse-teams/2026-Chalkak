package com.stonefive.chalkak.feature.upload

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stonefive.chalkak.core.share.PendingSharedPhotoStore
import com.stonefive.chalkak.core.ui.UiMessage
import com.stonefive.chalkak.domain.model.PhotoUploadQueue
import com.stonefive.chalkak.domain.model.TodayPostStatusFailure
import com.stonefive.chalkak.domain.model.TodayPostStatusResult
import com.stonefive.chalkak.domain.model.UserSessionState
import com.stonefive.chalkak.domain.repository.AuthRepository
import com.stonefive.chalkak.domain.repository.PhotoUploadEntryRepository
import com.stonefive.chalkak.domain.repository.PhotoUploadQueueRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.EmptyCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@HiltViewModel
class PhotoUploadEntryGateViewModel(
    private val repository: PhotoUploadEntryRepository,
    private val sessionState: StateFlow<UserSessionState>,
    private val pendingSharedPhoto: PendingSharedPhotoStore = PendingSharedPhotoStore(),
    private val launchContext: CoroutineContext = EmptyCoroutineContext,
    private val uploadQueue: Flow<PhotoUploadQueue> = flowOf(PhotoUploadQueue()),
) : ViewModel() {
    @Inject
    constructor(
        repository: PhotoUploadEntryRepository,
        authRepository: AuthRepository,
        pendingSharedPhoto: PendingSharedPhotoStore,
        uploadQueueRepository: PhotoUploadQueueRepository,
    ) : this(
        repository = repository,
        sessionState = authRepository.sessionState,
        pendingSharedPhoto = pendingSharedPhoto,
        uploadQueue = uploadQueueRepository.queue,
    )

    private val _uiState = MutableStateFlow(PhotoUploadEntryGateUiState())
    val uiState: StateFlow<PhotoUploadEntryGateUiState> = _uiState.asStateFlow()

    private var nextMessageId = 0L

    fun openPhotoUpload() {
        if (_uiState.value.isChecking) return

        val session = sessionState.value as? UserSessionState.Authenticated
        if (session == null) {
            _uiState.update { it.copy(pendingMessage = nextToast(PHOTO_UPLOAD_LOGIN_REQUIRED_MESSAGE)) }
            return
        }

        _uiState.update { it.copy(isChecking = true) }
        viewModelScope.launch(launchContext) {
            if (isUploading(session.userId)) {
                _uiState.update { it.copy(isChecking = false, pendingMessage = nextToast(UPLOADING_MESSAGE)) }
                return@launch
            }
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

    /**
     * 다른 앱에서 공유받은 사진으로 업로드를 연다. 결과는 [PhotoUploadEntryGateUiState.sharedPhotoEntry]에 남긴다.
     * 로그인이 필요하면 공유 사진을 남겨 두어 로그인한 뒤 이어서 연다. 업로드를 열 때는 화면을 연 뒤
     * [onSharedPhotoUploadOpened]에서 비우고, 열 수 없으면 결과가 정해질 때 비운다.
     */
    fun openSharedPhotoUpload(image: String) {
        val state = _uiState.value
        if (state.isChecking || state.sharedPhotoEntry != null) return

        val session = sessionState.value as? UserSessionState.Authenticated
        if (session == null) {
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
            if (isUploading(session.userId)) {
                pendingSharedPhoto.consume(image)
                _uiState.update {
                    it.copy(
                        isChecking = false,
                        pendingMessage = nextToast(UPLOADING_MESSAGE),
                        sharedPhotoEntry = SharedPhotoEntry.Unavailable,
                    )
                }
                return@launch
            }
            val result = todayPostStatusForCurrentSession()
            // 확인하는 사이 로그인이 풀렸으면 이전 세션의 응답으로 열지 않는다.
            val entry = if (result == null) {
                showToast(PHOTO_UPLOAD_LOGIN_REQUIRED_MESSAGE)
                SharedPhotoEntry.LoginRequired
            } else {
                when (result) {
                    is TodayPostStatusResult.Success ->
                        if (result.value.isPosted) {
                            showToast(ALREADY_POSTED_MESSAGE)
                            SharedPhotoEntry.Unavailable
                        } else {
                            SharedPhotoEntry.Open(topicDate = result.value.topicDate, image = image)
                        }

                    is TodayPostStatusResult.Failure -> sharedEntryOf(result.reason)
                }
            }
            if (entry == SharedPhotoEntry.Unavailable) pendingSharedPhoto.consume(image)
            _uiState.update { it.copy(isChecking = false, sharedPhotoEntry = entry) }
        }
    }

    // 서버에는 아직 게시물이 없어도 이 기기에서 올리는 중이면 같은 주제에 또 올릴 수 없다.
    private suspend fun isUploading(userId: String): Boolean = uploadQueue
        .first()
        .pending
        .any { it.userId == userId }

    /** 공유 사진으로 업로드 화면을 연 뒤 부른다. 사진을 먼저 비워 같은 사진으로 다시 확인하지 않게 한다. */
    fun onSharedPhotoUploadOpened(image: String) {
        pendingSharedPhoto.consume(image)
        _uiState.update { it.copy(sharedPhotoEntry = null) }
    }

    /** 진입 결과를 처리했거나 지금 열 수 없어 버릴 때 부른다. 남아 있는 공유 사진은 다음에 다시 확인한다. */
    fun onSharedPhotoEntryHandled() {
        _uiState.update { it.copy(sharedPhotoEntry = null) }
    }

    /**
     * 지금 세션의 오늘 게시 여부를 조회한다. 로그인 상태가 아니면 null.
     *
     * 조회 전후 세션이 다르면(다른 사람으로 로그인했거나 로그인이 풀림) 이전 세션의 응답이라 버리고 다시 조회한다.
     * 중간에 로그아웃했다가 같은 사람으로 다시 로그인했으면 전후가 같고, 응답도 그 사람의 것이라 그대로 쓴다.
     * 그래서 중간 값을 건너뛸 수 있는 세션 변경 감지 대신 전후 값을 비교한다.
     */
    private suspend fun todayPostStatusForCurrentSession(): TodayPostStatusResult? {
        while (true) {
            val session = sessionState.value as? UserSessionState.Authenticated ?: return null
            val result = repository.getTodayPostStatus()
            if (sessionState.value == session) return result
        }
    }

    private fun sharedEntryOf(reason: TodayPostStatusFailure): SharedPhotoEntry {
        toastTextOf(reason)?.let(::showToast)
        return if (reason == TodayPostStatusFailure.ReauthenticationRequired) {
            SharedPhotoEntry.LoginRequired
        } else {
            SharedPhotoEntry.Unavailable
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
        val toastText = toastTextOf(reason)
        if (toastText == null) {
            _uiState.update { it.copy(isReauthenticationRequired = true) }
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

/**
 * 업로드 진입 확인 상태.
 *
 * @property uploadableTopicDate 오늘 게시물을 아직 쓰지 않아 올릴 수 있는 주제 날짜.
 * @property isReauthenticationRequired 게시 여부 조회가 401이라 다시 로그인해야 한다.
 * @property sharedPhotoEntry 다른 앱에서 공유받은 사진으로 업로드를 열려고 확인한 결과.
 */
data class PhotoUploadEntryGateUiState(
    val isChecking: Boolean = false,
    val pendingMessage: UiMessage? = null,
    val uploadableTopicDate: LocalDate? = null,
    val isReauthenticationRequired: Boolean = false,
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

const val ALREADY_POSTED_MESSAGE = "이미 이 주제에 게시물을 작성했어요."
const val UPLOADING_MESSAGE = "사진을 전시하고 있어요. 잠시만 기다려 주세요."
const val NO_OPEN_TOPIC_MESSAGE = "지금 참여할 수 있는 주제가 없어요."
const val SUSPENDED_MEMBER_MESSAGE = "이용이 정지되어 게시물을 작성할 수 없어요."
const val TODAY_POST_STATUS_ERROR_MESSAGE = "게시물 작성 여부를 확인하지 못했어요. 다시 시도해 주세요."
const val PHOTO_UPLOAD_LOGIN_REQUIRED_MESSAGE = "게시물을 추가하려면 로그인이 필요해요"
