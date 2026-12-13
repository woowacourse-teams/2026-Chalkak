package com.stonefive.chalkak.feature.upload

import androidx.compose.runtime.Immutable
import com.stonefive.chalkak.core.ui.UiMessage
import com.stonefive.chalkak.domain.model.photoedit.PhotoEdit
import com.stonefive.chalkak.feature.instagramconsent.InstagramConsentInputState
import java.time.LocalDate

/**
 * 사진 올리기 화면 상태. 제목·이야기·인스타그램 ID 칸의 글은 [PhotoUploadViewModel]의 `TextFieldState`에 있고 여기에는 두지 않는다.
 */
@Immutable
data class PhotoUploadUiState(
    val selectedImage: String? = null,
    val selectedEdit: PhotoEdit = PhotoEdit(),
    val editingPhoto: PhotoEditRequest? = null,
    val imagePreparationStatus: ImagePreparationStatus = ImagePreparationStatus.Idle,
    val instagramConsent: InstagramConsentInputState = InstagramConsentInputState(),
    val showsDiscardConfirmation: Boolean = false,
    val topicTitle: String? = null,
    val isCameraAvailable: Boolean = true,
    val isTopicLoading: Boolean = false,
    val isSubmitting: Boolean = false,
    val topicErrorMessage: String? = null,
    val completedSubmission: PhotoUploadSubmission? = null,
    val pendingMessage: UiMessage? = null,
) {
    val canSubmit: Boolean
        get() = selectedImage != null &&
            !isTopicLoading &&
            !isSubmitting &&
            topicErrorMessage == null &&
            completedSubmission == null
}

/** 편집 화면에 띄울 사진. [id]가 바뀌면 새 편집 초안을 만든다. */
@Immutable
data class PhotoEditRequest(
    val id: Long,
    val imageUri: String,
    val initialEdit: PhotoEdit,
)

enum class ImagePreparationStatus {
    Idle,
    Preparing,
    Ready,
    Failed,
}

@Immutable
data class PhotoUploadSuccessContent(
    val date: LocalDate,
    val topic: String,
    val moderationStatus: String,
)
