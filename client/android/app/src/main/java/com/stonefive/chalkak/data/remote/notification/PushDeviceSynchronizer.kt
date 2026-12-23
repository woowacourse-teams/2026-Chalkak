package com.stonefive.chalkak.data.remote.notification

import com.google.firebase.messaging.FirebaseMessaging
import com.stonefive.chalkak.core.crash.CrashFlow
import com.stonefive.chalkak.core.crash.CrashReporter
import com.stonefive.chalkak.data.local.auth.LocalSession
import com.stonefive.chalkak.data.local.auth.SessionStore
import javax.inject.Inject
import kotlin.coroutines.resume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine

/** 이 기기의 푸시(FCM) 토큰을 받는다. 받지 못하면 null. */
fun interface PushTokenSource {
    suspend fun fetch(): String?
}

class FirebasePushTokenSource @Inject constructor() : PushTokenSource {
    override suspend fun fetch(): String? = suspendCancellableCoroutine { continuation ->
        FirebaseMessaging.getInstance().token.addOnCompleteListener { task ->
            if (!continuation.isActive) return@addOnCompleteListener
            if (task.isSuccessful) {
                continuation.resume(task.result)
            } else {
                continuation.resume(null)
            }
        }
    }
}

/** 로그인한 사용자의 현재 푸시 토큰을 서버의 기기 등록과 맞춘다. */
class PushDeviceSynchronizer @Inject constructor(
    private val sessionStore: SessionStore,
    private val registrationCoordinator: PushDeviceRegistrationCoordinator,
    private val tokenSource: PushTokenSource,
    private val crashReporter: CrashReporter,
) {
    suspend fun sync(expectedUserId: String) {
        val token = try {
            tokenSource.fetch()
        } catch (cancellation: CancellationException) {
            throw cancellation
        } catch (error: Exception) {
            crashReporter.recordNonFatal(error, CrashFlow.PushRegistration)
            null
        }?.takeIf(String::isNotBlank)
        if (token == null) {
            return
        }
        // 토큰을 받는 사이 계정이 바뀌었으면 다른 계정에 이 기기를 등록하지 않는다.
        val currentUserId = (sessionStore.session.value as? LocalSession.Authenticated)
            ?.credentials
            ?.userId
        if (currentUserId == expectedUserId) {
            registrationCoordinator.register(token)
        }
    }
}
