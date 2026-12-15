package com.stonefive.chalkak.feature.feed

import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.runtime.Stable
import com.stonefive.chalkak.core.ui.UiMessage
import com.stonefive.chalkak.domain.model.InstagramConsent
import com.stonefive.chalkak.domain.model.Post
import com.stonefive.chalkak.feature.aireview.AiReviewUiState
import com.stonefive.chalkak.feature.instagramconsent.InstagramConsentInputState

data class FeedUiState(
    val showSignatureHint: Boolean = false,
    val content: FeedContentState.Success? = null,
    // 오늘 주제의 게시물만 수정할 수 있다(POST-010의 주제 OPEN 기간을 앱에서는 오늘로 본다).
    val isPostEditable: Boolean = false,
    val isLoading: Boolean = false,
    val isRefreshing: Boolean = false,
    val isDeleting: Boolean = false,
    val isSavingPostEdit: Boolean = false,
    val deleteSuccessPostId: String? = null,
    val errorMessage: String? = null,
    val pendingMessage: UiMessage? = null,
    val aiReview: AiReviewUiState = AiReviewUiState(),
    val postEdit: FeedPostEditState? = null,
    // 본인 게시물의 인스타그램 동의. 상세 조회로만 받으며, 받지 못했으면 null이라 수정을 열지 않는다.
    val instagramConsent: InstagramConsent? = null,
)

/**
 * 수정 화면이 열려 있는 동안의 동의 입력. null이면 수정 화면이 닫혀 있다.
 * 제목·이야기·인스타그램 ID 칸의 글은 여기 두지 않고 [FeedPostEditFields]에 있다.
 * [initialInstagramConsent]는 수정을 열 때의 동의로, 저장 성공 뒤 동의 캐시를 바꿀지 정할 때 비교한다.
 */
data class FeedPostEditState(
    val instagramConsent: InstagramConsentInputState,
    val initialInstagramConsent: InstagramConsent,
)

/** 게시물 수정 시트의 입력 칸 글. [FeedViewModel]이 갖고, 시트의 칸이 키보드 입력을 바로 반영한다. */
@Stable
class FeedPostEditFields(
    val title: TextFieldState,
    val description: TextFieldState,
    val instagramId: TextFieldState,
)

sealed interface FeedContentState {
    data class Success(
        val dateLabel: String,
        val topic: String,
        val post: Post,
        val isLiked: Boolean,
        val topicDate: java.time.LocalDate? = null,
    ) : FeedContentState
}
