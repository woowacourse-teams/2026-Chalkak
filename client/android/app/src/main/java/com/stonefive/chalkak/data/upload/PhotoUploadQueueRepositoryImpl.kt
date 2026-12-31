package com.stonefive.chalkak.data.upload

import com.stonefive.chalkak.core.crash.CrashFlow
import com.stonefive.chalkak.core.crash.CrashReporter
import com.stonefive.chalkak.data.local.auth.LocalSession
import com.stonefive.chalkak.data.local.auth.SessionStore
import com.stonefive.chalkak.domain.model.FailedPhotoUpload
import com.stonefive.chalkak.domain.model.InstagramConsent
import com.stonefive.chalkak.domain.model.PendingPhotoUpload
import com.stonefive.chalkak.domain.model.PhotoUploadQueue
import com.stonefive.chalkak.domain.model.PostCreationFailure
import com.stonefive.chalkak.domain.model.PostSubmissionResult
import com.stonefive.chalkak.domain.model.Topic
import com.stonefive.chalkak.domain.repository.PhotoUploadQueueRepository
import java.io.File
import java.io.IOException
import java.time.LocalDate
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** 업로드 작업을 저장하고 실행 등록을 맡긴다. 작업 파일과 실행 등록이 어긋나지 않게 여기서만 함께 바꾼다. */
class PhotoUploadQueueRepositoryImpl(
    private val store: PhotoUploadJobStore,
    private val scheduler: PhotoUploadScheduler,
    private val sessionStore: SessionStore,
    private val crashReporter: CrashReporter? = null,
) : PhotoUploadQueueRepository,
    PhotoUploadCanceller {
    private val mutex = Mutex()

    override val queue: Flow<PhotoUploadQueue> = store.jobs
        .map(::toQueue)
        .distinctUntilChanged()

    /**
     * [photo]를 작업 폴더로 옮겨 저장하고 실행을 등록한다. 둘 중 하나라도 실패하면 아무것도 남기지 않는다.
     * 등록을 시작하면 화면이 사라져도 끝까지 한다. [photo]는 결과와 상관없이 없어진다.
     */
    suspend fun enqueue(
        photo: File,
        title: String?,
        description: String?,
        topic: Topic,
        instagramConsent: InstagramConsent,
    ): PostSubmissionResult = withContext(NonCancellable) {
        mutex.withLock {
            val userId = (sessionStore.session.value as? LocalSession.Authenticated)?.credentials?.userId
            if (userId == null) {
                photo.delete()
                return@withLock PostSubmissionResult.Failure(PostCreationFailure.ReauthenticationRequired)
            }
            // 실행 등록은 사용자·주제마다 하나다. 올리는 중이면 업로드 화면을 열지 않으므로 보통 여기 오지 않는다.
            if (store.getAll().any { it.isActive && it.userId == userId && it.topicId == topic.id }) {
                photo.delete()
                return@withLock PostSubmissionResult.Failure(PostCreationFailure.PostCreationRejected)
            }
            val job = PhotoUploadJob(
                id = UUID.randomUUID().toString(),
                userId = userId,
                topicId = topic.id,
                topicDate = topic.date.toString(),
                title = title,
                description = description,
                instagramUploadAgreed = instagramConsent.agreed,
                instagramId = instagramConsent.instagramId,
            )
            try {
                store.create(job, photo)
                scheduler.schedule(job)
                PostSubmissionResult.Enqueued
            } catch (error: Exception) {
                // 저장 공간 부족은 예상한 실패라 기록하지 않는다.
                if (error !is IOException) crashReporter?.recordNonFatal(error, CrashFlow.PhotoUpload)
                store.delete(job.id)
                PostSubmissionResult.Failure(PostCreationFailure.PostCreationRejected)
            }
        }
    }

    /**
     * 끝나지 않은 작업이 실행 등록에 빠져 있으면 다시 등록한다. 저장한 직후 앱이 꺼졌거나 강제 종료돼 등록이 사라진 경우다.
     * 앱을 열 때 한 번 부른다.
     */
    suspend fun resumePending() {
        mutex.withLock {
            store.getAll().filter(PhotoUploadJob::isActive).forEach { job ->
                runScheduling { scheduler.resume(job) }
            }
        }
    }

    override suspend fun cancelAll(userId: String) {
        mutex.withLock {
            store.getAll().filter { it.userId == userId }.forEach { job ->
                runScheduling { scheduler.cancel(job) }
                store.delete(job.id)
            }
        }
    }

    override suspend fun onFailureShown(id: String) {
        // 알린 직후 화면이 닫혀도 지워서 다음에 또 알리지 않는다.
        withContext(NonCancellable) { store.delete(id) }
    }

    // 작업 파일이 기준이다. 취소에 실패해도 실행될 때 작업이 없으면 아무것도 하지 않고, 등록에 실패하면 다음에 앱을 열 때 다시 한다.
    private suspend fun runScheduling(block: suspend () -> Unit) {
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            crashReporter?.recordNonFatal(error, CrashFlow.PhotoUpload)
        }
    }

    private fun toQueue(jobs: List<PhotoUploadJob>) = PhotoUploadQueue(
        pending = jobs.filter(PhotoUploadJob::isActive).map { job ->
            PendingPhotoUpload(
                id = job.id,
                userId = job.userId,
                topicDate = LocalDate.parse(job.topicDate),
                photoPath = store.photoFile(job.id).absolutePath,
            )
        },
        failures = jobs.mapNotNull { job ->
            job.failure?.let { reason -> FailedPhotoUpload(id = job.id, userId = job.userId, reason = reason) }
        },
    )
}
