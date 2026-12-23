package com.stonefive.chalkak.feature.upload

import android.content.Context
import androidx.compose.foundation.text.input.TextFieldState
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.stonefive.chalkak.core.crash.CrashFlow
import com.stonefive.chalkak.core.crash.CrashReporter
import com.stonefive.chalkak.core.ui.TextInput
import com.stonefive.chalkak.core.ui.UiMessage
import com.stonefive.chalkak.domain.model.PostCreationFailure
import com.stonefive.chalkak.domain.model.PostCreationResult
import com.stonefive.chalkak.domain.model.PostCreationTopicResult
import com.stonefive.chalkak.domain.model.PostImagePreparation
import com.stonefive.chalkak.domain.model.PostImagePreparationResult
import com.stonefive.chalkak.domain.model.Topic
import com.stonefive.chalkak.domain.model.UserSessionState
import com.stonefive.chalkak.domain.model.photoedit.PhotoEdit
import com.stonefive.chalkak.domain.repository.AppConfigRepository
import com.stonefive.chalkak.domain.repository.AuthRepository
import com.stonefive.chalkak.domain.repository.InstagramConsentPreferenceRepository
import com.stonefive.chalkak.domain.repository.PostCreationRepository
import com.stonefive.chalkak.feature.instagramconsent.INVALID_INSTAGRAM_ID_MESSAGE
import com.stonefive.chalkak.feature.instagramconsent.InstagramConsentInputState
import com.stonefive.chalkak.feature.instagramconsent.toInputState
import dagger.assisted.Assisted
import dagger.assisted.AssistedFactory
import dagger.assisted.AssistedInject
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@HiltViewModel(assistedFactory = PhotoUploadViewModel.Factory::class)
class PhotoUploadViewModel(
    private val postCreationRepository: PostCreationRepository,
    private val topicDate: LocalDate,
    private val saveCaptureToGallery: (File) -> Boolean = { false },
    private val isPhotoEditEnabled: () -> Boolean = { true },
    private val savedStateHandle: SavedStateHandle = SavedStateHandle(),
    private val sessionState: Flow<UserSessionState> = emptyFlow(),
    private val instagramConsentPreferences: InstagramConsentPreferenceRepository? = null,
    private val crashReporter: CrashReporter? = null,
    private val initialImage: String? = null,
) : ViewModel() {
    @AssistedInject
    constructor(
        @ApplicationContext context: Context,
        @Assisted topicDate: LocalDate,
        @Assisted initialImage: String?,
        postCreationRepository: PostCreationRepository,
        savedStateHandle: SavedStateHandle,
        authRepository: AuthRepository,
        instagramConsentPreferences: InstagramConsentPreferenceRepository,
        appConfigRepository: AppConfigRepository,
        crashReporter: CrashReporter,
    ) : this(
        postCreationRepository = postCreationRepository,
        topicDate = topicDate,
        savedStateHandle = savedStateHandle,
        sessionState = authRepository.sessionState,
        instagramConsentPreferences = instagramConsentPreferences,
        saveCaptureToGallery = { file -> saveCameraCaptureToGallery(context, file) },
        isPhotoEditEnabled = { appConfigRepository.config.value.isPhotoEditEnabled },
        crashReporter = crashReporter,
        initialImage = initialImage,
    )

    @AssistedFactory
    interface Factory {
        fun create(
            topicDate: LocalDate,
            initialImage: String?,
        ): PhotoUploadViewModel
    }

    private var consentGeneration = 0L
    private var activeUserId: String? = null
    private var creationTopic: Topic? = null
    private var preparedImage: PostImagePreparation? = null
    private var imageGeneration = 0L
    private var nextEditRequestId = 0L
    private var preparationJob: Job? = null
    private var submissionJob: Job? = null
    private var nextMessageId = 0L
    private val caption = TextInput(savedStateHandle[KEY_CAPTION] ?: "")
    private val description = TextInput(savedStateHandle[KEY_DESCRIPTION] ?: "")
    private val instagramId = TextInput(savedStateHandle[KEY_INSTAGRAM_ID] ?: "")

    /** 제목 칸의 글. 화면의 입력 칸이 직접 고친다(줄바꿈은 [PhotoUploadCaptionInputTransformation]이 지운다). */
    val captionState: TextFieldState = caption.state

    /** 이야기 칸의 글. */
    val descriptionState: TextFieldState = description.state

    /** 인스타그램 ID 칸의 글. */
    val instagramIdState: TextFieldState = instagramId.state

    private val _uiState = MutableStateFlow(restoreUiState())
    val uiState: StateFlow<PhotoUploadUiState> = _uiState.asStateFlow()

    init {
        collectTextEdits()
        loadCreationTopic()
        _uiState.value.selectedImage
            ?.let { replaceSelectedImage(it, _uiState.value.selectedEdit) }
        reloadTopicAfterReauthentication()
        loadConsentPreference()
        openInitialImageOnce()
    }

    // 공유받은 사진은 화면을 처음 열 때 한 번만 고른다. 상태를 복원한 뒤에는 편집 화면을 다시 띄우지 않는다.
    private fun openInitialImageOnce() {
        val image = initialImage ?: return
        if (savedStateHandle.get<Boolean>(KEY_INITIAL_IMAGE_HANDLED) == true) return
        savedStateHandle[KEY_INITIAL_IMAGE_HANDLED] = true
        onImageSelected(image)
    }

    fun onAction(action: PhotoUploadUiAction) {
        if (_uiState.value.isSubmitting) return

        when (action) {
            is PhotoUploadUiAction.InstagramUploadAgreedChanged -> {
                consentGeneration++
                savedStateHandle[KEY_INSTAGRAM_AGREED] = action.agreed
                _uiState.update { it.copy(instagramConsent = it.instagramConsent.withAgreed(action.agreed)) }
            }

            PhotoUploadUiAction.SubmitClicked -> submit()
        }
    }

    /**
     * 뒤로 가려 할 때 부른다. 화면을 닫아도 되면 true다.
     * 초안은 수집된 상태가 아니라 그 순간 칸의 글로 본다. 입력 직후(변경 알림 전)에 눌러도 글을 잃지 않는다.
     * 전시 중이면 아무것도 하지 않고, 초안이 있으면 버리기 확인창을 띄운다.
     */
    fun onBackRequested(): Boolean {
        if (_uiState.value.isSubmitting) return false
        if (hasUnsavedDraft()) {
            _uiState.update { it.copy(showsDiscardConfirmation = true) }
            return false
        }
        return true
    }

    private fun hasUnsavedDraft(): Boolean = _uiState.value.selectedImage != null || hasTextDraft()

    // 사용자가 칸을 고치면 프로세스가 끝나도 남도록 저장한다. ID를 고치면 서버가 거절한 오류를 지우고,
    // 늦게 도착한 저장된 동의가 사용자의 입력을 덮지 않게 한다(consentGeneration).
    private fun collectTextEdits() {
        viewModelScope.launch {
            caption.collectUserEdits {
                savedStateHandle[KEY_CAPTION] = it
                updateTextDraft()
            }
        }
        viewModelScope.launch {
            description.collectUserEdits {
                savedStateHandle[KEY_DESCRIPTION] = it
                updateTextDraft()
            }
        }
        viewModelScope.launch {
            instagramId.collectUserEdits { id ->
                consentGeneration++
                savedStateHandle[KEY_INSTAGRAM_ID] = id
                _uiState.update { it.copy(instagramConsent = it.instagramConsent.withInstagramIdEdited()) }
            }
        }
    }

    private fun hasTextDraft(): Boolean = caption.text.isNotBlank() || description.text.isNotBlank()

    private fun updateTextDraft() {
        _uiState.update { it.copy(hasTextDraft = hasTextDraft()) }
    }

    /** 버리기 확인창을 닫는다. 화면을 닫는 것은 Route가 한다. */
    fun onDiscardConfirmed() {
        val state = _uiState.value
        if (!state.showsDiscardConfirmation || state.isSubmitting) return
        onDiscardDismissed()
    }

    fun onDiscardDismissed() {
        _uiState.update { it.copy(showsDiscardConfirmation = false) }
    }

    /**
     * 사진을 고르거나 찍으면 편집 화면을 먼저 띄운다. 업로드 준비는 편집을 완료한 뒤 시작한다.
     * 원격 설정으로 사진 편집이 꺼져 있으면 편집 없이 원본을 바로 고른다.
     */
    fun onImageSelected(image: String) {
        if (_uiState.value.isSubmitting) return
        if (isPhotoEditEnabled()) {
            openEditor(image, PhotoEdit())
        } else {
            replaceSelectedImage(image, PhotoEdit())
        }
    }

    /**
     * 업로드 화면에 있을 때 다른 앱에서 공유한 사진을 받아 사진을 고른 것처럼 편집을 시작한다. 받았으면 true다.
     * 적어 둔 글은 그대로 두고, 편집 중이던 사진은 공유한 사진으로 바뀐다. 제출 중이면 받지 않는다.
     */
    fun takeSharedImage(image: String): Boolean {
        if (_uiState.value.isSubmitting) return false
        onImageSelected(image)
        return true
    }

    fun onPhotoClick() {
        val state = _uiState.value
        if (state.isSubmitting || !isPhotoEditEnabled()) return
        val image = state.selectedImage ?: return
        openEditor(image, state.selectedEdit)
    }

    /** 처음 고른 사진이면 선택을 취소하고, 다시 편집 중이었으면 이전 편집을 유지한다. */
    fun onEditCanceled() {
        _uiState.update { it.copy(editingPhoto = null) }
    }

    fun onEditConfirmed(
        image: String,
        edit: PhotoEdit,
    ) {
        val state = _uiState.value
        _uiState.update { it.copy(editingPhoto = null) }
        if (state.isSubmitting) return
        if (state.selectedImage == image && state.selectedEdit == edit) return
        replaceSelectedImage(image, edit)
    }

    fun onCapturedImageSaveFailed() {
        _uiState.update { it.copy(pendingMessage = nextToast(CAMERA_CAPTURE_SAVE_FAILED_MESSAGE)) }
    }

    fun onCapturedImageCompleted(
        captureUri: String,
        captureFilePath: String?,
        saveToGallery: Boolean,
    ) {
        onImageSelected(captureUri)
        if (!saveToGallery || captureFilePath == null) return

        viewModelScope.launch {
            val saved = try {
                withContext(Dispatchers.IO) {
                    saveCaptureToGallery(File(captureFilePath))
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                false
            }
            if (!saved) onCapturedImageSaveFailed()
        }
    }

    fun retryTopicLoad() {
        loadCreationTopic()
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

    /** 재인증 필요를 처리한 뒤 부른다. 로그인하고 돌아와도 다시 로그인 화면으로 가지 않게 비운다. 쓰던 내용은 남긴다. */
    fun reauthenticationHandled() {
        _uiState.update { it.copy(isReauthenticationRequired = false) }
    }

    fun reset() {
        consentGeneration++
        val topicTitle = _uiState.value.topicTitle
        clearImageWork()
        savedStateHandle.remove<String>(KEY_CAPTION)
        savedStateHandle.remove<String>(KEY_DESCRIPTION)
        savedStateHandle.remove<Boolean>(KEY_INSTAGRAM_AGREED)
        savedStateHandle.remove<String>(KEY_INSTAGRAM_ID)
        savedStateHandle.remove<String>(KEY_SELECTED_IMAGE)
        savedStateHandle.remove<HashMap<String, String>>(KEY_SELECTED_EDIT)
        caption.setText("")
        description.setText("")
        instagramId.setText("")
        _uiState.value = PhotoUploadUiState(topicTitle = topicTitle)
        loadConsentPreference()
    }

    private fun loadConsentPreference() {
        val preferences = instagramConsentPreferences ?: return
        if (savedStateHandle.contains(KEY_INSTAGRAM_AGREED) || savedStateHandle.contains(KEY_INSTAGRAM_ID)) return
        val generation = consentGeneration
        viewModelScope.launch {
            // 재인증 중이면 같은 계정으로 돌아온 뒤 캐시를 조회한다.
            val session = sessionState.firstOrNull {
                it != UserSessionState.Loading && it !is UserSessionState.ReauthenticationRequired
            }
            val userId = (session as? UserSessionState.Authenticated)?.userId ?: return@launch
            val consent = try {
                preferences.get(userId)
            } catch (cancellation: CancellationException) {
                throw cancellation
            } catch (_: Exception) {
                null
            }
            if (consent != null && generation == consentGeneration && activeUserId == userId) {
                savedStateHandle[KEY_INSTAGRAM_AGREED] = consent.agreed
                savedStateHandle[KEY_INSTAGRAM_ID] = consent.instagramId.orEmpty()
                instagramId.setText(consent.instagramId.orEmpty())
                _uiState.update { it.copy(instagramConsent = consent.toInputState()) }
            }
        }
    }

    override fun onCleared() {
        clearImageWork()
        super.onCleared()
    }

    private fun restoreUiState(): PhotoUploadUiState {
        val edit = if (savedStateHandle.contains(KEY_SELECTED_EDIT)) {
            runCatching {
                savedStateHandle.get<HashMap<String, String>>(KEY_SELECTED_EDIT)?.toPhotoEdit()
            }.getOrNull()
        } else {
            PhotoEdit()
        }
        if (edit == null) {
            savedStateHandle.remove<String>(KEY_SELECTED_IMAGE)
            savedStateHandle.remove<HashMap<String, String>>(KEY_SELECTED_EDIT)
        }
        return PhotoUploadUiState(
            instagramConsent = InstagramConsentInputState(
                agreed = savedStateHandle[KEY_INSTAGRAM_AGREED] ?: false,
            ),
            selectedImage = savedStateHandle[KEY_SELECTED_IMAGE],
            selectedEdit = edit ?: PhotoEdit(),
            topicTitle = postCreationRepository.getCachedCreationTopic(topicDate)?.title,
            hasTextDraft = hasTextDraft(),
            pendingMessage = if (edit == null) nextToast(RESTORED_EDIT_FAILED_MESSAGE) else null,
        )
    }

    // 로그인이 만료돼 주제를 못 불러온 채 로그인 화면으로 갔다가 같은 계정으로 돌아오면 주제를 다시 불러온다.
    // 쓰던 글은 SavedStateHandle에 있으므로 그대로 남는다. 다른 계정이면 앱이 홈으로 가므로 여기서는 다루지 않는다.
    private fun reloadTopicAfterReauthentication() {
        viewModelScope.launch {
            var reauthenticatingUserId: String? = null
            sessionState.collect { session ->
                activeUserId = (session as? UserSessionState.Authenticated)?.userId
                when (session) {
                    is UserSessionState.ReauthenticationRequired -> reauthenticatingUserId = session.userId

                    is UserSessionState.Authenticated -> {
                        if (session.userId == reauthenticatingUserId && creationTopic == null) {
                            loadCreationTopic()
                        }
                        reauthenticatingUserId = null
                    }

                    else -> reauthenticatingUserId = null
                }
            }
        }
    }

    private fun submit() {
        val state = _uiState.value
        if (!state.canSubmit) return
        consentGeneration++
        val imageUri = state.selectedImage ?: return
        val topic = creationTopic
        if (topic == null) {
            loadCreationTopic(submitAfterLoad = true)
            return
        }
        _uiState.update {
            it.copy(
                isSubmitting = true,
            )
        }

        preparedImage?.let { preparation ->
            submitPreparedImage(preparation, topic)
            return
        }
        if (preparationJob?.isActive != true) {
            startImagePreparation(imageUri, state.selectedEdit, imageGeneration)
        }
    }

    private fun openEditor(
        image: String,
        edit: PhotoEdit,
    ) {
        _uiState.update {
            it.copy(
                editingPhoto = PhotoEditRequest(
                    id = nextEditRequestId++,
                    imageUri = image,
                    initialEdit = edit,
                ),
            )
        }
    }

    private fun replaceSelectedImage(
        image: String,
        edit: PhotoEdit,
    ) {
        savedStateHandle[KEY_SELECTED_IMAGE] = image
        savedStateHandle[KEY_SELECTED_EDIT] = edit.toSavedState()
        imageGeneration++
        preparationJob?.cancel()
        discardPreparedImage()
        _uiState.update {
            it.copy(
                selectedImage = image,
                selectedEdit = edit,
                imagePreparationStatus = ImagePreparationStatus.Preparing,
            )
        }
        startImagePreparation(image, edit, imageGeneration)
    }

    private fun startImagePreparation(
        imageUri: String,
        edit: PhotoEdit,
        generation: Long,
    ) {
        _uiState.update {
            it.copy(
                imagePreparationStatus = ImagePreparationStatus.Preparing,
            )
        }
        preparationJob = viewModelScope.launch {
            try {
                when (val result = postCreationRepository.prepareImage(imageUri, edit)) {
                    is PostImagePreparationResult.Success -> {
                        if (generation != imageGeneration || _uiState.value.selectedImage != imageUri) {
                            postCreationRepository.discardPreparedImage(result.value)
                            return@launch
                        }
                        preparedImage = result.value
                        _uiState.update {
                            it.copy(imagePreparationStatus = ImagePreparationStatus.Ready)
                        }
                        if (_uiState.value.isSubmitting) {
                            val topic = creationTopic
                            if (topic == null) {
                                loadCreationTopic(submitAfterLoad = true)
                            } else {
                                submitPreparedImage(result.value, topic)
                            }
                        }
                    }

                    is PostImagePreparationResult.Failure -> {
                        if (generation == imageGeneration) {
                            _uiState.update {
                                it.copy(imagePreparationStatus = ImagePreparationStatus.Failed)
                            }
                            handleTransientFailure(result.reason)
                        }
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                crashReporter?.recordNonFatal(error, CrashFlow.PhotoUpload)
                if (generation == imageGeneration) {
                    val pendingMessage = nextToast(GENERIC_ERROR_MESSAGE)
                    _uiState.update {
                        it.copy(
                            imagePreparationStatus = ImagePreparationStatus.Failed,
                            isSubmitting = false,
                            pendingMessage = pendingMessage,
                        )
                    }
                }
            }
        }
    }

    private fun submitPreparedImage(
        preparation: PostImagePreparation,
        topic: Topic,
    ) {
        if (preparedImage != preparation || submissionJob?.isActive == true) return
        val state = _uiState.value
        val imageUri = state.selectedImage ?: return
        val edit = state.selectedEdit
        val captionText = caption.text
        val descriptionText = description.text
        val instagramConsent = state.instagramConsent.toConsent(instagramId.text)
        val requestUserId = activeUserId
        preparedImage = null
        submissionJob = viewModelScope.launch {
            try {
                when (
                    val result = postCreationRepository.createPost(
                        preparation = preparation,
                        title = captionText,
                        description = descriptionText,
                        topic = topic,
                        instagramConsent = instagramConsent,
                    )
                ) {
                    is PostCreationResult.Success -> {
                        if (requestUserId != null) {
                            try {
                                instagramConsentPreferences?.save(requestUserId, instagramConsent)
                            } catch (cancellation: CancellationException) {
                                throw cancellation
                            } catch (_: Exception) {
                            }
                        }
                        _uiState.update {
                            it.copy(
                                imagePreparationStatus = ImagePreparationStatus.Idle,
                                isSubmitting = false,
                                completedSubmission = PhotoUploadSubmission(
                                    imageModel = imageUri,
                                    edit = edit,
                                    caption = captionText,
                                    content = result.value.toSuccessContent(),
                                ),
                            )
                        }
                    }

                    is PostCreationResult.Failure -> {
                        _uiState.update {
                            it.copy(imagePreparationStatus = ImagePreparationStatus.Failed)
                        }
                        handleTransientFailure(result.reason)
                    }
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                crashReporter?.recordNonFatal(error, CrashFlow.PhotoUpload)
                val pendingMessage = nextToast(GENERIC_ERROR_MESSAGE)
                _uiState.update {
                    it.copy(
                        imagePreparationStatus = ImagePreparationStatus.Failed,
                        isSubmitting = false,
                        pendingMessage = pendingMessage,
                    )
                }
            }
        }
    }

    private fun discardPreparedImage() {
        preparedImage?.let(postCreationRepository::discardPreparedImage)
        preparedImage = null
    }

    private fun clearImageWork() {
        imageGeneration++
        preparationJob?.cancel()
        preparationJob = null
        submissionJob?.cancel()
        submissionJob = null
        discardPreparedImage()
    }

    private fun loadCreationTopic(submitAfterLoad: Boolean = false) {
        if (_uiState.value.isTopicLoading) return
        _uiState.update { it.copy(isTopicLoading = true, topicErrorMessage = null) }

        viewModelScope.launch {
            try {
                when (val result = postCreationRepository.getCreationTopic(topicDate)) {
                    is PostCreationTopicResult.Success -> {
                        creationTopic = result.value
                        _uiState.update { state ->
                            state.copy(
                                isTopicLoading = false,
                                topicErrorMessage = null,
                                topicTitle = if (state.topicTitle == result.value.title) {
                                    state.topicTitle
                                } else {
                                    result.value.title
                                },
                            )
                        }
                        if (submitAfterLoad) submit()
                    }

                    is PostCreationTopicResult.Failure -> handleTopicFailure(result.reason)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                crashReporter?.recordNonFatal(error, CrashFlow.PhotoUpload)
                _uiState.update {
                    it.copy(
                        isTopicLoading = false,
                        topicErrorMessage = GENERIC_ERROR_MESSAGE,
                    )
                }
            }
        }
    }

    private fun handleTransientFailure(failure: PostCreationFailure) {
        if (failure == PostCreationFailure.InvalidInstagramId) {
            // ID 칸 아래에 오류를 보여 주므로 토스트는 띄우지 않는다. 스위치와 입력한 ID는 그대로 둔다.
            _uiState.update {
                it.copy(
                    isSubmitting = false,
                    instagramConsent = it.instagramConsent.withInvalidInstagramId(),
                )
            }
            return
        }
        if (failure == PostCreationFailure.ReauthenticationRequired) {
            _uiState.update { it.copy(isSubmitting = false, isReauthenticationRequired = true) }
            return
        }

        val pendingMessage = nextToast(failure.toMessage())
        _uiState.update {
            it.copy(
                isSubmitting = false,
                pendingMessage = pendingMessage,
            )
        }
    }

    private fun handleTopicFailure(failure: PostCreationFailure) {
        if (failure == PostCreationFailure.ReauthenticationRequired) {
            _uiState.update {
                it.copy(isTopicLoading = false, isSubmitting = false, isReauthenticationRequired = true)
            }
            return
        }

        _uiState.update {
            it.copy(
                isTopicLoading = false,
                isSubmitting = false,
                topicErrorMessage = failure.toMessage(),
            )
        }
    }

    private fun com.stonefive.chalkak.domain.model.PostCreation.toSuccessContent() = PhotoUploadSuccessContent(
        date = topic.date,
        topic = topic.title,
        moderationStatus = moderationStatus.name,
    )

    private fun PostCreationFailure.toMessage(): String = when (this) {
        PostCreationFailure.NetworkUnavailable -> "네트워크 연결을 확인해 주세요."
        PostCreationFailure.ImagePreparationFailed -> "사진을 준비하지 못했어요. 다시 시도해 주세요."
        PostCreationFailure.UploadRejected -> "사진을 업로드하지 못했어요. 다시 시도해 주세요."
        PostCreationFailure.PostCreationRejected -> "전시를 완료하지 못했어요. 다시 시도해 주세요."
        PostCreationFailure.AlreadySubmitted -> "이미 이 주제에 전시한 사진이 있어요."
        PostCreationFailure.TopicNotOpen -> "주제가 변경되어 전시할 수 없어요."
        PostCreationFailure.InvalidResponse -> GENERIC_ERROR_MESSAGE
        PostCreationFailure.InvalidInstagramId -> INVALID_INSTAGRAM_ID_MESSAGE
        PostCreationFailure.ReauthenticationRequired -> error("Handled before message mapping")
    }

    companion object {
        private const val KEY_CAPTION = "upload_caption"
        private const val KEY_DESCRIPTION = "upload_description"
        private const val KEY_INSTAGRAM_AGREED = "upload_instagram_agreed"
        private const val KEY_INSTAGRAM_ID = "upload_instagram_id"
        private const val KEY_SELECTED_IMAGE = "upload_selected_image"
        private const val KEY_SELECTED_EDIT = "upload_selected_edit"
        private const val KEY_INITIAL_IMAGE_HANDLED = "upload_initial_image_handled"
        private const val RESTORED_EDIT_FAILED_MESSAGE = "사진 편집 정보를 복원하지 못했어요. 사진을 다시 선택해 주세요."

        private const val GENERIC_ERROR_MESSAGE = "전시를 완료하지 못했어요. 다시 시도해 주세요."
        private const val CAMERA_CAPTURE_SAVE_FAILED_MESSAGE = "사진을 갤러리에 저장하지 못했어요."
    }

    private fun nextToast(text: String): UiMessage.Toast = UiMessage.Toast(
        id = nextMessageId++,
        text = text,
    )
}
