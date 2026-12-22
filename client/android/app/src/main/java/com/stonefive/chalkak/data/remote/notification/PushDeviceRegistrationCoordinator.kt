package com.stonefive.chalkak.data.remote.notification

import com.stonefive.chalkak.data.local.auth.LocalSession
import com.stonefive.chalkak.data.local.auth.SessionStore
import com.stonefive.chalkak.data.remote.PushSessionReadiness
import com.stonefive.chalkak.data.remote.SessionRefreshCoordinator
import com.stonefive.chalkak.domain.model.NotificationResult
import com.stonefive.chalkak.domain.repository.NotificationRepository
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

@Singleton
class PushDeviceRegistrationCoordinator @Inject constructor(
    private val sessionStore: SessionStore,
    private val sessionRefreshCoordinator: SessionRefreshCoordinator,
    private val notificationRepository: NotificationRepository,
) {
    private val registrationMutex = Mutex()
    private var activeUserId: String? = null
    private var lastRegisteredUserId: String? = null
    private var lastRegisteredToken: String? = null

    suspend fun onSessionChanged(userId: String?) = registrationMutex.withLock {
        if (activeUserId != userId) {
            activeUserId = userId
            lastRegisteredUserId = null
            lastRegisteredToken = null
        }
    }

    suspend fun register(fcmToken: String) = registrationMutex.withLock {
        if (fcmToken.isBlank()) {
            return@withLock
        }

        val expectedUserId = (sessionStore.session.value as? LocalSession.Authenticated)
            ?.credentials
            ?.userId
            ?: run {
                return@withLock
            }
        val readiness = sessionRefreshCoordinator.ensurePushRegistrationSession(expectedUserId)
        val credentials = when (readiness) {
            is PushSessionReadiness.Ready -> {
                if (readiness.credentials.userId != expectedUserId) return@withLock
                readiness.credentials
            }

            PushSessionReadiness.NoSession,
            PushSessionReadiness.SessionChanged,
            PushSessionReadiness.TransientFailure,
            PushSessionReadiness.RegistrationUnavailable,
            -> {
                return@withLock
            }

            PushSessionReadiness.ReauthenticationRequired -> {
                // 로그아웃(clear)이 아니라 재인증 필요 상태로 둔다. 같은 계정으로 다시 로그인하면 보던 화면으로 돌아간다.
                // 지금 계정이 다르면 requireReauthentication이 아무것도 하지 않는다.
                sessionStore.requireReauthentication(expectedUserId)
                return@withLock
            }
        }

        val current = (sessionStore.session.value as? LocalSession.Authenticated)
            ?.credentials
            ?: run {
                return@withLock
            }
        if (current.userId != credentials.userId || current.accessToken != credentials.accessToken) {
            return@withLock
        }
        if (lastRegisteredUserId == current.userId && lastRegisteredToken == fcmToken) {
            return@withLock
        }

        when (notificationRepository.registerCurrentPushDevice(fcmToken)) {
            is NotificationResult.Success -> {
                lastRegisteredUserId = current.userId
                lastRegisteredToken = fcmToken
            }

            is NotificationResult.Failure -> Unit
        }
    }
}
