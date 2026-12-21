package com.stonefive.chalkak.feature.upload

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.imeNestedScroll
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.stonefive.chalkak.BuildConfig
import com.stonefive.chalkak.R
import com.stonefive.chalkak.core.designsystem.component.button.ChalkakButton
import com.stonefive.chalkak.core.designsystem.component.dialog.ChalkakConfirmDialog
import com.stonefive.chalkak.core.designsystem.component.dialog.ChalkakConfirmDialogStyle
import com.stonefive.chalkak.core.designsystem.component.input.ChalkakTextField
import com.stonefive.chalkak.core.designsystem.component.input.ChalkakTextLengthMetric
import com.stonefive.chalkak.core.designsystem.theme.ChalkakBackground
import com.stonefive.chalkak.core.designsystem.theme.ChalkakTheme
import com.stonefive.chalkak.core.ui.UiMessageEffect
import com.stonefive.chalkak.feature.instagramconsent.component.InstagramConsentSection
import com.stonefive.chalkak.feature.photoedit.PhotoEditRoute
import com.stonefive.chalkak.feature.upload.component.PhotoUploadImageArea
import com.stonefive.chalkak.feature.upload.component.PhotoUploadTopBar
import java.io.File
import java.time.LocalDate
import kotlinx.coroutines.flow.collectLatest

@Composable
fun PhotoUploadRoute(
    topicDate: LocalDate,
    onBack: () -> Unit,
    onSubmitted: (PhotoUploadSubmission) -> Unit,
    modifier: Modifier = Modifier,
    onReauthenticationRequired: () -> Unit = {},
    sharedImage: String? = null,
    incomingSharedImage: String? = null,
    onIncomingSharedImageTaken: (String) -> Unit = {},
    viewModel: PhotoUploadViewModel = hiltViewModel<PhotoUploadViewModel, PhotoUploadViewModel.Factory>(
        key = "photo-upload-$topicDate-$sharedImage",
    ) { factory -> factory.create(topicDate, sharedImage) },
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    UiMessageEffect(uiState.pendingMessage, viewModel::onMessageShown)
    val photoPickerState = rememberPhotoPickerState(
        onImageSelected = viewModel::onImageSelected,
        onCapturedImageSaveFailed = viewModel::onCapturedImageSaveFailed,
        onCapturedImageCompleted = viewModel::onCapturedImageCompleted,
    )

    // 이 화면에 있을 때 공유한 사진은 화면을 닫지 않고 바로 넣는다. 제출 중이면 끝난 뒤(실패해 남으면) 넣는다.
    LaunchedEffect(incomingSharedImage, uiState.isSubmitting) {
        val image = incomingSharedImage ?: return@LaunchedEffect
        if (viewModel.takeSharedImage(image)) onIncomingSharedImageTaken(image)
    }

    LaunchedEffect(uiState.isReauthenticationRequired) {
        if (uiState.isReauthenticationRequired) {
            onReauthenticationRequired()
            viewModel.reauthenticationHandled()
        }
    }

    val close = {
        viewModel.reset()
        onBack()
    }

    LaunchedEffect(uiState.completedSubmission) {
        uiState.completedSubmission?.let { submission ->
            onSubmitted(submission)
            viewModel.reset()
        }
    }

    val editingPhoto = uiState.editingPhoto
    if (editingPhoto != null) {
        PhotoEditRoute(
            imageUri = editingPhoto.imageUri,
            initialEdit = editingPhoto.initialEdit,
            sessionId = editingPhoto.id,
            onEditCompleted = { edit -> viewModel.onEditConfirmed(editingPhoto.imageUri, edit) },
            onEditCanceled = viewModel::onEditCanceled,
            modifier = modifier,
        )
        return
    }

    PhotoUploadScreen(
        uiState = uiState.copy(
            isCameraAvailable = photoPickerState.isCameraAvailable,
        ),
        captionState = viewModel.captionState,
        descriptionState = viewModel.descriptionState,
        instagramIdState = viewModel.instagramIdState,
        onAction = viewModel::onAction,
        onBackClick = {
            if (viewModel.onBackRequested()) close()
        },
        onGalleryClick = {
            if (!uiState.isSubmitting) photoPickerState.openGallery()
        },
        onCameraClick = {
            if (!uiState.isSubmitting) photoPickerState.openCamera()
        },
        onRetryTopicLoad = viewModel::retryTopicLoad,
        onPhotoClick = viewModel::onPhotoClick,
        onDiscardConfirmed = {
            if (uiState.showsDiscardConfirmation && !uiState.isSubmitting) {
                viewModel.onDiscardConfirmed()
                close()
            }
        },
        onDiscardDismissed = viewModel::onDiscardDismissed,
        modifier = modifier,
    )
}

