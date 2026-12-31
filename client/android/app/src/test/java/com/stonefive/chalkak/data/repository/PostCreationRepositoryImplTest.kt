package com.stonefive.chalkak.data.repository

import com.stonefive.chalkak.data.post.PostImageEncodeResult
import com.stonefive.chalkak.data.post.PostImageEncoder
import com.stonefive.chalkak.data.remote.ApiError
import com.stonefive.chalkak.data.remote.ApiResult
import com.stonefive.chalkak.data.remote.topic.TopicRemoteDataSource
import com.stonefive.chalkak.data.remote.topic.model.TopicResponse
import com.stonefive.chalkak.data.upload.FakeUploadScheduler
import com.stonefive.chalkak.data.upload.FakeUploadSessionStore
import com.stonefive.chalkak.data.upload.PhotoUploadJobStore
import com.stonefive.chalkak.data.upload.PhotoUploadQueueRepositoryImpl
import com.stonefive.chalkak.domain.model.InstagramConsent
import com.stonefive.chalkak.domain.model.PostCreationFailure
import com.stonefive.chalkak.domain.model.PostCreationTopicResult
import com.stonefive.chalkak.domain.model.PostImagePreparation
import com.stonefive.chalkak.domain.model.PostImagePreparationResult
import com.stonefive.chalkak.domain.model.PostSubmissionResult
import com.stonefive.chalkak.domain.model.Topic
import com.stonefive.chalkak.domain.model.photoedit.PhotoEdit
import com.stonefive.chalkak.domain.model.photoedit.PhotoFilter
import java.io.File
import java.nio.file.Files
import java.time.LocalDate
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PostCreationRepositoryImplTest {
    private val events = mutableListOf<String>()
    private val topicRemote = FakeCreationTopicRemoteDataSource(events)
    private val encoder = FakePostImageEncoder(events)
    private val requestedDate = LocalDate.of(2026, 8, 29)
    private val topic = Topic("topic-id", "바다", requestedDate)
    private val scheduler = FakeUploadScheduler()
    private val store = PhotoUploadJobStore(Files.createTempDirectory("photo-upload").toFile())
    private val uploadQueue = PhotoUploadQueueRepositoryImpl(store, scheduler, FakeUploadSessionStore())
    private val repository = PostCreationRepositoryImpl(
        topicRemoteDataSource = topicRemote,
        imageEncoder = encoder,
        uploadQueue = uploadQueue,
    )

    @Test
    fun `사진 선택 시 인코딩만 실행하고 제출 시 작업만 등록한다`() = runTest {
        // Given 준비된 사진
        // When  제출한다
        // Then  작업 1개가 등록되고, 준비한 파일은 작업 폴더로 옮겨진다
        val topicResult = repository.getCreationTopic(requestedDate)
        val preparation = prepare()

        assertEquals(listOf("topic:$requestedDate", "encode:content://photo/1:5242880"), events)
        assertTrue(encoder.lastFile?.exists() == true)
        assertTrue(scheduler.scheduled.isEmpty())

        val result = repository.submitPost(preparation, "제목", "설명", topic, InstagramConsent.NotAgreed)

        assertEquals(PostCreationTopicResult.Success(topic), topicResult)
        assertEquals(PostSubmissionResult.Enqueued, result)
        assertEquals(listOf("topic:$requestedDate", "encode:content://photo/1:5242880"), events)
        val job = store.getAll().single()
        assertEquals(listOf(job.id), scheduler.scheduled)
        assertEquals(
            listOf("user-a", "topic-id", "2026-08-29", "제목", "설명"),
            listOf(job.userId, job.topicId, job.topicDate, job.title, job.description),
        )
        assertArrayEquals(byteArrayOf(1, 2, 3), store.photoFile(job.id).readBytes())
        assertFalse(encoder.lastFile?.exists() == true)
    }

    @Test
    fun `업로드 URL을 받지 않고 사진을 인코딩한다`() = runTest {
        // Given 새 저장소
        // When  사진을 준비한다
        // Then  준비 성공, 서버 요청 0번, 인코더 최대 크기 5,242,880
        val result = repository.prepareImage("content://photo/1", PhotoEdit())

        assertTrue("준비 결과: $result", result is PostImagePreparationResult.Success)
        assertEquals(listOf("encode:content://photo/1:5242880"), events)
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
            topicRemoteDataSource = topicRemote,
            imageEncoder = encoder,
            uploadQueue = uploadQueue,
            preparedImageDirectory = preparedDirectory,
        )

        assertFalse("이전 실행의 준비 파일이 남아 있다", leftover.exists())
        assertTrue(other.exists())
    }

    @Test
    fun `동의하고 ID를 쓰면 ID와 함께 보낸다`() = runTest {
        // Given 스위치를 켜고 ID에 "chalkak.daily" 입력
        val consent = InstagramConsent(agreed = true, instagramId = "chalkak.daily")

        // When  전시하기
        repository.submitPost(prepare(), "제목", null, topic, consent)

        // Then  등록한 작업의 동의가 true, ID가 "chalkak.daily"
        val job = store.getAll().single()
        assertEquals(true to "chalkak.daily", job.instagramUploadAgreed to job.instagramId)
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
    fun `인코딩 실패 시 준비가 실패하고 PUT을 호출하지 않는다`() = runTest {
        encoder.result = PostImageEncodeResult.DecodeFailed

        assertEquals(
            PostImagePreparationResult.Failure(PostCreationFailure.ImagePreparationFailed),
            repository.prepareImage("content://photo/1", PhotoEdit()),
        )
        assertEquals(listOf("encode:content://photo/1:5242880"), encoder.calls)
    }

    @Test
    fun `준비 결과를 폐기하면 임시 파일을 삭제한다`() = runTest {
        val preparation = prepare()
        val file = encoder.lastFile

        repository.discardPreparedImage(preparation)

        assertFalse(file?.exists() == true)
        assertEquals(
            PostSubmissionResult.Failure(PostCreationFailure.ImagePreparationFailed),
            repository.submitPost(preparation, "제목", null, topic, InstagramConsent.NotAgreed),
        )
    }

    @Test
    fun `파일이 maxBytes를 넘으면 준비에 실패하고 파일을 삭제한다`() = runTest {
        encoder.fileBytes = ByteArray(5_242_881)

        assertEquals(
            PostImagePreparationResult.Failure(PostCreationFailure.ImagePreparationFailed),
            repository.prepareImage("content://photo/1", PhotoEdit()),
        )
        assertFalse(encoder.lastFile?.exists() == true)
    }

    @Test
    fun `준비할 때 편집 내용을 인코더에 넘긴다`() = runTest {
        val edit = PhotoEdit(quarterTurns = 1, filter = PhotoFilter.Mono)

        prepare(edit = edit)

        assertEquals(listOf(edit), encoder.edits)
    }

    private suspend fun prepare(edit: PhotoEdit = PhotoEdit()): PostImagePreparation {
        val result = repository.prepareImage("content://photo/1", edit)
        assertTrue(result is PostImagePreparationResult.Success)
        return (result as PostImagePreparationResult.Success).value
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
