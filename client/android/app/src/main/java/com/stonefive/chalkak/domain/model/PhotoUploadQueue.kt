package com.stonefive.chalkak.domain.model

import java.time.LocalDate

/** 전시하기를 누른 뒤 화면 밖에서 올리는 사진들. [pending]은 아직 끝나지 않은 것, [failures]는 끝났지만 아직 알리지 않은 실패다. */
data class PhotoUploadQueue(
    val pending: List<PendingPhotoUpload> = emptyList(),
    val failures: List<FailedPhotoUpload> = emptyList(),
)

/** [photoPath]는 이미지 로더가 읽을 수 있는, 이 기기에 있는 사진 파일 경로다. */
data class PendingPhotoUpload(
    val id: String,
    val userId: String,
    val topicDate: LocalDate,
    val photoPath: String,
)

data class FailedPhotoUpload(
    val id: String,
    val userId: String,
    val reason: PhotoUploadFailure,
)

enum class PhotoUploadFailure {
    /** 올리기 전에 주제가 바뀌었다. */
    TopicChanged,

    /** 다른 기기 등에서 이 주제에 이미 다른 사진을 올렸다. */
    AlreadyExhibited,

    /** 게시물 생성을 요청했지만 주제가 바뀌어 만들어졌는지 확인할 수 없다. */
    Unconfirmed,

    /** 그 밖의 실패(하루 한도, 로그인 만료, 서버 거절 등). */
    Failed,
}
