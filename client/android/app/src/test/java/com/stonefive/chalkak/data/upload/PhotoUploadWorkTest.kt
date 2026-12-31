package com.stonefive.chalkak.data.upload

import android.content.Context
import android.content.pm.ServiceInfo
import android.util.Log
import androidx.test.core.app.ApplicationProvider
import androidx.work.BackoffPolicy
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.testing.WorkManagerTestInitHelper
import androidx.work.workDataOf
import com.stonefive.chalkak.data.local.auth.LocalSession
import com.stonefive.chalkak.data.post.UploadedPostPhotoStore
import com.stonefive.chalkak.data.remote.post.PostImageUploadResult
import java.time.Instant
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// 추가 TC: WorkManager에 등록하는 조건과 Worker가 결과를 바꾸는 방식.
@RunWith(RobolectricTestRunner::class)
class PhotoUploadWorkTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val session = FakeUploadSessionStore()
    private val server = FakeUploadServer()
    private lateinit var store: PhotoUploadJobStore
    private lateinit var runner: PhotoUploadRunner
    private lateinit var scheduler: WorkManagerPhotoUploadScheduler

    private val workerFactory = object : WorkerFactory() {
        override fun createWorker(
            appContext: Context,
            workerClassName: String,
            workerParameters: WorkerParameters,
        ): ListenableWorker = PhotoUploadWorker(appContext, workerParameters, runner)
    }

    @Before
    fun setUp() {
        val configuration = Configuration
            .Builder()
            .setMinimumLoggingLevel(Log.ERROR)
            .setExecutor(SynchronousExecutor())
            .setWorkerFactory(workerFactory)
            .build()
        WorkManagerTestInitHelper.initializeTestWorkManager(context, configuration)
        store = PhotoUploadJobStore(folder.newFolder("jobs"))
        runner = PhotoUploadRunner(
            store = store,
            sessionStore = session,
            entryRepository = server,
            remoteDataSource = server,
            imageUploader = server,
            imageEncoder = FakeUploadEncoder(folder.newFolder("encoded")),
            uploadedPhotoStore = UploadedPostPhotoStore(folder.newFolder("home")),
            clock = MutableClock(Instant.parse("2026-12-29T01:00:00Z")),
        )
        scheduler = WorkManagerPhotoUploadScheduler(context)
    }

    @Test
    fun `네트워크가 있을 때 바로 실행되고 30초씩 늦춰 다시 시도하는 작업으로 등록한다`() = runTest {
        // Given 새 작업
        // When  등록한다
        // Then  고유 작업 1개, 네트워크 필요, expedited, 30초씩 늘어나는 backoff, Data에는 작업 ID만
        scheduler.schedule(job("job-1"))

        val info = workInfos().single()
        assertEquals(WorkInfo.State.ENQUEUED, info.state)
        assertEquals(NetworkType.CONNECTED, info.constraints.requiredNetworkType)
        val spec = photoUploadRequest("job-1").workSpec
        assertTrue(spec.expedited)
        assertEquals(BackoffPolicy.LINEAR, spec.backoffPolicy)
        assertEquals(30_000L, spec.backoffDelayDuration)
        assertEquals(workDataOf("job_id" to "job-1"), spec.input)
    }

    @Test
    fun `이어 가기는 등록된 작업을 두고 새 등록은 바꾼다`() = runTest {
        // Given 같은 사용자·주제로 등록된 작업
        // When  이어 가기로 등록하고, 새 작업으로 다시 등록한다
        // Then  이어 가기는 같은 등록이 남고, 새 등록은 하나로 바뀐다. 다른 사용자의 등록은 따로 있다
        scheduler.resume(job("job-1"))
        val first = workInfos().single().id

        scheduler.resume(job("job-1"))
        assertEquals(listOf(first), workInfos().map { it.id })

        scheduler.schedule(job("job-2"))
        val second = workInfos().single { !it.state.isFinished }.id
        assertTrue(second != first)

        scheduler.schedule(job("job-3", userId = "user-b"))
        assertEquals(second, workInfos().single { !it.state.isFinished }.id)
        assertEquals(1, workInfos(userId = "user-b").size)
    }

    @Test
    fun `취소하면 등록된 작업이 취소된다`() = runTest {
        // Given 등록된 작업
        // When  취소한다
        // Then  CANCELLED
        scheduler.schedule(job("job-1"))

        scheduler.cancel(job("job-1"))

        assertEquals(listOf(WorkInfo.State.CANCELLED), workInfos().map { it.state })
    }

    @Test
    fun `실행 결과를 성공·재시도·실패로 바꾼다`() = runTest {
        // Given 성공할 작업, S3가 503인 작업, 로그인이 풀린 작업, 이미 지워진 작업
        // When  Worker가 각각 실행한다
        // Then  success, retry, failure, success
        storeJob("done")
        assertEquals(ListenableWorker.Result.success(), work("done"))

        storeJob("busy")
        server.putResults += PostImageUploadResult.Unavailable
        assertEquals(ListenableWorker.Result.retry(), work("busy"))

        storeJob("expired")
        session.set(LocalSession.SignedOut)
        assertEquals(ListenableWorker.Result.failure(), work("expired"))

        assertEquals(ListenableWorker.Result.success(), work("deleted"))
    }

    @Test
    fun `Android 11 이하에서 바로 실행할 때 쓸 조용한 알림을 준다`() = runTest {
        // Given Worker
        // When  포그라운드 정보를 묻는다
        // Then  중요도가 낮은 업로드 전용 채널의 알림
        val worker = TestListenableWorkerBuilder<PhotoUploadWorker>(context)
            .setWorkerFactory(workerFactory)
            .build()

        val info = worker.getForegroundInfo()

        assertEquals("photo_upload", info.notification.channelId)
        assertEquals(ServiceInfo.FOREGROUND_SERVICE_TYPE_NONE, info.foregroundServiceType)
        val channel = context
            .getSystemService(android.app.NotificationManager::class.java)
            .getNotificationChannel("photo_upload")
        assertNotNull(channel)
        assertEquals(android.app.NotificationManager.IMPORTANCE_LOW, channel.importance)
    }

    private suspend fun work(jobId: String): ListenableWorker.Result = TestListenableWorkerBuilder<PhotoUploadWorker>(
        context = context,
        inputData = workDataOf("job_id" to jobId),
    ).setWorkerFactory(workerFactory)
        .build()
        .doWork()

    private fun workInfos(userId: String = "user-a"): List<WorkInfo> = WorkManager
        .getInstance(context)
        .getWorkInfosForUniqueWork("photo-upload/$userId/topic-id")
        .get()

    private suspend fun storeJob(id: String) {
        store.create(job(id), folder.newFile().apply { writeBytes(byteArrayOf(1)) })
    }

    private fun job(
        id: String,
        userId: String = "user-a",
    ) = PhotoUploadJob(id = id, userId = userId, topicId = "topic-id", topicDate = "2026-12-29")
}
