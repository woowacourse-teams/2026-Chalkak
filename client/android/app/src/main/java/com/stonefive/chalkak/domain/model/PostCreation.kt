package com.stonefive.chalkak.domain.model

sealed interface PostCreationTopicResult {
    data class Success(val value: Topic) : PostCreationTopicResult

    data class Failure(val reason: PostCreationFailure) : PostCreationTopicResult
}

data class PostImagePreparation(val id: String)

sealed interface PostImagePreparationResult {
    data class Success(val value: PostImagePreparation) : PostImagePreparationResult

    data class Failure(val reason: PostCreationFailure) : PostImagePreparationResult
}

sealed interface PostSubmissionResult {
    /** 전시 요청을 저장하고 올릴 작업을 등록했다. 서버 결과는 [PhotoUploadQueue]로 나온다. */
    data object Enqueued : PostSubmissionResult

    data class Failure(val reason: PostCreationFailure) : PostSubmissionResult
}

sealed interface PostCreationFailure {
    data object ReauthenticationRequired : PostCreationFailure

    data object NetworkUnavailable : PostCreationFailure

    data object ImagePreparationFailed : PostCreationFailure

    data object PostCreationRejected : PostCreationFailure

    data object InvalidResponse : PostCreationFailure
}
