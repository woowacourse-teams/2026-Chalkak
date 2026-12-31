package com.stonefive.chalkak.data.upload

import com.stonefive.chalkak.core.crash.CrashFlow
import com.stonefive.chalkak.core.crash.RecordingCrashReporter
import com.stonefive.chalkak.data.local.auth.LocalSession
import com.stonefive.chalkak.domain.model.FailedPhotoUpload
import com.stonefive.chalkak.domain.model.InstagramConsent
import com.stonefive.chalkak.domain.model.PendingPhotoUpload
import com.stonefive.chalkak.domain.model.PhotoUploadFailure
import com.stonefive.chalkak.domain.model.PhotoUploadQueue
import com.stonefive.chalkak.domain.model.PostCreationFailure
import com.stonefive.chalkak.domain.model.PostSubmissionResult
import com.stonefive.chalkak.domain.model.Topic
import java.io.File
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

// 추가 TC: 작업 파일과 실행 등록이 어긋나지 않게 맞추는 규칙.
class PhotoUploadQueueRepositoryImplTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val session = FakeUploadSessionStore()
    private val scheduler = FakeUploadScheduler()
    private val crashReporter = RecordingCrashReporter()
    private lateinit var jobsDirectory: File
    private lateinit var store: PhotoUploadJobStore
    private lateinit var queue: PhotoUploadQueueRepositoryImpl

    @Before
    fun setUp() {
        jobsDirectory = File(folder.root, "jobs")
        store = PhotoUploadJobStore(jobsDirectory)
        queue = PhotoUploadQueueRepositoryImpl(store, scheduler, session, crashReporter)
    }

    @Test
    fun `등록하면 올리는 중인 사진으로 나온다`() = runTest {
        // Given 로그인한 사용자 A와 준비된 사진
        // When  등록한다
        // Then  실행 등록 1번, 사용자 A의 주제 날짜와 작업 폴더의 사진이 대기 목록에 있다
        val result = enqueue()

        assertEquals(PostSubmissionResult.Enqueued, result)
        val id = scheduler.scheduled.single()
        assertEquals(
            PhotoUploadQueue(
                pending = listOf(
                    PendingPhotoUpload(id, "user-a", TOPIC_DATE, store.photoFile(id).absolutePath),
                ),
                failures = emptyList(),
            ),
            queue.queue.first(),
        )
    }

    @Test
    fun `저장하지 못하면 등록하지 않고 아무것도 남기지 않는다`() = runTest {
        // Given 작업 폴더를 만들 수 없는 저장 공간
        // When  등록한다
        // Then  실패, 실행 등록 0번, 준비한 사진도 지워진다. 예상한 실패라 오류로 기록하지 않는다
        jobsDirectory.writeText("폴더 자리에 있는 파일")
        val photo = photo()

        val result = enqueue(photo)

        assertEquals(PostSubmissionResult.Failure(PostCreationFailure.PostCreationRejected), result)
        assertTrue(scheduler.scheduled.isEmpty())
        assertFalse(photo.exists())
        assertTrue(crashReporter.nonFatals.isEmpty())
    }

    @Test
    fun `실행 등록에 실패하면 저장한 작업을 지운다`() = runTest {
        // Given 실행 등록이 던지는 WorkManager
        // When  등록한다
        // Then  실패, 대기 목록 비어 있음, 오류 1건 기록
        val error = IllegalStateException("enqueue failed")
        scheduler.scheduleError = error

        val result = enqueue()

        assertEquals(PostSubmissionResult.Failure(PostCreationFailure.PostCreationRejected), result)
        assertEquals(PhotoUploadQueue(emptyList(), emptyList()), queue.queue.first())
        assertEquals(
            emptyList<File>(),
            jobsDirectory
                .listFiles()
                .orEmpty()
                .toList(),
        )
        assertEquals(listOf<Pair<Throwable, CrashFlow>>(error to CrashFlow.PhotoUpload), crashReporter.nonFatals)
    }

    @Test
    fun `로그인 상태가 아니면 등록하지 않고 다시 로그인하게 한다`() = runTest {
        // Given 만료된 로그인
        // When  등록한다
        // Then  재인증 필요, 실행 등록 0번
        session.set(LocalSession.ReauthenticationRequired("user-a"))

        val result = enqueue()

        assertEquals(PostSubmissionResult.Failure(PostCreationFailure.ReauthenticationRequired), result)
        assertTrue(scheduler.scheduled.isEmpty())
    }

    @Test
    fun `같은 주제를 올리는 중이면 또 등록하지 않는다`() = runTest {
        // Given 같은 사용자·주제의 대기 작업
        // When  또 등록한다
        // Then  실패, 먼저 등록한 작업은 그대로다
        enqueue()

        val result = enqueue()

        assertEquals(PostSubmissionResult.Failure(PostCreationFailure.PostCreationRejected), result)
        assertEquals(
            scheduler.scheduled,
            queue.queue
                .first()
                .pending
                .map { it.id },
        )
        assertEquals(1, scheduler.scheduled.size)
    }

    @Test
    fun `앱을 다시 열면 끝나지 않은 작업만 이어 간다`() = runTest {
        // Given 저장만 되고 실행 등록은 안 된 작업, 이미 실패한 작업
        // When  앱을 새로 열어 이어 간다
        // Then  끝나지 않은 작업만 이어 가기로 등록한다
        store.create(job("active"), photo())
        store.create(job("failed"), photo())
        store.fail("failed", PhotoUploadFailure.Failed)
        val reopened = PhotoUploadQueueRepositoryImpl(PhotoUploadJobStore(jobsDirectory), scheduler, session)

        reopened.resumePending()

        assertEquals(listOf("active"), scheduler.resumed)
    }

    @Test
    fun `실패를 알리고 나면 앱을 다시 켜도 나오지 않는다`() = runTest {
        // Given 실패한 작업
        // When  알렸다고 하고 앱을 다시 켠다
        // Then  알리기 전에는 실패 1건, 다시 켠 뒤에는 0건
        store.create(job("failed"), photo())
        store.fail("failed", PhotoUploadFailure.TopicChanged)
        assertEquals(
            listOf(FailedPhotoUpload("failed", "user-a", PhotoUploadFailure.TopicChanged)),
            queue.queue
                .first()
                .failures,
        )

        queue.onFailureShown("failed")

        val reopened = PhotoUploadQueueRepositoryImpl(PhotoUploadJobStore(jobsDirectory), scheduler, session)
        assertEquals(PhotoUploadQueue(emptyList(), emptyList()), reopened.queue.first())
    }

    private suspend fun enqueue(photo: File = photo()) = queue.enqueue(
        photo = photo,
        title = "한낮의 다리",
        description = null,
        topic = Topic("topic-id", "바다", TOPIC_DATE),
        instagramConsent = InstagramConsent.NotAgreed,
    )

    private fun photo(): File = folder.newFile().apply { writeBytes(byteArrayOf(1)) }

    private fun job(
        id: String,
        userId: String = "user-a",
    ) = PhotoUploadJob(id = id, userId = userId, topicId = "topic-$id", topicDate = TOPIC_DATE.toString())
}
