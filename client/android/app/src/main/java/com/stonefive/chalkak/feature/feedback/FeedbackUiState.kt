package com.stonefive.chalkak.feature.feedback

import com.stonefive.chalkak.core.ui.UiMessage

/** 문의 내용 최대 길이. 서버와 같이 Unicode code point로 센다(이모지 1개 = 1자). */
const val FEEDBACK_MAX_CONTENT_LENGTH = 1_000

/**
 * 피드백 화면 상태. 입력한 글은 [FeedbackViewModel.contentState]에 있고, 여기에는 글에서 계산한 [hasValidContent]만 둔다.
 *
 * @property isSubmitted 서버가 피드백을 접수했다.
 * @property isReauthenticationRequired 401을 받아 다시 로그인해야 한다. 처리한 뒤 [FeedbackViewModel.reauthenticationHandled]로 비운다.
 */
data class FeedbackUiState(
    val hasValidContent: Boolean = false,
    val isSubmitting: Boolean = false,
    val pendingMessage: UiMessage? = null,
    val isSubmitted: Boolean = false,
    val isReauthenticationRequired: Boolean = false,
) {
    val canSubmit: Boolean
        get() = !isSubmitting && hasValidContent
}

/** 앞뒤 공백을 뺀 내용이 1자 이상 [FEEDBACK_MAX_CONTENT_LENGTH]자(code point) 이하면 보낼 수 있다. */
internal fun String.isValidFeedbackContent(): Boolean {
    val normalized = trim()
    return normalized.isNotEmpty() &&
        normalized.codePointCount(0, normalized.length) <= FEEDBACK_MAX_CONTENT_LENGTH
}
