package com.stonefive.chalkak.domain.repository

import com.stonefive.chalkak.domain.model.PhotoUploadQueue
import kotlinx.coroutines.flow.Flow

/** 전시하기를 누른 뒤 화면 밖에서 올리는 사진의 상태. 모든 계정의 작업이 들어 있으므로 쓰는 쪽이 사용자 ID로 거른다. */
interface PhotoUploadQueueRepository {
    /** 저장된 작업을 다 읽은 뒤 첫 값을 낸다. 성공한 작업은 바로 사라진다. */
    val queue: Flow<PhotoUploadQueue>

    /** 실패를 사용자에게 알린 뒤 부른다. 앱을 다시 켜도 또 알리지 않는다. */
    suspend fun onFailureShown(id: String)
}
