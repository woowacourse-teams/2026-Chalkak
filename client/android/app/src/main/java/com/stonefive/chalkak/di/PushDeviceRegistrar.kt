package com.stonefive.chalkak.di

import android.content.Context
import com.stonefive.chalkak.data.local.auth.LocalSession
import com.stonefive.chalkak.data.local.auth.SessionStore
import com.stonefive.chalkak.data.local.notification.PushNotificationManager
import com.stonefive.chalkak.data.remote.notification.LikePushMigrator
import com.stonefive.chalkak.data.remote.notification.PushDeviceRegistrationCoordinator
import com.stonefive.chalkak.data.remote.notification.PushDeviceSynchronizer
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** 앱·Activity·FCM 서비스가 푸시 기기 등록을 맡기는 창구. 작업은 앱 전체 범위에서 돌린다. */
@Singleton
class PushDeviceRegistrar @Inject constructor(
    @ApplicationContext private val context: Context,
    @ApplicationScope private val scope: CoroutineScope,
    private val sessionStore: SessionStore,
    private val registrationCoordinator: PushDeviceRegistrationCoordinator,
    private val synchronizer: PushDeviceSynchronizer,
    private val likePushMigrator: LikePushMigrator,
) {
    /** 알림 채널을 만들고, 로그인 사용자가 바뀔 때마다 기기 등록과 좋아요 알림 이전을 한다. 앱 시작 때 한 번 부른다. */
    fun start() {
        PushNotificationManager.createChannel(context)
        scope.launch {
            sessionStore.session
                .map { session ->
                    (session as? LocalSession.Authenticated)?.credentials?.userId
                }.distinctUntilChanged()
                .collectLatest { userId ->
                    registrationCoordinator.onSessionChanged(userId)
                    if (userId != null) {
                        synchronizer.sync(userId)
                        likePushMigrator.run(userId)
                    }
                }
        }
    }

    /** 새 FCM 토큰을 서버에 등록한다. */
    fun register(token: String) {
        scope.launch {
            registrationCoordinator.register(token)
        }
    }

    /** 로그인한 사용자의 현재 FCM 토큰을 서버와 맞춘다. */
    fun sync() {
        scope.launch {
            val userId = (sessionStore.session.value as? LocalSession.Authenticated)
                ?.credentials
                ?.userId
                ?: return@launch
            synchronizer.sync(userId)
        }
    }
}
