package com.stonefive.chalkak.data.repository

import com.stonefive.chalkak.data.post.PostImageEncodeResult
import com.stonefive.chalkak.data.post.PostImageEncoder
import com.stonefive.chalkak.data.post.UploadedPostPhotoStore
import com.stonefive.chalkak.data.remote.ApiError
import com.stonefive.chalkak.data.remote.ApiResult
import com.stonefive.chalkak.data.remote.post.PostCreationRemoteDataSource
import com.stonefive.chalkak.data.remote.post.PostImageUploadResult
import com.stonefive.chalkak.data.remote.post.PostImageUploader
import com.stonefive.chalkak.data.remote.post.model.PostCreateResponse
import com.stonefive.chalkak.data.remote.post.model.PostImageUploadResponse
import com.stonefive.chalkak.data.remote.topic.TopicRemoteDataSource
import com.stonefive.chalkak.data.remote.topic.model.TopicResponse
import com.stonefive.chalkak.domain.model.InstagramConsent
import com.stonefive.chalkak.domain.model.PostCreation
import com.stonefive.chalkak.domain.model.PostCreationFailure
import com.stonefive.chalkak.domain.model.PostCreationResult
import com.stonefive.chalkak.domain.model.PostCreationTopicResult
import com.stonefive.chalkak.domain.model.PostImagePreparation
import com.stonefive.chalkak.domain.model.PostImagePreparationResult
import com.stonefive.chalkak.domain.model.PostModerationStatus
import com.stonefive.chalkak.domain.model.Topic
import com.stonefive.chalkak.domain.model.photoedit.PhotoEdit
import com.stonefive.chalkak.domain.model.photoedit.PhotoFilter
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PostCreationRepositoryImplTest {
    private val events = mutableListOf<String>()
    private val remote = FakePostCreationRemoteDataSource(events)
    private val topicRemote = FakeCreationTopicRemoteDataSource(events)
    private val encoder = FakePostImageEncoder(events)
    private val uploader = FakePostImageUploader(events)
    private val requestedDate = LocalDate.of(2026, 8, 29)
    private val topic = Topic("topic-id", "바다", requestedDate)
    private val repository = PostCreationRepositoryImpl(
        remoteDataSource = remote,
        topicRemoteDataSource = topicRemote,
        imageEncoder = encoder,
        imageUploader = uploader,
    )

    @Test
    fun `사진 선택 시 인코딩만 실행하고 제출 시 정책 발급과 PUT과 게시물 생성을 한다`() = runTest {
        val topicResult = repository.getCreationTopic(requestedDate)
        val preparation = prepare()

        assertEquals(listOf("topic:$requestedDate", "encode:content://photo/1:5242880"), events)
        assertTrue(encoder.lastFile?.exists() == true)
        assertTrue(uploader.calls.isEmpty())
        assertTrue(remote.createdTitles.isEmpty())

        val result = repository.createPost(preparation, "   ", null, topic, InstagramConsent.NotAgreed)

        assertEquals(PostCreationTopicResult.Success(topic), topicResult)
        assertEquals(
            PostCreationResult.Success(
                PostCreation(
                    postId = "post-id",
                    topic = topic,
                    moderationStatus = PostModerationStatus.VALIDATING,
                ),
            ),
            result,
        )
        assertEquals(
            listOf(
                "topic:$requestedDate",
                "encode:content://photo/1:5242880",
                "upload-policy",
                "put:image/webp",
                "create:topic-id:upload-id:null",
            ),
            events,
        )
        assertArrayEquals(byteArrayOf(1, 2, 3), uploader.uploadedBytes)
        assertFalse(encoder.lastFile?.exists() == true)
    }

    @Test
    fun `업로드 URL을 받지 않고 사진을 인코딩한다`() = runTest {
        // Given URL 발급이 네트워크 오류를 내는 서버
        // When  사진을 준비한다
        // Then  준비 성공, URL 발급 요청 0번, 인코더 최대 크기 5,242,880
        remote.uploadPolicyResult = ApiResult.Failure(ApiError.Network)

        val result = repository.prepareImage("content://photo/1", PhotoEdit())

        assertTrue("준비 결과: $result", result is PostImagePreparationResult.Success)
        assertEquals(0, remote.calls.count { it == "upload-policy" })
        assertEquals(listOf("encode:content://photo/1:5242880"), encoder.calls)
    }

    @Test
    fun `전시하면 URL을 발급받아 올리고 게시물을 만든다`() = runTest {
        // Given 준비된 사진
        // When  게시물을 만든다
        // Then  URL 발급 → PUT → 게시물 생성 순서로 1번씩
        val preparation = prepare()
        events.clear()

        repository.createPost(preparation, "제목", null, topic, InstagramConsent.NotAgreed)

        assertEquals(
            listOf("upload-policy", "put:image/webp", "create:topic-id:upload-id:제목"),
            events,
        )
    }

    @Test
    fun `서버 최대 크기가 준비된 파일보다 작으면 다시 인코딩한다`() = runTest {
        // Given 300바이트로 준비된 파일, maxBytes 200인 서버
        // When  게시물을 만든다
        // Then  최대 200으로 다시 인코딩한 파일을 올린다
        encoder.fileByteResults += ByteArray(300)
        encoder.fileByteResults += ByteArray(200)
        val preparation = prepare()
        remote.uploadPolicyResult = ApiResult.Success(uploadPolicy(maxBytes = 200))

        repository.createPost(preparation, "제목", null, topic, InstagramConsent.NotAgreed)

        assertEquals(
            listOf("encode:content://photo/1:5242880", "encode:content://photo/1:200"),
            encoder.calls,
        )
        assertEquals(200, uploader.uploadedBytes.size)
    }

    @Test
    fun `앱을 새로 시작하면 이전 실행이 남긴 준비 파일만 지운다`() {
        // Given 준비 폴더와 그 옆 폴더에 이전 실행이 남긴 파일이 하나씩 있다
        // When  저장소를 새로 만든다
        // Then  준비 폴더의 파일은 없고 옆 폴더의 파일은 남는다
        val root = Files.createTempDirectory("no-backup").toFile()
        val preparedDirectory = File(root, "prepared").apply { mkdirs() }
        val leftover = File(preparedDirectory, "post-upload-1.webp").apply { writeBytes(byteArrayOf(1)) }
        val other = File(File(root, "other").apply { mkdirs() }, "keep.webp").apply { writeBytes(byteArrayOf(1)) }

        PostCreationRepositoryImpl(
            remoteDataSource = remote,
            topicRemoteDataSource = topicRemote,
            imageEncoder = encoder,
            imageUploader = uploader,
            preparedImageDirectory = preparedDirectory,
        )

        assertFalse("이전 실행의 준비 파일이 남아 있다", leftover.exists())
        assertTrue(other.exists())
    }

    @Test
    fun `업로드한 게시물이 처리 중이면 올린 사진을 그 게시물 ID로 보관한다`() = runTest {
        // Given 사진 업로드와 게시물 만들기가 성공하고, 응답이 게시물 "p1", 상태 VALIDATING
        // When  게시물을 만든다
        // Then  "p1"의 보관 사진이 있고, 그 파일 내용이 올린 파일과 같다
        val store = UploadedPostPhotoStore(Files.createTempDirectory("uploaded-photo").toFile())
        val repository = repositoryKeepingPhotos(store)
        remote.createResult = ApiResult.Success(PostCreateResponse("p1", "VALIDATING"))
        encoder.fileBytes = byteArrayOf(7, 8, 9)

        repository.createPost(prepare(repository), "제목", null, topic, InstagramConsent.NotAgreed)

        val photoPath = store.photoPath("p1")
        assertTrue(photoPath != null)
        assertArrayEquals(uploader.uploadedBytes, File(photoPath!!).readBytes())
    }

    @Test
    fun `게시물 만들기에 실패하면 사진을 보관하지 않는다`() = runTest {
        // Given 사진 업로드는 성공하고 게시물 만들기 요청이 실패한다
        // When  게시물을 만든다
        // Then  보관 사진이 없다
        val directory = Files.createTempDirectory("uploaded-photo").toFile()
        val store = UploadedPostPhotoStore(directory)
        val repository = repositoryKeepingPhotos(store)
        remote.createResult = ApiResult.Failure(ApiError.Network)

        repository.createPost(prepare(repository), "제목", null, topic, InstagramConsent.NotAgreed)

        assertEquals(null, store.photoPath("post-id"))
        assertTrue(
            directory
                .listFiles()
                .orEmpty()
                .isEmpty(),
        )
    }

    @Test
    fun `설명은 앞뒤 공백과 줄바꿈을 지워 보내고 공백뿐이면 생략한다`() = runTest {
        repository.getCreationTopic(requestedDate)

        repository.createPost(prepare(), null, "\n  퇴근길 노을\n두 번째 줄  \n", topic, InstagramConsent.NotAgreed)
        repository.createPost(prepare(), null, " \n ", topic, InstagramConsent.NotAgreed)
        repository.createPost(prepare(), null, "노\u0000을", topic, InstagramConsent.NotAgreed)

        assertEquals(listOf("퇴근길 노을\n두 번째 줄", null, "노을"), remote.createdDescriptions)
    }

    @Test
    fun `동의하고 ID를 쓰면 ID와 함께 보낸다`() = runTest {
        // Given 스위치를 켜고 ID에 "chalkak.daily" 입력
        val consent = InstagramConsent(agreed = true, instagramId = "chalkak.daily")

        // When  전시하기
        repository.createPost(prepare(), "제목", null, topic, consent)

        // Then  작성 요청의 instagramUploadAgreed가 true, instagramId가 "chalkak.daily"
        assertEquals(listOf(true to "chalkak.daily"), remote.createdConsents)
    }

    @Test
    fun `서버가 ID 형식을 거절하면 ID 칸에 오류를 보여 준다`() = runTest {
        // Given 스위치를 켜고 ID에 "chalkak-daily" 입력, 작성 요청이 400 "인스타그램 ID 형식이 올바르지 않습니다."
        remote.createResult = ApiResult.Failure(
            ApiError.Http(400, "BUSINESS_ERROR", "인스타그램 ID 형식이 올바르지 않습니다."),
        )

        // When  전시하기
        val result = repository.createPost(
            prepare(),
            "제목",
            null,
            topic,
            InstagramConsent(agreed = true, instagramId = "chalkak-daily"),
        )

        // Then  ID 형식 오류로 돌려준다(화면이 ID 칸에 오류를 보여 준다)
        assertEquals(PostCreationResult.Failure(PostCreationFailure.InvalidInstagramId), result)
    }

    @Test
    fun `주제 조회 실패 시 이미지 흐름과 무관하게 실패를 반환한다`() = runTest {
        topicRemote.result = ApiResult.Failure(ApiError.Network)

        assertEquals(
            PostCreationTopicResult.Failure(PostCreationFailure.NetworkUnavailable),
            repository.getCreationTopic(requestedDate),
        )
        assertEquals(listOf("topic:$requestedDate"), topicRemote.calls)
        assertTrue(encoder.calls.isEmpty())
    }

    @Test
    fun `캐시된 주제는 네트워크 요청 없이 반환한다`() {
        topicRemote.cachedTopic = TopicResponse("cached-topic-id", "틈", "2026-08-29")

        assertEquals(
            Topic("cached-topic-id", "틈", requestedDate),
            repository.getCachedCreationTopic(requestedDate),
        )
        assertTrue(topicRemote.calls.isEmpty())
    }

    @Test
    fun `캐시된 주제의 날짜가 요청 날짜와 다르면 사용하지 않는다`() {
        topicRemote.cachedTopic = TopicResponse("cached-topic-id", "틈", "2026-08-28")

        assertEquals(null, repository.getCachedCreationTopic(requestedDate))
        assertTrue(topicRemote.calls.isEmpty())
    }

    @Test
    fun `업로드 정책 실패 시 PUT을 호출하지 않고 준비 파일을 삭제한다`() = runTest {
        val preparation = prepare()
        remote.uploadPolicyResult = ApiResult.Failure(ApiError.Http(400, "BUSINESS_ERROR"))

        assertEquals(
            PostCreationResult.Failure(PostCreationFailure.UploadRejected),
            repository.createPost(preparation, "제목", null, topic, InstagramConsent.NotAgreed),
        )
        assertEquals(listOf("upload-policy"), remote.calls)
        assertTrue(uploader.calls.isEmpty())
        assertFalse(encoder.lastFile?.exists() == true)
    }

    @Test
    fun `인코딩 실패 시 준비가 실패하고 PUT을 호출하지 않는다`() = runTest {
        encoder.result = PostImageEncodeResult.DecodeFailed

        assertEquals(
            PostImagePreparationResult.Failure(PostCreationFailure.ImagePreparationFailed),
            repository.prepareImage("content://photo/1", PhotoEdit()),
        )
        assertEquals(listOf("encode:content://photo/1:5242880"), encoder.calls)
        assertTrue(uploader.calls.isEmpty())
    }

    @Test
    fun `준비 결과를 폐기하면 임시 파일을 삭제한다`() = runTest {
        val preparation = prepare()
        val file = encoder.lastFile

        repository.discardPreparedImage(preparation)

        assertFalse(file?.exists() == true)
        assertEquals(
            PostCreationResult.Failure(PostCreationFailure.ImagePreparationFailed),
            repository.createPost(preparation, "제목", null, topic, InstagramConsent.NotAgreed),
        )
    }

    @Test
    fun `PUT 실패 시 게시물 생성을 호출하지 않고 임시 파일을 삭제한다`() = runTest {
        uploader.result = PostImageUploadResult.Rejected
        val preparation = prepare()

        assertEquals(
            PostCreationResult.Failure(PostCreationFailure.UploadRejected),
            repository.createPost(preparation, "제목", null, topic, InstagramConsent.NotAgreed),
        )
        assertTrue(remote.createdTitles.isEmpty())
        assertFalse(encoder.lastFile?.exists() == true)
    }

    @Test
    fun `게시물 생성 401은 재인증 실패로 매핑하고 파일을 삭제한다`() = runTest {
        remote.createResult = ApiResult.Failure(ApiError.Http(401, "UNAUTHORIZED"))
        val preparation = prepare()

        assertEquals(
            PostCreationResult.Failure(PostCreationFailure.ReauthenticationRequired),
            repository.createPost(preparation, "제목", null, topic, InstagramConsent.NotAgreed),
        )
        assertFalse(encoder.lastFile?.exists() == true)
    }

    @Test
    fun `이미 작성한 주제 응답은 중복 제출 실패로 매핑한다`() = runTest {
        remote.createResult = ApiResult.Failure(
            ApiError.Http(
                statusCode = 400,
                errorCode = "BUSINESS_ERROR",
                message = "이미 해당 주제에 게시물을 작성했습니다.",
            ),
        )

        assertEquals(
            PostCreationResult.Failure(PostCreationFailure.AlreadySubmitted),
            repository.createPost(prepare(), "제목", null, topic, InstagramConsent.NotAgreed),
        )
    }

    @Test
    fun `닫힌 주제 응답은 참여 기간 종료 실패로 매핑한다`() = runTest {
        remote.createResult = ApiResult.Failure(
            ApiError.Http(
                statusCode = 400,
                errorCode = "BUSINESS_ERROR",
                message = "현재 게시물을 작성할 수 없는 주제입니다.",
            ),
        )

        assertEquals(
            PostCreationResult.Failure(PostCreationFailure.TopicNotOpen),
            repository.createPost(prepare(), "제목", null, topic, InstagramConsent.NotAgreed),
        )
    }

    @Test
    fun `VALIDATING과 PENDING은 모두 생성 성공으로 처리한다`() = runTest {
        listOf("VALIDATING", "PENDING").forEach { status ->
            remote.createResult = ApiResult.Success(PostCreateResponse("post-$status", status))

            val result = repository.createPost(prepare(), "제목", null, topic, InstagramConsent.NotAgreed)

            assertTrue(result is PostCreationResult.Success)
            assertEquals(
                PostModerationStatus.valueOf(status),
                (result as PostCreationResult.Success).value.moderationStatus,
            )
        }
    }

    @Test
    fun `알 수 없는 moderation status는 InvalidResponse이고 파일을 삭제한다`() = runTest {
        remote.createResult = ApiResult.Success(PostCreateResponse("post-id", "APPROVED"))
        val preparation = prepare()

        assertEquals(
            PostCreationResult.Failure(PostCreationFailure.InvalidResponse),
            repository.createPost(preparation, "제목", null, topic, InstagramConsent.NotAgreed),
        )
        assertFalse(encoder.lastFile?.exists() == true)
    }

    @Test
    fun `파일이 maxBytes를 넘으면 준비에 실패하고 파일을 삭제한다`() = runTest {
        encoder.fileBytes = ByteArray(5_242_881)

        assertEquals(
            PostImagePreparationResult.Failure(PostCreationFailure.ImagePreparationFailed),
            repository.prepareImage("content://photo/1", PhotoEdit()),
        )
        assertTrue(uploader.calls.isEmpty())
        assertFalse(encoder.lastFile?.exists() == true)
    }

    @Test
    fun `WebP가 아닌 Content-Type 정책은 PUT 전에 거절한다`() = runTest {
        val preparation = prepare()
        remote.uploadPolicyResult = ApiResult.Success(uploadPolicy(contentType = "image/png"))

        assertEquals(
            PostCreationResult.Failure(PostCreationFailure.InvalidResponse),
            repository.createPost(preparation, "제목", null, topic, InstagramConsent.NotAgreed),
        )
        assertTrue(uploader.calls.isEmpty())
        assertTrue(remote.createdTitles.isEmpty())
    }

    @Test
    fun `제출할 때 정책을 한 번 발급하고 크기가 맞는 준비 파일을 그대로 올린다`() = runTest {
        val preparation = prepare()
        remote.uploadPolicyResults += ApiResult.Success(uploadPolicy(uploadId = "upload-id-2"))

        val result = repository.createPost(preparation, "제목", null, topic, InstagramConsent.NotAgreed)

        assertTrue(result is PostCreationResult.Success)
        assertEquals(1, remote.calls.count { it == "upload-policy" })
        assertEquals(1, encoder.calls.size)
        assertTrue(remote.calls.contains("create:topic-id:upload-id-2:제목"))
    }

    @Test
    fun `제출할 때 받은 정책 제한이 더 작으면 원본 URI를 다시 인코딩한다`() = runTest {
        encoder.fileByteResults += byteArrayOf(1, 2, 3)
        encoder.fileByteResults += byteArrayOf(1, 2)
        val preparation = prepare()
        remote.uploadPolicyResults += ApiResult.Success(
            uploadPolicy(uploadId = "upload-id-2", maxBytes = 2),
        )

        val result = repository.createPost(preparation, "제목", null, topic, InstagramConsent.NotAgreed)

        assertTrue(result is PostCreationResult.Success)
        assertEquals(
            listOf("encode:content://photo/1:5242880", "encode:content://photo/1:2"),
            encoder.calls,
        )
        assertArrayEquals(byteArrayOf(1, 2), uploader.uploadedBytes)
    }

    @Test
    fun `준비할 때 편집 내용을 인코더에 넘긴다`() = runTest {
        val edit = PhotoEdit(quarterTurns = 1, filter = PhotoFilter.Mono)

        prepare(edit = edit)

        assertEquals(listOf(edit), encoder.edits)
    }

    @Test
    fun `제출할 때 다시 인코딩해도 편집 내용을 적용한다`() = runTest {
        val edit = PhotoEdit(quarterTurns = 1, filter = PhotoFilter.Mono)
        encoder.fileByteResults += byteArrayOf(1, 2, 3)
        encoder.fileByteResults += byteArrayOf(1, 2)
        val preparation = prepare(edit = edit)
        remote.uploadPolicyResults += ApiResult.Success(
            uploadPolicy(uploadId = "upload-id-2", maxBytes = 2),
        )

        val result = repository.createPost(preparation, "제목", null, topic, InstagramConsent.NotAgreed)

        assertTrue(result is PostCreationResult.Success)
        assertEquals(listOf(edit, edit), encoder.edits)
    }

    @Test
    fun `PUT 중 취소되어도 임시 파일을 삭제한다`() = runTest {
        uploader.await = CompletableDeferred()
        val preparation = prepare()
        val job = launch {
            repository.createPost(preparation, "제목", null, topic, InstagramConsent.NotAgreed)
        }

        while (uploader.calls.isEmpty()) testScheduler.runCurrent()
        job.cancelAndJoin()

        assertFalse(encoder.lastFile?.exists() == true)
    }

    private suspend fun prepare(
        imageUri: String = "content://photo/1",
        edit: PhotoEdit = PhotoEdit(),
    ): PostImagePreparation = prepare(repository, imageUri, edit)

    private suspend fun prepare(
        repository: PostCreationRepositoryImpl,
        imageUri: String = "content://photo/1",
        edit: PhotoEdit = PhotoEdit(),
    ): PostImagePreparation {
        val result = repository.prepareImage(imageUri, edit)
        assertTrue(result is PostImagePreparationResult.Success)
        return (result as PostImagePreparationResult.Success).value
    }

    private fun repositoryKeepingPhotos(store: UploadedPostPhotoStore) = PostCreationRepositoryImpl(
        remoteDataSource = remote,
        topicRemoteDataSource = topicRemote,
        imageEncoder = encoder,
        imageUploader = uploader,
        uploadedPhotoStore = store,
    )

    private fun uploadPolicy(
        uploadId: String = "upload-id",
        contentType: String = "image/webp",
        maxBytes: Long = 5_242_880,
    ) = PostImageUploadResponse(
        uploadId = uploadId,
        uploadUrl = "https://example.com/upload/$uploadId",
        expiresInSeconds = 300,
        contentType = contentType,
        maxBytes = maxBytes,
    )
}

