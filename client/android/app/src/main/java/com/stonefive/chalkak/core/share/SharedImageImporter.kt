package com.stonefive.chalkak.core.share

import android.content.Context
import android.net.Uri
import android.widget.Toast
import com.stonefive.chalkak.di.ApplicationScope
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 공유받은 사진을 앱 캐시로 복사해 [PendingSharedPhotoStore]에 맡긴다.
 * 클라우드 사진은 복사에 시간이 걸려서, 화면 회전으로 Activity가 다시 만들어져도 복사가 이어지도록 앱 범위에서 돌린다.
 */
@Singleton
class SharedImageImporter @Inject constructor(
    @ApplicationContext private val context: Context,
    @ApplicationScope private val scope: CoroutineScope,
    private val pendingSharedPhoto: PendingSharedPhotoStore,
) {
    fun import(source: Uri) {
        scope.launch {
            val copied = context.copySharedImageToCache(source)
            if (copied == null) {
                withContext(Dispatchers.Main) {
                    Toast.makeText(context, SHARED_IMAGE_LOAD_FAILED_MESSAGE, Toast.LENGTH_SHORT).show()
                }
            } else {
                pendingSharedPhoto.enqueue(copied.toString())
            }
        }
    }
}

private const val SHARED_IMAGE_LOAD_FAILED_MESSAGE = "사진을 불러오지 못했어요."
