package com.stonefive.chalkak.feature.upload

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsFocused
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsNotFocused
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.unit.dp
import androidx.test.espresso.Espresso.pressBack
import com.stonefive.chalkak.BuildConfig
import com.stonefive.chalkak.R
import com.stonefive.chalkak.core.designsystem.component.dialog.CONFIRM_BUTTON_TEST_TAG
import com.stonefive.chalkak.core.designsystem.theme.ChalkakTheme
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PhotoUploadScreenTest {
    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun discardDialogUsesSharedPopupAndPreservesCaptionOnCancel() {
        val state = mutableStateOf(
            PhotoUploadUiState(
                selectedImage = PREVIEW_PHOTO_URI,
                showsDiscardConfirmation = true,
            ),
        )
        var confirmed = false
        composeRule.setContent {
            ChalkakTheme {
                PhotoUploadScreen(
                    uiState = state.value,
                    captionState = remember { TextFieldState("작품 제목") },
                    descriptionState = remember { TextFieldState() },
                    instagramIdState = remember { TextFieldState() },
                    onAction = {},
                    onDiscardConfirmed = { confirmed = true },
                    onDiscardDismissed = { state.value = state.value.copy(showsDiscardConfirmation = false) },
                )
            }
        }

        composeRule.onNodeWithText("작성을 그만둘까요?").assertIsDisplayed()
        composeRule.onNodeWithText("뒤로 가면 작성 중인 내용이 사라져요.\n그래도 뒤로 가시겠어요?").assertIsDisplayed()
        composeRule.onNodeWithText("취소").performClick()
        composeRule.onNodeWithText("작품 제목").assertIsDisplayed()
        composeRule.runOnIdle { state.value = state.value.copy(showsDiscardConfirmation = true) }
        composeRule.onNodeWithTag(CONFIRM_BUTTON_TEST_TAG).performClick()
        composeRule.runOnIdle { assertTrue(confirmed) }
    }

    @Test
    fun systemBackUsesSameBackActionAsToolbar() {
        val actions = mutableListOf<PhotoUploadUiAction>()
        composeRule.setContent {
            ChalkakTheme {
                PhotoUploadScreen(
                    uiState = PhotoUploadUiState(),
                    captionState = remember { TextFieldState() },
                    descriptionState = remember { TextFieldState() },
                    instagramIdState = remember { TextFieldState() },
                    onAction = actions::add,
                )
            }
        }

        pressBack()

        composeRule.runOnIdle { assertTrue(actions.contains(PhotoUploadUiAction.BackClicked)) }
    }

    @Test
    fun backWithSelectedPhotoRequestsDiscardConfirmation() {
        val actions = mutableListOf<PhotoUploadUiAction>()
        composeRule.setContent {
            ChalkakTheme {
                PhotoUploadScreen(
                    uiState = PhotoUploadUiState(selectedImage = PREVIEW_PHOTO_URI),
                    captionState = remember { TextFieldState() },
                    descriptionState = remember { TextFieldState() },
                    instagramIdState = remember { TextFieldState() },
                    onAction = actions::add,
                )
            }
        }

        pressBack()
        composeRule.onNodeWithContentDescription("뒤로 가기").performClick()

        composeRule.runOnIdle {
            assertTrue(actions == listOf(PhotoUploadUiAction.BackClicked, PhotoUploadUiAction.BackClicked))
        }
    }

    @Test
    fun submitIsDisabledUntilPhotoIsSelected() {
        composeRule.setContent {
            ChalkakTheme {
                PhotoUploadScreen(
                    uiState = PhotoUploadUiState(),
                    captionState = remember { TextFieldState() },
                    descriptionState = remember { TextFieldState() },
                    instagramIdState = remember { TextFieldState() },
                    onAction = {},
                )
            }
        }

        composeRule.onNodeWithTag(PHOTO_UPLOAD_SUBMIT_BUTTON_TAG).assertIsNotEnabled()
        composeRule.onNodeWithTag(PHOTO_UPLOAD_CAPTION_TAG).assertExists()
        composeRule.onNodeWithTag(PHOTO_UPLOAD_DESCRIPTION_TAG).assertExists()
        assertTrue(
            composeRule
                .onAllNodesWithText("오늘의 주제에 맞는 한 장")
                .fetchSemanticsNodes()
                .isEmpty(),
        )
        composeRule.onNodeWithText("앨범에서 고르거나 지금 찍어요").assertIsDisplayed()
    }

    @Test
    fun cachedTopicIsDisplayedWithoutGenericFallback() {
        composeRule.setContent {
            ChalkakTheme {
                PhotoUploadScreen(
                    uiState = PhotoUploadUiState(topicTitle = "틈"),
                    captionState = remember { TextFieldState() },
                    descriptionState = remember { TextFieldState() },
                    instagramIdState = remember { TextFieldState() },
                    onAction = {},
                )
            }
        }

        composeRule.onNodeWithText("주제 ‘틈’에 맞는 한 장").assertIsDisplayed()
        assertTrue(
            composeRule
                .onAllNodesWithText("오늘의 주제에 맞는 한 장")
                .fetchSemanticsNodes()
                .isEmpty(),
        )
    }

    @Test
    fun photoSourceAndBackActionsAreForwarded() {
        val actions = mutableListOf<PhotoUploadUiAction>()
        composeRule.setContent {
            ChalkakTheme {
                PhotoUploadScreen(
                    uiState = PhotoUploadUiState(),
                    captionState = remember { TextFieldState() },
                    descriptionState = remember { TextFieldState() },
                    instagramIdState = remember { TextFieldState() },
                    onAction = actions::add,
                )
            }
        }

        composeRule.onNodeWithContentDescription("앨범에서 사진 선택").performClick()
        composeRule.onNodeWithContentDescription("카메라로 촬영").performClick()
        composeRule.onNodeWithContentDescription("뒤로 가기").performClick()

        assertTrue(actions.contains(PhotoUploadUiAction.GalleryClicked))
        assertTrue(actions.contains(PhotoUploadUiAction.CameraClicked))
        assertTrue(actions.contains(PhotoUploadUiAction.BackClicked))
    }

    @Test
    fun cameraActionIsHiddenWhenCameraIsUnavailable() {
        composeRule.setContent {
            ChalkakTheme {
                PhotoUploadScreen(
                    uiState = PhotoUploadUiState(isCameraAvailable = false),
                    captionState = remember { TextFieldState() },
                    descriptionState = remember { TextFieldState() },
                    instagramIdState = remember { TextFieldState() },
                    onAction = {},
                )
            }
        }

        composeRule.onNodeWithContentDescription("앨범에서 사진 선택").assertIsDisplayed()
        assertTrue(
            composeRule
                .onAllNodesWithContentDescription("카메라로 촬영")
                .fetchSemanticsNodes()
                .isEmpty(),
        )
    }

    @Test
    fun submitActionIsForwarded() {
        val actions = mutableListOf<PhotoUploadUiAction>()
        composeRule.setContent {
            ChalkakTheme {
                PhotoUploadScreen(
                    uiState = PhotoUploadUiState(selectedImage = PREVIEW_PHOTO_URI),
                    captionState = remember { TextFieldState() },
                    descriptionState = remember { TextFieldState() },
                    instagramIdState = remember { TextFieldState() },
                    onAction = actions::add,
                )
            }
        }

        composeRule.onNodeWithTag(PHOTO_UPLOAD_SUBMIT_BUTTON_TAG).performClick()

        assertTrue(actions.contains(PhotoUploadUiAction.SubmitClicked))
    }

    @Test
    fun submittingStateDisablesInputsAndShowsProgressLabel() {
        composeRule.setContent {
            ChalkakTheme {
                PhotoUploadScreen(
                    uiState = PhotoUploadUiState(
                        selectedImage = PREVIEW_PHOTO_URI,
                        isSubmitting = true,
                    ),
                    captionState = remember { TextFieldState() },
                    descriptionState = remember { TextFieldState() },
                    instagramIdState = remember { TextFieldState() },
                    onAction = {},
                )
            }
        }

        composeRule.onNodeWithText("전시 중...").assertIsDisplayed()
        composeRule.onNodeWithTag(PHOTO_UPLOAD_SUBMIT_BUTTON_TAG).assertIsNotEnabled()
        composeRule.onNodeWithTag(PHOTO_UPLOAD_CAPTION_TAG).assertIsNotEnabled()
        composeRule.onNodeWithTag(PHOTO_UPLOAD_DESCRIPTION_TAG).assertIsNotEnabled()
    }

    @Test
    fun transientSubmissionErrorDoesNotReserveLayoutSpace() {
        composeRule.setContent {
            ChalkakTheme {
                PhotoUploadScreen(
                    uiState = PhotoUploadUiState(
                        selectedImage = PREVIEW_PHOTO_URI,
                    ),
                    captionState = remember { TextFieldState() },
                    descriptionState = remember { TextFieldState() },
                    instagramIdState = remember { TextFieldState() },
                    onAction = {},
                )
            }
        }

        composeRule.onNodeWithText("전시를 완료하지 못했어요.").assertDoesNotExist()
        composeRule.onNodeWithTag(PHOTO_UPLOAD_SUBMIT_BUTTON_TAG).assertIsEnabled()
    }

    @Test
    fun descriptionCanScrollIntoViewInCompactHeight() {
        composeRule.setContent {
            ChalkakTheme {
                Box(modifier = Modifier.size(width = 390.dp, height = 400.dp)) {
                    PhotoUploadScreen(
                        uiState = PhotoUploadUiState(selectedImage = PREVIEW_PHOTO_URI),
                        captionState = remember { TextFieldState() },
                        descriptionState = remember { TextFieldState() },
                        instagramIdState = remember { TextFieldState() },
                        onAction = {},
                    )
                }
            }
        }

        composeRule
            .onNodeWithTag(PHOTO_UPLOAD_DESCRIPTION_TAG)
            .performScrollTo()
            .assertIsDisplayed()

        composeRule.onNodeWithTag(PHOTO_UPLOAD_SUBMIT_BUTTON_TAG).assertIsDisplayed()
    }

    @Test
    fun tappingOutsideCaptionClearsFocus() {
        composeRule.setContent {
            ChalkakTheme {
                PhotoUploadScreen(
                    uiState = PhotoUploadUiState(),
                    captionState = remember { TextFieldState() },
                    descriptionState = remember { TextFieldState() },
                    instagramIdState = remember { TextFieldState() },
                    onAction = {},
                )
            }
        }

        composeRule
            .onNodeWithTag(PHOTO_UPLOAD_CAPTION_TAG)
            .performClick()
            .assertIsFocused()

        composeRule.onNodeWithText("앨범에서 고르거나 지금 찍어요").performTouchInput {
            click()
        }

        composeRule.onNodeWithTag(PHOTO_UPLOAD_CAPTION_TAG).assertIsNotFocused()
    }
}

private val PREVIEW_PHOTO_URI = "android.resource://${BuildConfig.APPLICATION_ID}/${R.drawable.preview_photo}"
