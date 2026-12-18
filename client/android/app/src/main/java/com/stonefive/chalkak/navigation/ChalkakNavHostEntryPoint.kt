package com.stonefive.chalkak.navigation

import com.stonefive.chalkak.core.notification.PendingNotificationNavigationStore
import com.stonefive.chalkak.core.share.PendingSharedPhotoStore
import com.stonefive.chalkak.domain.repository.AuthRepository
import com.stonefive.chalkak.domain.repository.NotificationRepository
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/** [ChalkakNavHost]가 세션 상태와 푸시 알림·공유 사진 이동에 쓰는 앱 전체 객체. */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface ChalkakNavHostEntryPoint {
    fun authRepository(): AuthRepository

    fun pendingNotificationNavigation(): PendingNotificationNavigationStore

    fun notificationRepository(): NotificationRepository

    fun pendingSharedPhoto(): PendingSharedPhotoStore
}
