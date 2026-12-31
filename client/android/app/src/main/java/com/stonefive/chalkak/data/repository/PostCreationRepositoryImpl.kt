package com.stonefive.chalkak.data.repository

import com.stonefive.chalkak.data.post.PostImageEncodeResult
import com.stonefive.chalkak.data.post.PostImageEncoder
import com.stonefive.chalkak.data.remote.ApiError
import com.stonefive.chalkak.data.remote.ApiResult
import com.stonefive.chalkak.data.remote.topic.TopicRemoteDataSource
import com.stonefive.chalkak.data.remote.topic.model.TopicResponse
import com.stonefive.chalkak.data.upload.PhotoUploadQueueRepositoryImpl
import com.stonefive.chalkak.domain.model.InstagramConsent
import com.stonefive.chalkak.domain.model.PostCreationFailure
import com.stonefive.chalkak.domain.model.PostCreationTopicResult
import com.stonefive.chalkak.domain.model.PostImagePreparation
import com.stonefive.chalkak.domain.model.PostImagePreparationResult
import com.stonefive.chalkak.domain.model.PostSubmissionResult
import com.stonefive.chalkak.domain.model.Topic
import com.stonefive.chalkak.domain.model.photoedit.PhotoEdit
import com.stonefive.chalkak.domain.repository.PostCreationRepository
import java.io.File
import java.time.LocalDate
import java.util.UUID

class PostCreationRepositoryImpl(
    private val topicRemoteDataSource: TopicRemoteDataSource,
    private val imageEncoder: PostImageEncoder,
    private val uploadQueue: PhotoUploadQueueRepositoryImpl,
    preparedImageDirectory: File? = null,
) : PostCreationRepository {
    private val preparedImages = mutableMapOf<String, File>()
    private val preparedImagesLock = Any()

    // 준비 목록은 메모리에만 있다. 앱 프로세스가 새로 시작해 이 저장소가 만들어지면 이전 실행이 남긴 파일을 지운다.
    init {
        preparedImageDirectory?.deleteRecursively()
    }

    override fun getCachedCreationTopic(topicDate: LocalDate): Topic? =
        topicRemoteDataSource.getCachedTopic(topicDate)?.toTopicOrNull(topicDate)

    override suspend fun getCreationTopic(topicDate: LocalDate): PostCreationTopicResult {
        val response = when (val result = topicRemoteDataSource.getTopic(topicDate)) {
            is ApiResult.Success -> result.value
            is ApiResult.Failure -> return PostCreationTopicResult.Failure(result.error.toTopicFailure())
        }
        val topic = response.toTopicOrNull(topicDate)
            ?: return PostCreationTopicResult.Failure(PostCreationFailure.InvalidResponse)
        return PostCreationTopicResult.Success(topic)
    }

    private fun TopicResponse.toTopicOrNull(requestedDate: LocalDate): Topic? {
        val responseDate = runCatching { LocalDate.parse(topicDate) }.getOrNull() ?: return null
        if (id.isBlank() || title.isBlank() || responseDate != requestedDate) return null
        return Topic(id = id, title = title, date = responseDate)
    }

    override suspend fun prepareImage(
        imageUri: String,
        edit: PhotoEdit,
    ): PostImagePreparationResult {
        var file: File? = null
        var retained = false
        return try {
            file = when (val result = imageEncoder.encode(imageUri, MAX_IMAGE_BYTES, edit)) {
                is PostImageEncodeResult.Success -> result.file
                else -> return PostImagePreparationResult.Failure(PostCreationFailure.ImagePreparationFailed)
            }
            if (!file.isFile || file.length() !in 1..MAX_IMAGE_BYTES) {
                return PostImagePreparationResult.Failure(PostCreationFailure.ImagePreparationFailed)
            }

            val preparation = PostImagePreparation(UUID.randomUUID().toString())
            synchronized(preparedImagesLock) {
                preparedImages[preparation.id] = file
            }
            retained = true
            PostImagePreparationResult.Success(preparation)
        } finally {
            if (!retained) file?.delete()
        }
    }

    override fun discardPreparedImage(preparation: PostImagePreparation) {
        val preparedImage = synchronized(preparedImagesLock) {
            preparedImages.remove(preparation.id)
        }
        preparedImage?.delete()
    }

    override suspend fun submitPost(
        preparation: PostImagePreparation,
        title: String?,
        description: String?,
        topic: Topic,
        instagramConsent: InstagramConsent,
    ): PostSubmissionResult {
        if (topic.id.isBlank() || topic.title.isBlank()) {
            discardPreparedImage(preparation)
            return PostSubmissionResult.Failure(PostCreationFailure.InvalidResponse)
        }
        val photo = synchronized(preparedImagesLock) {
            preparedImages.remove(preparation.id)
        } ?: return PostSubmissionResult.Failure(PostCreationFailure.ImagePreparationFailed)

        return uploadQueue.enqueue(
            photo = photo,
            title = title,
            description = description,
            topic = topic,
            instagramConsent = instagramConsent,
        )
    }

    private fun ApiError.toTopicFailure(): PostCreationFailure = when (this) {
        ApiError.Network -> PostCreationFailure.NetworkUnavailable

        ApiError.InvalidResponse -> PostCreationFailure.InvalidResponse

        is ApiError.Http -> if (statusCode == HTTP_UNAUTHORIZED) {
            PostCreationFailure.ReauthenticationRequired
        } else {
            PostCreationFailure.PostCreationRejected
        }
    }

    private companion object {
        const val HTTP_UNAUTHORIZED = 401

        // 서버 업로드 정책의 최대 크기(5 MiB). 정책을 받기 전에 인코딩할 때 쓴다.
        const val MAX_IMAGE_BYTES = 5L * 1024 * 1024
    }
}
