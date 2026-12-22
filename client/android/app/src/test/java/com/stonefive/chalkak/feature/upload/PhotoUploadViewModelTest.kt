package com.stonefive.chalkak.feature.upload

import androidx.lifecycle.SavedStateHandle
import com.stonefive.chalkak.MainDispatcherRule
import com.stonefive.chalkak.core.crash.CrashFlow
import com.stonefive.chalkak.core.crash.RecordingCrashReporter
import com.stonefive.chalkak.core.designsystem.component.input.ChalkakMaxLengthTransformation
import com.stonefive.chalkak.core.designsystem.component.input.ChalkakTextLengthMetric
import com.stonefive.chalkak.core.designsystem.component.input.input
import com.stonefive.chalkak.core.ui.UiMessage
import com.stonefive.chalkak.domain.model.InstagramConsent
import com.stonefive.chalkak.domain.model.PostCreation
import com.stonefive.chalkak.domain.model.PostCreationFailure
import com.stonefive.chalkak.domain.model.PostCreationResult
import com.stonefive.chalkak.domain.model.PostCreationTopicResult
import com.stonefive.chalkak.domain.model.PostImagePreparation
import com.stonefive.chalkak.domain.model.PostImagePreparationResult
import com.stonefive.chalkak.domain.model.PostModerationStatus
import com.stonefive.chalkak.domain.model.Topic
import com.stonefive.chalkak.domain.model.UserSessionState
import com.stonefive.chalkak.domain.model.photoedit.CropWindow
import com.stonefive.chalkak.domain.model.photoedit.PhotoAdjustment
import com.stonefive.chalkak.domain.model.photoedit.PhotoAdjustmentLayers
import com.stonefive.chalkak.domain.model.photoedit.PhotoAdjustments
import com.stonefive.chalkak.domain.model.photoedit.PhotoEdit
import com.stonefive.chalkak.domain.model.photoedit.PhotoFilter
import com.stonefive.chalkak.domain.repository.PostCreationRepository
import com.stonefive.chalkak.feature.instagramconsent.INSTAGRAM_ID_MAX_LENGTH
import com.stonefive.chalkak.feature.instagramconsent.INVALID_INSTAGRAM_ID_MESSAGE
import com.stonefive.chalkak.feature.instagramconsent.InstagramConsentInputState
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PhotoUploadViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val postCreationRepository = FakePostCreationRepository()
    private val uploadTopicDate = LocalDate.of(2026, 8, 29)
    private val viewModel by lazy { PhotoUploadViewModel(postCreationRepository, uploadTopicDate) }

    @Test
    fun `업로드 제목에 붙여넣은 줄바꿈은 지운다`() {
        // Given 업로드 화면의 빈 제목 칸
        // When  "오늘\n하늘"을 붙여넣는다
        // Then  제목이 "오늘하늘"
        viewModel.captionState.input("오늘\n하늘", PhotoUploadCaptionInputTransformation)

        assertEquals(
            "오늘하늘",
            viewModel.captionState.text
                .toString(),
        )
    }

    @Test
    fun `입력한 텍스트는 화면이 다시 만들어져도 복원된다`() {
        // Given 업로드 제목 "노을"·설명 "퇴근길"·인스타 ID "chalkak.daily"를 입력한 SavedStateHandle
        // When  같은 SavedStateHandle로 ViewModel을 다시 만든다
        // Then  각 칸의 텍스트가 입력한 값 그대로
        val handle = SavedStateHandle()
        val original = PhotoUploadViewModel(postCreationRepository, uploadTopicDate, savedStateHandle = handle)
        original.captionState.input("노을")
        original.descriptionState.input("퇴근길")
        original.instagramIdState.input("chalkak.daily")

        val restored = PhotoUploadViewModel(
            postCreationRepository,
            uploadTopicDate,
            savedStateHandle = SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) }),
        )

        assertEquals(
            "노을",
            restored.captionState.text
                .toString(),
        )
        assertEquals(
            "퇴근길",
            restored.descriptionState.text
                .toString(),
        )
        assertEquals(
            "chalkak.daily",
            restored.instagramIdState.text
                .toString(),
        )
    }

    @Test
    fun `인스타 ID 형식 오류 뒤 ID를 고치면 오류가 지워진다`() = runTest {
        // Given 서버가 인스타 ID 형식을 거절해 오류 문구가 보이는 업로드 화면
        // When  ID 칸에 "chalkak_daily"를 입력한다
        // Then  인스타 ID 오류가 null
        postCreationRepository.result = PostCreationResult.Failure(PostCreationFailure.InvalidInstagramId)
        viewModel.selectPhoto("content://media/photo/1")
        viewModel.onAction(PhotoUploadUiAction.InstagramUploadAgreedChanged(true))
        viewModel.instagramIdState.input("chalkak-daily")
        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)
        assertEquals(INVALID_INSTAGRAM_ID_MESSAGE, viewModel.uiState.value.instagramConsent.instagramIdError)

        viewModel.instagramIdState.input("chalkak_daily")

        assertEquals(null, viewModel.uiState.value.instagramConsent.instagramIdError)
    }

    @Test
    fun `업로드에 성공하면 입력 칸이 비워진다`() = runTest {
        // Given 제목 "노을", 설명 "퇴근길"을 입력한 업로드 화면
        // When  업로드가 성공한다 (화면은 완료를 받으면 reset을 부른다)
        // Then  제목·설명 칸이 빈 문자열이고 저장된 입력값도 지워진다
        postCreationRepository.result = PostCreationResult.Success(
            PostCreation(
                postId = "post-id",
                topic = postCreationRepository.defaultTopic,
                moderationStatus = PostModerationStatus.PENDING,
            ),
        )
        val handle = SavedStateHandle()
        val model = PhotoUploadViewModel(postCreationRepository, uploadTopicDate, savedStateHandle = handle)
        model.selectPhoto("content://media/photo/1")
        model.captionState.input("노을")
        model.descriptionState.input("퇴근길")

        model.onAction(PhotoUploadUiAction.SubmitClicked)
        advanceUntilIdle()
        assertEquals(
            "노을",
            model.uiState.value.completedSubmission
                ?.caption,
        )
        model.reset()

        assertEquals(
            "",
            model.captionState.text
                .toString(),
        )
        assertEquals(
            "",
            model.descriptionState.text
                .toString(),
        )
        assertFalse(handle.contains("upload_caption"))
        assertFalse(handle.contains("upload_description"))
    }

    @Test
    fun `저장해 둔 인스타 동의를 불러오면 ID 칸이 채워진다`() = runTest {
        // Given 이 사용자에게 저장된 동의(동의함, "chalkak.daily")
        // When  업로드 화면을 연다
        // Then  ID 칸이 "chalkak.daily", 동의가 켜짐
        val preferences = FakeInstagramConsentPreferences().apply {
            value = InstagramConsent(agreed = true, instagramId = "chalkak.daily")
        }

        val model = PhotoUploadViewModel(
            postCreationRepository,
            uploadTopicDate,
            sessionState = MutableStateFlow(UserSessionState.Authenticated("user-a")),
            instagramConsentPreferences = preferences,
        )
        advanceUntilIdle()

        assertEquals(
            "chalkak.daily",
            model.instagramIdState.text
                .toString(),
        )
        assertTrue(model.uiState.value.instagramConsent.agreed)
    }

    @Test
    fun `원격 설정으로 사진 편집이 꺼져 있으면 편집 화면 없이 원본을 고른다`() = runTest {
        val viewModel = PhotoUploadViewModel(
            postCreationRepository,
            uploadTopicDate,
            isPhotoEditEnabled = { false },
        )
        val image = "content://media/photo/1"

        viewModel.onImageSelected(image)

        assertEquals(null, viewModel.uiState.value.editingPhoto)
        assertEquals(image, viewModel.uiState.value.selectedImage)
        assertEquals(PhotoEdit(), viewModel.uiState.value.selectedEdit)

        viewModel.onPhotoClick()

        assertEquals(null, viewModel.uiState.value.editingPhoto)
    }

    @Test
    fun `사진 편집이 꺼져 있어도 선택한 원본과 제목을 복원하고 자동 제출하지 않는다`() {
        val handle = SavedStateHandle()
        val original = PhotoUploadViewModel(
            postCreationRepository,
            uploadTopicDate,
            isPhotoEditEnabled = { false },
            savedStateHandle = handle,
        )
        original.onImageSelected("content://original")
        original.captionState.input("바다", PhotoUploadCaptionInputTransformation)
        original.descriptionState.input("파도 소리")

        val snapshot = SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) })
        val restored = PhotoUploadViewModel(
            postCreationRepository,
            uploadTopicDate,
            isPhotoEditEnabled = { false },
            savedStateHandle = snapshot,
        )

        assertEquals("content://original", restored.uiState.value.selectedImage)
        assertEquals(
            "바다",
            restored.captionState.text
                .toString(),
        )
        assertEquals(
            "파도 소리",
            restored.descriptionState.text
                .toString(),
        )
        assertEquals(PhotoEdit(), restored.uiState.value.selectedEdit)
        assertEquals(PhotoEdit(), postCreationRepository.preparedEdits.last())
        assertEquals(ImagePreparationStatus.Ready, restored.uiState.value.imagePreparationStatus)
        assertEquals(null, restored.uiState.value.editingPhoto)
        assertFalse(restored.uiState.value.isSubmitting)
        assertEquals(0, postCreationRepository.callCount)
    }

    @Test
    fun `사진 편집을 끈 뒤 복원해도 확정한 편집은 유지하고 편집기를 다시 열지 않는다`() {
        val handle = SavedStateHandle()
        val original = PhotoUploadViewModel(postCreationRepository, uploadTopicDate, savedStateHandle = handle)
        original.selectPhoto("content://edited", croppedMonoEdit)

        val snapshot = SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) })
        val restored = PhotoUploadViewModel(
            postCreationRepository,
            uploadTopicDate,
            isPhotoEditEnabled = { false },
            savedStateHandle = snapshot,
        )
        restored.onPhotoClick()

        assertEquals("content://edited", restored.uiState.value.selectedImage)
        assertEquals(croppedMonoEdit, restored.uiState.value.selectedEdit)
        assertEquals(croppedMonoEdit, postCreationRepository.preparedEdits.last())
        assertEquals(null, restored.uiState.value.editingPhoto)
        assertEquals(ImagePreparationStatus.Ready, restored.uiState.value.imagePreparationStatus)
        assertFalse(restored.uiState.value.isSubmitting)
        assertEquals(0, postCreationRepository.callCount)
    }

    @Test
    fun `저장된 사진을 다시 준비하되 자동 제출하지 않는다`() {
        val image = "content://media/photo/restored"
        val handle = SavedStateHandle(mapOf("upload_selected_image" to image, "upload_caption" to "제목"))
        val restored = PhotoUploadViewModel(postCreationRepository, uploadTopicDate, savedStateHandle = handle)

        assertEquals(image, restored.uiState.value.selectedImage)
        assertEquals(
            "제목",
            restored.captionState.text
                .toString(),
        )
        assertEquals(listOf(image), postCreationRepository.preparedImageUris)
        assertEquals(listOf(PhotoEdit()), postCreationRepository.preparedEdits)
        assertEquals(ImagePreparationStatus.Ready, restored.uiState.value.imagePreparationStatus)
        assertFalse(restored.uiState.value.isSubmitting)
        assertEquals(0, postCreationRepository.callCount)
    }

    @Test
    fun `저장된 편집의 필터를 알 수 없으면 사진 재선택을 안내한다`() {
        assertInvalidRestoredEdit(croppedMonoEdit.toSavedState().apply { put("filter", "Unknown") })
    }

    @Test
    fun `저장된 편집에 필수 값이 없으면 사진 재선택을 안내한다`() {
        assertInvalidRestoredEdit(croppedMonoEdit.toSavedState().apply { remove("cropWidth") })
    }

    private fun assertInvalidRestoredEdit(edit: HashMap<String, String>) {
        val handle = SavedStateHandle(
            mapOf(
                "upload_selected_image" to "content://edited",
                "upload_selected_edit" to edit,
                "upload_caption" to "작성 중",
            ),
        )
        val restored = PhotoUploadViewModel(postCreationRepository, uploadTopicDate, savedStateHandle = handle)

        assertEquals(
            "작성 중",
            restored.captionState.text
                .toString(),
        )
        assertEquals("작성 중", handle.get<String>("upload_caption"))
        assertEquals(null, restored.uiState.value.selectedImage)
        assertFalse(handle.contains("upload_selected_image"))
        assertFalse(handle.contains("upload_selected_edit"))
        assertEquals(0, postCreationRepository.prepareCount)
        assertEquals(0, postCreationRepository.callCount)
        assertFalse(restored.uiState.value.isSubmitting)
        assertFalse(restored.uiState.value.canSubmit)
        assertEquals(
            "사진 편집 정보를 복원하지 못했어요. 사진을 다시 선택해 주세요.",
            (restored.uiState.value.pendingMessage as UiMessage.Toast).text,
        )
    }

    @Test
    fun `선택한 사진을 저장하고 초기화하면 복원하지 않는다`() {
        val handle = SavedStateHandle()
        val original = PhotoUploadViewModel(postCreationRepository, uploadTopicDate, savedStateHandle = handle)
        original.selectPhoto("content://media/photo/1")
        original.selectPhoto("content://media/photo/2")

        val snapshot = mapOf("upload_selected_image" to handle.get<String>("upload_selected_image"))
        val restored = PhotoUploadViewModel(
            postCreationRepository,
            uploadTopicDate,
            savedStateHandle = SavedStateHandle(snapshot),
        )
        assertEquals("content://media/photo/2", restored.uiState.value.selectedImage)

        original.reset()
        assertFalse(handle.contains("upload_selected_image"))
        assertFalse(handle.contains("upload_selected_edit"))
        val prepareCount = postCreationRepository.prepareCount
        val reopened = PhotoUploadViewModel(postCreationRepository, uploadTopicDate, savedStateHandle = handle)
        assertEquals(null, reopened.uiState.value.selectedImage)
        assertEquals(prepareCount, postCreationRepository.prepareCount)
    }

    @Test
    fun `복원한 사진을 읽지 못해도 제목을 유지하고 실패를 표시한다`() {
        postCreationRepository.prepareResults += PostImagePreparationResult.Failure(
            PostCreationFailure.ImagePreparationFailed,
        )
        val handle = SavedStateHandle(mapOf("upload_selected_image" to "content://missing", "upload_caption" to "제목"))
        val restored = PhotoUploadViewModel(postCreationRepository, uploadTopicDate, savedStateHandle = handle)

        assertEquals(
            "제목",
            restored.captionState.text
                .toString(),
        )
        assertEquals(ImagePreparationStatus.Failed, restored.uiState.value.imagePreparationStatus)
        assertEquals(
            "사진을 준비하지 못했어요. 다시 시도해 주세요.",
            (restored.uiState.value.pendingMessage as UiMessage.Toast).text,
        )
        assertEquals(0, postCreationRepository.callCount)
    }

    @Test
    fun `복원 중 새 사진을 선택하면 이전 준비 결과가 덮어쓰지 않는다`() = runTest {
        val gate = CompletableDeferred<Unit>()
        postCreationRepository.prepareAwait = gate
        val handle = SavedStateHandle(mapOf("upload_selected_image" to "content://old"))
        val restored = PhotoUploadViewModel(postCreationRepository, uploadTopicDate, savedStateHandle = handle)

        restored.selectPhoto("content://new", croppedMonoEdit)
        gate.complete(Unit)
        testScheduler.advanceUntilIdle()

        assertEquals("content://new", restored.uiState.value.selectedImage)
        assertEquals("content://new", handle.get<String>("upload_selected_image"))
        assertEquals(croppedMonoEdit, restored.uiState.value.selectedEdit)
        assertEquals(croppedMonoEdit, postCreationRepository.preparedEdits.last())
        assertEquals(ImagePreparationStatus.Ready, restored.uiState.value.imagePreparationStatus)
        assertEquals(0, postCreationRepository.callCount)
    }

    @Test
    fun `확정한 사진과 전체 편집 값을 복원해 다시 준비한다`() {
        val handle = SavedStateHandle()
        val original = PhotoUploadViewModel(postCreationRepository, uploadTopicDate, savedStateHandle = handle)
        val edit = croppedMonoEdit.copy(
            straightenDegrees = 2.5f,
            adjustmentLayers = PhotoAdjustmentLayers(
                automatic = PhotoAdjustments(exposure = 0.4f, warmth = -0.2f),
                intensity = 0.7f,
                manual = mapOf(PhotoAdjustment.Contrast to 0.3f, PhotoAdjustment.Shadows to -0.1f),
            ),
        )
        original.captionState.input("바다", PhotoUploadCaptionInputTransformation)
        original.selectPhoto("content://edited", edit)

        val snapshot = SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) })
        val restored = PhotoUploadViewModel(postCreationRepository, uploadTopicDate, savedStateHandle = snapshot)

        assertEquals("content://edited", restored.uiState.value.selectedImage)
        assertEquals(
            "바다",
            restored.captionState.text
                .toString(),
        )
        assertEquals(edit, restored.uiState.value.selectedEdit)
        assertEquals(edit, postCreationRepository.preparedEdits.last())
        assertEquals(ImagePreparationStatus.Ready, restored.uiState.value.imagePreparationStatus)
        assertEquals(null, restored.uiState.value.editingPhoto)
        assertFalse(restored.uiState.value.isSubmitting)
        assertEquals(0, postCreationRepository.callCount)

        original.reset()
        assertFalse(handle.contains("upload_selected_edit"))
        assertFalse(handle.contains("upload_selected_image"))
        assertFalse(handle.contains("upload_caption"))
        val reopened = PhotoUploadViewModel(postCreationRepository, uploadTopicDate, savedStateHandle = handle)
        assertEquals(PhotoEdit(), reopened.uiState.value.selectedEdit)
        assertEquals(null, reopened.uiState.value.selectedImage)
        assertEquals(
            "",
            reopened.captionState.text
                .toString(),
        )
    }

    @Test
    fun `복원 중 새 사진 편집을 취소하면 기존 사진과 편집의 준비를 유지한다`() = runTest {
        val gate = CompletableDeferred<Unit>()
        postCreationRepository.prepareAwait = gate
        val handle = SavedStateHandle(
            mapOf(
                "upload_selected_image" to "content://old",
                "upload_selected_edit" to croppedMonoEdit.toSavedState(),
            ),
        )
        val restored = PhotoUploadViewModel(postCreationRepository, uploadTopicDate, savedStateHandle = handle)

        restored.onImageSelected("content://new")
        restored.onEditCanceled()
        gate.complete(Unit)
        testScheduler.advanceUntilIdle()

        assertEquals("content://old", restored.uiState.value.selectedImage)
        assertEquals(croppedMonoEdit, restored.uiState.value.selectedEdit)
        assertEquals("content://old", handle.get<String>("upload_selected_image"))
        assertEquals(croppedMonoEdit, handle.get<HashMap<String, String>>("upload_selected_edit")?.toPhotoEdit())
        assertEquals(listOf("content://old"), postCreationRepository.preparedImageUris)
        assertEquals(listOf(croppedMonoEdit), postCreationRepository.preparedEdits)
        assertEquals(ImagePreparationStatus.Ready, restored.uiState.value.imagePreparationStatus)
        assertEquals(0, postCreationRepository.callCount)
    }

    @Test
    fun `저장된 제목을 복원하되 자동 제출하지 않는다`() {
        val handle = SavedStateHandle(mapOf("upload_caption" to "작성 중"))
        val restored = PhotoUploadViewModel(postCreationRepository, uploadTopicDate, savedStateHandle = handle)

        assertEquals(
            "작성 중",
            restored.captionState.text
                .toString(),
        )
        assertFalse(restored.uiState.value.isSubmitting)
        assertEquals(0, postCreationRepository.callCount)
    }

    @Test
    fun `변경한 제목을 저장하고 새 ViewModel에서 복원한다`() {
        val handle = SavedStateHandle()
        val original = PhotoUploadViewModel(postCreationRepository, uploadTopicDate, savedStateHandle = handle)
        original.captionState.input("바다", PhotoUploadCaptionInputTransformation)

        val restoredHandle = SavedStateHandle(mapOf("upload_caption" to handle.get<String>("upload_caption")))
        val restored = PhotoUploadViewModel(postCreationRepository, uploadTopicDate, savedStateHandle = restoredHandle)

        assertEquals(
            "바다",
            restored.captionState.text
                .toString(),
        )
        original.captionState.input("", PhotoUploadCaptionInputTransformation)
        assertEquals("", handle.get<String>("upload_caption"))
    }

    @Test
    fun `초기화하면 저장한 제목도 제거한다`() {
        val handle = SavedStateHandle(mapOf("upload_caption" to "작성 중"))
        val original = PhotoUploadViewModel(postCreationRepository, uploadTopicDate, savedStateHandle = handle)

        original.reset()

        assertFalse(handle.contains("upload_caption"))
        val restored = PhotoUploadViewModel(postCreationRepository, uploadTopicDate, savedStateHandle = handle)
        assertEquals(
            "",
            restored.captionState.text
                .toString(),
        )
    }

    @Test
    fun `입력 내용이 없거나 공백뿐이면 확인 없이 뒤로 간다`() = runTest {
        viewModel.onBackRequested()
        assertFalse(viewModel.uiState.value.hasUnsavedDraft)
        assertFalse(viewModel.uiState.value.showsDiscardConfirmation)
        viewModel.captionState.input(" \n ", PhotoUploadCaptionInputTransformation)
        viewModel.onBackRequested()
        assertFalse(viewModel.uiState.value.hasUnsavedDraft)
        assertFalse(viewModel.uiState.value.showsDiscardConfirmation)
    }

    @Test
    fun `설명 작성 중 뒤로 가기를 취소하면 입력을 유지한다`() = runTest {
        viewModel.captionState.input("작품 제목", PhotoUploadCaptionInputTransformation)
        viewModel.onBackRequested()

        assertTrue(viewModel.uiState.value.showsDiscardConfirmation)
        assertTrue(viewModel.uiState.value.hasUnsavedDraft)
        viewModel.onDiscardDismissed()

        assertFalse(viewModel.uiState.value.showsDiscardConfirmation)
        assertEquals(
            "작품 제목",
            viewModel.captionState.text
                .toString(),
        )
        assertTrue(viewModel.uiState.value.hasUnsavedDraft)
    }

    @Test
    fun `사진 선택 후에는 버리기를 확인해야 뒤로 간다`() = runTest {
        val image = "content://media/photo/1"
        viewModel.selectPhoto(image)
        viewModel.onBackRequested()

        assertTrue(viewModel.uiState.value.showsDiscardConfirmation)
        assertEquals(image, viewModel.uiState.value.selectedImage)
        assertTrue(viewModel.uiState.value.hasUnsavedDraft)
        viewModel.onDiscardConfirmed()

        assertFalse(viewModel.uiState.value.showsDiscardConfirmation)
        viewModel.onDiscardConfirmed()
        assertFalse(viewModel.uiState.value.showsDiscardConfirmation)
    }

    @Test
    fun `전시 중에는 뒤로 가기로 제출을 중단하지 않는다`() = runTest {
        val gate = CompletableDeferred<Unit>()
        postCreationRepository.await = gate
        viewModel.selectPhoto("content://media/photo/1")
        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)
        assertTrue(viewModel.uiState.value.isSubmitting)

        viewModel.onBackRequested()

        assertFalse(viewModel.uiState.value.showsDiscardConfirmation)
        assertTrue(viewModel.uiState.value.isSubmitting)
        gate.complete(Unit)
    }

    @Test
    fun `업로드 화면을 열면 고정한 날짜의 주제를 미리 조회한다`() {
        assertFalse(viewModel.uiState.value.isTopicLoading)
        assertEquals(listOf(uploadTopicDate), postCreationRepository.requestedTopicDates)
        assertEquals(0, postCreationRepository.callCount)
    }

    @Test
    fun `캐시가 있으면 즉시 노출하고 재조회한 주제가 다르면 교체한다`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val repository = FakePostCreationRepository().apply {
            cachedTopic = Topic("cached-topic-id", "틈", uploadTopicDate)
            topicAwait = gate
            topicResult = PostCreationTopicResult.Success(Topic("fresh-topic-id", "빛", uploadTopicDate))
        }

        val cachedViewModel = PhotoUploadViewModel(repository, uploadTopicDate)

        assertEquals("틈", cachedViewModel.uiState.value.topicTitle)
        assertTrue(cachedViewModel.uiState.value.isTopicLoading)

        gate.complete(Unit)
        testScheduler.advanceUntilIdle()

        assertEquals("빛", cachedViewModel.uiState.value.topicTitle)
        assertFalse(cachedViewModel.uiState.value.isTopicLoading)
    }

    @Test
    fun `캐시가 없으면 재조회 완료 전까지 주제 문구를 노출하지 않는다`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val repository = FakePostCreationRepository().apply { topicAwait = gate }

        val uncachedViewModel = PhotoUploadViewModel(repository, uploadTopicDate)

        assertEquals(null, uncachedViewModel.uiState.value.topicTitle)
        assertTrue(uncachedViewModel.uiState.value.isTopicLoading)

        gate.complete(Unit)
        testScheduler.advanceUntilIdle()

        assertEquals(repository.defaultTopic.title, uncachedViewModel.uiState.value.topicTitle)
    }

    @Test
    fun `사진을 선택하면 제출할 수 있다`() {
        val image = "content://media/photo/1"

        viewModel.selectPhoto(image)

        assertSame(image, viewModel.uiState.value.selectedImage)
        assertEquals(1, postCreationRepository.prepareCount)
        assertEquals(ImagePreparationStatus.Ready, viewModel.uiState.value.imagePreparationStatus)
        assertTrue(viewModel.uiState.value.canSubmit)
    }

    @Test
    fun `사진을 고르면 편집 화면을 띄우고 편집을 완료해야 준비를 시작한다`() {
        val image = "content://media/photo/1"

        viewModel.onImageSelected(image)

        assertEquals(
            PhotoEditRequest(id = 0, imageUri = image, initialEdit = PhotoEdit()),
            viewModel.uiState.value.editingPhoto,
        )
        assertEquals(null, viewModel.uiState.value.selectedImage)
        assertEquals(0, postCreationRepository.prepareCount)

        viewModel.onEditConfirmed(image, croppedMonoEdit)

        assertEquals(null, viewModel.uiState.value.editingPhoto)
        assertEquals(image, viewModel.uiState.value.selectedImage)
        assertEquals(croppedMonoEdit, viewModel.uiState.value.selectedEdit)
        assertEquals(listOf(croppedMonoEdit), postCreationRepository.preparedEdits)
        assertEquals(ImagePreparationStatus.Ready, viewModel.uiState.value.imagePreparationStatus)
    }

    @Test
    fun `카메라로 찍은 사진도 편집 화면을 먼저 띄운다`() {
        val image = "content://media/capture/1"

        viewModel.onCapturedImageCompleted(image, captureFilePath = null, saveToGallery = false)

        assertEquals(
            image,
            viewModel.uiState.value.editingPhoto
                ?.imageUri,
        )
        assertEquals(0, postCreationRepository.prepareCount)
    }

    @Test
    fun `처음 고른 사진의 편집을 취소하면 선택하지 않는다`() {
        viewModel.onImageSelected("content://media/photo/1")

        viewModel.onEditCanceled()

        assertEquals(null, viewModel.uiState.value.editingPhoto)
        assertEquals(null, viewModel.uiState.value.selectedImage)
        assertFalse(viewModel.uiState.value.canSubmit)
        assertEquals(0, postCreationRepository.prepareCount)
    }

    @Test
    fun `다른 사진을 고른 뒤 편집을 취소하면 기존 사진과 준비 결과를 유지한다`() {
        viewModel.selectPhoto("content://media/photo/1", croppedMonoEdit)

        viewModel.onImageSelected("content://media/photo/2")
        viewModel.onEditCanceled()

        assertEquals("content://media/photo/1", viewModel.uiState.value.selectedImage)
        assertEquals(croppedMonoEdit, viewModel.uiState.value.selectedEdit)
        assertTrue(postCreationRepository.discardedPreparations.isEmpty())
        assertEquals(1, postCreationRepository.prepareCount)
    }

    @Test
    fun `사진을 탭하면 현재 편집 값으로 다시 편집하고 취소하면 이전 편집을 유지한다`() {
        val image = "content://media/photo/1"
        viewModel.selectPhoto(image, croppedMonoEdit)

        viewModel.onPhotoClick()

        assertEquals(
            PhotoEditRequest(id = 1, imageUri = image, initialEdit = croppedMonoEdit),
            viewModel.uiState.value.editingPhoto,
        )

        viewModel.onEditCanceled()

        assertEquals(croppedMonoEdit, viewModel.uiState.value.selectedEdit)
        assertEquals(1, postCreationRepository.prepareCount)
        assertTrue(postCreationRepository.discardedPreparations.isEmpty())
    }

    @Test
    fun `다시 편집을 완료하면 이전 준비 결과를 폐기하고 새 편집으로 준비한다`() {
        val image = "content://media/photo/1"
        viewModel.selectPhoto(image)
        val firstPreparation = postCreationRepository.preparations.single()

        viewModel.onPhotoClick()
        viewModel.onEditConfirmed(image, croppedMonoEdit)

        assertEquals(listOf(firstPreparation), postCreationRepository.discardedPreparations)
        assertEquals(listOf(PhotoEdit(), croppedMonoEdit), postCreationRepository.preparedEdits)
        assertEquals(croppedMonoEdit, viewModel.uiState.value.selectedEdit)
        assertEquals(ImagePreparationStatus.Ready, viewModel.uiState.value.imagePreparationStatus)
    }

    @Test
    fun `준비 중에 다시 편집을 완료하면 이전 준비를 취소한다`() = runTest {
        val gate = CompletableDeferred<Unit>()
        postCreationRepository.prepareAwait = gate
        val image = "content://media/photo/1"
        viewModel.selectPhoto(image)

        viewModel.onPhotoClick()
        viewModel.onEditConfirmed(image, croppedMonoEdit)
        gate.complete(Unit)
        testScheduler.advanceUntilIdle()

        assertEquals(2, postCreationRepository.prepareCount)
        assertEquals(1, postCreationRepository.preparations.size)
        assertEquals(croppedMonoEdit, postCreationRepository.preparedEdits.last())
        assertEquals(ImagePreparationStatus.Ready, viewModel.uiState.value.imagePreparationStatus)
    }

    @Test
    fun `편집을 바꾸지 않고 완료하면 다시 준비하지 않는다`() {
        val image = "content://media/photo/1"
        viewModel.selectPhoto(image, croppedMonoEdit)

        viewModel.onPhotoClick()
        viewModel.onEditConfirmed(image, croppedMonoEdit)

        assertEquals(1, postCreationRepository.prepareCount)
        assertTrue(postCreationRepository.discardedPreparations.isEmpty())
    }

    @Test
    fun `제출 결과에 편집 값을 함께 담는다`() = runTest {
        postCreationRepository.result = PostCreationResult.Success(
            PostCreation(
                postId = "post-id",
                topic = postCreationRepository.defaultTopic,
                moderationStatus = PostModerationStatus.VALIDATING,
            ),
        )
        viewModel.selectPhoto("content://media/photo/1", croppedMonoEdit)

        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)

        assertEquals(
            croppedMonoEdit,
            viewModel.uiState.value.completedSubmission
                ?.edit,
        )
    }

    @Test
    fun `카메라 사진 갤러리 저장 실패는 업로드 선택 상태를 유지하고 토스트로 알린다`() {
        val image = "content://media/photo/1"
        viewModel.selectPhoto(image)

        viewModel.onCapturedImageSaveFailed()

        assertSame(image, viewModel.uiState.value.selectedImage)
        assertTrue(viewModel.uiState.value.canSubmit)
        assertEquals(
            "사진을 갤러리에 저장하지 못했어요.",
            (viewModel.uiState.value.pendingMessage as UiMessage.Toast).text,
        )
    }

    @Test
    fun `게시 중 예상 못한 오류는 photo_upload 흐름으로 보내고 메시지는 그대로 보여 준다`() = runTest {
        // Given  게시 요청이 예상 못한 오류를 던진다
        // When   사진을 게시한다
        // Then   오류 1건이 photo_upload로 기록되고, 실패 메시지는 지금과 같다 (#1107 TC 3)
        val crashReporter = RecordingCrashReporter()
        val viewModel = PhotoUploadViewModel(postCreationRepository, uploadTopicDate, crashReporter = crashReporter)
        val error = IllegalStateException("unexpected")
        postCreationRepository.createPostError = error

        viewModel.selectPhoto("content://media/photo/1")
        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)
        testScheduler.advanceUntilIdle()

        assertEquals(listOf(error to CrashFlow.PhotoUpload), crashReporter.nonFatals)
        assertEquals(
            "전시를 완료하지 못했어요. 다시 시도해 주세요.",
            (viewModel.uiState.value.pendingMessage as UiMessage.Toast).text,
        )
    }

    @Test
    fun `사진 준비 중 제출하면 완료를 기다린 뒤 자동 제출한다`() = runTest {
        val gate = CompletableDeferred<Unit>()
        postCreationRepository.prepareAwait = gate
        postCreationRepository.result = PostCreationResult.Success(
            PostCreation(
                postId = "post-id",
                topic = postCreationRepository.defaultTopic,
                moderationStatus = PostModerationStatus.VALIDATING,
            ),
        )

        viewModel.selectPhoto("content://media/photo/1")
        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)

        assertEquals(ImagePreparationStatus.Preparing, viewModel.uiState.value.imagePreparationStatus)
        assertTrue(viewModel.uiState.value.isSubmitting)
        assertEquals(0, postCreationRepository.callCount)

        gate.complete(Unit)
        testScheduler.advanceUntilIdle()

        assertEquals(1, postCreationRepository.callCount)
        assertTrue(viewModel.uiState.value.completedSubmission != null)
    }

    @Test
    fun `선제 준비 실패를 즉시 표시하고 제출로 다시 준비한다`() = runTest {
        postCreationRepository.prepareResults += PostImagePreparationResult.Failure(
            PostCreationFailure.NetworkUnavailable,
        )
        postCreationRepository.result = PostCreationResult.Success(
            PostCreation(
                postId = "post-id",
                topic = postCreationRepository.defaultTopic,
                moderationStatus = PostModerationStatus.VALIDATING,
            ),
        )
        viewModel.selectPhoto("content://media/photo/1")

        assertEquals(ImagePreparationStatus.Failed, viewModel.uiState.value.imagePreparationStatus)
        assertEquals(
            "네트워크 연결을 확인해 주세요.",
            (viewModel.uiState.value.pendingMessage as UiMessage.Toast).text,
        )
        assertTrue(viewModel.uiState.value.canSubmit)

        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)

        assertEquals(2, postCreationRepository.prepareCount)
        assertEquals(1, postCreationRepository.callCount)
        assertTrue(viewModel.uiState.value.completedSubmission != null)
    }

    @Test
    fun `사진을 교체하면 이전 준비 결과를 폐기한다`() {
        viewModel.selectPhoto("content://media/photo/1")
        val firstPreparation = postCreationRepository.preparations.single()

        viewModel.selectPhoto("content://media/photo/2")

        assertEquals(listOf(firstPreparation), postCreationRepository.discardedPreparations)
        assertEquals("content://media/photo/2", viewModel.uiState.value.selectedImage)
        assertEquals(2, postCreationRepository.prepareCount)
    }

    @Test
    fun `캡션 변경은 상태에 반영된다`() {
        viewModel.captionState.input("오늘의 사진", PhotoUploadCaptionInputTransformation)

        assertEquals(
            "오늘의 사진",
            viewModel.captionState.text
                .toString(),
        )
    }

    @Test
    fun `사진을 고른 뒤 다시 편집해도 제목과 이야기를 유지한다`() {
        viewModel.selectPhoto("content://media/photo/1")
        viewModel.captionState.input("한낮의 다리", PhotoUploadCaptionInputTransformation)
        viewModel.descriptionState.input("퇴근길에 만난 노을")

        viewModel.onPhotoClick()
        viewModel.onEditConfirmed("content://media/photo/1", PhotoEdit())

        assertEquals("content://media/photo/1", viewModel.uiState.value.selectedImage)
        assertEquals(
            "한낮의 다리",
            viewModel.captionState.text
                .toString(),
        )
        assertEquals(
            "퇴근길에 만난 노을",
            viewModel.descriptionState.text
                .toString(),
        )
    }

    @Test
    fun `저장 상태를 복원하면 사진과 제목과 이야기를 유지한다`() {
        val handle = SavedStateHandle()
        val original = PhotoUploadViewModel(
            postCreationRepository,
            uploadTopicDate,
            isPhotoEditEnabled = { false },
            savedStateHandle = handle,
        )
        original.onImageSelected("content://original")
        original.captionState.input("한낮의 다리", PhotoUploadCaptionInputTransformation)
        original.descriptionState.input("퇴근길에 만난 노을")

        val restored = PhotoUploadViewModel(
            postCreationRepository,
            uploadTopicDate,
            isPhotoEditEnabled = { false },
            savedStateHandle = SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) }),
        )

        assertEquals("content://original", restored.uiState.value.selectedImage)
        assertEquals(
            "한낮의 다리",
            restored.captionState.text
                .toString(),
        )
        assertEquals(
            "퇴근길에 만난 노을",
            restored.descriptionState.text
                .toString(),
        )
    }

    @Test
    fun `제목은 한 줄이라 붙여넣은 줄바꿈을 지운다`() {
        viewModel.captionState.input("한낮의\r\n다리", PhotoUploadCaptionInputTransformation)

        assertEquals(
            "한낮의다리",
            viewModel.captionState.text
                .toString(),
        )
    }

    @Test
    fun `설명만 입력해도 뒤로 가기 전에 확인한다`() = runTest {
        viewModel.descriptionState.input(" \n ")
        viewModel.onBackRequested()
        assertFalse(viewModel.uiState.value.hasUnsavedDraft)
        assertFalse(viewModel.uiState.value.showsDiscardConfirmation)

        viewModel.descriptionState.input("노을")
        viewModel.onBackRequested()

        assertTrue(viewModel.uiState.value.showsDiscardConfirmation)
    }

    @Test
    fun `사진이 없으면 제출하지 않는다`() {
        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)

        assertFalse(viewModel.uiState.value.isSubmitting)
        assertEquals(0, postCreationRepository.callCount)
    }

    @Test
    fun `성공 결과는 실제 제출 정보와 함께 durable 상태가 된다`() = runTest {
        postCreationRepository.result = PostCreationResult.Success(
            PostCreation(
                postId = "post-id",
                topic = Topic(
                    id = "topic-id",
                    title = "바다",
                    date = LocalDate.of(2026, 8, 29),
                ),
                moderationStatus = PostModerationStatus.PENDING,
            ),
        )
        val image = "content://media/photo/1"
        viewModel.selectPhoto(image)
        viewModel.captionState.input("한낮의 다리", PhotoUploadCaptionInputTransformation)
        viewModel.descriptionState.input("햇빛이 강물에 부서졌어요.")

        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)

        assertEquals(
            listOf<Pair<String?, String?>>("한낮의 다리" to "햇빛이 강물에 부서졌어요."),
            postCreationRepository.requestedTexts,
        )

        assertEquals(
            PhotoUploadSubmission(
                imageModel = image,
                edit = PhotoEdit(),
                caption = "한낮의 다리",
                content = PhotoUploadSuccessContent(
                    date = LocalDate.of(2026, 8, 29),
                    topic = "바다",
                    moderationStatus = "PENDING",
                ),
            ),
            viewModel.uiState.value.completedSubmission,
        )
        assertFalse(viewModel.uiState.value.isSubmitting)
    }

    @Test
    fun `제출 완료 후 반복 탭은 repository를 다시 호출하지 않는다`() = runTest {
        postCreationRepository.result = PostCreationResult.Success(
            PostCreation(
                postId = "post-id",
                topic = Topic(
                    id = "topic-id",
                    title = "바다",
                    date = uploadTopicDate,
                ),
                moderationStatus = PostModerationStatus.PENDING,
            ),
        )
        viewModel.selectPhoto("content://media/photo/1")

        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)
        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)

        assertEquals(1, postCreationRepository.callCount)
        assertFalse(viewModel.uiState.value.canSubmit)
        assertTrue(viewModel.uiState.value.completedSubmission != null)
    }

    @Test
    fun `처리 중 반복 탭은 repository를 한 번만 호출한다`() = runTest {
        val gate = CompletableDeferred<Unit>()
        postCreationRepository.await = gate
        viewModel.selectPhoto("content://media/photo/1")

        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)
        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)

        assertEquals(1, postCreationRepository.callCount)
        assertEquals(
            uploadTopicDate,
            postCreationRepository.requestedTopics
                .single()
                .date,
        )
        assertTrue(viewModel.uiState.value.isSubmitting)

        gate.complete(Unit)
        testScheduler.advanceUntilIdle()

        assertFalse(viewModel.uiState.value.isSubmitting)
    }

    @Test
    fun `자정이 지나도 업로드 화면 진입 시 고정한 주제 날짜로 제출한다`() = runTest {
        viewModel.selectPhoto("content://media/photo/1")

        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)

        assertEquals(listOf(uploadTopicDate), postCreationRepository.requestedTopicDates)
        assertEquals(
            uploadTopicDate,
            postCreationRepository.requestedTopics
                .single()
                .date,
        )
    }

    @Test
    fun `주제 선조회 실패 후 재시도하면 주제를 다시 조회하고 제출할 수 있다`() = runTest {
        val repository = FakePostCreationRepository().apply {
            topicResults.add(PostCreationTopicResult.Failure(PostCreationFailure.NetworkUnavailable))
            topicResults.add(PostCreationTopicResult.Success(defaultTopic))
            result = PostCreationResult.Success(
                PostCreation(
                    postId = "post-id",
                    topic = Topic(
                        id = "topic-id",
                        title = "바다",
                        date = uploadTopicDate,
                    ),
                    moderationStatus = PostModerationStatus.VALIDATING,
                ),
            )
        }
        val retryViewModel = PhotoUploadViewModel(repository, uploadTopicDate)
        assertEquals("네트워크 연결을 확인해 주세요.", retryViewModel.uiState.value.topicErrorMessage)

        retryViewModel.retryTopicLoad()
        retryViewModel.selectPhoto("content://media/photo/1")

        retryViewModel.onAction(PhotoUploadUiAction.SubmitClicked)

        assertEquals(listOf(uploadTopicDate, uploadTopicDate), repository.requestedTopicDates)
        assertEquals(1, repository.callCount)
        assertTrue(retryViewModel.uiState.value.completedSubmission != null)
    }

    @Test
    fun `실패하면 입력을 유지하고 다시 제출할 수 있다`() = runTest {
        postCreationRepository.results.add(PostCreationResult.Failure(PostCreationFailure.NetworkUnavailable))
        postCreationRepository.results.add(
            PostCreationResult.Success(
                PostCreation(
                    postId = "post-id",
                    topic = Topic(
                        id = "topic-id",
                        title = "바다",
                        date = LocalDate.of(2026, 8, 29),
                    ),
                    moderationStatus = PostModerationStatus.VALIDATING,
                ),
            ),
        )
        val image = "content://media/photo/1"
        viewModel.selectPhoto(image)
        viewModel.captionState.input("제목", PhotoUploadCaptionInputTransformation)
        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)

        assertEquals(image, viewModel.uiState.value.selectedImage)
        assertEquals(
            "제목",
            viewModel.captionState.text
                .toString(),
        )
        assertEquals(
            "네트워크 연결을 확인해 주세요.",
            (viewModel.uiState.value.pendingMessage as UiMessage.Toast).text,
        )
        assertTrue(viewModel.uiState.value.canSubmit)

        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)

        assertEquals(2, postCreationRepository.callCount)
        assertTrue(viewModel.uiState.value.completedSubmission != null)
    }

    @Test
    fun `중복 제출 실패는 구체적인 메시지와 입력을 유지한다`() = runTest {
        postCreationRepository.result = PostCreationResult.Failure(PostCreationFailure.AlreadySubmitted)
        val image = "content://media/photo/1"
        viewModel.selectPhoto(image)
        viewModel.captionState.input("제목", PhotoUploadCaptionInputTransformation)
        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)

        assertEquals(
            "이미 이 주제에 전시한 사진이 있어요.",
            (viewModel.uiState.value.pendingMessage as UiMessage.Toast).text,
        )
        assertEquals(image, viewModel.uiState.value.selectedImage)
        assertEquals(
            "제목",
            viewModel.captionState.text
                .toString(),
        )
    }

    @Test
    fun `닫힌 주제 실패는 주제 변경 메시지와 입력을 유지한다`() = runTest {
        postCreationRepository.result = PostCreationResult.Failure(PostCreationFailure.TopicNotOpen)
        val image = "content://media/photo/1"
        viewModel.selectPhoto(image)
        viewModel.captionState.input("제목", PhotoUploadCaptionInputTransformation)
        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)

        assertEquals(
            "주제가 변경되어 전시할 수 없어요.",
            (viewModel.uiState.value.pendingMessage as UiMessage.Toast).text,
        )
        assertEquals(image, viewModel.uiState.value.selectedImage)
        assertEquals(
            "제목",
            viewModel.captionState.text
                .toString(),
        )
    }

    @Test
    fun `401은 재인증 필요 상태가 되고 입력은 유지한다`() = runTest {
        postCreationRepository.result = PostCreationResult.Failure(
            PostCreationFailure.ReauthenticationRequired,
        )
        val image = "content://media/photo/1"
        viewModel.selectPhoto(image)

        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)

        assertTrue(viewModel.uiState.value.isReauthenticationRequired)
        assertEquals(image, viewModel.uiState.value.selectedImage)
        assertTrue(viewModel.uiState.value.canSubmit)
    }

    @Test
    fun `같은 계정으로 다시 로그인하면 사진 올리기가 주제를 다시 불러오고 쓰던 글은 남는다`() = runTest {
        // Given 주제 불러오기가 재인증 필요로 실패한 사진 올리기, 캡션 "노을"
        // When  세션 ReauthenticationRequired("u1") → Authenticated("u1")
        // Then  주제 요청 1회 더, 주제 표시, 캡션 "노을" 그대로
        val session = MutableStateFlow<UserSessionState>(UserSessionState.Authenticated("u1"))
        val repository = FakePostCreationRepository().apply {
            topicResults.add(PostCreationTopicResult.Failure(PostCreationFailure.ReauthenticationRequired))
            topicResults.add(PostCreationTopicResult.Success(defaultTopic))
        }
        val uploadViewModel = PhotoUploadViewModel(repository, uploadTopicDate, sessionState = session)
        advanceUntilIdle()
        uploadViewModel.captionState.input("노을", PhotoUploadCaptionInputTransformation)
        assertEquals(null, uploadViewModel.uiState.value.topicTitle)

        session.value = UserSessionState.ReauthenticationRequired("u1")
        advanceUntilIdle()
        session.value = UserSessionState.Authenticated("u1")
        advanceUntilIdle()

        assertEquals(listOf(uploadTopicDate, uploadTopicDate), repository.requestedTopicDates)
        assertEquals("바다", uploadViewModel.uiState.value.topicTitle)
        assertEquals(
            "노을",
            uploadViewModel.captionState.text
                .toString(),
        )
    }

    @Test
    fun `초기화하면 사진과 캡션을 제거한다`() {
        viewModel.selectPhoto("content://media/photo/1")
        val preparation = postCreationRepository.preparations.single()
        viewModel.captionState.input("오늘의 사진", PhotoUploadCaptionInputTransformation)

        viewModel.reset()

        assertEquals(
            PhotoUploadUiState(topicTitle = postCreationRepository.defaultTopic.title),
            viewModel.uiState.value,
        )
        assertEquals(
            "",
            viewModel.captionState.text
                .toString(),
        )
        assertEquals(listOf(preparation), postCreationRepository.discardedPreparations)
    }

    @Test
    fun `주제 조회 대기 중 이미지 준비가 실패해도 주제 로딩 상태를 유지한다`() = runTest {
        val topicGate = CompletableDeferred<Unit>()
        val repository = FakePostCreationRepository().apply {
            topicAwait = topicGate
            prepareResults += PostImagePreparationResult.Failure(PostCreationFailure.NetworkUnavailable)
        }
        val pendingViewModel = PhotoUploadViewModel(repository, uploadTopicDate)
        pendingViewModel.selectPhoto("content://media/photo/1")

        assertEquals(
            "네트워크 연결을 확인해 주세요.",
            (pendingViewModel.uiState.value.pendingMessage as UiMessage.Toast).text,
        )
        assertTrue(pendingViewModel.uiState.value.isTopicLoading)
        assertFalse(pendingViewModel.uiState.value.canSubmit)
        assertEquals(listOf(uploadTopicDate), repository.requestedTopicDates)
    }

    @Test
    fun `동의하지 않고 전시하면 동의 안 함으로 보낸다`() = runTest {
        // Given 스위치를 켜지 않은 작성 화면
        viewModel.selectPhoto("content://media/photo/1")
        assertFalse(viewModel.uiState.value.instagramConsent.agreed)

        // When  전시하기
        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)

        // Then  작성 요청의 instagramUploadAgreed가 false, instagramId가 null
        assertEquals(
            listOf(InstagramConsent(agreed = false, instagramId = null)),
            postCreationRepository.requestedConsents,
        )
    }

    @Test
    fun `동의하고 ID를 쓰면 ID와 함께 보낸다`() = runTest {
        // Given 스위치를 켜고 ID에 "chalkak.daily" 입력
        viewModel.selectPhoto("content://media/photo/1")
        viewModel.onAction(PhotoUploadUiAction.InstagramUploadAgreedChanged(true))
        viewModel.instagramIdState.input("chalkak.daily")

        // When  전시하기
        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)

        // Then  작성 요청의 instagramUploadAgreed가 true, instagramId가 "chalkak.daily"
        assertEquals(
            listOf(InstagramConsent(agreed = true, instagramId = "chalkak.daily")),
            postCreationRepository.requestedConsents,
        )
    }

    @Test
    fun `동의하고 ID를 비우면 ID 없이 보낸다`() = runTest {
        // Given 스위치를 켜고 ID 칸이 공백뿐
        viewModel.selectPhoto("content://media/photo/1")
        viewModel.onAction(PhotoUploadUiAction.InstagramUploadAgreedChanged(true))
        viewModel.instagramIdState.input("   ")

        // When  전시하기
        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)

        // Then  작성 요청의 instagramUploadAgreed가 true, instagramId가 null
        assertEquals(
            listOf(InstagramConsent(agreed = true, instagramId = null)),
            postCreationRepository.requestedConsents,
        )
    }

    @Test
    fun `동의를 끄면 입력했던 ID는 보내지 않는다`() = runTest {
        // Given 스위치를 켜고 ID에 "chalkak.daily" 입력한 뒤 스위치를 끔
        viewModel.selectPhoto("content://media/photo/1")
        viewModel.onAction(PhotoUploadUiAction.InstagramUploadAgreedChanged(true))
        viewModel.instagramIdState.input("chalkak.daily")
        viewModel.onAction(PhotoUploadUiAction.InstagramUploadAgreedChanged(false))

        // When  전시하기
        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)

        // Then  작성 요청의 instagramUploadAgreed가 false, instagramId가 null
        assertEquals(
            listOf(InstagramConsent(agreed = false, instagramId = null)),
            postCreationRepository.requestedConsents,
        )
    }

    @Test
    fun `ID는 30자까지만 입력된다`() = runTest {
        // Given 스위치를 켠 작성 화면
        viewModel.onAction(PhotoUploadUiAction.InstagramUploadAgreedChanged(true))

        // When  ID에 "a"를 31자 입력(ID 칸의 글자 수 제한을 거친다)
        viewModel.instagramIdState.input(
            "a".repeat(31),
            ChalkakMaxLengthTransformation(INSTAGRAM_ID_MAX_LENGTH, ChalkakTextLengthMetric.CHARACTERS),
        )

        // Then  화면 상태의 ID가 "a" 30자
        assertEquals(
            "a".repeat(30),
            viewModel.instagramIdState.text
                .toString(),
        )
    }

    @Test
    fun `서버가 ID 형식을 거절하면 ID 칸에 오류를 보여 준다`() = runTest {
        // Given 스위치를 켜고 ID에 "chalkak-daily" 입력, 작성 요청이 400 "인스타그램 ID 형식이 올바르지 않습니다."
        postCreationRepository.result = PostCreationResult.Failure(PostCreationFailure.InvalidInstagramId)
        viewModel.selectPhoto("content://media/photo/1")
        viewModel.onAction(PhotoUploadUiAction.InstagramUploadAgreedChanged(true))
        viewModel.instagramIdState.input("chalkak-daily")

        // When  전시하기
        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)

        // Then  화면 상태의 ID 오류가 "영문, 숫자, 마침표(.), 밑줄(_)만 쓸 수 있어요", 스위치는 켜짐, ID는 "chalkak-daily" 그대로
        assertEquals(
            InstagramConsentInputState(
                agreed = true,
                instagramIdError = "영문, 숫자, 마침표(.), 밑줄(_)만 쓸 수 있어요",
            ),
            viewModel.uiState.value.instagramConsent,
        )
        assertEquals(
            "chalkak-daily",
            viewModel.instagramIdState.text
                .toString(),
        )
        assertFalse(viewModel.uiState.value.isSubmitting)
    }

    @Test
    fun `ID를 고치면 ID 오류가 사라진다`() = runTest {
        // Given TC 6처럼 ID 오류가 보이는 작성 화면
        postCreationRepository.result = PostCreationResult.Failure(PostCreationFailure.InvalidInstagramId)
        viewModel.selectPhoto("content://media/photo/1")
        viewModel.onAction(PhotoUploadUiAction.InstagramUploadAgreedChanged(true))
        viewModel.instagramIdState.input("chalkak-daily")
        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)
        assertEquals(
            "영문, 숫자, 마침표(.), 밑줄(_)만 쓸 수 있어요",
            viewModel.uiState.value.instagramConsent.instagramIdError,
        )

        // When  ID를 "chalkak_daily"로 고침
        viewModel.instagramIdState.input("chalkak_daily")

        // Then  화면 상태의 ID 오류가 없음(null)
        assertEquals(null, viewModel.uiState.value.instagramConsent.instagramIdError)
    }

    @Test
    fun `공유 사진으로 업로드 화면을 열면 그 사진으로 편집 화면이 바로 열린다`() {
        // Given 사진 편집 사용 설정, 초기 사진 file:///cache/shared/a.jpg
        // When  업로드 ViewModel을 만든다
        // Then  editingPhoto.imageUri가 file:///cache/shared/a.jpg
        val viewModel = PhotoUploadViewModel(
            postCreationRepository,
            uploadTopicDate,
            isPhotoEditEnabled = { true },
            initialImage = "file:///cache/shared/a.jpg",
        )

        assertEquals(
            "file:///cache/shared/a.jpg",
            viewModel.uiState.value.editingPhoto
                ?.imageUri,
        )
    }

    @Test
    fun `사진 편집이 꺼져 있으면 공유 사진이 바로 선택된다`() {
        // Given 사진 편집 사용 안 함, 초기 사진 a.jpg
        // When  업로드 ViewModel을 만든다
        // Then  editingPhoto는 null, selectedImage는 a.jpg
        val viewModel = PhotoUploadViewModel(
            postCreationRepository,
            uploadTopicDate,
            isPhotoEditEnabled = { false },
            initialImage = "file:///cache/shared/a.jpg",
        )

        assertEquals(null, viewModel.uiState.value.editingPhoto)
        assertEquals("file:///cache/shared/a.jpg", viewModel.uiState.value.selectedImage)
    }

    @Test
    fun `상태 복원 뒤에는 공유 사진으로 편집 화면을 다시 열지 않는다`() {
        // Given 초기 사진 a.jpg로 열고 편집을 취소한 뒤 SavedStateHandle로 다시 만든다
        // When  업로드 ViewModel을 다시 만든다
        // Then  editingPhoto는 null(편집 화면이 반복해서 뜨지 않음)
        val handle = SavedStateHandle()
        val original = PhotoUploadViewModel(
            postCreationRepository,
            uploadTopicDate,
            savedStateHandle = handle,
            initialImage = "file:///cache/shared/a.jpg",
        )
        original.onEditCanceled()

        val restored = PhotoUploadViewModel(
            postCreationRepository,
            uploadTopicDate,
            savedStateHandle = SavedStateHandle(handle.keys().associateWith { handle.get<Any?>(it) }),
            initialImage = "file:///cache/shared/a.jpg",
        )

        assertEquals(null, restored.uiState.value.editingPhoto)
    }

    @Test
    fun `게시물 제출이 재인증 필요면 업로드 화면 상태가 재인증 필요가 된다`() = runTest {
        // Given 사진을 고른 업로드 화면, 제출이 ReauthenticationRequired로 실패
        // When  제출
        // Then  재인증 필요 true, 제출 중 false
        postCreationRepository.result = PostCreationResult.Failure(PostCreationFailure.ReauthenticationRequired)
        viewModel.selectPhoto("content://media/photo/1")

        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)

        assertTrue(viewModel.uiState.value.isReauthenticationRequired)
        assertFalse(viewModel.uiState.value.isSubmitting)
    }

    @Test
    fun `주제 불러오기가 재인증 필요면 업로드 화면 상태가 재인증 필요가 된다`() = runTest {
        // Given 주제 조회가 ReauthenticationRequired로 실패
        // When  업로드 화면을 연다
        // Then  재인증 필요 true, 주제 불러오는 중 false
        val repository = FakePostCreationRepository().apply {
            topicResult = PostCreationTopicResult.Failure(PostCreationFailure.ReauthenticationRequired)
        }

        val uploadViewModel = PhotoUploadViewModel(repository, uploadTopicDate)

        assertTrue(uploadViewModel.uiState.value.isReauthenticationRequired)
        assertFalse(uploadViewModel.uiState.value.isTopicLoading)
    }

    @Test
    fun `업로드 재인증 필요를 처리하면 상태를 비운다`() = runTest {
        // Given 재인증 필요가 true인 업로드 화면
        // When  재인증 처리 완료를 알린다
        // Then  재인증 필요 false, 고른 사진 그대로
        postCreationRepository.result = PostCreationResult.Failure(PostCreationFailure.ReauthenticationRequired)
        val image = "content://media/photo/1"
        viewModel.selectPhoto(image)
        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)
        assertTrue(viewModel.uiState.value.isReauthenticationRequired)

        viewModel.reauthenticationHandled()

        assertFalse(viewModel.uiState.value.isReauthenticationRequired)
        assertEquals(image, viewModel.uiState.value.selectedImage)
    }

    @Test
    fun `사진이나 글이 있으면 업로드 화면 상태가 작성 중 초안 있음이 된다`() = runTest {
        // Given 빈 업로드 화면(초안 없음 false)
        // When  제목 칸에 "겨울"을 입력한다 / 사진을 고른다(각각)
        // Then  초안 있음 true
        val captionViewModel = PhotoUploadViewModel(FakePostCreationRepository(), uploadTopicDate)
        val photoViewModel = PhotoUploadViewModel(FakePostCreationRepository(), uploadTopicDate)
        assertFalse(captionViewModel.uiState.value.hasUnsavedDraft)
        assertFalse(photoViewModel.uiState.value.hasUnsavedDraft)

        captionViewModel.captionState.input("겨울", PhotoUploadCaptionInputTransformation)
        photoViewModel.selectPhoto("content://media/photo/1")

        assertTrue(captionViewModel.uiState.value.hasUnsavedDraft)
        assertTrue(photoViewModel.uiState.value.hasUnsavedDraft)
    }

    @Test
    fun `공백만 입력하면 초안 없음으로 본다`() = runTest {
        // Given 빈 업로드 화면
        // When  제목에 "   "을 입력한다
        // Then  초안 있음 false
        viewModel.captionState.input("   ", PhotoUploadCaptionInputTransformation)

        assertFalse(viewModel.uiState.value.hasUnsavedDraft)
    }

    @Test
    fun `입력 직후 변경 알림 전에 뒤로를 요청해도 버리기 확인창을 띄운다`() = runTest {
        // Given 빈 업로드 화면에서 제목 칸에 "겨울"을 넣고 변경 알림이 돌기 전
        // When  뒤로 요청
        // Then  닫기 false, 버리기 확인창 true
        viewModel.captionState.edit { replace(0, length, "겨울") }

        val canClose = viewModel.onBackRequested()

        assertFalse(canClose)
        assertTrue(viewModel.uiState.value.showsDiscardConfirmation)
    }

    @Test
    fun `초안이 없으면 뒤로 요청이 닫아도 된다고 알린다`() = runTest {
        // Given 빈 업로드 화면
        // When  뒤로 요청
        // Then  닫기 true, 버리기 확인창 false
        val canClose = viewModel.onBackRequested()

        assertTrue(canClose)
        assertFalse(viewModel.uiState.value.showsDiscardConfirmation)
    }

    @Test
    fun `제출 중에는 뒤로 요청이 닫지도 확인창도 띄우지 않는다`() = runTest {
        // Given 사진을 고르고 제출 중인 업로드 화면
        // When  뒤로 요청
        // Then  닫기 false, 버리기 확인창 false
        val gate = CompletableDeferred<Unit>()
        postCreationRepository.await = gate
        viewModel.selectPhoto("content://media/photo/1")
        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)
        assertTrue(viewModel.uiState.value.isSubmitting)

        val canClose = viewModel.onBackRequested()

        assertFalse(canClose)
        assertFalse(viewModel.uiState.value.showsDiscardConfirmation)
        gate.complete(Unit)
    }

    @Test
    fun `업로드 화면에서 공유 사진을 받으면 적은 제목은 두고 그 사진으로 편집 화면을 연다`() = runTest {
        // Given 제목 "겨울"을 적고 사진 A(content://media/photo/1) 편집 화면이 열린 업로드 화면
        // When  공유 사진 file:///cache/shared/b.jpg를 받는다
        // Then  받음 true, 편집 화면 사진 b.jpg(새 편집 세션), 제목 "겨울" 그대로
        viewModel.captionState.input("겨울", PhotoUploadCaptionInputTransformation)
        viewModel.onImageSelected("content://media/photo/1")
        val firstSession = viewModel.uiState.value.editingPhoto
            ?.id

        val taken = viewModel.takeSharedImage("file:///cache/shared/b.jpg")

        assertTrue(taken)
        val editing = viewModel.uiState.value.editingPhoto
        assertEquals("file:///cache/shared/b.jpg", editing?.imageUri)
        assertNotEquals(firstSession, editing?.id)
        assertEquals(
            "겨울",
            viewModel.captionState.text
                .toString(),
        )
    }

    @Test
    fun `제출 중에는 공유 사진을 받지 않는다`() = runTest {
        // Given 사진을 고르고 제출 중인 업로드 화면
        // When  공유 사진 file:///cache/shared/b.jpg를 받는다
        // Then  받음 false, 편집 화면 없음
        val gate = CompletableDeferred<Unit>()
        postCreationRepository.await = gate
        viewModel.selectPhoto("content://media/photo/1")
        viewModel.onAction(PhotoUploadUiAction.SubmitClicked)

        val taken = viewModel.takeSharedImage("file:///cache/shared/b.jpg")

        assertFalse(taken)
        assertNull(viewModel.uiState.value.editingPhoto)
        gate.complete(Unit)
    }
}

