package com.stonefive.chalkak.feature.home

import com.stonefive.chalkak.MainDispatcherRule
import com.stonefive.chalkak.core.ui.UiMessage
import com.stonefive.chalkak.data.local.auth.LocalSession
import com.stonefive.chalkak.data.post.UploadedPostPhotoStore
import com.stonefive.chalkak.data.remote.ApiError
import com.stonefive.chalkak.data.remote.ApiResult
import com.stonefive.chalkak.data.remote.auth.AuthDataSource
import com.stonefive.chalkak.data.remote.auth.model.response.SignatureUploadResponse
import com.stonefive.chalkak.data.remote.auth.model.response.SocialLoginResponse
import com.stonefive.chalkak.data.remote.auth.model.response.SocialSignUpResponse
import com.stonefive.chalkak.data.remote.signature.SignatureUploadResult
import com.stonefive.chalkak.data.remote.signature.SignatureUploader
import com.stonefive.chalkak.data.repository.AuthRepositoryImpl
import com.stonefive.chalkak.data.upload.FakeUploadEncoder
import com.stonefive.chalkak.data.upload.FakeUploadScheduler
import com.stonefive.chalkak.data.upload.FakeUploadServer
import com.stonefive.chalkak.data.upload.FakeUploadSessionStore
import com.stonefive.chalkak.data.upload.MutableClock
import com.stonefive.chalkak.data.upload.PhotoUploadJobStore
import com.stonefive.chalkak.data.upload.PhotoUploadQueueRepositoryImpl
import com.stonefive.chalkak.data.upload.PhotoUploadRunResult
import com.stonefive.chalkak.data.upload.PhotoUploadRunner
import com.stonefive.chalkak.data.upload.TOPIC_DATE
import com.stonefive.chalkak.data.upload.signedIn
import com.stonefive.chalkak.domain.model.InstagramConsent
import com.stonefive.chalkak.domain.model.SocialLoginProvider
import com.stonefive.chalkak.domain.model.Topic
import java.io.File
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

// 로그인 상태가 바뀔 때 올리던 사진을 홈에서 어떻게 알리는지, 저장소·실행·홈을 이어서 본다.
@OptIn(ExperimentalCoroutinesApi::class)
class HomePhotoUploadTest {
    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @get:Rule
    val folder = TemporaryFolder()

    private val session = FakeUploadSessionStore()
    private val scheduler = FakeUploadScheduler()
    private val server = FakeUploadServer()
    private lateinit var jobsDirectory: File
    private lateinit var store: PhotoUploadJobStore
    private lateinit var queue: PhotoUploadQueueRepositoryImpl

    @Before
    fun setUp() {
        jobsDirectory = File(folder.root, "jobs")
        store = PhotoUploadJobStore(jobsDirectory, UnconfinedTestDispatcher())
        queue = PhotoUploadQueueRepositoryImpl(store, scheduler, session)
    }

    @Test
    fun `직접 로그아웃하면 조용히 취소한다`() = runTest {
        // Given 대기 작업
        // When  로그아웃한다
        // Then  작업 취소, 파일 삭제, 다시 로그인해도 토스트 0번
        val jobId = enqueue()
        val authRepository = AuthRepositoryImpl(
            authDataSource = LogoutOnlyAuthDataSource,
            signatureUploader = UnusedSignatureUploader,
            sessionStore = session,
            uploadCanceller = queue,
        )

        authRepository.logout()

        assertEquals(listOf(jobId), scheduler.canceled)
        assertEquals(
            emptyList<File>(),
            jobsDirectory
                .listFiles()
                .orEmpty()
                .toList(),
        )
        // 취소가 늦어 실행되더라도 실패로 남지 않는다.
        assertEquals(PhotoUploadRunResult.Discarded, runner().run(jobId))
        session.set(signedIn("user-a"))
        assertEquals(emptyList<String>(), openHomeAndShowMessages())
    }

    @Test
    fun `로그인이 만료되면 끝내고 같은 계정으로 돌아왔을 때 한 번 알린다`() = runTest {
        // Given 사용자 A의 작업, 실행 중 로그인 만료
        // When  A로 다시 로그인하고 홈을 두 번 연다
        // Then  재시도 안 함, "전시를 완료하지 못했어요. 다시 시도해 주세요." 토스트 1번
        val jobId = enqueue()
        server.issueResults += ApiResult.Failure(ApiError.Http(401, "UNAUTHORIZED"))
        server.onIssue = { session.set(LocalSession.ReauthenticationRequired("user-a")) }

        assertEquals(PhotoUploadRunResult.Failed, runner().run(jobId))
        assertEquals(emptyList<String>(), openHomeAndShowMessages())

        // 다른 계정으로 들어오면 알리지 않고 남겨 둔다.
        session.set(signedIn("user-b"))
        assertEquals(emptyList<String>(), openHomeAndShowMessages())

        session.set(signedIn("user-a"))
        assertEquals(
            listOf("전시를 완료하지 못했어요. 다시 시도해 주세요."),
            openHomeAndShowMessages() + openHomeAndShowMessages(),
        )
        assertEquals(
            0,
            queue.queue
                .first()
                .failures.size,
        )
    }

    private suspend fun enqueue(): String {
        queue.enqueue(
            photo = folder.newFile().apply { writeBytes(byteArrayOf(1)) },
            title = null,
            description = null,
            topic = Topic("topic-id", "바다", TOPIC_DATE),
            instagramConsent = InstagramConsent.NotAgreed,
        )
        return scheduler.scheduled.single()
    }

    private fun runner() = PhotoUploadRunner(
        store = store,
        sessionStore = session,
        entryRepository = server,
        remoteDataSource = server,
        imageUploader = server,
        imageEncoder = FakeUploadEncoder(folder.root),
        uploadedPhotoStore = UploadedPostPhotoStore(File(folder.root, "home")),
        clock = MutableClock(Instant.parse("2026-12-29T01:00:00Z")),
    )

    private fun TestScope.openHomeAndShowMessages(): List<String> {
        val repository = FakeHomeRepository()
        val viewModel = HomeViewModel(
            repository = repository,
            uploadEntryRepository = repository,
            sessionState = session.sessionState,
            bannerRepository = repository,
            aiReviewRepository = repository,
            dateProvider = { TOPIC_DATE },
            uploadQueueRepository = queue,
        )
        viewModel.startPreloading()
        advanceUntilIdle()
        return buildList {
            while (size < 10) {
                val message = viewModel.uiState.value.pendingMessage as? UiMessage.Toast ?: break
                add(message.text)
                viewModel.onMessageShown(message.id)
                advanceUntilIdle()
            }
        }
    }
}

private object LogoutOnlyAuthDataSource : AuthDataSource {
    override suspend fun socialLogin(
        provider: SocialLoginProvider,
        idToken: String,
        rawNonce: String,
    ): ApiResult<SocialLoginResponse> = error("unused")

    override suspend fun createSignatureUpload(
        provider: SocialLoginProvider,
        idToken: String,
        rawNonce: String,
    ): ApiResult<SignatureUploadResponse> = error("unused")

    override suspend fun socialSignUp(signupToken: String): ApiResult<SocialSignUpResponse> = error("unused")

    override suspend fun logout(refreshToken: String): ApiResult<Unit> = ApiResult.Success(Unit)
}

private object UnusedSignatureUploader : SignatureUploader {
    override suspend fun upload(
        uploadUrl: String,
        signaturePng: ByteArray,
    ): SignatureUploadResult = error("unused")
}
