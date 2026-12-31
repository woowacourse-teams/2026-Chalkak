package com.stonefive.chalkak.feature.upload

import com.stonefive.chalkak.MainDispatcherRule
import com.stonefive.chalkak.core.share.PendingSharedPhotoStore
import com.stonefive.chalkak.core.ui.UiMessage
import com.stonefive.chalkak.domain.model.PendingPhotoUpload
import com.stonefive.chalkak.domain.model.PhotoUploadQueue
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

    @Test
    fun `공유 사진이 있고 아직 올리지 않았으면 그 사진으로 업로드 진입 상태가 된다`() = runTest {
        // Given 로그인 상태, today 응답 isPosted=false·topicDate=2026-12-18, 공유 사진 file:///cache/shared/a.jpg
        // When  공유 사진으로 업로드 진입을 확인한다
        // Then  진입 결과가 업로드 열기(topicDate=2026-12-18, 사진=file:///cache/shared/a.jpg)
        val store = PendingSharedPhotoStore().apply { enqueue(SHARED_IMAGE) }
        val viewModel = photoUploadEntryGateViewModel(
            repository = FakePhotoUploadEntryRepository(todayPostStatus(LocalDate.of(2026, 12, 18), isPosted = false)),
            pendingSharedPhoto = store,
        )

        viewModel.openSharedPhotoUpload(SHARED_IMAGE)

        assertEquals(
            SharedPhotoEntry.Open(topicDate = LocalDate.of(2026, 12, 18), image = SHARED_IMAGE),
            viewModel.uiState.value.sharedPhotoEntry,
        )
        assertEquals(null, viewModel.uiState.value.pendingMessage)
        // 화면을 열기 전에는 남겨 둔다. 그 사이 프로세스가 끝나도 복원한 뒤 다시 연다.
        assertEquals(SHARED_IMAGE, store.pending.value)
    }

    @Test
    fun `공유 사진으로 업로드를 연 뒤에 대기 중인 공유 사진을 비운다`() = runTest {
        // Given 공유 사진 a.jpg로 업로드 열기 결과가 난 상태
        // When  업로드 화면을 열었다고 알린다
        // Then  대기 중인 공유 사진 null, 진입 결과 null
        val store = PendingSharedPhotoStore().apply { enqueue(SHARED_IMAGE) }
        val viewModel = photoUploadEntryGateViewModel(
            repository = FakePhotoUploadEntryRepository(todayPostStatus(LocalDate.of(2026, 12, 18), isPosted = false)),
            pendingSharedPhoto = store,
        )
        viewModel.openSharedPhotoUpload(SHARED_IMAGE)

        viewModel.onSharedPhotoUploadOpened(SHARED_IMAGE)

        assertNull(store.pending.value)
        assertNull(viewModel.uiState.value.sharedPhotoEntry)
    }

    @Test
    fun `공유 진입을 확인하는 동안 다른 사람으로 로그인하면 이전 세션의 응답을 버리고 다시 조회한다`() = runTest {
        // Given user-a로 확인 시작(첫 응답 isPosted=false), 응답 전에 Guest를 거쳐 user-b로 로그인, 두 번째 응답 isPosted=true
        // When  첫 응답이 도착한다
        // Then  조회 2번, 진입 결과 홈 이동, 토스트 "이미 이 주제에 게시물을 작성했어요."
        val repository = FakePhotoUploadEntryRepository()
        repository.responses += todayPostStatus(LocalDate.of(2026, 12, 18), isPosted = false)
        repository.responses += todayPostStatus(LocalDate.of(2026, 12, 18), isPosted = true)
        val gate = CompletableDeferred<Unit>().also { repository.await = it }
        val session = MutableStateFlow<UserSessionState>(UserSessionState.Authenticated("user-a"))
        val viewModel = PhotoUploadEntryGateViewModel(
            repository = repository,
            sessionState = session,
            pendingSharedPhoto = PendingSharedPhotoStore().apply { enqueue(SHARED_IMAGE) },
        )
        viewModel.openSharedPhotoUpload(SHARED_IMAGE)

        session.value = UserSessionState.Guest
        session.value = UserSessionState.Authenticated("user-b")
        gate.complete(Unit)

        assertEquals(2, repository.requestCount)
        assertEquals(SharedPhotoEntry.Unavailable, viewModel.uiState.value.sharedPhotoEntry)
        assertEquals(
            ALREADY_POSTED_MESSAGE,
            (viewModel.uiState.value.pendingMessage as? UiMessage.Toast)?.text,
        )
    }

    @Test
    fun `공유 진입을 확인하는 동안 같은 사람으로 다시 로그인하면 그 응답을 쓴다`() = runTest {
        // Given user-a로 확인 시작(첫 응답 isPosted=false, topicDate 2026-12-18), 응답 전에 Guest를 거쳐 user-a로 다시 로그인
        // When  첫 응답이 도착한다
        // Then  조회 1번, 진입 결과 업로드 열기(2026-12-18, a.jpg)
        val repository = FakePhotoUploadEntryRepository()
        repository.responses += todayPostStatus(LocalDate.of(2026, 12, 18), isPosted = false)
        val gate = CompletableDeferred<Unit>().also { repository.await = it }
        val session = MutableStateFlow<UserSessionState>(UserSessionState.Authenticated("user-a"))
        val viewModel = PhotoUploadEntryGateViewModel(
            repository = repository,
            sessionState = session,
            pendingSharedPhoto = PendingSharedPhotoStore().apply { enqueue(SHARED_IMAGE) },
        )
        viewModel.openSharedPhotoUpload(SHARED_IMAGE)

        session.value = UserSessionState.Guest
        session.value = UserSessionState.Authenticated("user-a")
        gate.complete(Unit)

        assertEquals(1, repository.requestCount)
        assertEquals(
            SharedPhotoEntry.Open(topicDate = LocalDate.of(2026, 12, 18), image = SHARED_IMAGE),
            viewModel.uiState.value.sharedPhotoEntry,
        )
    }

    @Test
    fun `공유 진입을 확인하는 동안 로그인이 풀리면 로그인 필요 결과가 되고 공유 사진은 남긴다`() = runTest {
        // Given 로그인 상태로 확인 시작, 응답 전에 세션이 Guest로 바뀜, 응답은 isPosted=false
        // When  응답이 도착한다
        // Then  진입 결과 로그인 이동, 토스트 "게시물을 추가하려면 로그인이 필요해요", 대기 중인 공유 사진 a.jpg 그대로
        val repository = FakePhotoUploadEntryRepository(todayPostStatus(LocalDate.of(2026, 12, 18), isPosted = false))
        val gate = CompletableDeferred<Unit>().also { repository.await = it }
        val session = MutableStateFlow<UserSessionState>(UserSessionState.Authenticated("user-id"))
        val store = PendingSharedPhotoStore().apply { enqueue(SHARED_IMAGE) }
        val viewModel = PhotoUploadEntryGateViewModel(
            repository = repository,
            sessionState = session,
            pendingSharedPhoto = store,
        )
        viewModel.openSharedPhotoUpload(SHARED_IMAGE)

        session.value = UserSessionState.Guest
        gate.complete(Unit)

        assertEquals(SharedPhotoEntry.LoginRequired, viewModel.uiState.value.sharedPhotoEntry)
        assertEquals(
            PHOTO_UPLOAD_LOGIN_REQUIRED_MESSAGE,
            (viewModel.uiState.value.pendingMessage as? UiMessage.Toast)?.text,
        )
        assertEquals(SHARED_IMAGE, store.pending.value)
    }

    @Test
    fun `공유 사진이 있어도 오늘 이미 올렸으면 토스트와 홈 이동 결과가 된다`() = runTest {
        // Given 로그인 상태, today 응답 isPosted=true
        // When  공유 사진으로 업로드 진입을 확인한다
        // Then  토스트 "이미 이 주제에 게시물을 작성했어요."와 진입 결과 홈 이동
        val viewModel = photoUploadEntryGateViewModel(
            FakePhotoUploadEntryRepository(todayPostStatus(LocalDate.of(2026, 12, 18), isPosted = true)),
        )

        viewModel.openSharedPhotoUpload(SHARED_IMAGE)

        assertEquals(
            "이미 이 주제에 게시물을 작성했어요.",
            (viewModel.uiState.value.pendingMessage as? UiMessage.Toast)?.text,
        )
        assertEquals(SharedPhotoEntry.Unavailable, viewModel.uiState.value.sharedPhotoEntry)
    }

    @Test
    fun `공유 진입에서 주제 없음·정지·조회 실패면 해당 토스트와 홈 이동 결과가 된다`() = runTest {
        // Given today 응답이 NoOpenTopic / Suspended / Network 실패
        // When  공유 사진으로 업로드 진입을 확인한다
        // Then  각각 기존 토스트 문구와 진입 결과 홈 이동, 업로드 열기 결과는 없음
        listOf(
            TodayPostStatusFailure.NoOpenTopic to NO_OPEN_TOPIC_MESSAGE,
            TodayPostStatusFailure.Suspended to SUSPENDED_MEMBER_MESSAGE,
            TodayPostStatusFailure.Network to TODAY_POST_STATUS_ERROR_MESSAGE,
        ).forEach { (failure, expectedMessage) ->
            val viewModel = photoUploadEntryGateViewModel(
                FakePhotoUploadEntryRepository(TodayPostStatusResult.Failure(failure)),
            )

            viewModel.openSharedPhotoUpload(SHARED_IMAGE)

            assertEquals(
                expectedMessage,
                (viewModel.uiState.value.pendingMessage as? UiMessage.Toast)?.text,
            )
            assertEquals(SharedPhotoEntry.Unavailable, viewModel.uiState.value.sharedPhotoEntry)
            assertNull(viewModel.uiState.value.uploadableTopicDate)
        }
    }

    @Test
    fun `둘러보기 상태로 공유하면 로그인 필요 토스트를 띄우고 공유 사진은 남겨 둔다`() = runTest {
        // Given Guest 세션, 대기 중인 공유 사진 a.jpg
        // When  공유 사진으로 업로드 진입을 확인한다
        // Then  토스트 "게시물을 추가하려면 로그인이 필요해요", 진입 결과 로그인 이동, 대기 중인 공유 사진은 a.jpg 그대로
        val repository = FakePhotoUploadEntryRepository()
        val store = PendingSharedPhotoStore().apply { enqueue(SHARED_IMAGE) }
        val viewModel = photoUploadEntryGateViewModel(
            repository = repository,
            sessionState = UserSessionState.Guest,
            pendingSharedPhoto = store,
        )

        viewModel.openSharedPhotoUpload(SHARED_IMAGE)

        assertEquals(
            "게시물을 추가하려면 로그인이 필요해요",
            (viewModel.uiState.value.pendingMessage as? UiMessage.Toast)?.text,
        )
        assertEquals(SharedPhotoEntry.LoginRequired, viewModel.uiState.value.sharedPhotoEntry)
        assertEquals(SHARED_IMAGE, store.pending.value)
        assertEquals(0, repository.requestCount)
    }

    @Test
    fun `올리는 중에는 업로드 화면을 열지 않는다`() = runTest {
        // Given 대기 작업
        // When  업로드를 연다
        // Then  "사진을 전시하고 있어요. 잠시만 기다려 주세요." 토스트, 화면 이동 없음
        val repository = FakePhotoUploadEntryRepository(todayPostStatus(LocalDate.of(2026, 12, 29), isPosted = false))
        val viewModel = photoUploadEntryGateViewModel(repository, uploadQueue = uploadingQueue("user-id"))

        viewModel.openPhotoUpload()

        assertEquals(
            "사진을 전시하고 있어요. 잠시만 기다려 주세요.",
            (viewModel.uiState.value.pendingMessage as? UiMessage.Toast)?.text,
        )
        assertNull(viewModel.uiState.value.uploadableTopicDate)
        assertFalse(viewModel.uiState.value.isChecking)
        assertEquals(0, repository.requestCount)
    }

    @Test
    fun `올리는 중에는 공유 사진으로도 업로드 화면을 열지 않는다`() = runTest {
        // Given 대기 작업, 공유 사진 a.jpg
        // When  공유 사진으로 업로드를 연다
        // Then  TC 25와 같은 토스트, 열 수 없음 결과, 공유 사진은 비운다
        val repository = FakePhotoUploadEntryRepository(todayPostStatus(LocalDate.of(2026, 12, 29), isPosted = false))
        val store = PendingSharedPhotoStore().apply { enqueue(SHARED_IMAGE) }
        val viewModel = photoUploadEntryGateViewModel(
            repository = repository,
            pendingSharedPhoto = store,
            uploadQueue = uploadingQueue("user-id"),
        )

        viewModel.openSharedPhotoUpload(SHARED_IMAGE)

        assertEquals(
            "사진을 전시하고 있어요. 잠시만 기다려 주세요.",
            (viewModel.uiState.value.pendingMessage as? UiMessage.Toast)?.text,
        )
        assertEquals(SharedPhotoEntry.Unavailable, viewModel.uiState.value.sharedPhotoEntry)
        assertNull(store.pending.value)
        assertEquals(0, repository.requestCount)
    }

    @Test
    fun `다른 계정이 올리는 중이면 업로드 화면을 연다`() = runTest {
        // Given 다른 계정의 대기 작업
        // When  업로드를 연다
        // Then  주제 날짜로 연다
        val viewModel = photoUploadEntryGateViewModel(
            repository = FakePhotoUploadEntryRepository(
                todayPostStatus(LocalDate.of(2026, 12, 29), isPosted = false),
            ),
            uploadQueue = uploadingQueue("user-b"),
        )

        viewModel.openPhotoUpload()

        assertEquals(LocalDate.of(2026, 12, 29), viewModel.uiState.value.uploadableTopicDate)
    }
}

private const val SHARED_IMAGE = "file:///cache/shared/a.jpg"

private fun uploadingQueue(userId: String) = PhotoUploadQueue(
    pending = listOf(PendingPhotoUpload("job-1", userId, LocalDate.of(2026, 12, 29), "/jobs/job-1/photo.webp")),
)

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
    pendingSharedPhoto: PendingSharedPhotoStore = PendingSharedPhotoStore(),
    uploadQueue: PhotoUploadQueue = PhotoUploadQueue(),
) = PhotoUploadEntryGateViewModel(
    repository = repository,
    sessionState = MutableStateFlow(sessionState),
    pendingSharedPhoto = pendingSharedPhoto,
    uploadQueue = MutableStateFlow(uploadQueue),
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

    // 요청마다 차례로 돌려줄 응답. 요청을 받은 시점에 정해진다. 비면 result를 돌려준다.
    val responses = ArrayDeque<TodayPostStatusResult>()

    override suspend fun getTodayPostStatus(): TodayPostStatusResult {
        requestCount++
        val response = responses.removeFirstOrNull()
        await?.await()
        return response ?: result
    }
}
