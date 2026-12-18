package com.stonefive.chalkak.feature.feedback

import androidx.lifecycle.SavedStateHandle
import com.stonefive.chalkak.MainDispatcherRule
import com.stonefive.chalkak.core.designsystem.component.input.input
import com.stonefive.chalkak.core.ui.UiMessage
import com.stonefive.chalkak.domain.model.FeedbackInquiryDetail
import com.stonefive.chalkak.domain.model.FeedbackInquiryPage
import com.stonefive.chalkak.domain.model.FeedbackSubmissionException
import com.stonefive.chalkak.domain.model.FeedbackSubmissionFailure
import com.stonefive.chalkak.domain.repository.FeedbackRepository
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FeedbackViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    private val feedbackRepository = FakeFeedbackRepository()

    @Test
    fun `피드백 내용을 입력하면 제출할 수 있고 앞뒤 공백을 뺀 내용이 전송된다`() = runTest {
        // Given 피드백 화면의 빈 내용 칸 (제출 불가)
        // When  "  사진이 안 올라가요  "를 입력하고 제출한다
        // Then  제출 가능이 true가 되고, 저장소에 "사진이 안 올라가요"가 전송된다
        val viewModel = createViewModel()
        assertFalse(viewModel.uiState.value.canSubmit)

        viewModel.contentState.input("  사진이 안 올라가요  ")
        val canSubmit = viewModel.uiState.value.canSubmit
        viewModel.submit()
        advanceUntilIdle()

        assertTrue(canSubmit)
        assertEquals("사진이 안 올라가요", feedbackRepository.submittedContent)
    }

    @Test
    fun `피드백 내용이 공백뿐이면 제출할 수 없다`() = runTest {
        // Given 피드백 화면
        // When  "   "를 입력한다
        // Then  제출 가능이 false
        val viewModel = createViewModel()

        viewModel.contentState.input("   ")

        assertFalse(viewModel.uiState.value.canSubmit)
    }

    @Test
    fun `입력한 텍스트는 화면이 다시 만들어져도 복원된다`() = runTest {
        // Given 피드백 "버그 제보"를 입력한 SavedStateHandle
        // When  같은 SavedStateHandle로 ViewModel을 다시 만든다
        // Then  칸의 텍스트가 입력한 값 그대로
        val handle = SavedStateHandle()
        val original = FeedbackViewModel(feedbackRepository, handle)
        original.contentState.input("버그 제보")

        val restored = FeedbackViewModel(feedbackRepository, handle)

        assertEquals(
            "버그 제보",
            restored.contentState.text
                .toString(),
        )
    }

    @Test
    fun `내용이 비어 있으면 보내기를 할 수 없다`() = runTest {
        val viewModel = createViewModel()

        assertFalse(viewModel.uiState.value.canSubmit)

        viewModel.contentState.input("   ")

        assertFalse(viewModel.uiState.value.canSubmit)
    }

    @Test
    fun `내용이 있으면 보내기를 할 수 있다`() = runTest {
        val viewModel = createViewModel()

        viewModel.contentState.input("피드백 내용")

        assertTrue(viewModel.uiState.value.canSubmit)
    }

    @Test
    fun `제출에 성공하면 접수 완료 상태가 된다`() = runTest {
        val viewModel = createViewModel()

        viewModel.contentState.input("좋은 서비스예요")
        viewModel.submit()
        advanceUntilIdle()

        assertEquals("좋은 서비스예요", feedbackRepository.submittedContent)
        assertFalse(viewModel.uiState.value.isSubmitting)
        assertTrue(viewModel.uiState.value.isSubmitted)
    }

    @Test
    fun `제출 내용은 공백을 제거해서 전달한다`() = runTest {
        val viewModel = createViewModel()

        viewModel.contentState.input("  의견입니다  ")
        viewModel.submit()
        advanceUntilIdle()

        assertEquals("의견입니다", feedbackRepository.submittedContent)
    }

    @Test
    fun `401 실패면 재인증 필요 상태가 된다`() = runTest {
        feedbackRepository.error = FeedbackSubmissionException(FeedbackSubmissionFailure.UNAUTHORIZED)
        val viewModel = createViewModel()

        viewModel.contentState.input("피드백")
        viewModel.submit()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isReauthenticationRequired)
        assertFalse(viewModel.uiState.value.isSubmitting)
    }

    @Test
    fun `잘못된 내용 실패면 Toast 메시지를 보낸다`() = runTest {
        feedbackRepository.error = FeedbackSubmissionException(FeedbackSubmissionFailure.INVALID_CONTENT)
        val viewModel = createViewModel()

        viewModel.contentState.input("피드백")
        viewModel.submit()
        advanceUntilIdle()

        assertEquals(
            "피드백은 1자 이상 1000자 이하로 입력해 주세요.",
            (viewModel.uiState.value.pendingMessage as UiMessage.Toast).text,
        )
    }

    @Test
    fun `네트워크 실패면 Toast 메시지를 보낸다`() = runTest {
        feedbackRepository.error = FeedbackSubmissionException(FeedbackSubmissionFailure.NETWORK)
        val viewModel = createViewModel()

        viewModel.contentState.input("피드백")
        viewModel.submit()
        advanceUntilIdle()

        assertEquals(
            "보내지 못했을 수 있어요. 내 문의에서 확인한 뒤 다시 보내 주세요.",
            (viewModel.uiState.value.pendingMessage as UiMessage.Toast).text,
        )
    }

    @Test
    fun `Toast 메시지를 소비하면 상태에서 제거한다`() = runTest {
        feedbackRepository.error = FeedbackSubmissionException(FeedbackSubmissionFailure.NETWORK)
        val viewModel = createViewModel()

        viewModel.contentState.input("피드백")
        viewModel.submit()
        advanceUntilIdle()

        val pendingMessage = viewModel.uiState.value.pendingMessage!!
        viewModel.onMessageShown(pendingMessage.id)

        assertNull(viewModel.uiState.value.pendingMessage)
    }

    @Test
    fun `저장된 본문을 복원하되 자동 제출하지 않는다`() = runTest {
        val handle = SavedStateHandle(mapOf("feedback_content" to "  작성 중인 본문  "))

        val restored = FeedbackViewModel(feedbackRepository, handle)
        advanceUntilIdle()

        assertEquals(
            "  작성 중인 본문  ",
            restored.contentState.text
                .toString(),
        )
        assertFalse(restored.uiState.value.isSubmitting)
        assertNull(feedbackRepository.submittedContent)
    }

    @Test
    fun `변경한 본문을 저장하고 새 ViewModel에서 복원한다`() {
        val handle = SavedStateHandle()
        val original = FeedbackViewModel(feedbackRepository, handle)
        original.contentState.input("작성 중인 피드백")

        val restoredHandle = SavedStateHandle(mapOf("feedback_content" to handle.get<String>("feedback_content")))
        val restored = FeedbackViewModel(feedbackRepository, restoredHandle)

        assertEquals(
            "작성 중인 피드백",
            restored.contentState.text
                .toString(),
        )
        original.contentState.input("")
        assertEquals("", handle.get<String>("feedback_content"))
    }

    @Test
    fun `제출 중 보내기를 다시 눌러도 제출은 한 번이다`() = runTest {
        // Given  첫 제출이 아직 응답하지 않음
        val submitGate = CompletableDeferred<Unit>()
        feedbackRepository.submitGate = submitGate
        val viewModel = createViewModel()
        viewModel.contentState.input("피드백")
        viewModel.submit()
        advanceUntilIdle()

        // When   보내기를 한 번 더 누른다
        viewModel.submit()
        advanceUntilIdle()

        // Then   제출 요청 1회
        submitGate.complete(Unit)
        advanceUntilIdle()
        assertEquals(1, feedbackRepository.submitCount)
    }

    @Test
    fun `제출이 네트워크 오류면 다시 보내지 않고 목록 확인을 안내한다`() = runTest {
        // Given  제출이 네트워크 오류(타임아웃 포함)
        feedbackRepository.error = FeedbackSubmissionException(FeedbackSubmissionFailure.NETWORK)
        val viewModel = createViewModel()
        viewModel.contentState.input("피드백")

        // When   보낸다
        viewModel.submit()
        advanceUntilIdle()

        // Then   제출 요청 1회, 토스트 "보내지 못했을 수 있어요. 내 문의에서 확인한 뒤 다시 보내 주세요."
        assertEquals(1, feedbackRepository.submitCount)
        assertEquals(
            "보내지 못했을 수 있어요. 내 문의에서 확인한 뒤 다시 보내 주세요.",
            (viewModel.uiState.value.pendingMessage as UiMessage.Toast).text,
        )
    }

    @Test
    fun `400 오류는 시각 포함 여부와 관계없이 서버 메시지를 그대로 안내한다`() = runTest {
        val messages = listOf(
            "문의는 1분에 1건, 최근 24시간에 최대 5건 접수할 수 있습니다. " +
                "다음 접수 가능 시각(UTC): 2026-11-06T08:30:22Z",
            "입력한 시각 2026-11-06T08:30:00.5Z를 확인해 주세요.",
            "문의 내용을 확인해 주세요.",
        )
        messages.forEach { message ->
            assertEquals(message, submitWithInvalidContent(message))
        }
        assertEquals(
            "피드백은 1자 이상 1000자 이하로 입력해 주세요.",
            submitWithInvalidContent(null),
        )
    }

    private fun TestScope.submitWithInvalidContent(serverMessage: String?): String {
        val repository = FakeFeedbackRepository().apply {
            error = FeedbackSubmissionException(
                reason = FeedbackSubmissionFailure.INVALID_CONTENT,
                serverMessage = serverMessage,
            )
        }
        val viewModel = FeedbackViewModel(feedbackRepository = repository)
        viewModel.contentState.input("피드백")
        viewModel.submit()
        advanceUntilIdle()
        return (viewModel.uiState.value.pendingMessage as UiMessage.Toast).text
    }

    @Test
    fun `글자 수는 code point로 세어 이모지 1,000자까지 보낼 수 있다`() = runTest {
        // Given  "😀" 1,000개(UTF-16 2,000자) / 1,001개
        val thousandEmoji = "😀".repeat(1_000)
        val overLimitEmoji = "😀".repeat(1_001)
        val viewModel = createViewModel()
        val overLimitViewModel = createViewModel()

        // When   보내기 가능 여부를 묻고 제출한다
        viewModel.contentState.input(thousandEmoji)
        overLimitViewModel.contentState.input(overLimitEmoji)
        val canSubmitThousand = viewModel.uiState.value.canSubmit
        val canSubmitOverLimit = overLimitViewModel.uiState.value.canSubmit
        viewModel.submit()
        advanceUntilIdle()

        // Then   1,000개는 보내기 가능·제출 요청됨, 1,001개는 보내기 불가
        assertTrue(canSubmitThousand)
        assertEquals(thousandEmoji, feedbackRepository.submittedContent)
        assertFalse(canSubmitOverLimit)
    }

    @Test
    fun `피드백을 접수하면 화면 상태가 접수 완료가 된다`() = runTest {
        // Given "앱이 느려요"를 입력한 피드백 화면, 서버 접수 성공
        // When  보내기
        // Then  화면 상태의 접수 완료가 true, 보내는 중 false
        val viewModel = createViewModel()
        viewModel.contentState.input("앱이 느려요")

        viewModel.submit()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isSubmitted)
        assertFalse(viewModel.uiState.value.isSubmitting)
    }

    @Test
    fun `피드백 접수가 401이면 화면 상태가 재인증 필요가 된다`() = runTest {
        // Given 서버가 UNAUTHORIZED로 실패
        // When  보내기
        // Then  화면 상태의 재인증 필요가 true, 접수 완료 false, 토스트 없음
        feedbackRepository.error = FeedbackSubmissionException(FeedbackSubmissionFailure.UNAUTHORIZED)
        val viewModel = createViewModel()
        viewModel.contentState.input("앱이 느려요")

        viewModel.submit()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.isReauthenticationRequired)
        assertFalse(viewModel.uiState.value.isSubmitted)
        assertNull(viewModel.uiState.value.pendingMessage)
    }

    @Test
    fun `피드백 재인증 필요를 처리하면 상태를 비운다`() = runTest {
        // Given 재인증 필요가 true인 피드백 화면
        // When  재인증 처리 완료를 알린다
        // Then  재인증 필요가 false, 입력한 글 "앱이 느려요"는 그대로
        feedbackRepository.error = FeedbackSubmissionException(FeedbackSubmissionFailure.UNAUTHORIZED)
        val viewModel = createViewModel()
        viewModel.contentState.input("앱이 느려요")
        viewModel.submit()
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.isReauthenticationRequired)

        viewModel.reauthenticationHandled()

        assertFalse(viewModel.uiState.value.isReauthenticationRequired)
        assertEquals(
            "앱이 느려요",
            viewModel.contentState.text
                .toString(),
        )
    }

    private fun createViewModel() = FeedbackViewModel(
        feedbackRepository = feedbackRepository,
    )
}

private class FakeFeedbackRepository : FeedbackRepository {
    var submittedContent: String? = null
    var error: Throwable? = null
    var submitCount = 0
    var submitGate: CompletableDeferred<Unit>? = null

    override suspend fun submitFeedback(content: String) {
        submitCount++
        submittedContent = content
        submitGate?.await()
        error?.let { throw it }
    }

    override suspend fun getFeedbacks(page: Int): FeedbackInquiryPage = error("사용하지 않음")

    override suspend fun getFeedbackDetail(feedbackId: String): FeedbackInquiryDetail = error("사용하지 않음")

    override suspend fun deleteFeedback(feedbackId: String) = Unit
}
