package com.stonefive.chalkak.di

import com.stonefive.chalkak.data.upload.PhotoUploadQueueRepositoryImpl
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** 지난 실행에서 끝나지 않은 사진 업로드를 이어 간다. */
@Singleton
class PhotoUploadResumer @Inject constructor(
    @ApplicationScope private val scope: CoroutineScope,
    private val uploadQueue: PhotoUploadQueueRepositoryImpl,
) {
    /** 앱 시작 때 한 번 부른다. */
    fun start() {
        scope.launch { uploadQueue.resumePending() }
    }
}
