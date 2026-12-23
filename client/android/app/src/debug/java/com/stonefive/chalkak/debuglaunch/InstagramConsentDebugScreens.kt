package com.stonefive.chalkak.debuglaunch

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import com.stonefive.chalkak.BuildConfig
import com.stonefive.chalkak.R
import com.stonefive.chalkak.core.designsystem.theme.ChalkakTheme
import com.stonefive.chalkak.feature.feed.FeedPostEditFields
import com.stonefive.chalkak.feature.feed.FeedPostEditState
import com.stonefive.chalkak.feature.feed.component.FeedPostEditSheet
import com.stonefive.chalkak.feature.instagramconsent.InstagramConsentInputState
import com.stonefive.chalkak.feature.upload.PhotoUploadScreen
import com.stonefive.chalkak.feature.upload.PhotoUploadUiAction
import com.stonefive.chalkak.feature.upload.PhotoUploadUiState
import kotlinx.coroutines.flow.drop

/**
 * 인스타그램 게시 동의(#953) 화면
 * - upload: 사진을 고른 작성 화면(동의 꺼짐)
 * - edit: 게시물 수정 시트(동의 켜짐, ID chalkak.daily). 피드 상세가 아니라 빈 바탕 위에 띄운다
 * - upload-error, edit-error: 서버가 ID 형식을 거절한 뒤(동의 켜짐, ID chalkak-daily, ID 칸 아래 오류)
 */
internal val instagramConsentDebugScreens: Map<String, @Composable () -> Unit> = mapOf(
    "upload" to { DebugUpload() },
    "upload-error" to { DebugUpload(rejectedIdConsent(), instagramId = REJECTED_ID) },
    "edit" to { DebugEditSheet() },
    "edit-error" to { DebugEditSheet(rejectedIdConsent(), instagramId = REJECTED_ID) },
)

/** ViewModel이 서버 거절을 받았을 때와 같은 함수로 만든다. */
private fun rejectedIdConsent(): InstagramConsentInputState =
    InstagramConsentInputState(agreed = true).withInvalidInstagramId()

private const val REJECTED_ID = "chalkak-daily"

@Composable
private fun DebugUpload(
    consent: InstagramConsentInputState = InstagramConsentInputState(),
    instagramId: String = "",
) {
    var state by remember {
        mutableStateOf(
            PhotoUploadUiState(
                selectedImage = "android.resource://${BuildConfig.APPLICATION_ID}/${R.drawable.preview_photo}",
                topicTitle = "하늘",
                instagramConsent = consent,
            ),
        )
    }
    val instagramIdState = rememberTextFieldState(instagramId)
    // ViewModel처럼 ID를 고치면 서버 오류를 지운다.
    LaunchedEffect(instagramIdState) {
        snapshotFlow { instagramIdState.text.toString() }.drop(1).collect {
            state = state.copy(instagramConsent = state.instagramConsent.withInstagramIdEdited())
        }
    }
    PhotoUploadScreen(
        uiState = state,
        captionState = rememberTextFieldState("노을 진 하늘"),
        descriptionState = rememberTextFieldState("퇴근길에 만난 노을을 담았어요."),
        instagramIdState = instagramIdState,
        onAction = { action ->
            if (action is PhotoUploadUiAction.InstagramUploadAgreedChanged) {
                state = state.copy(instagramConsent = state.instagramConsent.withAgreed(action.agreed))
            }
        },
    )
}

@Composable
private fun DebugEditSheet(
    consent: InstagramConsentInputState = InstagramConsentInputState(agreed = true),
    instagramId: String = "chalkak.daily",
) {
    var edit by remember {
        mutableStateOf(
            FeedPostEditState(
                instagramConsent = consent,
                initialInstagramConsent = consent.toConsent(instagramId),
            ),
        )
    }
    val fields = FeedPostEditFields(
        title = rememberTextFieldState("늦은 오후의 골목"),
        description = rememberTextFieldState("퇴근길에 빛이 벽을 타고 내려오는 걸 보고 멈춰 섰어요."),
        instagramId = rememberTextFieldState(instagramId),
    )
    // ViewModel처럼 ID를 고치면 서버 오류를 지운다.
    LaunchedEffect(fields.instagramId) {
        snapshotFlow {
            fields.instagramId.text
                .toString()
        }.drop(1)
            .collect { edit = edit.copy(instagramConsent = edit.instagramConsent.withInstagramIdEdited()) }
    }
    Box(Modifier.fillMaxSize().background(ChalkakTheme.colors.background)) {
        FeedPostEditSheet(
            edit = edit,
            fields = fields,
            onSave = {},
            onDismiss = {},
            onInstagramUploadAgreedChange = {
                edit = edit.copy(
                    instagramConsent = edit.instagramConsent.withAgreed(it),
                )
            },
        )
    }
}
