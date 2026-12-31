package com.stonefive.chalkak.data.upload

import com.stonefive.chalkak.domain.model.PhotoUploadFailure
import java.time.Instant
import kotlinx.serialization.Serializable

/**
 * 파일에 저장하는 업로드 작업 하나. 앱이 꺼졌다 켜져도 이어 갈 수 있게 전시 요청에 쓰는 값과 어디까지 했는지를 담는다.
 *
 * @property topicDate 주제 날짜(ISO, 예: 2026-12-29).
 * @property hasStarted 한 번이라도 실행했다. 다시 실행할 때만 오늘 게시 상태를 먼저 조회한다.
 * @property upload 발급받은 업로드. 없거나 못 쓰게 되면 null이고 새로 발급받는다.
 * @property isCreateRequested 결과를 모르는 게시물 생성 요청이 있다. 요청 직전에 켜고, 서버가 거절한 것이 확실하면 되돌린다.
 * @property failure 최종 실패. 값이 있으면 더 올리지 않고, 홈에서 알린 뒤 작업을 지운다.
 */
@Serializable
data class PhotoUploadJob(
    val id: String,
    val userId: String,
    val topicId: String,
    val topicDate: String,
    val title: String? = null,
    val description: String? = null,
    val instagramUploadAgreed: Boolean = false,
    val instagramId: String? = null,
    val hasStarted: Boolean = false,
    val upload: IssuedPhotoUpload? = null,
    val isCreateRequested: Boolean = false,
    val failure: PhotoUploadFailure? = null,
) {
    val isActive: Boolean
        get() = failure == null
}

/**
 * 발급받은 업로드 ID와 PUT URL.
 *
 * @property isUploaded S3에 사진을 다 올렸다. 그 뒤에는 URL이 만료돼도 [uploadId]로 게시물을 만들 수 있다.
 */
@Serializable
data class IssuedPhotoUpload(
    val uploadId: String,
    val uploadUrl: String,
    val contentType: String,
    val maxBytes: Long,
    val issuedAtEpochMillis: Long,
    val expiresInSeconds: Long,
    val isUploaded: Boolean = false,
) {
    /** 앱이 꺼졌다 켜져도 비교할 수 있게 벽시계로 본다. 시계가 발급 전으로 돌아갔으면 믿을 수 없어 만료로 본다. */
    fun isUrlUsableAt(now: Instant): Boolean {
        val issuedAt = Instant.ofEpochMilli(issuedAtEpochMillis)
        return !now.isBefore(issuedAt) && now.plusSeconds(EXPIRY_MARGIN_SECONDS).isBefore(
            issuedAt.plusSeconds(expiresInSeconds),
        )
    }

    private companion object {
        // 올리는 도중에 만료되지 않도록 조금 일찍 새로 발급받는다.
        const val EXPIRY_MARGIN_SECONDS = 30L
    }
}
