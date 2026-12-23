package com.stonefive.chalkak.data.remote.notification

import com.stonefive.chalkak.core.crash.CrashFlow
import com.stonefive.chalkak.core.crash.RecordingCrashReporter
import com.stonefive.chalkak.data.local.auth.LocalSession
import com.stonefive.chalkak.data.local.auth.SessionCredentials
import com.stonefive.chalkak.data.local.auth.SessionStore
import com.stonefive.chalkak.data.remote.SessionRefreshCoordinator
import com.stonefive.chalkak.data.remote.TokenRefreshResult
import com.stonefive.chalkak.data.remote.TokenRefresher
import com.stonefive.chalkak.domain.model.NotificationDetail
import com.stonefive.chalkak.domain.model.NotificationPage
import com.stonefive.chalkak.domain.model.NotificationPushSettings
import com.stonefive.chalkak.domain.model.NotificationPushSettingsUpdate
import com.stonefive.chalkak.domain.model.NotificationResult
import com.stonefive.chalkak.domain.model.UserSessionState
import com.stonefive.chalkak.domain.repository.NotificationRepository
import java.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

// 등록 흐름이 Access 토큰의 session_id를 android.util.Base64로 읽어서 Robolectric으로 돌린다.
@RunWith(RobolectricTestRunner::class)
class PushDeviceSynchronizerTest {
    @Test
    fun `로그인 상태에서 푸시 토큰을 받으면 기기를 등록한다`() = runTest {
        // Given 세션 사용자 u1, 푸시 토큰 결과 "t1"
        // When  푸시 기기 동기화를 한다
        // Then  기기 등록 호출이 "t1"로 1회
        val store = SyncFakeSessionStore(credentials("u1"))
        val notifications = SyncFakeNotificationRepository()
        val synchronizer = synchronizer(store, notifications) { "t1" }

        synchronizer.sync("u1")

        assertEquals(listOf("t1"), notifications.registeredTokens)
    }

    @Test
    fun `토큰을 받는 사이 다른 계정으로 바뀌면 기기를 등록하지 않는다`() = runTest {
        // Given 동기화 시작 때 세션 사용자 u1, 토큰이 오기 전에 세션 사용자가 u2로 바뀜
        // When  토큰 "t1"이 도착한다
        // Then  기기 등록 호출 0회
        val store = SyncFakeSessionStore(credentials("u1"))
        val notifications = SyncFakeNotificationRepository()
        val synchronizer = synchronizer(store, notifications) {
            store.saveSession(credentials("u2"))
            "t1"
        }

        synchronizer.sync("u1")

        assertEquals(emptyList<String>(), notifications.registeredTokens)
    }

    @Test
    fun `푸시 토큰을 받지 못하면 기기를 등록하지 않는다`() = runTest {
        // Given 세션 사용자 u1, 푸시 토큰 결과가 실패 또는 빈 문자열
        // When  푸시 기기 동기화를 한다
        // Then  기기 등록 호출 0회
        val results = listOf<suspend () -> String?>(
            { null },
            { throw IllegalStateException("FCM 토큰 받기 실패") },
            { "" },
            { "  " },
        )
        results.forEach { fetch ->
            val store = SyncFakeSessionStore(credentials("u1"))
            val notifications = SyncFakeNotificationRepository()
            val synchronizer = synchronizer(store, notifications) { fetch() }

            synchronizer.sync("u1")

            assertEquals(emptyList<String>(), notifications.registeredTokens)
        }
    }

    @Test
    fun `푸시 토큰 받기가 오류를 던지면 push_registration 흐름으로 보낸다`() = runTest {
        // Given 세션 사용자 u1, 푸시 토큰 받기가 오류를 던짐
        // When  푸시 기기 동기화를 한다
        // Then  오류 1건이 push_registration으로 기록된다 (#1107 TC 4)
        val crashReporter = RecordingCrashReporter()
        val error = IllegalStateException("FCM 토큰 받기 실패")
        val synchronizer = synchronizer(
            SyncFakeSessionStore(credentials("u1")),
            SyncFakeNotificationRepository(),
            crashReporter,
        ) { throw error }

        synchronizer.sync("u1")

        assertEquals(listOf(error to CrashFlow.PushRegistration), crashReporter.nonFatals)
    }