private val croppedMonoEdit = PhotoEdit(
    quarterTurns = 1,
    crop = CropWindow(centerX = 0.4f, centerY = 0.5f, width = 0.6f, height = 0.8f),
    filter = PhotoFilter.Mono,
)

private fun PhotoUploadViewModel.selectPhoto(
    image: String,
    edit: PhotoEdit = PhotoEdit(),
) {
    onImageSelected(image)
    onEditConfirmed(image, edit)
}

internal class FakePostCreationRepository : PostCreationRepository {
    val defaultTopic = Topic(
        id = "topic-id",
        title = "바다",
        date = LocalDate.of(2026, 8, 29),
    )
    var topicResult: PostCreationTopicResult = PostCreationTopicResult.Success(defaultTopic)
    var cachedTopic: Topic? = null
    val topicResults = ArrayDeque<PostCreationTopicResult>()
    var topicAwait: CompletableDeferred<Unit>? = null
    val prepareResults = ArrayDeque<PostImagePreparationResult>()
    var prepareAwait: CompletableDeferred<Unit>? = null
    var result: PostCreationResult = PostCreationResult.Failure(
        PostCreationFailure.NetworkUnavailable,
    )
    val results = ArrayDeque<PostCreationResult>()
    var await: CompletableDeferred<Unit>? = null
    var createPostError: Throwable? = null
    var callCount = 0
    var prepareCount = 0
    val requestedTopicDates = mutableListOf<LocalDate>()
    val requestedTopics = mutableListOf<Topic>()
    val requestedTexts = mutableListOf<Pair<String?, String?>>()
    val requestedConsents = mutableListOf<InstagramConsent>()
    val preparations = mutableListOf<PostImagePreparation>()
    val preparedImageUris = mutableListOf<String>()
    val preparedEdits = mutableListOf<PhotoEdit>()
    val discardedPreparations = mutableListOf<PostImagePreparation>()

