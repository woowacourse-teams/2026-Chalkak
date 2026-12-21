package com.stonefive.chalkak.core.share

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * 다른 앱에서 공유받아 앱 캐시로 복사한 사진(file URI)을 업로드 진입까지 맡아 둔다.
 * 로그인·약관 화면이 끝나거나 둘러보기에서 로그인할 때까지 기다렸다가 처리한다.
 */
@Singleton
class PendingSharedPhotoStore @Inject constructor() {
    private var hasCurrentState = false
    private val mutablePending = MutableStateFlow<String?>(null)
    val pending: StateFlow<String?> = mutablePending.asStateFlow()

    fun enqueue(image: String) {
        hasCurrentState = true
        mutablePending.value = image
    }

    // 화면을 새로 시작할 때 부른다. 프로세스가 살아 있으면 앞서 끝난 화면이 처리하지 못한 사진이 남아 있을 수 있다.
    fun startWith(image: String?) {
        hasCurrentState = true
        mutablePending.value = image
    }

    // 프로세스가 살아 있으면 저장 뒤에 바뀐 값이 더 새롭다.
    fun restore(image: String?) {
        if (hasCurrentState) return
        hasCurrentState = true
        mutablePending.value = image
    }

    fun consume(image: String) {
        hasCurrentState = true
        mutablePending.update { current -> if (current == image) null else current }
    }
}
