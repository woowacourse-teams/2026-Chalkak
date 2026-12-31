package com.stonefive.chalkak.data.upload

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkRequest
import androidx.work.await
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit

/** WorkManager는 처음 쓸 때 켜진다(ChalkakApplication). 앱 그래프를 만드는 것만으로 켜지지 않게 쓸 때 꺼낸다. */
class WorkManagerPhotoUploadScheduler(private val context: Context) : PhotoUploadScheduler {
    override suspend fun schedule(job: PhotoUploadJob) = enqueue(job, ExistingWorkPolicy.REPLACE)

    override suspend fun resume(job: PhotoUploadJob) = enqueue(job, ExistingWorkPolicy.KEEP)

    override suspend fun cancel(job: PhotoUploadJob) {
        WorkManager
            .getInstance(context)
            .cancelUniqueWork(job.uniqueWorkName)
            .await()
    }

    private suspend fun enqueue(
        job: PhotoUploadJob,
        policy: ExistingWorkPolicy,
    ) {
        WorkManager
            .getInstance(context)
            .enqueueUniqueWork(job.uniqueWorkName, policy, photoUploadRequest(job.id))
            .await()
    }

    private val PhotoUploadJob.uniqueWorkName: String get() = "photo-upload/$userId/$topicId"
}

// Data는 10KB까지라 작업 ID만 넣는다. 나머지는 PhotoUploadJobStore에 있다.
internal fun photoUploadRequest(jobId: String): OneTimeWorkRequest = OneTimeWorkRequestBuilder<PhotoUploadWorker>()
    .setInputData(workDataOf(PhotoUploadWorker.KEY_JOB_ID to jobId))
    .setConstraints(Constraints(requiredNetworkType = NetworkType.CONNECTED))
    .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
    // 두 배씩 늘리면 서버 장애가 길 때 최대 5시간까지 벌어져 그동안 새 업로드도 막힌다. 30초씩만 늘린다.
    .setBackoffCriteria(BackoffPolicy.LINEAR, WorkRequest.DEFAULT_BACKOFF_DELAY_MILLIS, TimeUnit.MILLISECONDS)
    .build()
