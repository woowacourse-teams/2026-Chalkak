package com.stonefive.chalkak.data.upload

import com.stonefive.chalkak.core.crash.CrashFlow
import com.stonefive.chalkak.core.crash.RecordingCrashReporter
import com.stonefive.chalkak.data.local.auth.LocalSession
import com.stonefive.chalkak.data.post.UploadedPostPhotoStore
import com.stonefive.chalkak.data.remote.ApiError
import com.stonefive.chalkak.data.remote.ApiResult
import com.stonefive.chalkak.data.remote.post.PostImageUploadResult
import com.stonefive.chalkak.data.remote.post.model.PostCreateResponse
import com.stonefive.chalkak.domain.model.PhotoUploadFailure
import com.stonefive.chalkak.domain.model.TodayPostModerationStatus
import com.stonefive.chalkak.domain.model.TodayPostStatusFailure
import com.stonefive.chalkak.domain.model.TodayPostStatusResult
import com.stonefive.chalkak.domain.model.photoedit.PhotoEdit
import java.io.File
import java.time.Instant
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class PhotoUploadRunnerTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val session = FakeUploadSessionStore()
    private val server = FakeUploadServer()
    private val clock = MutableClock(TEN)
    private val crashReporter = RecordingCrashReporter()
    private lateinit var jobsDirectory: File
    private lateinit var store: PhotoUploadJobStore
    private lateinit var homePhotos: UploadedPostPhotoStore
    private lateinit var encoder: FakeUploadEncoder
    private lateinit var runner: PhotoUploadRunner

    @Before
    fun setUp() {
        jobsDirectory = folder.newFolder("jobs")
        store = PhotoUploadJobStore(jobsDirectory, UnconfinedTestDispatcher())
        homePhotos = UploadedPostPhotoStore(folder.newFolder("home"))
        encoder = FakeUploadEncoder(folder.newFolder("encoded"))
        runner = PhotoUploadRunner(
            store = store,
            sessionStore = session,
            entryRepository = server,
            remoteDataSource = server,
            imageUploader = server,
            imageEncoder = encoder,
            uploadedPhotoStore = homePhotos,
            clock = clock,
            crashReporter = crashReporter,
        )
    }

    @Test
    fun `처음 실행은 오늘 게시 상태를 조회하지 않고 끝까지 올린다`() = runTest {
        // Given 새 작업
        // When  실행한다
        // Then  조회 0번, 성공, 작업 파일 삭제
        givenJob()

        assertEquals(PhotoUploadRunResult.Completed, run())

        assertEquals(listOf("issue", "put:u1", "create:u1"), server.calls)
        assertJobDeleted()
    }

    @Test
    fun `S3까지 끝났으면 같은 업로드 ID로 게시물만 만든다`() = runTest {
        // Given 업로드 ID "u1", S3 완료, 오늘 게시물 없음
        // When  재실행한다
        // Then  PUT 0번, "u1"로 게시물 생성 1번
        givenJob { it.copy(hasStarted = true, upload = issuedU1(isUploaded = true)) }

        assertEquals(PhotoUploadRunResult.Completed, run())

        assertEquals(listOf("today", "create:u1"), server.calls)
    }

    @Test
    fun `발급 후 5분이 지났으면 새 URL로 올린다`() = runTest {
        // Given 10:00에 "u1" 발급, S3 미완료
        // When  10:06에 재실행한다
        // Then  "u1"로 PUT 0번, "u2"로 PUT과 게시물 생성
        givenJob { it.copy(hasStarted = true, upload = issuedU1(isUploaded = false)) }
        clock.now = TEN.plusSeconds(6 * 60)

        assertEquals(PhotoUploadRunResult.Completed, run())

        assertEquals(listOf("today", "issue", "put:u2", "create:u2"), server.calls)
    }

    @Test
    fun `재실행 때 오늘 게시물이 있으면 더 올리지 않고 끝낸다`() = runTest {
        // Given 생성 요청을 보낸 기록, 오늘 게시물 있음
        // When  재실행한다
        // Then  성공, 생성 요청 0번, 파일 삭제
        givenJob {
            it.copy(hasStarted = true, upload = issuedU1(isUploaded = true), isCreateRequested = true)
        }
        server.today = posted()

        assertEquals(PhotoUploadRunResult.Completed, run())

        assertEquals(0, server.createCount)
        assertJobDeleted()
        assertNotNull(homePhotos.photoPath("post-1"))
    }

    @Test
    fun `다른 기기에서 올린 게시물이면 이 기기 사진을 보관하지 않는다`() = runTest {
        // Given 생성 요청을 보낸 기록 없음, 오늘 게시물 있음
        // When  재실행한다
        // Then  결과 "이미 전시함", 홈용 사진 보관 0번
        givenJob { it.copy(hasStarted = true) }
        server.today = posted()

        assertEquals(PhotoUploadRunResult.Failed, run())

        assertEquals(PhotoUploadFailure.AlreadyExhibited, failure())
        assertNull(homePhotos.photoPath("post-1"))
    }

    @Test
    fun `주제가 바뀌었고 요청한 적이 없으면 전시 실패로 끝낸다`() = runTest {
        // Given 12월 29일 주제 작업, 열린 주제는 12월 30일
        // When  재실행한다
        // Then  결과 "주제 바뀜", 생성 요청 0번
        givenJob { it.copy(hasStarted = true) }
        server.today = notPosted(LocalDate.of(2026, 12, 30))

        assertEquals(PhotoUploadRunResult.Failed, run())

        assertEquals(PhotoUploadFailure.TopicChanged, failure())
        assertEquals(0, server.createCount)
    }

    @Test
    fun `주제가 바뀌었고 요청한 적이 있으면 확인 불가로 끝낸다`() = runTest {
        // Given TC 13과 같고 생성 요청을 보낸 기록이 있음
        // When  재실행한다
        // Then  결과 "확인 불가"
        givenJob {
            it.copy(hasStarted = true, upload = issuedU1(isUploaded = true), isCreateRequested = true)
        }
        server.today = notPosted(LocalDate.of(2026, 12, 30))

        assertEquals(PhotoUploadRunResult.Failed, run())

        assertEquals(PhotoUploadFailure.Unconfirmed, failure())
        assertEquals(0, server.createCount)
    }

    @Test
    fun `네트워크 오류와 5xx는 나중에 다시 시도한다`() = runTest {
        // Given S3가 503
        // When  실행한다
        // Then  재시도, 작업 파일 유지
        givenJob()
        server.putResults += PostImageUploadResult.Unavailable

        assertEquals(PhotoUploadRunResult.Retry, run())

        assertJobKept()
    }

    @Test
    fun `S3가 403이면 새 URL로 한 번 더 올린다`() = runTest {
        // Given 첫 PUT은 403, 새 URL은 200
        // When  실행한다
        // Then  성공, URL 발급 2번
        givenJob()
        server.putResults += PostImageUploadResult.Forbidden

        assertEquals(PhotoUploadRunResult.Completed, run())

        assertEquals(listOf("issue", "put:u1", "issue", "put:u2", "create:u2"), server.calls)
    }

    @Test
    fun `이미 사용된 사진으로 거절되면 게시 상태를 다시 조회한다`() = runTest {
        // Given 생성 거절, 조회하면 게시됨
        // When  재실행한다
        // Then  성공
        givenJob { it.copy(hasStarted = true, upload = issuedU1(isUploaded = true)) }
        server.createResults += rejected("이미 사용된 사진입니다.")
        server.onCreate = { server.today = posted() }

        assertEquals(PhotoUploadRunResult.Completed, run())

        assertEquals(listOf("today", "create:u1", "today"), server.calls)
        assertJobDeleted()
    }

    @Test
    fun `세션을 불러오는 중이면 기다린다`() = runTest {
        // Given 세션이 Loading에서 같은 사용자 로그인으로 바뀜
        // When  실행한다
        // Then  취소 없이 성공
        givenJob()
        session.set(LocalSession.Loading)
        val result = async { run() }
        runCurrent()
        assertTrue("세션을 기다리지 않고 끝났다", result.isActive)
        assertTrue(server.calls.isEmpty())

        session.set(signedIn("user-a"))

        assertEquals(PhotoUploadRunResult.Completed, result.await())
    }

    @Test
    fun `다른 계정이면 요청 없이 작업을 지운다`() = runTest {
        // Given 사용자 A의 작업, 지금은 B
        // When  실행한다
        // Then  서버 요청 0번, 파일 삭제
        givenJob()
        session.set(signedIn("user-b"))

        assertEquals(PhotoUploadRunResult.Discarded, run())

        assertTrue(server.calls.isEmpty())
        assertJobDeleted()
    }

    @Test
    fun `하루 한도를 넘으면 최종 실패한다`() = runTest {
        // Given POST_REGISTRATION_LIMIT_REACHED
        // When  실행한다
        // Then  최종 실패, 재시도 안 함
        givenJob()
        server.createResults += rejected("한도", errorCode = "POST_REGISTRATION_LIMIT_REACHED")

        assertEquals(PhotoUploadRunResult.Failed, run())

        assertEquals(PhotoUploadFailure.Failed, failure())
        assertEquals(1, server.createCount)
    }

    @Test
    fun `새 URL도 403이면 나중에 다시 시도한다`() = runTest {
        // Given PUT이 계속 403
        // When  실행한다
        // Then  URL 발급 2번에서 멈추고 재시도
        givenJob()
        server.putFallback = PostImageUploadResult.Forbidden

        assertEquals(PhotoUploadRunResult.Retry, run())

        assertEquals(2, server.issueCount)
        assertEquals(2, server.putCount)
        assertJobKept()
    }

    @Test
    fun `S3에 올린 뒤 5분이 지나도 다시 올리지 않는다`() = runTest {
        // Given 10:00에 "u1" 발급, S3 완료
        // When  10:30에 재실행한다
        // Then  URL 발급 0번, PUT 0번, "u1"로 게시물 생성
        givenJob { it.copy(hasStarted = true, upload = issuedU1(isUploaded = true)) }
        clock.now = TEN.plusSeconds(30 * 60)

        assertEquals(PhotoUploadRunResult.Completed, run())

        assertEquals(0, server.issueCount)
        assertEquals(0, server.putCount)
        assertEquals(listOf("today", "create:u1"), server.calls)
    }

    @Test
    fun `업로드 ID 1시간이 지났으면 새로 올린다`() = runTest {
        // Given 10:00에 "u1" 발급, S3 완료
        // When  11:01에 재실행하고 서버가 유효 시간 만료로 거절한다
        // Then  "u2"로 PUT과 게시물 생성
        givenJob { it.copy(hasStarted = true, upload = issuedU1(isUploaded = true)) }
        clock.now = TEN.plusSeconds(61 * 60)
        server.createResults += rejected("사진 업로드 유효 시간이 지났습니다.")

        assertEquals(PhotoUploadRunResult.Completed, run())

        assertEquals(listOf("today", "create:u1", "issue", "put:u2", "create:u2"), server.calls)
    }

    @Test
    fun `로그인이 만료되면 재시도하지 않고 알릴 실패로 끝낸다`() = runTest {
        // Given 사용자 A의 작업, 실행 중 로그인 만료 (TC 30의 실행 부분)
        // When  실행한다
        // Then  재시도 안 함, A에게 알릴 실패가 남고 사진은 지워진다
        givenJob()
        server.issueResults += unauthorized()
        server.onIssue = { session.set(LocalSession.ReauthenticationRequired("user-a")) }

        assertEquals(PhotoUploadRunResult.Failed, run())

        assertEquals(PhotoUploadFailure.Failed, failure())
        assertEquals("user-a", store.get(JOB_ID)?.userId)
        assertFalse(store.photoFile(JOB_ID).exists())
    }

    // 여기부터 추가 TC

    @Test
    fun `만료 뒤 앱을 다시 켜서 로그아웃 상태로 보여도 알릴 실패로 끝낸다`() = runTest {
        // Given 사용자 A의 작업, 만료 기록은 메모리에만 있어 앱을 다시 켜면 SignedOut
        // When  실행한다
        // Then  서버 요청 0번, 알릴 실패가 남는다(직접 로그아웃은 작업을 먼저 지우므로 여기 오지 않는다)
        givenJob()
        session.set(LocalSession.SignedOut)

        assertEquals(PhotoUploadRunResult.Failed, run())

        assertTrue(server.calls.isEmpty())
        assertEquals(PhotoUploadFailure.Failed, failure())
    }

    @Test
    fun `토큰 갱신이 네트워크 오류로 실패하면 만료로 보지 않고 다시 시도한다`() = runTest {
        // Given 갱신 네트워크 오류는 TokenAuthenticator가 IOException으로 내어 요청이 Network 실패가 된다.
        //       읽을 수 없는 응답과 503도 잠시 뒤 될 수 있다
        // When  실행한다
        // Then  재시도, 작업 유지
        givenJob()
        listOf(ApiError.Network, ApiError.InvalidResponse, ApiError.Http(503, null)).forEach { error ->
            server.issueResults += ApiResult.Failure(error)

            assertEquals(PhotoUploadRunResult.Retry, run())
        }
        assertJobKept()
    }

    @Test
    fun `로그인이 살아 있는데 401이면 다시 시도한다`() = runTest {
        // Given 세션은 A 그대로인데 발급이 401
        // When  실행한다
        // Then  재시도, 작업 유지
        givenJob()
        server.issueResults += unauthorized()

        assertEquals(PhotoUploadRunResult.Retry, run())

        assertJobKept()
    }

    @Test
    fun `올리는 사이 다른 계정으로 바뀌면 그 계정으로 게시물을 만들지 않는다`() = runTest {
        // Given 사용자 A의 작업
        // When  PUT이 끝날 때 B로 바뀐다
        // Then  생성 요청 0번, 작업 삭제
        givenJob()
        server.onPut = { session.set(signedIn("user-b")) }

        assertEquals(PhotoUploadRunResult.Discarded, run())

        assertEquals(0, server.createCount)
        assertJobDeleted()
    }

    @Test
    fun `게시물 생성을 요청하기 직전에 보냈다고 기록한다`() = runTest {
        // Given 새 작업
        // When  생성 요청이 서버에 닿은 순간 파일을 다시 읽고, 응답은 받지 못한다
        // Then  그 순간의 기록이 이미 S3 완료·생성 요청 보냄이고, 재시도 뒤에도 남는다
        givenJob()
        var savedAtRequest: PhotoUploadJob? = null
        server.onCreate = { savedAtRequest = reopenedStore().get(JOB_ID) }
        server.createResults += ApiResult.Failure(ApiError.Network)

        assertEquals(PhotoUploadRunResult.Retry, run())

        assertEquals(true, savedAtRequest?.isCreateRequested)
        assertEquals(true, savedAtRequest?.upload?.isUploaded)
        assertEquals(true, reopenedStore().get(JOB_ID)?.isCreateRequested)
        assertNull(homePhotos.photoPath("post-1"))
    }

    @Test
    fun `서버가 만료로 거절한 생성 요청은 보낸 기록에서 되돌린다`() = runTest {
        // Given "u1"이 유효 시간 만료로 거절되고 새 URL 발급은 네트워크 오류
        // When  실행하고, 다시 실행할 때는 다른 기기의 게시물이 있다
        // Then  첫 실행은 재시도, 다음 실행은 "이미 전시함"
        givenJob { it.copy(hasStarted = true, upload = issuedU1(isUploaded = true)) }
        server.createResults += rejected("사진 업로드 유효 시간이 지났습니다.")
        server.issueResults += ApiResult.Failure(ApiError.Network)
        assertEquals(PhotoUploadRunResult.Retry, run())

        server.today = posted()

        assertEquals(PhotoUploadRunResult.Failed, run())
        assertEquals(PhotoUploadFailure.AlreadyExhibited, failure())
    }

    @Test
    fun `새로 올린 업로드 ID도 만료로 거절되면 나중에 다시 시도한다`() = runTest {
        // Given 생성이 계속 유효 시간 만료로 거절된다
        // When  실행한다
        // Then  발급 2번에서 멈추고 재시도
        givenJob()
        repeat(2) { server.createResults += rejected("사진 업로드 유효 시간이 지났습니다.") }

        assertEquals(PhotoUploadRunResult.Retry, run())

        assertEquals(2, server.issueCount)
        assertJobKept()
    }

    @Test
    fun `발급 후 5분 안에 다시 실행하면 받은 URL을 다시 쓴다`() = runTest {
        // Given 10:00에 "u1" 발급, S3 미완료
        // When  10:02에 재실행한다
        // Then  URL 발급 0번, "u1"로 PUT
        givenJob { it.copy(hasStarted = true, upload = issuedU1(isUploaded = false)) }
        clock.now = TEN.plusSeconds(2 * 60)

        assertEquals(PhotoUploadRunResult.Completed, run())

        assertEquals(listOf("today", "put:u1", "create:u1"), server.calls)
    }

    @Test
    fun `이미 사용된 사진인데 게시물이 없으면 최종 실패한다`() = runTest {
        // Given 생성이 "이미 사용된 사진"으로 거절, 조회하면 게시물 없음(처리 실패로 반려됨)
        // When  실행한다
        // Then  최종 실패
        givenJob()
        server.createResults += rejected("이미 사용된 사진입니다.")

        assertEquals(PhotoUploadRunResult.Failed, run())
        assertEquals(PhotoUploadFailure.Failed, failure())
    }

    @Test
    fun `처음 보낸 요청이 이미 작성한 주제로 거절되면 이미 전시함으로 끝낸다`() = runTest {
        // Given 생성 요청을 보낸 적 없는 작업, 서버는 중복으로 거절
        // When  실행한다
        // Then  결과 "이미 전시함"
        givenJob()
        server.createResults += rejected("이미 해당 주제에 게시물을 작성했습니다.")

        assertEquals(PhotoUploadRunResult.Failed, run())
        assertEquals(PhotoUploadFailure.AlreadyExhibited, failure())
    }

    @Test
    fun `처음 보낸 요청이 닫힌 주제로 거절되면 주제 바뀜으로 끝낸다`() = runTest {
        // Given 서버가 닫힌 주제로 거절
        // When  실행한다
        // Then  결과 "주제 바뀜"
        givenJob()
        server.createResults += rejected("현재 게시물을 작성할 수 없는 주제입니다.")

        assertEquals(PhotoUploadRunResult.Failed, run())
        assertEquals(PhotoUploadFailure.TopicChanged, failure())
    }

    @Test
    fun `열린 주제가 없으면 주제가 바뀐 것으로 본다`() = runTest {
        // Given 재실행 때 열린 주제 없음
        // When  재실행한다
        // Then  결과 "주제 바뀜"
        givenJob { it.copy(hasStarted = true) }
        server.today = TodayPostStatusResult.Failure(TodayPostStatusFailure.NoOpenTopic)

        assertEquals(PhotoUploadRunResult.Failed, run())
        assertEquals(PhotoUploadFailure.TopicChanged, failure())
    }

    @Test
    fun `오늘 게시 상태를 조회하지 못하면 올리지 않고 다시 시도한다`() = runTest {
        // Given 생성 요청을 보낸 기록, 조회가 네트워크 오류 또는 500
        // When  재실행한다
        // Then  재시도, 생성 요청 0번
        givenJob { it.copy(hasStarted = true, isCreateRequested = true) }
        listOf(TodayPostStatusFailure.Network, TodayPostStatusFailure.Http(500)).forEach { reason ->
            server.today = TodayPostStatusResult.Failure(reason)

            assertEquals(PhotoUploadRunResult.Retry, run())
        }
        assertEquals(0, server.createCount)
        assertJobKept()
    }

    @Test
    fun `서버가 인스타 ID 형식을 거절하면 최종 실패한다`() = runTest {
        // Given 생성이 400 "인스타그램 ID 형식이 올바르지 않습니다."
        // When  실행한다
        // Then  최종 실패
        givenJob { it.copy(instagramUploadAgreed = true, instagramId = "chalkak-daily") }
        server.createResults += rejected("인스타그램 ID 형식이 올바르지 않습니다.")

        assertEquals(PhotoUploadRunResult.Failed, run())
        assertEquals(PhotoUploadFailure.Failed, failure())
    }

    @Test
    fun `업로드 정책을 거절하면 PUT 없이 끝내고 사진을 지운다`() = runTest {
        // Given 발급이 400
        // When  실행한다
        // Then  최종 실패, PUT 0번, 사진 없음
        givenJob()
        server.issueResults += rejected("거절")

        assertEquals(PhotoUploadRunResult.Failed, run())

        assertEquals(0, server.putCount)
        assertFalse(store.photoFile(JOB_ID).exists())
    }

    @Test
    fun `WebP가 아닌 Content-Type 정책은 PUT 전에 거절한다`() = runTest {
        // Given 발급 응답의 contentType이 image/png
        // When  실행한다
        // Then  최종 실패, PUT 0번
        givenJob()
        server.issueResults += ApiResult.Success(uploadPolicy("u1", contentType = "image/png"))

        assertEquals(PhotoUploadRunResult.Failed, run())
        assertEquals(0, server.putCount)
    }

    @Test
    fun `S3가 사진을 거절하면 게시물을 만들지 않고 끝낸다`() = runTest {
        // Given PUT이 400
        // When  실행한다
        // Then  최종 실패, 생성 요청 0번
        givenJob()
        server.putResults += PostImageUploadResult.Rejected

        assertEquals(PhotoUploadRunResult.Failed, run())
        assertEquals(0, server.createCount)
    }

    @Test
    fun `서버 최대 크기가 준비된 파일보다 작으면 다시 인코딩한다`() = runTest {
        // Given 300바이트로 준비된 파일, maxBytes 200인 서버
        // When  실행한다
        // Then  최대 200으로 다시 인코딩한 파일을 올린다. 편집은 준비된 파일에 이미 들어 있어 다시 적용하지 않는다
        givenJob(photo = ByteArray(300))
        server.issueResults += ApiResult.Success(uploadPolicy("u1", maxBytes = 200))

        assertEquals(PhotoUploadRunResult.Completed, run())

        assertEquals(listOf(200L), encoder.maxBytes)
        assertEquals(listOf(PhotoEdit()), encoder.edits)
        assertEquals(200, server.uploadedBytes.size)
    }

    @Test
    fun `크기가 맞는 준비 파일은 그대로 올린다`() = runTest {
        // Given 준비된 파일 3바이트
        // When  실행한다
        // Then  다시 인코딩하지 않고 같은 내용을 올린다
        givenJob(photo = byteArrayOf(7, 8, 9))

        run()

        assertTrue(encoder.maxBytes.isEmpty())
        assertArrayEquals(byteArrayOf(7, 8, 9), server.uploadedBytes)
    }

    @Test
    fun `제목과 설명은 서버 규칙대로 다듬고 동의는 저장한 그대로 보낸다`() = runTest {
        // Given 공백뿐인 제목, 앞뒤 공백·NUL이 있는 설명, 동의와 ID
        // When  실행한다
        // Then  제목 없음, 다듬은 설명, 동의와 ID 그대로
        givenJob {
            it.copy(
                title = "   ",
                description = "\n  퇴근길 노\u0000을\n두 번째 줄  \n",
                instagramUploadAgreed = true,
                instagramId = "chalkak.daily",
            )
        }

        run()

        assertEquals(listOf<Pair<String?, String?>>(null to "퇴근길 노을\n두 번째 줄"), server.sentTexts)
        assertEquals(listOf<Pair<Boolean, String?>>(true to "chalkak.daily"), server.sentConsents)
    }

    @Test
    fun `게시물이 처리 중이면 홈용 사진을 보관하고 검수 대기면 보관하지 않는다`() = runTest {
        // Given 생성 응답이 VALIDATING / PENDING
        // When  각각 실행한다
        // Then  둘 다 성공, VALIDATING만 올린 사진을 보관한다
        listOf("VALIDATING", "PENDING").forEach { status ->
            givenJob(photo = byteArrayOf(7, 8, 9))
            server.createResults += ApiResult.Success(PostCreateResponse("post-$status", status))

            assertEquals(PhotoUploadRunResult.Completed, run())
        }
        val kept = homePhotos.photoPath("post-VALIDATING")
        assertArrayEquals(byteArrayOf(7, 8, 9), kept?.let { File(it).readBytes() })
        assertNull(homePhotos.photoPath("post-PENDING"))
    }

    @Test
    fun `생성 응답을 알아볼 수 없으면 다시 실행해 게시 상태로 확인한다`() = runTest {
        // Given 생성은 200인데 모르는 moderationStatus
        // When  실행하고, 다시 실행할 때는 게시됨
        // Then  재시도한 뒤 성공, 생성 요청은 1번뿐
        givenJob()
        server.createResults += ApiResult.Success(PostCreateResponse("post-1", "UNKNOWN"))
        assertEquals(PhotoUploadRunResult.Retry, run())

        server.today = posted(moderationStatus = TodayPostModerationStatus.APPROVED)

        assertEquals(PhotoUploadRunResult.Completed, run())
        assertEquals(1, server.createCount)
    }

    @Test
    fun `올리는 중 취소되면 취소를 그대로 내고 작업을 남긴다`() = runTest {
        // Given PUT이 끝나지 않는 작업
        // When  실행을 취소한다
        // Then  실행이 취소로 끝나고, 실패로 바뀌지 않은 작업이 남는다
        givenJob()
        server.putGate = CompletableDeferred()
        val result = async { run() }
        runCurrent()
        assertEquals(1, server.putCount)

        result.cancelAndJoin()

        assertTrue(result.isCancelled)
        assertJobKept()
        assertTrue(crashReporter.nonFatals.isEmpty())
    }

    @Test
    fun `예상 못한 오류는 기록하고 최종 실패로 끝낸다`() = runTest {
        // Given 생성 요청 전에 예상 못한 오류
        // When  실행한다
        // Then  photo_upload로 오류 1건, 최종 실패(계속 대기로 남지 않음)
        givenJob()
        val error = IllegalStateException("unexpected")
        server.onIssue = { throw error }

        assertEquals(PhotoUploadRunResult.Failed, run())

        assertEquals(listOf<Pair<Throwable, CrashFlow>>(error to CrashFlow.PhotoUpload), crashReporter.nonFatals)
        assertEquals(PhotoUploadFailure.Failed, failure())
    }

    private fun TestScope.reopenedStore() = PhotoUploadJobStore(jobsDirectory, UnconfinedTestDispatcher(testScheduler))

    private suspend fun givenJob(
        photo: ByteArray = byteArrayOf(1, 2, 3),
        transform: (PhotoUploadJob) -> PhotoUploadJob = { it },
    ) {
        val file = folder.newFile().apply { writeBytes(photo) }
        val job = PhotoUploadJob(
            id = JOB_ID,
            userId = "user-a",
            topicId = "topic-id",
            topicDate = TOPIC_DATE.toString(),
            title = "한낮의 다리",
        )
        val saved = transform(job)
        if (saved.upload != null) server.nextUploadNumber = 2
        store.create(saved, file)
    }

    private suspend fun run() = runner.run(JOB_ID)

    private suspend fun failure() = store.get(JOB_ID)?.failure

    private suspend fun assertJobKept() {
        assertEquals(true, store.get(JOB_ID)?.isActive)
        assertTrue(store.photoFile(JOB_ID).isFile)
    }

    private suspend fun assertJobDeleted() {
        assertNull(store.get(JOB_ID))
        assertEquals(
            emptyList<File>(),
            jobsDirectory
                .listFiles()
                .orEmpty()
                .toList(),
        )
    }

    private fun issuedU1(isUploaded: Boolean) = IssuedPhotoUpload(
        uploadId = "u1",
        uploadUrl = "https://s3.example.com/u1",
        contentType = "image/webp",
        maxBytes = 5_242_880,
        issuedAtEpochMillis = TEN.toEpochMilli(),
        expiresInSeconds = 300,
        isUploaded = isUploaded,
    )

    private fun unauthorized() = ApiResult.Failure(ApiError.Http(401, "UNAUTHORIZED"))

    private fun rejected(
        message: String,
        errorCode: String = "BUSINESS_ERROR",
    ) = ApiResult.Failure(ApiError.Http(400, errorCode, message))

    private companion object {
        const val JOB_ID = "job-1"
        val TEN: Instant = Instant.parse("2026-12-29T01:00:00Z")
    }
}