@Stable
private class PhotoPickerState(
    val isCameraAvailable: Boolean,
    private val launchGallery: () -> Unit,
    private val launchCamera: () -> Unit,
) {
    fun openGallery() {
        launchGallery()
    }

    fun openCamera() {
        launchCamera()
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PhotoUploadScreen(
    uiState: PhotoUploadUiState,
    captionState: TextFieldState,
    descriptionState: TextFieldState,
    instagramIdState: TextFieldState,
    onAction: (PhotoUploadUiAction) -> Unit,
    modifier: Modifier = Modifier,
    onRetryTopicLoad: () -> Unit = {},
    onPhotoClick: () -> Unit = {},
    onDiscardConfirmed: () -> Unit = {},
    onDiscardDismissed: () -> Unit = {},
    onBackClick: () -> Unit = {},
    onGalleryClick: () -> Unit = {},
    onCameraClick: () -> Unit = {},
) {
    val scrollState = rememberScrollState()
    var isCaptionFocused by remember { mutableStateOf(false) }
    var isDescriptionFocused by remember { mutableStateOf(false) }
    var isInstagramIdFocused by remember { mutableStateOf(false) }
    var isBackPending by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    val imeBottom = WindowInsets.ime.getBottom(density)
    val imeTargetBottom = WindowInsets.imeAnimationTarget.getBottom(density)
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    // 이야기 칸과 그 아래 인스타그램 ID 칸은 화면 맨 아래 입력칸이라, 포커스를 받거나 키보드가 올라오거나 아래 내용이 펼쳐지면
    // 끝까지 따라 내려간다. 하드웨어 키보드는 키보드 높이가 0이므로 높이와 상관없이 따라가야 칸이 전시하기 버튼에 가리지 않는다.
    // 근거: 이슈 #945, #939
    val isBottomInputFocused = isDescriptionFocused || isInstagramIdFocused
    LaunchedEffect(isBottomInputFocused) {
        if (isBottomInputFocused) {
            snapshotFlow { scrollState.maxValue }
                .collectLatest(scrollState::scrollTo)
        }
    }

    LaunchedEffect(isBackPending, imeTargetBottom) {
        if (isBackPending && imeTargetBottom == 0) {
            withFrameNanos { }
            isBackPending = false
            onBackClick()
        }
    }

    fun requestBack() {
        if (isBackPending || uiState.isSubmitting) return

        if (isCaptionFocused || isDescriptionFocused || isInstagramIdFocused || imeBottom > 0) {
            isBackPending = true
            focusManager.clearFocus()
            keyboardController?.hide()
        } else {
            onBackClick()
        }
    }

    BackHandler(onBack = ::requestBack)

    if (uiState.showsDiscardConfirmation) {
        ChalkakConfirmDialog(
            title = "작성을 그만둘까요?",
            message = "뒤로 가면 작성 중인 내용이 사라져요.\n그래도 뒤로 가시겠어요?",
            confirmText = "뒤로 가기",
            onConfirm = onDiscardConfirmed,
            onDismiss = onDiscardDismissed,
            modifier = Modifier.fillMaxWidth(0.81f),
            confirmStyle = ChalkakConfirmDialogStyle.DESTRUCTIVE,
        )
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(focusManager, keyboardController) {
                detectTapGestures {
                    focusManager.clearFocus()
                    keyboardController?.hide()
                }
            },
        containerColor = ChalkakBackground,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            PhotoUploadTopBar(
                onBackClick = ::requestBack,
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(
                        start = 8.dp,
                        end = 12.dp,
                        top = 10.dp,
                        bottom = 8.dp,
                    ),
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(bottom = PhotoUploadBottomButtonSpace)
                    // 전시하기 버튼은 내비게이션 바 위에 놓이므로 내용 끝도 같은 만큼 올린다.
                    // 키보드가 열리면 키보드 높이에 내비게이션 바가 포함돼 imePadding이 나머지만 더한다. 근거: 이슈 #1109
                    .navigationBarsPadding()
                    .imePadding()
                    .verticalScroll(scrollState)
                    .imeNestedScroll(),
            ) {
                PhotoUploadImageArea(
                    selectedImage = uiState.selectedImage,
                    topicTitle = uiState.topicTitle,
                    isCameraAvailable = uiState.isCameraAvailable,
                    onGalleryClick = onGalleryClick,
                    onCameraClick = onCameraClick,
                    modifier = Modifier.fillMaxWidth(),
                    selectedEdit = uiState.selectedEdit,
                    isPhotoEditable = !uiState.isSubmitting,
                    onPhotoClick = onPhotoClick,
                )

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = PhotoUploadContentHorizontalPadding)
                        .padding(top = ChalkakTheme.spacing.xl, bottom = ChalkakTheme.spacing.lg),
                ) {
                    PhotoUploadSectionLabel(text = "제목")
                    Spacer(modifier = Modifier.height(ChalkakTheme.spacing.sm))
                    ChalkakTextField(
                        state = captionState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { isCaptionFocused = it.isFocused }
                            .testTag(PHOTO_UPLOAD_CAPTION_TAG),
                        placeholder = "작품 제목은 선택이에요.",
                        enabled = !uiState.isSubmitting,
                        textStyle = ChalkakTheme.typography.subheadline,
                        singleLine = true,
                        maxLength = CAPTION_MAX_LENGTH,
                        inputTransformation = PhotoUploadCaptionInputTransformation,
                    )

                    Spacer(modifier = Modifier.height(ChalkakTheme.spacing.lg))

                    PhotoUploadSectionLabel(text = "이야기")
                    Spacer(modifier = Modifier.height(ChalkakTheme.spacing.sm))
                    ChalkakTextField(
                        state = descriptionState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .onFocusChanged { isDescriptionFocused = it.isFocused }
                            .testTag(PHOTO_UPLOAD_DESCRIPTION_TAG),
                        placeholder = "작품 이야기는 선택이에요.",
                        enabled = !uiState.isSubmitting,
                        textStyle = ChalkakTheme.typography.subheadline,
                        // 높이를 고정하고 넘치는 줄은 칸 안에서 스크롤한다. 칸이 커지면 엔터마다 화면 전체가 다시 측정되고
                        // 맨 아래로 따라 내리는 스크롤이 겹쳐 프레임이 밀렸다. 근거: 이슈 #1110
                        minLines = DESCRIPTION_LINES,
                        maxLines = DESCRIPTION_LINES,
                        maxLength = DESCRIPTION_MAX_LENGTH,
                        // 서버가 이야기 길이를 code point로 검증하므로 같은 단위로 제한한다.
                        lengthMetric = ChalkakTextLengthMetric.CODE_POINTS,
                    )

                    Spacer(modifier = Modifier.height(ChalkakTheme.spacing.lg))

                    InstagramConsentSection(
                        state = uiState.instagramConsent,
                        instagramIdState = instagramIdState,
                        onAgreedChange = { onAction(PhotoUploadUiAction.InstagramUploadAgreedChanged(it)) },
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !uiState.isSubmitting,
                        onInstagramIdFocusChange = { isInstagramIdFocused = it },
                    )

                    PhotoUploadTopicError(
                        errorMessage = uiState.topicErrorMessage,
                        onRetry = onRetryTopicLoad,
                    )
                }
            }

            PhotoUploadSubmitButton(
                uiState = uiState,
                onSubmit = { onAction(PhotoUploadUiAction.SubmitClicked) },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun PhotoUploadSubmitButton(
    uiState: PhotoUploadUiState,
    onSubmit: () -> Unit,
    modifier: Modifier = Modifier,
) {
    ChalkakButton(
        text = if (uiState.isSubmitting) "전시 중..." else "전시하기",
        onClick = onSubmit,
        // 반투명 비활성 버튼 안쪽만 가리고, 여백과 둥근 모서리 밖은 투명하게 둔다. 근거: 이슈 #1047
        modifier = modifier
            .imePadding()
            .padding(horizontal = PhotoUploadSubmitButtonPadding)
            .navigationBarsPadding()
            .padding(bottom = PhotoUploadSubmitButtonPadding)
            .background(ChalkakBackground, ChalkakTheme.shapes.button)
            .testTag(PHOTO_UPLOAD_SUBMIT_BUTTON_TAG),
        enabled = uiState.canSubmit,
    )
}

@Composable
private fun PhotoUploadSectionLabel(text: String) {
    Text(
        text = text,
        color = ChalkakTheme.colors.textPrimary,
        style = ChalkakTheme.typography.caption,
        fontWeight = FontWeight.SemiBold,
    )
}

/** 주제를 불러오지 못하면 전시할 수 없으므로 다시 시도할 수 있게 보여 준다. */
@Composable
private fun PhotoUploadTopicError(
    errorMessage: String?,
    onRetry: () -> Unit,
) {
    errorMessage ?: return
    Spacer(modifier = Modifier.height(ChalkakTheme.spacing.sm))
    Text(
        text = errorMessage,
        modifier = Modifier.fillMaxWidth(),
        style = ChalkakTheme.typography.footnote,
        color = ChalkakTheme.colors.error,
    )
    TextButton(onClick = onRetry) {
        Text(
            text = "다시 시도",
            color = ChalkakTheme.colors.actionPrimary,
            style = ChalkakTheme.typography.body,
        )
    }
}

@Composable
private fun rememberPhotoPickerState(
    onImageSelected: (String) -> Unit,
    onCapturedImageSaveFailed: () -> Unit,
    onCapturedImageCompleted: (String, String?, Boolean) -> Unit,
): PhotoPickerState {
    val context = LocalContext.current
    val currentOnImageSelected by rememberUpdatedState(onImageSelected)
    val currentOnCapturedImageSaveFailed by rememberUpdatedState(onCapturedImageSaveFailed)
    val currentOnCapturedImageCompleted by rememberUpdatedState(onCapturedImageCompleted)
    val isCameraAvailable = remember(context) {
        context.packageManager.hasSystemFeature(PackageManager.FEATURE_CAMERA_ANY)
    }
    var pendingCaptureUri by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingCaptureFilePath by rememberSaveable { mutableStateOf<String?>(null) }

    fun completeCapturedImageSelection(
        captureUri: String,
        captureFilePath: String?,
        saveToGallery: Boolean,
    ) {
        currentOnCapturedImageCompleted(captureUri, captureFilePath, saveToGallery)
    }

    fun clearPendingCapture() {
        pendingCaptureUri = null
        pendingCaptureFilePath = null
    }

    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
    ) { uri ->
        uri?.toString()?.let(currentOnImageSelected)
    }
    val storagePermissionLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { isGranted ->
        val captureUri = pendingCaptureUri
        val captureFilePath = pendingCaptureFilePath
        clearPendingCapture()

        if (captureUri != null) {
            if (!isGranted) currentOnCapturedImageSaveFailed()
            completeCapturedImageSelection(
                captureUri = captureUri,
                captureFilePath = captureFilePath,
                saveToGallery = isGranted,
            )
        } else {
            captureFilePath?.let(::File)?.delete()
        }
    }
    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture(),
    ) { success ->
        val captureUri = pendingCaptureUri
        val captureFilePath = pendingCaptureFilePath

        if (success && captureUri != null) {
            if (shouldRequestLegacyGalleryPermission(context)) {
                storagePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            } else {
                clearPendingCapture()
                completeCapturedImageSelection(
                    captureUri = captureUri,
                    captureFilePath = captureFilePath,
                    saveToGallery = true,
                )
            }
        } else {
            clearPendingCapture()
            captureFilePath?.let(::File)?.delete()
        }
    }

    return remember(context, galleryLauncher, cameraLauncher, isCameraAvailable, storagePermissionLauncher) {
        PhotoPickerState(
            isCameraAvailable = isCameraAvailable,
            launchGallery = { galleryLauncher.launch("image/*") },
            launchCamera = {
                val capture = createCameraCapture(context)
                pendingCaptureUri = capture.uri.toString()
                pendingCaptureFilePath = capture.file.absolutePath
                try {
                    cameraLauncher.launch(capture.uri)
                } catch (_: ActivityNotFoundException) {
                    clearPendingCapture()
                    capture.file.delete()
                } catch (_: SecurityException) {
                    clearPendingCapture()
                    capture.file.delete()
                }
            },
        )
    }
}

const val PHOTO_UPLOAD_SUBMIT_BUTTON_TAG = "photoUploadSubmitButton"
const val PHOTO_UPLOAD_CAPTION_TAG = "photoUploadCaption"
const val PHOTO_UPLOAD_DESCRIPTION_TAG = "photoUploadDescription"

private const val CAPTION_MAX_LENGTH = 10
private const val DESCRIPTION_MAX_LENGTH = 150
private const val DESCRIPTION_LINES = 3
private val PhotoUploadContentHorizontalPadding = 22.dp
private val PhotoUploadBottomButtonSpace = 104.dp
private val PhotoUploadSubmitButtonPadding = 26.dp

private fun drawableResourceUrl(@DrawableRes resourceId: Int): String =
    "android.resource://${BuildConfig.APPLICATION_ID}/$resourceId"

@Preview(
    showBackground = true,
    widthDp = 402,
    heightDp = 874,
)
@Composable
private fun PhotoUploadScreenEmptyPreview() {
    ChalkakTheme {
        PhotoUploadScreen(
            uiState = PhotoUploadUiState(),
            captionState = rememberTextFieldState(),
            descriptionState = rememberTextFieldState(),
            instagramIdState = rememberTextFieldState(),
            onAction = {},
        )
    }
}

@Preview(
    showBackground = true,
    widthDp = 402,
    heightDp = 874,
)
@Composable
private fun PhotoUploadScreenSelectedPreview() {
    ChalkakTheme {
        PhotoUploadScreen(
            uiState = PhotoUploadUiState(
                selectedImage = drawableResourceUrl(R.drawable.preview_photo),
            ),
            captionState = rememberTextFieldState("전선 사이로 빠져나온 하늘"),
            descriptionState = rememberTextFieldState("퇴근길에 만난 노을을 담았어요."),
            instagramIdState = rememberTextFieldState(),
            onAction = {},
        )
    }
}

@Preview(name = "하단 겹침 비활성", widthDp = 402, heightDp = 160)
@Composable
private fun PhotoUploadSubmitDisabledOverlapPreview() {
    PhotoUploadSubmitOverlapPreview(PhotoUploadUiState())
}

@Preview(name = "하단 겹침 활성", widthDp = 402, heightDp = 160)
@Composable
private fun PhotoUploadSubmitEnabledOverlapPreview() {
    PhotoUploadSubmitOverlapPreview(PhotoUploadUiState(selectedImage = "preview"))
}

@Preview(name = "하단 겹침 전시 중", widthDp = 402, heightDp = 160)
@Composable
private fun PhotoUploadSubmitSubmittingOverlapPreview() {
    PhotoUploadSubmitOverlapPreview(PhotoUploadUiState(selectedImage = "preview", isSubmitting = true))
}

@Composable
private fun PhotoUploadSubmitOverlapPreview(uiState: PhotoUploadUiState) {
    ChalkakTheme {
        Box(modifier = Modifier.fillMaxSize().background(ChalkakBackground)) {
            Text(
                text = "버튼 뒤로 겹친 이야기 내용입니다.\n".repeat(8),
                color = ChalkakTheme.colors.textPrimary,
                style = ChalkakTheme.typography.body,
            )
            PhotoUploadSubmitButton(
                uiState = uiState,
                onSubmit = {},
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth(),
            )
        }
    }
}
