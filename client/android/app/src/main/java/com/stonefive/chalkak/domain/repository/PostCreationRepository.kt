package com.stonefive.chalkak.domain.repository

import com.stonefive.chalkak.domain.model.InstagramConsent
import com.stonefive.chalkak.domain.model.PostCreationTopicResult
import com.stonefive.chalkak.domain.model.PostImagePreparation
import com.stonefive.chalkak.domain.model.PostImagePreparationResult
import com.stonefive.chalkak.domain.model.PostSubmissionResult
import com.stonefive.chalkak.domain.model.Topic
import com.stonefive.chalkak.domain.model.photoedit.PhotoEdit
import java.time.LocalDate

interface PostCreationRepository {
    fun getCachedCreationTopic(topicDate: LocalDate): Topic?

    suspend fun getCreationTopic(topicDate: LocalDate): PostCreationTopicResult

    suspend fun prepareImage(
        imageUri: String,
        edit: PhotoEdit,
    ): PostImagePreparationResult

    fun discardPreparedImage(preparation: PostImagePreparation)

    /** 준비한 사진과 입력을 저장하고 올릴 작업을 등록한다. 업로드를 기다리지 않는다. 결과와 상관없이 [preparation]은 더 쓸 수 없다. */
    suspend fun submitPost(
        preparation: PostImagePreparation,
        title: String?,
        description: String?,
        topic: Topic,
        instagramConsent: InstagramConsent,
    ): PostSubmissionResult
}