private class FakePostCreationRemoteDataSource(private val events: MutableList<String>) : PostCreationRemoteDataSource {
    val calls = mutableListOf<String>()
    val createdTitles = mutableListOf<String?>()
    val createdDescriptions = mutableListOf<String?>()
    val createdConsents = mutableListOf<Pair<Boolean, String?>>()
    var uploadPolicyResult: ApiResult<PostImageUploadResponse> = ApiResult.Success(defaultUploadPolicy())
    val uploadPolicyResults = ArrayDeque<ApiResult<PostImageUploadResponse>>()
    var createResult: ApiResult<PostCreateResponse> = ApiResult.Success(PostCreateResponse("post-id", "VALIDATING"))

    override suspend fun createPostImageUpload(): ApiResult<PostImageUploadResponse> {
        calls += "upload-policy"
        events += "upload-policy"
        return if (uploadPolicyResults.isEmpty()) uploadPolicyResult else uploadPolicyResults.removeFirst()
    }

    override suspend fun createPost(
        topicId: String,
        photoUploadId: String,
        title: String?,
        description: String?,
        instagramUploadAgreed: Boolean,
        instagramId: String?,
    ): ApiResult<PostCreateResponse> {
        calls += "create:$topicId:$photoUploadId:$title"
        events += "create:$topicId:$photoUploadId:$title"
        createdTitles += title
        createdDescriptions += description
        createdConsents += instagramUploadAgreed to instagramId
        return createResult
    }