    @Test
    fun `푸시 토큰이 비어 있으면 보내지 않는다`() = runTest {
        // Given 세션 사용자 u1, 푸시 토큰 결과가 null
        // When  푸시 기기 동기화를 한다
        // Then  기록 0건
        val crashReporter = RecordingCrashReporter()
        val synchronizer = synchronizer(
            SyncFakeSessionStore(credentials("u1")),
            SyncFakeNotificationRepository(),
            crashReporter,
        ) { null }

        synchronizer.sync("u1")

        assertEquals(emptyList<Pair<Throwable, CrashFlow>>(), crashReporter.nonFatals)
    }

    private fun synchronizer(
        store: SyncFakeSessionStore,
        notifications: SyncFakeNotificationRepository,
        crashReporter: RecordingCrashReporter = RecordingCrashReporter(),
        fetchToken: suspend () -> String?,
    ): PushDeviceSynchronizer {
        val refresher = object : TokenRefresher {
            override suspend fun refresh(
                userId: String,
                refreshToken: String,
            ): TokenRefreshResult = error("session_id가 있는 토큰이라 갱신하지 않는다")
        }
        return PushDeviceSynchronizer(
            sessionStore = store,
            registrationCoordinator = PushDeviceRegistrationCoordinator(
                sessionStore = store,
                sessionRefreshCoordinator = SessionRefreshCoordinator(store, refresher),
                notificationRepository = notifications,
            ),
            tokenSource = PushTokenSource { fetchToken() },
            crashReporter = crashReporter,
        )
    }

    private fun credentials(userId: String) = SessionCredentials(
        userId = userId,
        accessToken = accessTokenWithSessionId(userId),
        expiresAtEpochSeconds = Long.MAX_VALUE,
        refreshToken = "rt-$userId",
        refreshTokenExpiresAtEpochSeconds = Long.MAX_VALUE,
    )

    private fun accessTokenWithSessionId(userId: String): String {
        val encoder = Base64.getUrlEncoder().withoutPadding()
        val header = encoder.encodeToString("""{"alg":"none"}""".toByteArray())
        val payload = encoder.encodeToString("""{"sub":"$userId","session_id":"s-$userId"}""".toByteArray())
        return "$header.$payload.signature"
    }
}

private class SyncFakeSessionStore(initial: SessionCredentials) : SessionStore {
    private val mutableSession = MutableStateFlow<LocalSession>(LocalSession.Authenticated(initial))
    private val mutableSessionState =
        MutableStateFlow<UserSessionState>(UserSessionState.Authenticated(initial.userId))

    override val session: StateFlow<LocalSession> = mutableSession
    override val sessionState: StateFlow<UserSessionState> = mutableSessionState

    override suspend fun continueAsGuest() = error("unused")

    override suspend fun saveSession(credentials: SessionCredentials) {
        mutableSession.value = LocalSession.Authenticated(credentials)
        mutableSessionState.value = UserSessionState.Authenticated(credentials.userId)
    }

    override suspend fun updateTokens(credentials: SessionCredentials): Boolean = error("unused")

    override suspend fun clear() = error("unused")

    override suspend fun requireReauthentication(userId: String) = error("unused")
}

private class SyncFakeNotificationRepository : NotificationRepository {
    val registeredTokens = mutableListOf<String>()

    override suspend fun registerCurrentPushDevice(fcmToken: String): NotificationResult<Unit> {
        registeredTokens += fcmToken
        return NotificationResult.Success(Unit)
    }

    override suspend fun getUnreadStatus(): NotificationResult<Boolean> = error("unused")

    override suspend fun getNotifications(
        page: Int,
        pageSize: Int,
    ): NotificationResult<NotificationPage> = error("unused")

    override suspend fun getNotification(notificationId: String): NotificationResult<NotificationDetail> =
        error("unused")

    override suspend fun markAsRead(notificationId: String): NotificationResult<Unit> = error("unused")

    override suspend fun markAllAsRead(): NotificationResult<Unit> = error("unused")

    override suspend fun getPushSettings(): NotificationResult<NotificationPushSettings> = error("unused")

    override suspend fun updatePushSettings(settings: NotificationPushSettingsUpdate): NotificationResult<Unit> =
        error("unused")
}
