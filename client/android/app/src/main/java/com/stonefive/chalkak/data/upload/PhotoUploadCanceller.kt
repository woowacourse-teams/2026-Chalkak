package com.stonefive.chalkak.data.upload

import kotlinx.coroutines.CancellationException

/** 사용자가 직접 로그아웃하거나 탈퇴할 때 그 계정의 업로드를 조용히 없앤다. 로그인 만료 때는 부르지 않는다. */
fun interface PhotoUploadCanceller {
    suspend fun cancelAll(userId: String)
}

/** 취소에 실패해도 로그아웃·탈퇴는 끝까지 한다. 남은 작업은 실행될 때 로그인 상태를 보고 끝난다. */
internal suspend fun PhotoUploadCanceller.cancelAllOrIgnore(userId: String) {
    try {
        cancelAll(userId)
    } catch (cancellation: CancellationException) {
        throw cancellation
    } catch (_: Exception) {
    }
}
