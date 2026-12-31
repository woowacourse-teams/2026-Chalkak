package com.stonefive.chalkak.data.upload

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.CoroutineWorker
import androidx.work.ForegroundInfo
import androidx.work.WorkerParameters
import com.stonefive.chalkak.R
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject

/** [PhotoUploadRunner]의 결과를 WorkManager 결과로 바꾸기만 한다. */
@HiltWorker
class PhotoUploadWorker @AssistedInject constructor(
    @Assisted context: Context,
    @Assisted parameters: WorkerParameters,
    private val runner: PhotoUploadRunner,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        val jobId = inputData.getString(KEY_JOB_ID) ?: return Result.failure()
        return when (runner.run(jobId)) {
            PhotoUploadRunResult.Completed, PhotoUploadRunResult.Discarded -> Result.success()
            PhotoUploadRunResult.Retry -> Result.retry()
            PhotoUploadRunResult.Failed -> Result.failure()
        }
    }

    /** Android 11 이하는 바로 실행하는 작업을 포그라운드 서비스로 돌려 알림이 꼭 필요하다. 12부터는 부르지 않는다. */
    override suspend fun getForegroundInfo(): ForegroundInfo {
        val channel = NotificationChannel(CHANNEL_ID, "사진 업로드", NotificationManager.IMPORTANCE_LOW)
        applicationContext.getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val notification = NotificationCompat
            .Builder(applicationContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_logo)
            .setContentTitle("사진을 전시하고 있어요")
            .setOngoing(true)
            .setSilent(true)
            .build()
        return ForegroundInfo(NOTIFICATION_ID, notification)
    }

    companion object {
        const val KEY_JOB_ID = "job_id"
        private const val CHANNEL_ID = "photo_upload"
        private const val NOTIFICATION_ID = 1113
    }
}
