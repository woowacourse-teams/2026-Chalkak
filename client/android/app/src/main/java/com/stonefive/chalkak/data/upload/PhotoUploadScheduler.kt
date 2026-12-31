package com.stonefive.chalkak.data.upload

/** 업로드 작업을 화면·프로세스와 상관없이 실행되게 등록한다. 등록·취소에 실패하면 던진다. */
interface PhotoUploadScheduler {
    /** 새 작업을 등록한다. 같은 사용자·주제로 남은 등록이 있으면 바꾼다. */
    suspend fun schedule(job: PhotoUploadJob)

    /** 저장돼 있던 작업을 이어 간다. 이미 등록돼 있으면 그대로 둔다. */
    suspend fun resume(job: PhotoUploadJob)

    suspend fun cancel(job: PhotoUploadJob)
}
