package com.stonefive.chalkak.feature.upload

import com.stonefive.chalkak.MainDispatcherRule
import com.stonefive.chalkak.core.ui.UiMessage
import com.stonefive.chalkak.domain.model.TodayPostModerationStatus
import com.stonefive.chalkak.domain.model.TodayPostStatus
import com.stonefive.chalkak.domain.model.TodayPostStatusFailure
import com.stonefive.chalkak.domain.model.TodayPostStatusResult
import com.stonefive.chalkak.domain.model.UserSessionState
import com.stonefive.chalkak.domain.repository.PhotoUploadEntryRepository
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class PhotoUploadEntryGateViewModelTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `작성하지 않았으면 서버 topicDate로 업로드 화면을 연다`() = runTest {
        val repository = FakePhotoUploadEntryRepository(
            result = TodayPostStatusResult.Success(
                TodayPostStatus(
                    topicDate = LocalDate.of(2026, 9, 9),
                    isPosted = false,
                    postId = null,
                    moderationStatus = null,
                ),
            ),
        )
        val viewModel = photoUploadEntryGateViewModel(repository)

        viewModel.openPhotoUpload()

        assertEquals(1, repository.requestCount)
        assertEquals(LocalDate.of(2026, 9, 9), viewModel.uiState.value.uploadableTopicDate)
        assertFalse(viewModel.uiState.value.isChecking)
    }

    @Test
    fun `이미 작성했으면 토스트를 띄우고 업로드 화면을 열지 않는다`() = runTest {
        val repository = FakePhotoUploadEntryRepository(
            result = TodayPostStatusResult.Success(
                TodayPostStatus(
                    topicDate = LocalDate.of(2026, 9, 9),
                    isPosted = true,
                    postId = "post-id",
                    moderationStatus = TodayPostModerationStatus.VALIDATING,
                ),
            ),
        )
        val viewModel = photoUploadEntryGateViewModel(repository)

        viewModel.openPhotoUpload()

        assertEquals(1, repository.requestCount)
        assertEquals(
            ALREADY_POSTED_MESSAGE,
            (viewModel.uiState.value.pendingMessage as UiMessage.Toast).text,
        )
        assertNull(viewModel.uiState.value.uploadableTopicDate)
    }

    @Test
    fun `참여 가능한 주제 없음과 정지 회원은 지정 토스트를 띄운다`() = runTest {
        listOf(
            TodayPostStatusFailure.NoOpenTopic to NO_OPEN_TOPIC_MESSAGE,
            TodayPostStatusFailure.Suspended to SUSPENDED_MEMBER_MESSAGE,
        ).forEach { (failure, expectedMessage) ->
            val viewModel = photoUploadEntryGateViewModel(
                FakePhotoUploadEntryRepository(TodayPostStatusResult.Failure(failure)),
            )

            viewModel.openPhotoUpload()

            assertEquals(
                expectedMessage,
                (viewModel.uiState.value.pendingMessage as UiMessage.Toast).text,
            )
            assertNull(viewModel.uiState.value.uploadableTopicDate)
            assertFalse(viewModel.uiState.value.isReauthenticationRequired)
        }
    }

    @Test
    fun `기타 실패는 작성 여부 확인 실패 토스트를 띄운다`() = runTest {
        listOf(
            TodayPostStatusFailure.Network,
            TodayPostStatusFailure.InvalidResponse,
            TodayPostStatusFailure.Http(500),
        ).forEach { failure ->
            val viewModel = photoUploadEntryGateViewModel(
                FakePhotoUploadEntryRepository(TodayPostStatusResult.Failure(failure)),
            )

            viewModel.openPhotoUpload()

            assertEquals(
                TODAY_POST_STATUS_ERROR_MESSAGE,
                (viewModel.uiState.value.pendingMessage as UiMessage.Toast).text,
            )
            assertNull(viewModel.uiState.value.uploadableTopicDate)
            assertFalse(viewModel.uiState.value.isReauthenticationRequired)
        }
    }

    @Test
    fun `401이면 재인증 필요 상태가 된다`() = runTest {
        val viewModel = photoUploadEntryGateViewModel(
            FakePhotoUploadEntryRepository(
                TodayPostStatusResult.Failure(TodayPostStatusFailure.ReauthenticationRequired),
            ),
        )

        viewModel.openPhotoUpload()

        assertTrue(viewModel.uiState.value.isReauthenticationRequired)
        assertFalse(viewModel.uiState.value.isChecking)
    }

    @Test
    fun `비회원은 API를 호출하지 않고 기존 로그인 필요 토스트를 띄운다`() = runTest {
        val repository = FakePhotoUploadEntryRepository()
        val viewModel = photoUploadEntryGateViewModel(
            repository = repository,
            sessionState = UserSessionState.Guest,
        )

        viewModel.openPhotoUpload()

        assertEquals(0, repository.requestCount)
        assertEquals(
            PHOTO_UPLOAD_LOGIN_REQUIRED_MESSAGE,
            (viewModel.uiState.value.pendingMessage as UiMessage.Toast).text,
        )
    }

    @Test
    fun `확인 중 반복 탭은 API를 한 번만 호출한다`() = runTest {
        val gate = CompletableDeferred<Unit>()
        val repository = FakePhotoUploadEntryRepository().apply {
            await = gate
        }
        val viewModel = photoUploadEntryGateViewModel(repository)

        viewModel.openPhotoUpload()
        viewModel.openPhotoUpload()

        assertEquals(1, repository.requestCount)
        assertTrue(viewModel.uiState.value.isChecking)

        gate.complete(Unit)

        assertEquals(LocalDate.of(2026, 9, 9), viewModel.uiState.value.uploadableTopicDate)
    }

    @Test
    fun `오늘 게시물이 없으면 업로드 진입 상태에 주제 날짜가 담긴다`() = runTest {
        // Given 로그인 상태, 오늘 게시 여부 = 안 함, 주제 날짜 2026-12-18
        // When  업로드 열기
        // Then  진입 상태의 열 주제 날짜가 2026-12-18, 확인 중 false
        val viewModel = photoUploadEntryGateViewModel(
            FakePhotoUploadEntryRepository(todayPostStatus(LocalDate.of(2026, 12, 18), isPosted = false)),
        )

        viewModel.openPhotoUpload()

        assertEquals(LocalDate.of(2026, 12, 18), viewModel.uiState.value.uploadableTopicDate)
        assertFalse(viewModel.uiState.value.isChecking)
    }

    @Test
    fun `업로드 진입 확인이 재인증 필요면 진입 상태가 재인증 필요가 된다`() = runTest {
        // Given 로그인 상태, 게시 여부 조회가 ReauthenticationRequired로 실패
        // When  업로드 열기
        // Then  진입 상태의 재인증 필요가 true, 열 주제 날짜 null, 토스트 없음
        val viewModel = photoUploadEntryGateViewModel(
            FakePhotoUploadEntryRepository(
                TodayPostStatusResult.Failure(TodayPostStatusFailure.ReauthenticationRequired),
            ),
        )

        viewModel.openPhotoUpload()

        assertTrue(viewModel.uiState.value.isReauthenticationRequired)
        assertNull(viewModel.uiState.value.uploadableTopicDate)
        assertNull(viewModel.uiState.value.pendingMessage)
    }

    @Test
    fun `업로드 진입 결과를 처리하면 상태를 비운다`() = runTest {
        // Given 열 주제 날짜가 2026-12-18인 진입 상태
        // When  진입 처리 완료를 알린다
        // Then  열 주제 날짜 null, 재인증 필요 false
        val viewModel = photoUploadEntryGateViewModel(
            FakePhotoUploadEntryRepository(todayPostStatus(LocalDate.of(2026, 12, 18), isPosted = false)),
        )
        viewModel.openPhotoUpload()
        assertEquals(LocalDate.of(2026, 12, 18), viewModel.uiState.value.uploadableTopicDate)

        viewModel.uploadTopicHandled()

        assertNull(viewModel.uiState.value.uploadableTopicDate)
        assertFalse(viewModel.uiState.value.isReauthenticationRequired)
    }

    @Test
    fun `주제 날짜만 처리하면 재인증 필요는 남는다`() = runTest {
        // Given 열 주제 날짜 2026-12-18, 재인증 필요 true
        // When  주제 날짜 처리 완료
        // Then  주제 날짜 null, 재인증 필요 true
        val repository = FakePhotoUploadEntryRepository(todayPostStatus(LocalDate.of(2026, 12, 18), isPosted = false))
        val viewModel = photoUploadEntryGateViewModel(repository)
        viewModel.openPhotoUpload()
        repository.result = TodayPostStatusResult.Failure(TodayPostStatusFailure.ReauthenticationRequired)
        viewModel.openPhotoUpload()
        assertEquals(LocalDate.of(2026, 12, 18), viewModel.uiState.value.uploadableTopicDate)
        assertTrue(viewModel.uiState.value.isReauthenticationRequired)

        viewModel.uploadTopicHandled()

        assertNull(viewModel.uiState.value.uploadableTopicDate)
        assertTrue(viewModel.uiState.value.isReauthenticationRequired)
    }

    @Test
    fun `이미 작성했으면 진입 상태 없이 토스트만 남는다`() = runTest {
        // Given 게시 여부 = 작성함
        // When  업로드 열기
        // Then  열 주제 날짜 null, 재인증 필요 false, 토스트 "이미 이 주제에 게시물을 작성했어요."
        val viewModel = photoUploadEntryGateViewModel(
            FakePhotoUploadEntryRepository(todayPostStatus(LocalDate.of(2026, 12, 18), isPosted = true)),
        )

        viewModel.openPhotoUpload()

        assertNull(viewModel.uiState.value.uploadableTopicDate)
        assertFalse(viewModel.uiState.value.isReauthenticationRequired)
        assertEquals(
            "이미 이 주제에 게시물을 작성했어요.",
            (viewModel.uiState.value.pendingMessage as UiMessage.Toast).text,
        )
    }
}

private fun todayPostStatus(
    topicDate: LocalDate,
    isPosted: Boolean,
) = TodayPostStatusResult.Success(
    TodayPostStatus(
        topicDate = topicDate,
        isPosted = isPosted,
        postId = if (isPosted) "post-id" else null,
        moderationStatus = if (isPosted) TodayPostModerationStatus.VALIDATING else null,
    ),
)

private fun photoUploadEntryGateViewModel(
    repository: PhotoUploadEntryRepository,
    sessionState: UserSessionState = UserSessionState.Authenticated("user-id"),
) = PhotoUploadEntryGateViewModel(
    repository = repository,
    sessionState = MutableStateFlow(sessionState),
)

private class FakePhotoUploadEntryRepository(
    var result: TodayPostStatusResult = TodayPostStatusResult.Success(
        TodayPostStatus(
            topicDate = LocalDate.of(2026, 9, 9),
            isPosted = false,
            postId = null,
            moderationStatus = null,
        ),
    ),
) : PhotoUploadEntryRepository {
    var requestCount = 0
    var await: CompletableDeferred<Unit>? = null

    override suspend fun getTodayPostStatus(): TodayPostStatusResult {
        requestCount++
        await?.await()
        return result
    }
}
