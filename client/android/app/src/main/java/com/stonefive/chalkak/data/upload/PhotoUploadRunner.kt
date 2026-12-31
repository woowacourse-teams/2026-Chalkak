package com.stonefive.chalkak.data.upload

import com.stonefive.chalkak.core.crash.CrashFlow
import com.stonefive.chalkak.core.crash.CrashReporter
import com.stonefive.chalkak.data.local.auth.LocalSession
import com.stonefive.chalkak.data.local.auth.SessionStore
import com.stonefive.chalkak.data.post.PostImageEncodeResult
import com.stonefive.chalkak.data.post.PostImageEncoder
import com.stonefive.chalkak.data.post.UploadedPostPhotoStore
import com.stonefive.chalkak.data.remote.ApiError
import com.stonefive.chalkak.data.remote.ApiResult
import com.stonefive.chalkak.data.remote.isTransientHttpStatus
import com.stonefive.chalkak.data.remote.post.PostCreationRemoteDataSource
import com.stonefive.chalkak.data.remote.post.PostImageUploadResult
import com.stonefive.chalkak.data.remote.post.PostImageUploader
import com.stonefive.chalkak.data.remote.post.model.PostCreateResponse
import com.stonefive.chalkak.data.remote.post.model.PostImageUploadResponse
import com.stonefive.chalkak.domain.model.PhotoUploadFailure
import com.stonefive.chalkak.domain.model.TodayPostModerationStatus
import com.stonefive.chalkak.domain.model.TodayPostStatusFailure
import com.stonefive.chalkak.domain.model.TodayPostStatusResult
import com.stonefive.chalkak.domain.model.photoedit.PhotoEdit
import com.stonefive.chalkak.domain.repository.PhotoUploadEntryRepository
import java.io.File
import java.io.IOException
import java.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType

enum class PhotoUploadRunResult {
    /** 전시됐다. 작업은 지워졌다. */
    Completed,

    /** 나중에 다시 실행하면 될 수 있다. 어디까지 했는지는 작업에 남아 있다. */
    Retry,

    /** 최종 실패. 홈에서 알릴 이유가 작업에 남아 있다. */
    Failed,

    /** 작업이 없거나 다른 계정의 것이라 지웠다. */
    Discarded,
}

/**
 * 저장된 업로드 작업 하나를 URL 발급 → S3 PUT → 게시물 생성 순서로 실행한다. 단계마다 저장해서 중간에 꺼져도 이어 간다.
 *
 * - 게시물 생성은 두 번 보내면 안 되므로 요청 직전에 기록하고, 다시 실행할 때는 오늘 게시 상태를 먼저 본다.
 * - 업로드 URL은 5분, 업로드 ID는 1시간만 쓸 수 있다. S3에 올린 뒤에는 URL이 만료돼도 다시 올리지 않고,
 *   ID가 만료됐는지는 서버의 거절로 안다.
 */
