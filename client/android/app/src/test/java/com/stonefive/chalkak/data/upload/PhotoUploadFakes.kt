package com.stonefive.chalkak.data.upload

import com.stonefive.chalkak.data.local.auth.LocalSession
import com.stonefive.chalkak.data.local.auth.SessionCredentials
import com.stonefive.chalkak.data.local.auth.SessionStore
import com.stonefive.chalkak.data.local.auth.toUserSessionState
import com.stonefive.chalkak.data.post.PostImageEncodeResult
import com.stonefive.chalkak.data.post.PostImageEncoder
import com.stonefive.chalkak.data.remote.ApiResult
import com.stonefive.chalkak.data.remote.post.PostCreationRemoteDataSource
import com.stonefive.chalkak.data.remote.post.PostImageUploadResult
import com.stonefive.chalkak.data.remote.post.PostImageUploader
import com.stonefive.chalkak.data.remote.post.model.PostCreateResponse
import com.stonefive.chalkak.data.remote.post.model.PostImageUploadResponse
import com.stonefive.chalkak.domain.model.TodayPostModerationStatus
import com.stonefive.chalkak.domain.model.TodayPostStatus
import com.stonefive.chalkak.domain.model.TodayPostStatusResult
import com.stonefive.chalkak.domain.model.UserSessionState
import com.stonefive.chalkak.domain.model.photoedit.PhotoEdit
import com.stonefive.chalkak.domain.repository.PhotoUploadEntryRepository
import java.io.File
import java.time.Clock
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

internal class FakeUploadSessionStore(initial: LocalSession = signedIn("user-a")) : SessionStore {
    override val session = MutableStateFlow(initial)
    private val userSession = MutableStateFlow(initial.toUserSessionState())
    override val sessionState: StateFlow<UserSessionState> = userSession

    fun set(value: LocalSession) {
        session.value = value
        userSession.value = value.toUserSessionState()
    }

    override suspend fun continueAsGuest() = set(LocalSession.Guest)

    override suspend fun saveSession(credentials: SessionCredentials) = set(LocalSession.Authenticated(credentials))

    override suspend fun updateTokens(credentials: SessionCredentials): Boolean = true

    override suspend fun clear() = set(LocalSession.SignedOut)

    override suspend fun requireReauthentication(userId: String) = set(LocalSession.ReauthenticationRequired(userId))
}

internal fun signedIn(userId: String) = LocalSession.Authenticated(
    SessionCredentials(
        userId = userId,
        accessToken = "access",
        expiresAtEpochSeconds = Long.MAX_VALUE,
        refreshToken = "refresh",
        refreshTokenExpiresAtEpochSeconds = Long.MAX_VALUE,
    ),
)

/** 업로드 서버(발급·생성·오늘 상태)와 S3를 흉내 낸다. 부른 순서는 [calls]에 남는다. */
internal class FakeUploadServer :
    PostCreationRemoteDataSource,
    PostImageUploader,
    PhotoUploadEntryRepository {
    val calls = mutableListOf<String>()
    val issueResults = ArrayDeque<ApiResult<PostImageUploadResponse>>()
    val putResults = ArrayDeque<PostImageUploadResult>()
    var putFallback: PostImageUploadResult = PostImageUploadResult.Success
    val createResults = ArrayDeque<ApiResult<PostCreateResponse>>()
    var today: TodayPostStatusResult = notPosted(TOPIC_DATE)
    val sentTexts = mutableListOf<Pair<String?, String?>>()
    val sentConsents = mutableListOf<Pair<Boolean, String?>>()
    var uploadedBytes = byteArrayOf()
    var putGate: CompletableDeferred<Unit>? = null
    var onIssue: () -> Unit = {}
    var onPut: () -> Unit = {}
    var onCreate: suspend () -> Unit = {}
    private var issued = 0

    // 처음 발급이 u1이다. 이미 u1을 발급받은 작업의 테스트는 2로 시작한다.
    var nextUploadNumber = 1

    val issueCount get() = calls.count { it == "issue" }
    val putCount get() = calls.count { it.startsWith("put:") }
    val createCount get() = calls.count { it.startsWith("create:") }
    val statusCount get() = calls.count { it == "today" }

    override suspend fun createPostImageUpload(): ApiResult<PostImageUploadResponse> {
        calls += "issue"
        onIssue()
        val number = nextUploadNumber + issued++
        return issueResults.removeFirstOrNull() ?: ApiResult.Success(uploadPolicy("u$number"))
    }

    override suspend fun upload(
        uploadUrl: String,
        contentType: String,
        imageFile: File,
    ): PostImageUploadResult {
        calls += "put:${uploadUrl.substringAfterLast('/')}"
        uploadedBytes = imageFile.readBytes()
        putGate?.await()
        onPut()
        return putResults.removeFirstOrNull() ?: putFallback
    }

    override suspend fun createPost(
        topicId: String,
        photoUploadId: String,
        title: String?,
        description: String?,
        instagramUploadAgreed: Boolean,
        instagramId: String?,
    ): ApiResult<PostCreateResponse> {
        calls += "create:$photoUploadId"
        sentTexts += title to description
        sentConsents += instagramUploadAgreed to instagramId
        onCreate()
        return createResults.removeFirstOrNull() ?: ApiResult.Success(PostCreateResponse("post-1", "VALIDATING"))
    }

    override suspend fun getTodayPostStatus(): TodayPostStatusResult {
        calls += "today"
        return today
    }
}

internal class FakeUploadEncoder(private val directory: File) : PostImageEncoder {
    val maxBytes = mutableListOf<Long>()
    val edits = mutableListOf<PhotoEdit>()

    override suspend fun encode(
        contentUri: String,
        maxBytes: Long,
        edit: PhotoEdit,
    ): PostImageEncodeResult {
        this.maxBytes += maxBytes
        edits += edit
        val file = File.createTempFile("encoded", ".webp", directory)
        file.writeBytes(ByteArray(maxBytes.toInt()))
        return PostImageEncodeResult.Success(file)
    }
}

internal class FakeUploadScheduler : PhotoUploadScheduler {
    val scheduled = mutableListOf<String>()
    val resumed = mutableListOf<String>()
    val canceled = mutableListOf<String>()
    var scheduleError: Exception? = null

    override suspend fun schedule(job: PhotoUploadJob) {
        scheduleError?.let { throw it }
        scheduled += job.id
    }

    override suspend fun resume(job: PhotoUploadJob) {
        resumed += job.id
    }

    override suspend fun cancel(job: PhotoUploadJob) {
        canceled += job.id
    }
}

internal class MutableClock(var now: Instant) : Clock() {
    override fun instant(): Instant = now

    override fun getZone(): ZoneId = ZoneOffset.UTC

    override fun withZone(zone: ZoneId): Clock = this
}

internal fun uploadPolicy(
    uploadId: String,
    contentType: String = "image/webp",
    maxBytes: Long = 5_242_880,
) = PostImageUploadResponse(
    uploadId = uploadId,
    uploadUrl = "https://s3.example.com/$uploadId",
    expiresInSeconds = 300,
    contentType = contentType,
    maxBytes = maxBytes,
)

internal fun notPosted(date: LocalDate) = TodayPostStatusResult.Success(TodayPostStatus(date, false, null, null))

internal fun posted(
    date: LocalDate = TOPIC_DATE,
    moderationStatus: TodayPostModerationStatus = TodayPostModerationStatus.VALIDATING,
) = TodayPostStatusResult.Success(TodayPostStatus(date, true, "post-1", moderationStatus))

internal val TOPIC_DATE: LocalDate = LocalDate.of(2026, 12, 29)
