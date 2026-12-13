package com.stonefive.chalkak.di

import com.stonefive.chalkak.core.crash.CrashFlow
import com.stonefive.chalkak.core.crash.CrashReporter
import com.stonefive.chalkak.core.crash.CrashSessionState
import com.stonefive.chalkak.data.local.auth.LocalSession
import com.stonefive.chalkak.data.local.auth.SessionCredentials
import com.stonefive.chalkak.data.local.auth.SessionStore
import com.stonefive.chalkak.domain.model.UserSessionState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CrashReportContextTest {
    @Test
    fun `세션 상태가 바뀔 때마다 사용자 ID와 세션 상태를 붙인다`() = runTest(UnconfinedTestDispatcher()) {
        // Given 세션 저장소가 읽는 중(Loading)
        // When  로그인 → 재인증 필요 → 로그아웃 → 게스트 순으로 바뀐다
        // Then  Loading에는 아무것도 안 붙이고, 이후 상태마다 사용자 ID와 세션 상태를 붙인다
        val sessionStore = FakeSessionStore()
        val reporter = RecordingCrashReporter()
        CrashReportContext(backgroundScope, sessionStore, reporter).start()

        sessionStore.sessionState.value = UserSessionState.Authenticated("u1")
        sessionStore.sessionState.value = UserSessionState.ReauthenticationRequired("u1")
        sessionStore.sessionState.value = UserSessionState.SignedOut
        sessionStore.sessionState.value = UserSessionState.Guest

        assertEquals(
            listOf(
                "u1" to CrashSessionState.Authenticated,
                "u1" to CrashSessionState.ReauthenticationRequired,
                null to CrashSessionState.SignedOut,
                null to CrashSessionState.Guest,
            ),
            reporter.reports,
        )
    }

    private class RecordingCrashReporter : CrashReporter {
        val reports = mutableListOf<Pair<String?, CrashSessionState>>()
        private var userId: String? = null

        override fun setUserId(userId: String?) {
            this.userId = userId
        }

        override fun setSessionState(state: CrashSessionState) {
            reports += userId to state
        }

        override fun recordNonFatal(
            error: Throwable,
            flow: CrashFlow,
        ) = Unit
    }

    private class FakeSessionStore : SessionStore {
        override val session: StateFlow<LocalSession> = MutableStateFlow(LocalSession.Loading)
        override val sessionState = MutableStateFlow<UserSessionState>(UserSessionState.Loading)

        override suspend fun continueAsGuest() = Unit

        override suspend fun saveSession(credentials: SessionCredentials) = Unit

        override suspend fun updateTokens(credentials: SessionCredentials): Boolean = true

        override suspend fun clear() = Unit

        override suspend fun requireReauthentication(userId: String) = Unit
    }
}