class PhotoUploadRunner(
    private val store: PhotoUploadJobStore,
    private val sessionStore: SessionStore,
    private val entryRepository: PhotoUploadEntryRepository,
    private val remoteDataSource: PostCreationRemoteDataSource,
    private val imageUploader: PostImageUploader,
    private val imageEncoder: PostImageEncoder,
    private val uploadedPhotoStore: UploadedPostPhotoStore,
    private val clock: Clock,
    private val crashReporter: CrashReporter? = null,
) {
    // 등록을 바꾸는 사이 같은 작업이 둘 실행돼도 한 번에 하나만 요청한다.
    private val mutex = Mutex()

    suspend fun run(jobId: String): PhotoUploadRunResult = mutex.withLock {
        try {
            execute(jobId)
        } catch (error: CancellationException) {
            throw error
        } catch (_: IOException) {
            // 진행 단계를 저장하지 못했다(저장 공간 부족 등). 저장하지 못한 채로 다음 요청을 보내지 않는다.
            PhotoUploadRunResult.Retry
        } catch (error: Exception) {
            crashReporter?.recordNonFatal(error, CrashFlow.PhotoUpload)
            failUnexpectedly(jobId)
        }
    }

    private suspend fun execute(jobId: String): PhotoUploadRunResult {
        val job = store.get(jobId) ?: return PhotoUploadRunResult.Discarded
        if (!job.isActive) return PhotoUploadRunResult.Failed
        stopForSession(job)?.let { return it }

        if (job.hasStarted) {
            checkTodayPost(job, job.isCreateRequested)?.let { return it }
        } else {
            store.update(jobId) { it.copy(hasStarted = true) }
        }
        // 서버가 업로드 ID를 못 쓴다고 하면 한 번만 새로 올린다.
        repeat(MAX_UPLOADS_PER_RUN) {
            uploadPhoto(jobId)?.let { return it }
            createPost(jobId)?.let { return it }
        }
        return PhotoUploadRunResult.Retry
    }

    /** 지금 세션으로 이 작업을 이어 갈 수 없으면 끝낸 결과를, 이어 갈 수 있으면 null을 돌려준다. */
    private suspend fun stopForSession(job: PhotoUploadJob): PhotoUploadRunResult? {
        val userId = when (val session = sessionStore.session.first { it != LocalSession.Loading }) {
            is LocalSession.Authenticated -> {
                if (session.credentials.userId == job.userId) return null
                session.credentials.userId
            }

            is LocalSession.ReauthenticationRequired -> session.userId

            // 직접 로그아웃하면 작업을 먼저 지운다. 작업이 남아 있으면 로그인이 만료된 것이다(만료 상태는 앱을 다시 켜면 사라진다).
            LocalSession.Guest, LocalSession.SignedOut, LocalSession.Loading -> job.userId
        }
        if (userId != job.userId) {
            store.delete(job.id)
            return PhotoUploadRunResult.Discarded
        }
        return fail(job, job.unconfirmedOr(PhotoUploadFailure.Failed))
    }

    /** 로그인이 살아 있는데 받은 401은 일시적인 것으로 보고 다시 시도한다. */
    private suspend fun handleUnauthorized(jobId: String): PhotoUploadRunResult {
        val job = store.get(jobId) ?: return PhotoUploadRunResult.Discarded
        return stopForSession(job) ?: PhotoUploadRunResult.Retry
    }

    /** 오늘 게시 상태로 끝낼 수 있으면 그 결과를, 아직 게시물이 없어 올려야 하면 null을 돌려준다. */
    private suspend fun checkTodayPost(
        job: PhotoUploadJob,
        isCreateRequested: Boolean,
    ): PhotoUploadRunResult? {
        val topicChanged =
            if (isCreateRequested) PhotoUploadFailure.Unconfirmed else PhotoUploadFailure.TopicChanged
        return when (val result = entryRepository.getTodayPostStatus()) {
            is TodayPostStatusResult.Success -> when {
                result.value.topicDate
                    .toString() != job.topicDate -> fail(job, topicChanged)

                !result.value.isPosted -> null

                isCreateRequested -> complete(
                    job = job,
                    postId = result.value.postId,
                    isProcessing = result.value.moderationStatus == TodayPostModerationStatus.VALIDATING,
                )

                else -> fail(job, PhotoUploadFailure.AlreadyExhibited)
            }

            is TodayPostStatusResult.Failure -> when (val reason = result.reason) {
                TodayPostStatusFailure.NoOpenTopic -> fail(job, topicChanged)

                TodayPostStatusFailure.ReauthenticationRequired -> handleUnauthorized(job.id)

                TodayPostStatusFailure.Suspended -> fail(job, job.unconfirmedOr(PhotoUploadFailure.Failed))

                TodayPostStatusFailure.Network,
                TodayPostStatusFailure.InvalidResponse,
                -> PhotoUploadRunResult.Retry

                is TodayPostStatusFailure.Http -> if (isTransientHttpStatus(reason.statusCode)) {
                    PhotoUploadRunResult.Retry
                } else {
                    fail(job, job.unconfirmedOr(PhotoUploadFailure.Failed))
                }
            }
        }
    }

    /** 사진을 S3에 올린다. 이미 올렸거나 올렸으면 null을 돌려준다. URL이 거절되면 새 URL로 한 번만 더 올린다. */
    private suspend fun uploadPhoto(jobId: String): PhotoUploadRunResult? {
        repeat(MAX_PUTS_PER_UPLOAD) {
            val job = store.get(jobId) ?: return PhotoUploadRunResult.Discarded
            if (job.upload?.isUploaded == true) return null
            stopForSession(job)?.let { return it }

            val upload = job.upload?.takeIf { it.isUrlUsableAt(clock.instant()) }
                ?: when (val issued = issueUpload(job)) {
                    is IssueResult.Success -> issued.upload
                    is IssueResult.Stopped -> return issued.result
                }
            val photo = photoWithin(jobId, upload.maxBytes) ?: return fail(job, PhotoUploadFailure.Failed)
            when (imageUploader.upload(upload.uploadUrl, upload.contentType, photo)) {
                PostImageUploadResult.Success -> {
                    store.update(jobId) { it.copy(upload = upload.copy(isUploaded = true)) }
                    return null
                }

                PostImageUploadResult.Forbidden -> store.update(jobId) { it.copy(upload = null) }

                PostImageUploadResult.NetworkFailure,
                PostImageUploadResult.Unavailable,
                -> return PhotoUploadRunResult.Retry

                PostImageUploadResult.InvalidUploadRequest,
                PostImageUploadResult.Rejected,
                -> return fail(job, PhotoUploadFailure.Failed)
            }
        }
        return PhotoUploadRunResult.Retry
    }

    private suspend fun issueUpload(job: PhotoUploadJob): IssueResult {
        // 응답을 기다리는 동안에도 URL 수명이 줄므로 요청 전 시각을 발급 시각으로 본다.
        val issuedAt = clock.instant()
        val response = when (val result = remoteDataSource.createPostImageUpload()) {
            is ApiResult.Success -> result.value

            is ApiResult.Failure -> return IssueResult.Stopped(
                when (val error = result.error) {
                    // 로그인이 필요한 와이파이가 다른 응답을 준 것일 수도 있어 읽을 수 없는 응답도 다시 시도한다.
                    ApiError.Network, ApiError.InvalidResponse -> PhotoUploadRunResult.Retry

                    is ApiError.Http -> when {
                        error.statusCode == HTTP_UNAUTHORIZED -> handleUnauthorized(job.id)
                        isTransientHttpStatus(error.statusCode) -> PhotoUploadRunResult.Retry
                        else -> fail(job, PhotoUploadFailure.Failed)
                    }
                },
            )
        }
        if (!response.isUsable()) return IssueResult.Stopped(fail(job, PhotoUploadFailure.Failed))
        val upload = IssuedPhotoUpload(
            uploadId = response.uploadId,
            uploadUrl = response.uploadUrl,
            contentType = response.contentType,
            maxBytes = response.maxBytes,
            issuedAtEpochMillis = issuedAt.toEpochMilli(),
            expiresInSeconds = response.expiresInSeconds,
        )
        store.update(job.id) { it.copy(upload = upload) }
            ?: return IssueResult.Stopped(PhotoUploadRunResult.Discarded)
        return IssueResult.Success(upload)
    }

    /**
     * [maxBytes] 안에 드는 사진 파일. 준비한 파일이 더 크면 다시 인코딩해 바꿔 둔다. 사진이 없거나 줄일 수 없으면 null이다.
     * 원본 사진의 읽기 권한은 앱이 꺼지면 사라지므로 편집까지 끝난 준비 파일을 다시 줄인다.
     */
    private suspend fun photoWithin(
        jobId: String,
        maxBytes: Long,
    ): File? {
        val photo = store.photoFile(jobId)
        if (photo.length() > maxBytes) {
            val encoded = imageEncoder.encode(photo.toURI().toString(), maxBytes, PhotoEdit())
                as? PostImageEncodeResult.Success
                ?: return null
            store.replacePhoto(jobId, encoded.file)
        }
        return photo.takeIf { it.isFile && it.length() in 1..maxBytes }
    }

    /** 게시물을 만든다. 서버가 업로드 ID를 못 쓴다고 해서 새로 올려야 하면 null을 돌려준다. */
    private suspend fun createPost(jobId: String): PhotoUploadRunResult? {
        val job = store.get(jobId) ?: return PhotoUploadRunResult.Discarded
        val uploadId = job.upload?.uploadId ?: return PhotoUploadRunResult.Retry
        stopForSession(job)?.let { return it }

        store.update(jobId) { it.copy(isCreateRequested = true) } ?: return PhotoUploadRunResult.Discarded
        val result = remoteDataSource.createPost(
            topicId = job.topicId,
            photoUploadId = uploadId,
            title = job.title.normalizedTitle(),
            description = job.description.normalizedDescription(),
            instagramUploadAgreed = job.instagramUploadAgreed,
            instagramId = job.instagramId,
        )
        return when (result) {
            is ApiResult.Success -> {
                val post = result.value
                if (post.isUsable()) {
                    complete(job, post.postId, isProcessing = post.moderationStatus == VALIDATING)
                } else {
                    // 서버는 만들었을 수 있다. 다시 실행할 때 오늘 게시 상태로 확인한다.
                    PhotoUploadRunResult.Retry
                }
            }

            is ApiResult.Failure -> when (val error = result.error) {
                // 요청이 서버에 닿았는지 모른다. 보냈다는 기록을 남긴 채 다시 실행할 때 확인한다.
                ApiError.Network, ApiError.InvalidResponse -> PhotoUploadRunResult.Retry

                is ApiError.Http -> if (isTransientHttpStatus(error.statusCode)) {
                    PhotoUploadRunResult.Retry
                } else {
                    handleCreateRejection(job, error)
                }
            }
        }
    }

    /** [job]은 이번 생성 요청을 보내기 전의 작업이다. */
    private suspend fun handleCreateRejection(
        job: PhotoUploadJob,
        error: ApiError.Http,
    ): PhotoUploadRunResult? {
        // 이 사진으로 만든 게시물이 있다는 뜻이다. 응답을 못 받은 앞선 요청이 성공했을 수 있다.
        if (error.message == PHOTO_ALREADY_USED_MESSAGE) {
            return checkTodayPost(job, isCreateRequested = true) ?: fail(job, PhotoUploadFailure.Failed)
        }

        // 거절됐으므로 이번 요청으로는 게시물이 만들어지지 않았다.
        store.update(job.id) { it.copy(isCreateRequested = job.isCreateRequested) }
        return when {
            error.statusCode == HTTP_UNAUTHORIZED -> handleUnauthorized(job.id)

            error.message == ALREADY_SUBMITTED_MESSAGE -> if (job.isCreateRequested) {
                checkTodayPost(job, isCreateRequested = true) ?: PhotoUploadRunResult.Retry
            } else {
                fail(job, PhotoUploadFailure.AlreadyExhibited)
            }

            error.message == TOPIC_NOT_OPEN_MESSAGE -> fail(job, job.unconfirmedOr(PhotoUploadFailure.TopicChanged))

            error.message == UPLOAD_EXPIRED_MESSAGE || error.message == UPLOAD_NOT_FOUND_MESSAGE -> {
                store.update(job.id) { it.copy(upload = null) }
                null
            }

            else -> fail(job, PhotoUploadFailure.Failed)
        }
    }

    private suspend fun complete(
        job: PhotoUploadJob,
        postId: String?,
        isProcessing: Boolean,
    ): PhotoUploadRunResult {
        // 서버가 처리를 끝낼 때까지 홈에서 올린 사진을 보여 주도록 지우기 전에 보관한다.
        if (isProcessing && postId != null) {
            withContext(Dispatchers.IO) { uploadedPhotoStore.keep(postId, store.photoFile(job.id)) }
        }
        store.delete(job.id)
        return PhotoUploadRunResult.Completed
    }

    private suspend fun fail(
        job: PhotoUploadJob,
        reason: PhotoUploadFailure,
    ): PhotoUploadRunResult {
        store.fail(job.id, reason)
        return PhotoUploadRunResult.Failed
    }

    private suspend fun failUnexpectedly(jobId: String): PhotoUploadRunResult = try {
        val job = store.get(jobId)
        if (job == null) {
            PhotoUploadRunResult.Discarded
        } else {
            fail(job, job.unconfirmedOr(PhotoUploadFailure.Failed))
        }
    } catch (_: IOException) {
        PhotoUploadRunResult.Retry
    }

    // 생성 요청의 결과를 모른 채 끝낼 때는 실패했다고 단정하지 않는다.
    private fun PhotoUploadJob.unconfirmedOr(reason: PhotoUploadFailure): PhotoUploadFailure =
        if (isCreateRequested) PhotoUploadFailure.Unconfirmed else reason

    private fun PostCreateResponse.isUsable(): Boolean =
        postId.isNotBlank() && (moderationStatus == VALIDATING || moderationStatus == PENDING)

    private fun String?.normalizedTitle(): String? = takeIf { !it.isNullOrBlank() }

    // 서버처럼 앞뒤 공백과 줄바꿈을 지우고, 비면 설명 없음으로 보낸다. 가운데 줄바꿈은 유지한다.
    // 서버가 거부하는 NUL 문자는 미리 지운다.
    private fun String?.normalizedDescription(): String? = this
        ?.replace("\u0000", "")
        ?.trim()
        ?.takeIf(String::isNotEmpty)

    private fun PostImageUploadResponse.isUsable(): Boolean {
        if (
            uploadId.isBlank() ||
            uploadUrl.isBlank() ||
            expiresInSeconds <= 0 ||
            contentType.isBlank() ||
            maxBytes <= 0
        ) {
            return false
        }
        val mediaType = runCatching { contentType.toMediaType() }.getOrNull()
            ?: return false
        return mediaType.type.equals("image", ignoreCase = true) &&
            mediaType.subtype.equals("webp", ignoreCase = true)
    }

    private sealed interface IssueResult {
        data class Success(val upload: IssuedPhotoUpload) : IssueResult

        data class Stopped(val result: PhotoUploadRunResult) : IssueResult
    }

    private companion object {
        const val MAX_UPLOADS_PER_RUN = 2
        const val MAX_PUTS_PER_UPLOAD = 2
        const val HTTP_UNAUTHORIZED = 401
        const val VALIDATING = "VALIDATING"
        const val PENDING = "PENDING"

        // 서버가 errorCode를 모두 BUSINESS_ERROR로 주므로 문구로 구분한다. 문구가 바뀌면 일반 실패로 떨어진다.
        const val ALREADY_SUBMITTED_MESSAGE = "이미 해당 주제에 게시물을 작성했습니다."
        const val PHOTO_ALREADY_USED_MESSAGE = "이미 사용된 사진입니다."
        const val TOPIC_NOT_OPEN_MESSAGE = "현재 게시물을 작성할 수 없는 주제입니다."
        const val UPLOAD_EXPIRED_MESSAGE = "사진 업로드 유효 시간이 지났습니다."
        const val UPLOAD_NOT_FOUND_MESSAGE = "업로드한 사진을 찾을 수 없습니다."
    }
}