    private companion object {
        fun defaultUploadPolicy() = PostImageUploadResponse(
            uploadId = "upload-id",
            uploadUrl = "https://example.com/upload",
            expiresInSeconds = 300,
            contentType = "image/webp",
            maxBytes = 5_242_880,
        )
    }
}

private class FakeCreationTopicRemoteDataSource(private val events: MutableList<String>) : TopicRemoteDataSource {
    val calls = mutableListOf<String>()
    var cachedTopic: TopicResponse? = null
    var result: ApiResult<TopicResponse> = ApiResult.Success(TopicResponse("topic-id", "바다", "2026-08-29"))

    override fun getCachedTopic(date: LocalDate): TopicResponse? = cachedTopic

    override suspend fun getTopic(date: LocalDate): ApiResult<TopicResponse> {
        calls += "topic:$date"
        events += "topic:$date"
        return result
    }
}

private class FakePostImageEncoder(private val events: MutableList<String>) : PostImageEncoder {
    val calls = mutableListOf<String>()
    val edits = mutableListOf<PhotoEdit>()
    var result: PostImageEncodeResult? = null
    var fileBytes = byteArrayOf(1, 2, 3)
    val fileByteResults = ArrayDeque<ByteArray>()
    var lastFile: File? = null

    override suspend fun encode(
        contentUri: String,
        maxBytes: Long,
        edit: PhotoEdit,
    ): PostImageEncodeResult {
        calls += "encode:$contentUri:$maxBytes"
        edits += edit
        events += "encode:$contentUri:$maxBytes"
        result?.let { return it }
        val file = File.createTempFile("post-repository-test", ".webp")
        file.writeBytes(if (fileByteResults.isEmpty()) fileBytes else fileByteResults.removeFirst())
        lastFile = file
        return PostImageEncodeResult.Success(file)
    }
}

private class FakePostImageUploader(private val events: MutableList<String>) : PostImageUploader {
    val calls = mutableListOf<String>()
    var result: PostImageUploadResult = PostImageUploadResult.Success
    var uploadedBytes: ByteArray = byteArrayOf()
    var await: CompletableDeferred<Unit>? = null

    override suspend fun upload(
        uploadUrl: String,
        contentType: String,
        imageFile: File,
    ): PostImageUploadResult {
        calls += "put:$contentType"
        events += "put:$contentType"
        uploadedBytes = imageFile.readBytes()
        await?.await()
        return result
    }
}