    override fun getCachedCreationTopic(topicDate: LocalDate): Topic? = cachedTopic?.takeIf { it.date == topicDate }

    override suspend fun getCreationTopic(topicDate: LocalDate): PostCreationTopicResult {
        requestedTopicDates += topicDate
        topicAwait?.await()
        return if (topicResults.isEmpty()) topicResult else topicResults.removeFirst()
    }

    override suspend fun prepareImage(
        imageUri: String,
        edit: PhotoEdit,
    ): PostImagePreparationResult {
        prepareCount++
        preparedImageUris += imageUri
        preparedEdits += edit
        prepareAwait?.await()
        if (prepareResults.isNotEmpty()) return prepareResults.removeFirst()
        val preparation = PostImagePreparation("preparation-$prepareCount")
        preparations += preparation
        return PostImagePreparationResult.Success(preparation)
    }

    override fun discardPreparedImage(preparation: PostImagePreparation) {
        discardedPreparations += preparation
    }

    override suspend fun createPost(
        preparation: PostImagePreparation,
        title: String?,
        description: String?,
        topic: Topic,
        instagramConsent: InstagramConsent,
    ): PostCreationResult {
        callCount++
        requestedTexts += title to description
        requestedConsents += instagramConsent
        requestedTopics += topic
        await?.await()
        createPostError?.let { throw it }
        return if (results.isEmpty()) result else results.removeFirst()
    }
}
